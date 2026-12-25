# Protocol (RY03 3.00.28)

All findings are **inferred** (static analysis). Addresses are in the RY03 image. The R02 protocol is described in [../R02_3.00.06_240523/protocol.md](../R02_3.00.06_240523/protocol.md); this page lists how RY03 differs. Gadgetbridge behaviour is from its Yawell driver at commit `78df276` (`references/Gadgetbridge`).

The packet formats are the R02's: 16-byte V1 commands with the command byte first and a checksum byte last, and the V2 "big data" frames starting `0xBC`. The GATT layout wasn't analysed in full.

**A fourth service** (found 2026-12-24): Tencent's WeChat sport service, UUID `0xFEE7`, with characteristics `0xFEA1`, `0xFEC9` and `0xFEA2`. Its attribute table is at `0x83f310`; `WECHAT_AddService` (`0x82a5ee`) adds it with a read (`0x82a486`), a write (`0x82a530`) and a notification callback (`0x82a59e`). Gadgetbridge's Colmi driver doesn't use it.

## V1 commands

`QRING_V1WriteEntry` (`0x828a7e`) passes a 16-byte write to `QRING_DispatchCommandPacket` (`0x828792`) unless a busy flag is set. The dispatcher was walked for all 256 command bytes:

| Handling | Commands |
| --- | --- |
| Handled directly, with no reply | C3 (debug: disconnects, sets the phone type or sets the BLE connection profile, through `0x829c1a`, `0x825574` and `0x82b36e`; [power.md](power.md)), C5 (turns the raw-sample stream on or off) |
| Handled directly | 02 `0x828728`, 03 `0x827fe2`, 04 `0x828684`, 0A `0x827e20`, 0C `0x828354`, 0D `0x8303da`, 10 `0x827e08`, 16 `0x828424`, 19 `0x8286d6`, 21 `0x82824e`, 2B `0x827e96`, 2C `0x8283da`, 36 `0x828388`, 3C `0x828760`, 48 `0x8281d6`, 50 `0x83130c`, 61 `0x82819a`, 69 `0x828578`, 6A `0x8284a2`, 90–9C, 9E, 9F, A0 (`0x8259xx`/`0x825Axx`), C0 `0x828156`, CD `0x8280d6`, CE `0x828042`, FE `0x839d5c` |
| Queued for the deferred runner (`QRING_DeferCommand` `0x828128`, run by `0x8291e6`) | 01, 08, 15, 18, 37, 38, **39**, 3A, 3B, 43, 77, 81, A1, C6, FF |
| Queued, then dropped: the runner has no branch for them, so they get no reply and do nothing (B-42) | 0E, 72, 7A, C7 |
| No reply at all | 14, 25, 26, B0, BF, C1, C2, C4, C9, CC, F0, F1 |
| **Error reply** `[cmd \| 0x80, 0xEE]` (`QRING_SendErrorReply` `0x82801e`) | Everything else, including **0x1E**, C8, 05, 06, 07, 12, 27–2A, 2D, 2E, 2F, 31, 44, 46, 68, 73, EF |

### Differences that matter to Gadgetbridge

- **0x1E (real-time HR) isn't supported.** Gadgetbridge sends `[1E, 01]` to start real-time HR and `[1E, 03]` every 30 packets to continue (`YawellRingDeviceSupport`, `onEnableRealtimeHeartRateMeasurement`). RY03 answers with the error reply, so Gadgetbridge's real-time HR doesn't work on a RY03 ring. Manual HR (0x69) works.
- **0x39 (HRV history) is answered** (`0x828af8`), as in R02 3.00.17; 3.00.06 sends nothing.
- **0x3A (temperature preference)**, which Gadgetbridge sends to every ring, gets **no reply at all** instead of the R02's error reply (B-17): the deferred runner's 0x3A branch (`0x82926e`) builds a reply but exits through `0x8292f0`, which only advances the queue, without sending it.
- 0x15 (HR history), 0x37 (stress), 0x43 (activity) and 0x16/0x2C/0x21 (settings) are handled.

The reply layouts of the handled commands weren't compared with the R02's one by one. **A Gadgetbridge snoop log against a real RY03 is needed** before anything about RY03 compatibility is relied on.

### Other commands

- **0xC0** (`QRING_HandleDebugMemoryRead` `0x828156`): `[C0, address (u32, big-endian), length (u32, big-endian)]` reads 1–512 bytes (16 if the length is 0) from **any address**, and sends them through `0x827d7a`. Flash is memory-mapped at `0x800000`, so this can back up a stock RY03 over BLE, as on the R02 (improvement I-29). There's **no 0xBF write** in this build (it gets no reply).
- **0xCD** (`0x8280d6`) and **0xCE** (`0x828042`) are further unauthenticated debug commands: 0xCD is a second memory read, and 0xCE reads or writes any I²C device. 0xCE doesn't check its length byte against its buffers (B-41). The rewrite must not carry over any of 0xC0, 0xCD or 0xCE (B-02).
- **0xFE** (`SLEEP_GenerateFakeNight`): writes a made-up night of sleep ([steps-sleep.md](steps-sleep.md)).
- **0xC5:** the raw-sample debug stream, sent by the ring while enabled ([hr-hrv.md](hr-hrv.md)).
- **0x69** manual measurement: types and fallbacks in [hr-hrv.md](hr-hrv.md).

## V2 ("big data", `0xBC`)

`QRING_V2Dispatch` (`0x82b15c`) switches on the data ID. Status replies (`QRING_V2SendStatus` `0x82a8dc`) are `[BC, id, 01, 00, crc16, status]`.

| ID | RY03 | Gadgetbridge |
| --- | --- | --- |
| 1–7 | OTA ([memory-map.md](memory-map.md)) | — |
| 0x11 | 100-byte night summary for a day (`QRING_V2SendSleepSummary` `0x82b066`) | — |
| 0x12 | A day's hourly activity entries (`QRING_V2SendHourlyActivity` `0x82afd0`) | — |
| 0x13, 0x3B | Ignored, no reply | — |
| 0x21–0x24 | Status 2 | — |
| 0x25 (temperature) | Status 0, no data | Only to models with temperature measurement (Gadgetbridge's Yawell R05, Colmi R09 and Yawell R10; not the R02 or R03) |
| 0x26 | Status 0, no data | — |
| **0x27** (sleep) | Sleep history, R02 format (`QRING_V2SendSleep` `0x82b0aa`) | Sent on every sync |
| 0x28, 0x29 | Ignored, no reply | — |
| **0x2A** (SpO₂) | Up to 3 days of 24 hourly (max, min) pairs, 0x31 bytes per day (`QRING_V2SendSpo2` `0x82feb4`) | Sent on every sync |
| 0x2C (alarms) | Falls to the default: status 0, no data | Only to models with alarm slots (not the R03) |
| 0x41 | Up to 10 workout records, sent as V2 0x42 (`QRING_V2Workouts` `0x82ce10`) | — |
| 0x43 | `0x82cd20` (not analysed) | — |
| 0x46, 0x47 | Nothing | — |
| Others | Status 0 | — |

On the R02, V2 0x25 and 0x2C get no reply (B-16). RY03 answers both with an empty status. Gadgetbridge doesn't send either to an R03, so this doesn't affect it.

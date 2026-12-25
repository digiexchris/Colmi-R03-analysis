# Address map (RY03 3.00.28)

The names in the Ghidra program `Colmi-RY03` / `RY03_3.00.28_250401.bin` that these notes describe, with what each one is and the note about it. The program has several hundred more function names, given on 2026-12-24 with `tools/llm-name` and then reviewed against the code; each one's plate comment says what the function does, and they are all in the text export (`docs/re/ghidra/export/Colmi-RY03/`). All **inferred** (static analysis).

Functions are named by area: `QRING_` protocol, `OTA_`, `SCHED_`, `BATT_`, `HR_`, `HRLIB_` (vendor HR library), `SPO2LIB_` (vendor SpO₂ library), `WECHAT_`, `HRV_`, `STRESS_`, `SPO2_`, `BP_`, `MEAS_` (manual measurements), `SLEEP_`, `ACT_`, `SPORT_`, `PPG_`, `ACC_`, `SETTINGS_`; `g_` marks data. Functions from the Realtek SDK, miniLZO and the Arm runtime have their original names (since 2026-12-24).

| Address | Name | What it is | Notes |
| --- | --- | --- | --- |
| `0x208474` | `g_WearOnThreshold` | Wear 'on' threshold, initial 1000. | [sensors.md](sensors.md) |
| `0x208478` | `g_WearOffThreshold` | Wear 'off' threshold, initial 800. | [sensors.md](sensors.md) |
| `0x824450` | `ram_init` | Copies RW data 0x207c00 <- 0x8401e8 (0x7d8) and 0x2083d8 <- 0x8409c0 (0x28c), zeroes 0x208664 (0x5634). | [memory-map.md](memory-map.md) |
| `0x8247CC` | `LIBC_Rand` | rand(): additive lagged-Fibonacci (random()-style), result & 0x7fffffff. 39 calls in 14 functions. | [firmware-synopsis.md](firmware-synopsis.md) |
| `0x825134` | `SCHED_MinuteTick` | Per-minute scheduler: battery, periodic HR, SpO2 (minute 32), HRV (minute 0), stress (every 30 min), sleep step; 0x82d48e daily at midnight. | [power.md](power.md) |
| `0x826482` | `BATT_ReadVoltage` | 10 ADC reads, drop max and min, /8. | [power.md](power.md) |
| `0x8264C0` | `BATT_VoltageToPercent` | Linear interpolation over the 11-point table at 0x83f054 (same as R02 3.00.06). | [power.md](power.md) |
| `0x826528` | `BATT_InitLevel` | Startup level: keeps the stored level if the curve value is within 20 of it, else the curve value (unless the 0x826d48 flag is set). | [power.md](power.md) |
| `0x826562` | `BATT_MonitorMinute` | Shown level moves 1 %/min toward the curve when discharging; ~97 %/h ramp when charging. Level 0 -> power off. | [power.md](power.md) |
| `0x82682C` | `CHARGER_ReadRegister` | Reads a register of the charger at I²C `0x07`. | [power.md](power.md) |
| `0x826CCC` | `CHARGER_ApplyRegisterSetup` | Writes the charger's settings. | [power.md](power.md) |
| `0x826DB2` | `CHARGER_Initialize` | Charger ID check and first setup. | [power.md](power.md) |
| `0x826FCE` | `CHARGER_SetBatteryFetEnabled` | Register 6 bit 5: shipping mode when called with 0. | [power.md](power.md) |
| `0x82716A` | `SETTINGS_SaveIfChanged` | Hourly: compares the 0xE8-byte settings block in flash with RAM, saves if different. | [memory-map.md](memory-map.md) |
| `0x8278CA` | `MEAS_ManualResult` | 0x69 result: HR 40-220 else 95+r%4; SpO2 raw; HRV 30-50 else 30+r%20; stress 20-65 else 30+r%20; BP via BP_Estimate; any type but 10 still 0 -> 95+r%4. | [hr-hrv.md](hr-hrv.md) |
| `0x827B0A` | `MEAS_ManualHrTick` | 0x69 manual HR timer: after tick 7 with contact, replies with HR + r%3 - 1 (made-up jitter, as RF03 0x69). | [hr-hrv.md](hr-hrv.md) |
| `0x82801E` | `QRING_SendErrorReply` | Reply [cmd\|0x80, 0xEE] for unsupported commands. | [protocol.md](protocol.md) |
| `0x828042` | `QRING_HandleDebugI2cAccess` | 0xCE: unauthenticated read or write of any I2C device; length not checked against its buffers (B-41). Do not carry over. | [protocol.md](protocol.md) |
| `0x8280D6` | `QRING_HandleDebugMemoryReadCd` | 0xCD: a second unauthenticated memory read. Do not carry over. | [protocol.md](protocol.md) |
| `0x828128` | `QRING_DeferCommand` | Queues a command for the deferred runner 0x8291e6 (history and settings commands). | [protocol.md](protocol.md) |
| `0x828156` | `QRING_HandleDebugMemoryRead` | 0xC0 [addr BE32, len BE32]: reads 1..512 bytes (0 means 16) from ANY address. Do not carry over. No 0xBF write in this build. | [protocol.md](protocol.md) |
| `0x828578` | `QRING_HandleManualMeasurement` | 0x69 manual measurement (HR, SpO2, HRV, BP, stress). Calls MEAS_ManualResult. | [protocol.md](protocol.md) |
| `0x828792` | `QRING_DispatchCommandPacket` | V1 command dispatcher (compare chain + switch8). Unknown commands, including 0x1E real-time HR, get [cmd\|0x80, 0xEE]. | [protocol.md](protocol.md) |
| `0x828A7E` | `QRING_V1WriteEntry` | V1 write: 16-byte packet and not busy -> dispatcher. | [protocol.md](protocol.md) |
| `0x828AF8` | `QRING_HandleHrvHistory` | 0x39 HRV history (answered; RF03 3.00.06 sends nothing). | [protocol.md](protocol.md) |
| `0x8291E6` | `QRING_RunDeferredCommand` | Runs commands queued by QRING_DeferCommand. 0x0E, 0x72, 0x7A and 0xC7 have no branch and are dropped; 0x3A's reply is built but never sent. | [protocol.md](protocol.md) |
| `0x829312` | `QRING_SendNotification` | Sends a 0x73 notification; the argument is the sub-type (0x0C battery level, 0x2B after an HRV store, 0x2C after a stress store). | [power.md](power.md) |
| `0x8295C8` | `BLE_StartAdvertising` | Advertising parameters (1000 ms) and start. | [power.md](power.md) |
| `0x82A8DC` | `QRING_V2SendStatus` | V2 status reply [0xBC, id, len 1, crc16, status]. | [protocol.md](protocol.md) |
| `0x82AC92` | `OTA_Start` | V2 OTA 2: [type 1\|4, length, ...]; length - 0x2800 < 0x22851. | [memory-map.md](memory-map.md) |
| `0x82AD2A` | `OTA_WriteChunk` | V2 OTA 3: sequence must increment, chunk <= 0x600. First chunk: Colmi magic 0x81BDC3E5; type 1 also needs hardware "RY03_V3.0". Writes staging at 0x84D000. Byte sum never checked here. | [memory-map.md](memory-map.md) |
| `0x82AE26` | `OTA_CheckLength` | V2 OTA 4: received == declared length - 0x50. | [memory-map.md](memory-map.md) |
| `0x82AE62` | `OTA_Finish` | V2 OTA 5: saves state and reboots into the installer. | [memory-map.md](memory-map.md) |
| `0x82AFD0` | `QRING_V2SendHourlyActivity` | V2 0x12: a day's 12-byte hourly activity entries. | [protocol.md](protocol.md) |
| `0x82B066` | `QRING_V2SendSleepSummary` | V2 0x11: 100-byte nightly sleep summary for a day. | [protocol.md](protocol.md) |
| `0x82B0AA` | `QRING_V2SendSleep` | V2 0x27 sleep history (same format as RF03). | [protocol.md](protocol.md) |
| `0x82B15C` | `QRING_V2Dispatch` | V2 (0xBC) dispatcher: 1-7 OTA, 0x11 sleep summary, 0x12 hourly activity, 0x27 sleep, 0x2A SpO2, 0x41 workouts. | [protocol.md](protocol.md) |
| `0x82C7F8` | `SPORT_SaveWorkout` | Saves a workout record (>= 60 s) to the 0x872000 pages. | [memory-map.md](memory-map.md) |
| `0x82CE10` | `QRING_V2Workouts` | V2 0x41 (send up to 10 workout records as 0x42) and 0x43. | [protocol.md](protocol.md) |
| `0x82D2BA` | `ACT_SaveHour` | Saves the hour's 12-byte activity entry (0x874000). | [steps-sleep.md](steps-sleep.md) |
| `0x82D314` | `SLEEP_SaveSummary` | Saves the 100-byte night summary (0x876000). | [steps-sleep.md](steps-sleep.md) |
| `0x82D3EE` | `SLEEP_MinuteStep` | Per-minute sleep update. | [steps-sleep.md](steps-sleep.md) |
| `0x82E778` | `ACC_Init` | Accelerometer init: IDs 0x11 (SC7A20), 0x23 (STK8321), 0x28, 0x44; LIS3DH SPI driver also present. | [sensors.md](sensors.md) |
| `0x82F6FC` | `I2C_InitBus` | I2C0 on pads `0x14` and `0x15`, 300 kHz. | [sensors.md](sensors.md) |
| `0x82FD1C` | `SPO2_SetResult` | SpO2 < 91 -> 93+r%4; > 100 -> 100. | [hr-hrv.md](hr-hrv.md) |
| `0x82FD4E` | `SPO2_StoreMinMax` | Updates the hour's SpO2 max/min (0x877000). | [hr-hrv.md](hr-hrv.md) |
| `0x82FD8C` | `SPO2_Tick` | SpO2 tick: no result after tick 64 -> 93+r%7; hourly min/max store. | [hr-hrv.md](hr-hrv.md) |
| `0x82FEB4` | `QRING_V2SendSpo2` | V2 0x2A SpO2 history: up to 3 days of 24 hourly (max, min). | [protocol.md](protocol.md) |
| `0x82FF4C` | `HR_StorePeriodic` | Stores a periodic HR value in the day's HR record (0x878000). | [hr-hrv.md](hr-hrv.md) |
| `0x82FFEC` | `HR_PeriodicTick` | Periodic HR measurement tick; substitutes random values for low/high HR. | [hr-hrv.md](hr-hrv.md) |
| `0x8303E8` | `STRESS_Store` | Stores stress in a 30-minute slot (region 0x87b000, served on 0x37); notification 0x2C. | [hr-hrv.md](hr-hrv.md) |
| `0x830464` | `STRESS_SetResult` | Stores the library's stress value (result +0x24) plus r%6. | [hr-hrv.md](hr-hrv.md) |
| `0x830490` | `STRESS_Tick` | Stress tick: no result by tick 50 -> 20+r%30; stored value outside 20-65 -> 30+r%20. | [hr-hrv.md](hr-hrv.md) |
| `0x830514` | `STRESS_Start` | Starts a stress measurement every 30 minutes (setting bit 2, request 0x200), asleep too. | [hr-hrv.md](hr-hrv.md) |
| `0x830598` | `HRV_Store` | Stores HRV in a 30-minute slot (region 0x87c000, served on 0x39; only minute-0 slots filled); notification 0x2B. | [hr-hrv.md](hr-hrv.md) |
| `0x830618` | `HRV_SetResult` | Stores the library's HRV value (result +0x20), clamped 20-180. | [hr-hrv.md](hr-hrv.md) |
| `0x83063A` | `HRV_Tick` | HRV tick: no result by tick 50 -> 27+r%10; outside 30-50 -> 30+r%20. | [hr-hrv.md](hr-hrv.md) |
| `0x8306BA` | `HRV_Start` | Starts an HRV measurement at minute 0 of every hour (setting bit 3, request 0x100), asleep too. | [hr-hrv.md](hr-hrv.md) |
| `0x830750` | `BP_Estimate` | Blood pressure from a settings value, SpO2 and rand(); not measured. | [hr-hrv.md](hr-hrv.md) |
| `0x83082A` | `PPG_WriteReg` | PPG register write, I2C 7-bit 0x44. | [sensors.md](sensors.md) |
| `0x83085C` | `PPG_ReadRegs` | PPG register read (reg, buf, len), I2C 0x44. | [sensors.md](sensors.md) |
| `0x8308A6` | `PPG_CheckId` | Reg 0x01=0, 5 ms, reg 0x00 must read 0x27 (3 tries). | [sensors.md](sensors.md) |
| `0x8308E4` | `PPG_ReadFifo` | FIFO count reg 0x40, data reg 0x41, 3 bytes/sample, 2-bit slot tag. | [sensors.md](sensors.md) |
| `0x830A62` | `PPG_ReadLevels` | Reads regs 0x02 and 0x08 (two 24-bit values each). | [sensors.md](sensors.md) |
| `0x830EBC` | `PPG_ProcessBlock` | Reads a PPG FIFO block, runs the HR library (0x83d184/0x83cf10) and dispatches HR, HRV and stress results. | [hr-hrv.md](hr-hrv.md) |
| `0x8321E8` | `PPG_InitMeasure` | Measurement register setup (see sensors.md). | [sensors.md](sensors.md) |
| `0x832546` | `PPG_SetMode` | Sensor mode switch (0 init, 1 off, 2, 3/5 wear detect, 4 stop). | [sensors.md](sensors.md) |
| `0x8325A8` | `PPG_WearDetect` | Wear mode: >1000 worn, <800 not worn (RAM 0x208474/0x208478), 5-step hysteresis. | [sensors.md](sensors.md) |
| `0x832852` | `PPG_ReadBlock` | FIFO block read; worn while reg-0x08 level is 100000..400000, 3 misses -> wear mode. | [sensors.md](sensors.md) |
| `0x8371AE` | `__aeabi_uidiv` | Unsigned divide. |  |
| `0x8371C2` | `__aeabi_uidivmod` | Unsigned divide; remainder in r1. |  |
| `0x83865C` | `__ARM_common_switch8` | armcc switch8 helper (same table format as the RF03 ROM's). |  |
| `0x838C08` | `SLEEP_RandomDuration` | Bell-shaped random segment length between lo and hi minutes. | [steps-sleep.md](steps-sleep.md) |
| `0x8395C0` | `GESTURE_DetectWristMotion` | Shake gesture (same as RF03). | [steps-sleep.md](steps-sleep.md) |
| `0x839D5C` | `SLEEP_GenerateFakeNight` | 0xFE [lo, hi]: makes up a whole night of sleep stages with rand() and saves it. Test tool; do not carry over. | [steps-sleep.md](steps-sleep.md) |
| `0x839F4C` | `SLEEP_StateMachine` | Sleep state machine (awake / not worn / asleep / wake check); thresholds as RF03. | [steps-sleep.md](steps-sleep.md) |
| `0x83A6E4` | `SLEEP_PickNextStage` | Synthetic staging: next stage from targets and rand(). | [steps-sleep.md](steps-sleep.md) |
| `0x83A790` | `SLEEP_AppendSegment` | Appends a stage segment; splits gaps into 255-minute stage-0 pieces. | [steps-sleep.md](steps-sleep.md) |
| `0x83CF10` | `HRLIB_GetResult` | Vendor HR library: 0x28-byte result (state at +0, HR at +8; +0x20 feeds HRV, +0x24 stress). | [hr-hrv.md](hr-hrv.md) |
| `0x83D184` | `HRLIB_FeedBlock` | Vendor HR library: feed a block of PPG and accelerometer samples. | [hr-hrv.md](hr-hrv.md) |
| `0x83F054` | `g_BattCurveMv` | Battery curve, 11 points 4050..3250 mV (100..0 %). | [power.md](power.md) |
| `0x83F6A0` | `g_StorageRegions` | Activity region descriptor {base, size, (record size << 16) | segment}. Each region has its own 12-byte descriptor: sleep 0x83f6ac, SpO2 0x83f6e0, HR 0x83f6ec, stress 0x83f724, HRV 0x83f730. | [memory-map.md](memory-map.md) |

# Steps and sleep (stock R02 firmware 3.00.17_240903)

All findings are **inferred** (static analysis only). Addresses are in 3.00.17; the 3.00.06 equivalents are in [address-map.md](address-map.md). Only the changes are described here; the rest is in [../R02_3.00.06_240523/steps-sleep.md](../R02_3.00.06_240523/steps-sleep.md).

## Steps and activity

**Unchanged.** The step detector, the distance and calorie formulas, the shake gesture, the hourly activity records and the active-minutes count are the same code as in 3.00.06. The accelerometer interrupt handler gained an early exit when the ring is soft-off ([stk8321.md](stk8321.md)).

## Sleep detection

**Unchanged:** onset after the stillness counter, the wake count, the 30-minute HR re-check of skin contact, and the "awake (5)" segments. Sleep is still decided by motion alone, so lying still while awake is scored as sleep (B-24).

## Sleep staging (`SLEEP_AppendStageSegment`, `0x81b124`)

The segment builder (merging, splitting at 255 minutes, 40 segments at most) is unchanged. How unclassified minutes are resolved every 16 minutes **changed**:

```text
score = A / 4 + T[B / 15]                      (3.00.06: A / 7)
stage = deep (3)  if score ≤ 50
        REM (4)   otherwise, if the REM rule below holds
        light (2) otherwise
```

- `A` is the motion summed over the 16-minute block, and `B` the minutes since the session started or since the last awake segment. Both are as in 3.00.06. Dividing `A` by 4 instead of 7 makes motion count almost twice as much, so fewer blocks come out deep.
- **REM rule.** A block is REM when **all** of these hold:
  - the session already has at least 3 segments;
  - fewer than 3 REM periods have been started (counter at `+0x12`);
  - `score < 70` (and the block isn't deep: deep takes precedence, so REM can only replace a block that would otherwise be light, a score of 51–69);
  - and either the last segment is REM and shorter than 30 minutes (the REM period continues), or the last segment is light and the one before it deep (a new REM period starts, and the counter goes up).
- So REM is a **fixed sequence rule**: deep → light → REM, at most 3 periods, each about 30 minutes. It reacts only to motion and position in the night, not to HR or HRV, so it isn't physiological REM detection. 3.00.06 never reported REM (B-15). 3.00.17 does, by rule.
- **Table `T`** is now at `0x81F930` with **144 entries** (36 hours in 15-minute steps; 3.00.06 had 136). Entries 68–143 are exactly 3.00.06's entries 60–135 (at `0x81F458`), shifted 8 entries (2 h) later; the first 68 entries (17 h) are new. Compared position by position 98 of 3.00.06's 136 entries differ (106 counting the 8 bytes of zero padding after 3.00.06's table), which overstates the change. Its first 16 are `80, 51, 51, 51, 33, 49, 80, 51, 51, 10, 48, 51, 80, 51, 51, 49`. It keeps the same idea: a repeating pattern in which entries of 50 or less allow deep sleep, rising to 70 and 90 late in a long session.
- **The made-up first block is unchanged:** light for `45 + rand() % 10` minutes, then deep, split again at `22 + rand() % 8` minutes.

## Gadgetbridge

The record format is unchanged ([log-formats.md](log-formats.md)). Gadgetbridge maps stage 4 to REM, so 3.00.17 rings show REM in Gadgetbridge where 3.00.06 rings never did. Segments of 128–255 minutes are still produced, and Gadgetbridge still misreads them (B-22).

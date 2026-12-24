# Address map: R02 3.00.06 to R02 3.00.17

Generated from the function matching (`ExportFunctionFingerprints.java`, `tools/match-functions`) and the data-reference comparison described in [README.md](README.md). Use it to find, in 3.00.17, any function or variable the 3.00.06 notes cite.

- **Body** `same`: identical instructions once addresses and large constants are masked. `changed`: see the area notes. Inline switch tables are masked too, so a `same` function can still branch differently (`0x81d824` did; found by the hardware audit, 2026-12-23). Constants loaded from literal pools can still differ in a `same` function; the ones that matter are listed in the area notes.
- **Method**: how the pair was found (`exact` fingerprint, unique `callee`/`caller` of a matched function, or `order` inside a gap between matches). All 1253 pairs were checked for call-graph consistency; the three with weak agreement were checked by hand.
- All inferred (static analysis).

## Named functions

| 3.00.06 | 3.00.17 | Name | Body | Method |
| --- | --- | --- | --- | --- |
| `0x807294` | `0x807304` | `VCARE_ComputeSpo2Sample` | same | exact |
| `0x808660` | `0x8086d0` | `RUNTIME_ConvertIntToFloat` | same | exact |
| `0x808b34` | `0x808b1c` | `Default_Handler` | same | order |
| `0x808b38` | `0x808b20` | `QRING_HandleButtonCommand` | same | exact |
| `0x808b74` | `0x808b5c` | `MEAS_TickManualMeasurement` | same | exact |
| `0x808d24` | `0x808d0c` | `MEAS_ReportRealtimeHeartRate` | same | exact |
| `0x808f50` | `0x808f38` | `MEAS_OnManualMeasurementTimer` | same | exact |
| `0x809064` | `0x80904c` | `VCARE_FeedHeartRateSample` | same | exact |
| `0x809118` | `0x809100` | `VCARE_ProcessHeartRateWindow` | same | exact |
| `0x809b30` | `0x809b18` | `VCARE_GetHeartRateResult` | same | exact |
| `0x809bba` | `0x809ba2` | `QRING_SendButtonEvent` | same | exact |
| `0x809be2` | `0x809bca` | `QRING_SendNotification` (was `QRING_SendLiveActivity`: the sub-type is an argument; 0x12 is live activity, 0x0C battery level) | same | exact |
| `0x809c62` | `0x809c4a` | `QRING_HandleDailySummary` | same | exact |
| `0x809d98` | `0x809d80` | `QRING_HandleSetDateTime` | changed | caller |
| `0x809ec8` | `0x809eb4` | `QRING_HandlePhoneName` | same | exact |
| `0x809f10` | `0x809efc` | `QRING_HandleBatteryCommand` | same | exact |
| `0x809f4c` | `0x809f38` | `QRING_HandleFindDevice` | same | exact |
| `0x809fa4` | `0x809f90` | `DMAC_IRQHandler` | same | caller |
| `0x80a104` | `0x80a0f0` | `ECC_IRQHandler` | same | caller |
| `0x80a114` | `0x80a100` | `EXT_INTR_IRQHandler` | same | exact |
| `0x80a168` | `0x80a154` | `GPIO_IRQHandler` | same | exact |
| `0x80a1b0` | `0x80a19c` | `STK8321_SetSlowSampling` (was `STK8321_SetActiveMode`: it samples at about 2 Hz) | same | exact |
| `0x80a1f0` | `0x80a1dc` | `STK8321_SetLowPowerMode` | same | exact |
| `0x80a224` | `0x80a790` | `QRING_HandlePowerOffCommand` | same | exact |
| `0x80a240` | `0x80a7ac` | `QRING_HandleStopMeasurement` | same | exact |
| `0x80a41c` | `0x80a924` | `IIC0_IRQHandler` | same | order |
| `0x80a42c` | `0x80a934` | `IIC1_IRQHandler` | same | order |
| `0x80a43c` | `0x80a944` | `QRING_HandleDisplayPreference` | same | exact |
| `0x80a56c` | `0x80aa88` | `QRING_HandleWriteRequest` | same | exact |
| `0x80a6b8` | `0x80abd4` | `STK8321_ConfigureFifoMode` | same | exact |
| `0x80b134` | `0x80b5e8` | `ACT_AccumulateHourlyTotals` | same | exact |
| `0x80b17c` | `0x80b630` | `ACT_UpdateDistanceAndCalories` | same | exact |
| `0x80b22c` | `0x80b6e0` | `LOG_BlankRecordTail` | same | exact |
| `0x80b26c` | `0x80b720` | `LOG_FindOrAllocateDayRecord` | same | exact |
| `0x80b444` | `0x80b8f8` | `HR_RunVcareAlgorithm` | changed | caller |
| `0x80b4d8` | `0x80ba00` | `SPO2_RunVcareAlgorithm` | same | exact |
| `0x80ba7c` | `0x80bfa4` | `QRING_HandleAutoHeartRatePref` | changed | caller |
| `0x80bafc` | `0x80c028` | `QRING_HandleCommand10` | same | exact |
| `0x80bb16` | `0x80c042` | `QRING_HandleCommand0D` | same | caller |
| `0x80bb22` | `0x80c04e` | `QRING_HandleCommand0C` | same | exact |
| `0x80bb56` | `0x80c082` | `QRING_HandleCommand0E` | same | exact |
| `0x80bb68` | `0x80c094` | `QRING_HandleResetCommand31` | same | exact |
| `0x80bbae` | `0x80c0da` | `QRING_HandleDebugMemoryRead` | same | exact |
| `0x80bbf2` | `0x80c11e` | `QRING_HandleDebugMemoryWrite` | same | exact |
| `0x80bc28` | `0x80c154` | `QRING_HandleFactoryReset` | same | exact |
| `0x80bc50` | `0x80c17c` | `QRING_HandleAutoHrvPref` | same | exact |
| `0x80bca4` | `0x80c1d0` | `QRING_HandleTimestampedLog` | same | exact |
| `0x80bd90` | `0x80c2bc` | `QRING_SendErrorReply` | same | exact |
| `0x80bdb4` | `0x80c312` | `QRING_HandleAutoStressPref` | same | exact |
| `0x80be08` | `0x80c364` | `QRING_HandleRealtimeHeartRate` | same | exact |
| `0x80be64` | `0x80c3c0` | `QRING_HandleSyncHeartRate` | same | exact |
| `0x80bf36` | `0x80c4a0` | `QRING_HandleSyncStress` | same | caller |
| `0x80bf44` | `0x80c4ae` | `QRING_SendShortAck` | same | exact |
| `0x80bf66` | `0x80c4d0` | `QRING_SendMultiPacketReply` | same | exact |
| `0x80bfd4` | `0x80c53e` | `QRING_HandleAutoSpo2Pref` | same | exact |
| `0x80c020` | `0x80c588` | `QRING_HandleStoredStrings` | same | exact |
| `0x80c120` | `0x80c688` | `QRING_HandleCommand12` | same | exact |
| `0x80c148` | `0x80c6b0` | `QRING_HandleUnreachableResetMarkerSet` | same | exact |
| `0x80c186` | `0x80c6ee` | `QRING_HandleGoals` | same | exact |
| `0x80c25c` | `0x80c7c4` | `QRING_HandleWriteCalibration` | same | exact |
| `0x80c6fc` | `0x80cc68` | `QRING_HandlePreferences` | same | exact |
| `0x80c96c` | `0x80cee4` | `QRING_HandleFactoryStatus` | changed | caller |
| `0x80c9f8` | `0x80cf78` | `QRING_HandleFactoryRawSensorTest` | changed | caller |
| `0x80cc04` | `0x80d234` | `QRING_HandleFactoryTest` | same | exact |
| `0x80d044` | `0x80d674` | `SYS_IsCharging` | same | exact |
| `0x80d100` | `0x80d730` | `QRING_RunDeferredCommands` | same | exact |
| `0x80d1e4` | `0x80d814` | `QRING_RejectUnsupportedCommand` | same | exact |
| `0x80d1f0` | `0x80d820` | `QRING_EnqueueDeferredCommand` | same | exact |
| `0x80d494` | `0x80dac4` | `V2_SendReply` | same | exact |
| `0x80d5c4` | `0x80dbf4` | `BLE_GetMaxPacketSize` | same | exact |
| `0x80d6ac` | `0x80dcdc` | `V2_SendErrorFrame` | same | exact |
| `0x80d700` | `0x80dd30` | `QRING_QueueTransmitPacket` | same | exact |
| `0x80d7dc` | `0x80de0c` | `SCHED_StoreHourlyMeasurementEntry` | same | exact |
| `0x80d820` | `0x80de50` | `SCHED_GetHourlyMeasurementSettings` | same | exact |
| `0x80d998` | `0x80dfc8` | `SCHED_ListHourlyMeasurementDays` | same | exact |
| `0x80d9e4` | `0x80e014` | `SCHED_LoadHourlyMeasurementDefaults` | same | exact |
| `0x80da20` | `0x80e050` | `SCHED_SetHourlyMeasurementSettings` | same | exact |
| `0x80da64` | `0x80e094` | `SCHED_SendHourlyMeasurementRecords` | same | exact |
| `0x80da7c` | `0x80e0ac` | `SCHED_StartHourlyMeasurementIfDue` | same | exact |
| `0x80daf8` | `0x80e128` | `SCHED_TickHourlyMeasurementTimer` | same | exact |
| `0x80db60` | `0x80e190` | `BLE_LoadOrCreateMacAddress` | changed | caller |
| `0x80dbf8` | `0x80e1d8` | `QRING_HandleCommand81` | same | exact |
| `0x80dcf4` | `0x80e2d4` | `GPIO_DispatchPinInterrupt` | same | exact |
| `0x80deb0` | `0x80e490` | `GPIO_RegisterPinInterruptCallback` | same | caller |
| `0x80e1dc` | `0x80e7cc` | `ADC_ReadSample` | same | exact |
| `0x80e2c0` | `0x80e8b0` | `GPIO_DisableExtInterrupt` | same | exact |
| `0x80e2f4` | `0x80e8e4` | `GPIO_EnableExtInterrupt` | same | exact |
| `0x80e32c` | `0x80e91c` | `GPIO_OpenPort` | same | exact |
| `0x80e364` | `0x80e954` | `GPIO_ReadInputPort` | same | exact |
| `0x80e388` | `0x80e978` | `GPIO_SetInterruptCallback` | same | exact |
| `0x80e3a4` | `0x80e994` | `GPIO_SetPinMode` | same (only branch offsets differ) | callee |
| `0x80e408` | `0x80e9f8` | `GPIO_SetPinPull` | same | exact |
| `0x80e458` | `0x80ea48` | `GPIO_WritePin` | same | exact |
| `0x80e480` | `0x80ea70` | `caseD_61` | same | exact |
| `0x80e4ec` | `0x80eadc` | `caseD_97` | same | exact |
| `0x80e500` | `0x80eaf0` | `caseD_a1` | same | exact |
| `0x80e574` | `0x80eb64` | `caseD_db` | same | exact |
| `0x80e600` | `0x80ebf0` | `I2C_ReadMemory` | same | exact |
| `0x80e704` | `0x80ecf4` | `IIC_SetMasterMode` | same | exact |
| `0x80e748` | `0x80ed38` | `IIC_SetAddressBits` | same | exact |
| `0x80e790` | `0x80ed80` | `IIC_SetSclPin` | same | exact |
| `0x80e7fc` | `0x80edec` | `IIC_SetSdaPin` | same | exact |
| `0x80e85c` | `0x80ee4c` | `IIC_SetBusSpeed` | same | exact |
| `0x80ea60` | `0x80f050` | `I2C_WriteMemory` | same | exact |
| `0x80f0ec` | `0x80f6dc` | `OTA_WriteStagingHeader` | same | exact |
| `0x80f144` | `0x80f734` | `OTA_CreateBxotaService` | same | exact |
| `0x80f1ac` | `0x80f79c` | `OTA_WriteDataBlock` | same | exact |
| `0x80f310` | `0x80f900` | `QRING_ComputePacketChecksum` | same | exact |
| `0x80f37c` | `0x80f96c` | `CHARGER_IsInputPowerPresent` | same | exact |
| `0x80f3ac` | `0x80f99c` | `CHARGER_InitializeInterruptPin` | same | exact |
| `0x80f494` | `0x80fa7c` | `CHARGER_HandlePinInterrupt` | same | order |
| `0x80f4a0` | `0x80fa88` | `BATT_SampleAdcChannels` | changed | order |
| `0x80f578` | `0x80fb9c` | `CHARGER_CheckChipId` | changed | caller |
| `0x80f5d0` | `0x80fc04` | `CHARGER_CompleteStartupAfterId` | changed | caller |
| `0x80f680` | `0x80fcac` | `OTA_HandleControlWrite` | same | exact |
| `0x80ff7c` | `0x8105a8` | `caseD_79` | same | exact |
| `0x80ffb4` | `0x8105e0` | `caseD_95` | same | exact |
| `0x80ffe4` | `0x810610` | `caseD_ad` | same | callee |
| `0x80ffec` | `0x810618` | `caseD_b1` | same | exact |
| `0x810042` | `0x81066e` | `caseD_dc` | same | exact |
| `0x810060` | `0x81068c` | `caseD_eb` | same | exact |
| `0x810168` | `0x810794` | `RNG_FillRandomWords32Bytes` | same | exact |
| `0x810380` | `0x8109f4` | `CHARGER_GetChargeState` | same | exact |
| `0x8104e4` | `0x810b58` | `CHARGER_ReadRegister` | same | exact |
| `0x810510` | `0x810b84` | `CHARGER_UpdateRegisterField` | same | exact |
| `0x810640` | `0x810c9c` | `CHARGER_WriteRegister` | same | exact |
| `0x810698` | `0x810cf4` | `caseD_10` | same | exact |
| `0x8106e0` | `0x810d3c` | `caseD_34` | same | exact |
| `0x810720` | `0x810d7c` | `caseD_54` | same | exact |
| `0x8107b8` | `0x810e14` | `caseD_a0` | same | exact |
| `0x8107cc` | `0x810e28` | `caseD_aa` | same | exact |
| `0x8107e2` | `0x810e3e` | `caseD_b5` | same | exact |
| `0x8107fc` | `0x810e58` | `caseD_c2` | same | exact |
| `0x810828` | `0x810e84` | `caseD_d8` | same | callee |
| `0x810850` | `0x810eac` | `caseD_ec` | same | exact |
| `0x810a4c` | `0x8110a8` | `STATE_EraseDeviceStateSector` | same | exact |
| `0x810a84` | `0x8110e0` | `STATE_SaveDeviceState` | same | exact |
| `0x810aa8` | `0x811104` | `STATE_RecordFirstTimeSync` | same | exact |
| `0x810ac0` | `0x81111c` | `STATE_ClearTimeSyncRecord` | same | exact |
| `0x810ad4` | `0x811130` | `VC30F_UpdateCalibrationLearner` | changed | order |
| `0x810c20` | `0x811284` | `caseD_13` | same | exact |
| `0x810c54` | `0x8112b8` | `caseD_2d` | same | exact |
| `0x810c9c` | `0x811300` | `caseD_51` | same | exact |
| `0x810cd8` | `0x81133c` | `caseD_6f` | same | exact |
| `0x810d98` | `0x8113fc` | `caseD_cf` | same | exact |
| `0x810f48` | `0x8115ac` | `FLASH_ProgramBytes` | same | exact |
| `0x8117d0` | `0x811e34` | `STRESS_EstimateFromHeartRate` | same | exact |
| `0x8117f8` | `0x811e5c` | `SPO2_EstimateFromHeartRate` | same | exact |
| `0x811858` | `0x811ebc` | `CHARGER_UpdateChargeState` | changed | order |
| `0x811a04` | `0x812004` | `TIME_GetMinuteOfDay` | same | callee |
| `0x811a1c` | `0x81201c` | `TIME_GetDayNumber` | same | exact |
| `0x811ab4` | `0x8120c0` | `V2_SendSleepHistory` | same | exact |
| `0x811b90` | `0x81219c` | `BATT_ClampLevel` | same | exact |
| `0x811ba0` | `0x8121ac` | `BATT_ReadVoltage` | changed | order |
| `0x811bc0` | `0x8121d8` | `BOARD_InitializeGpioAndI2cBus` | same | exact |
| `0x811e54` | `0x81246c` | `ACCEL_DrainFifoToBuffer` | same | exact |
| `0x811ff4` | `0x81260c` | `SC7A20_ReadRegister` | same | exact |
| `0x812090` | `0x8126a8` | `SC7A20_WriteRegister` | same | exact |
| `0x812138` | `0x812750` | `LOG_StoreHeartRateSample` | same | exact |
| `0x812260` | `0x812878` | `LOG_ReadHeartRateDay` | changed | callee |
| `0x812320` | `0x81293c` | `HR_StartPeriodicMeasurement` | same | exact |
| `0x81239c` | `0x8129b8` | `SLEEP_RequestHeartRateCheck` | changed | order |
| `0x812410` | `0x812a2c` | `MEAS_GetAlgorithmState` | same | exact |
| `0x81241c` | `0x812a38` | `MEAS_GetHeartRateResult` | changed | callee |
| `0x812434` | `0x812a50` | `MEAS_GetManualType10Result` | same | exact |
| `0x812454` | `0x812a70` | `MEAS_GetSpo2Result` | same | exact |
| `0x81247c` | `0x812a98` | `MEAS_HasSkinContact` | same | exact |
| `0x812490` | `0x812aac` | `VC30F_HandleGpioInterrupt` | same | exact |
| `0x812560` | `0x812b7c` | `MEAS_StartPpgMeasurement` | same | exact |
| `0x812610` | `0x812c2c` | `MEAS_StopPpgMeasurement` | same | exact |
| `0x8126c0` | `0x812cdc` | `MEAS_SetFailedFlag` | same | exact |
| `0x812828` | `0x813074` | `SPORT_StartWorkoutMode` | same | exact |
| `0x8132c0` | `0x8137b8` | `V2_ComputeCrc16Modbus` | same | exact |
| `0x813324` | `0x81381c` | `V2_ReassembleRequestFrame` | same | exact |
| `0x8133c4` | `0x8138bc` | `V2_RouteRequestFrame` | same | exact |
| `0x81343c` | `0x813934` | `V2_ServeQueuedRequests` | same | exact |
| `0x8134c0` | `0x8139b8` | `V2_QueueRequest` | same | exact |
| `0x813914` | `0x813e0c` | `SYS_ScheduleReboot` | same | exact |
| `0x813c30` | `0x814128` | `DA213_ReadRegister` | same | exact |
| `0x813c54` | `0x81414c` | `DA213_WriteRegister` | same | exact |
| `0x816a74` | `0x816f6c` | `STEP_ConfirmStepRun` | same | exact |
| `0x816b00` | `0x816ff8` | `STEP_CheckPeakTiming` | same | exact |
| `0x816c64` | `0x81715c` | `STEP_CheckValleyTiming` | same | exact |
| `0x816eb0` | `0x8173a8` | `STEP_ProcessAccelSample` | same | exact |
| `0x816fec` | `0x8174e4` | `STEP_GetLastSwingAmplitude` | same | exact |
| `0x81704c` | `0x817544` | `STEP_RunDetector` | same | exact |
| `0x817278` | `0x817770` | `ACT_SetActivityMode` | same | exact |
| `0x817294` | `0x81778c` | `PROFILE_DeriveStrideAndWeightFactor` | same | exact |
| `0x817340` | `0x817838` | `GESTURE_DetectWristMotion` | same | exact |
| `0x8178ec` | `0x817de4` | `STEP_FindPeaksAndValleys` | same | exact |
| `0x817a60` | `0x817f58` | `ACT_AddMotionCount` | same | exact |
| `0x817a78` | `0x817f70` | `ACCEL_ProcessFifoSamples` | changed | caller |
| `0x817c78` | `0x818184` | `ACCEL_ReadSamplesForPpg` | same | exact |
| `0x817e14` | `0x818320` | `ACCEL_DetectChip` | same | exact |
| `0x817f3c` | `0x818448` | `BP_AddRandomNoiseToEstimate` | same | exact |
| `0x818094` | `0x8185d4` | `STRESS_BuildHistoryPayload` | same | exact |
| `0x818160` | `0x8186a0` | `LOG_FindStressDayRecord` | same | order |
| `0x8181c8` | `0x818708` | `STRESS_StartPeriodicMeasurement` | same | exact |
| `0x81821c` | `0x81875c` | `STRESS_TickPeriodicMeasurement` | changed | order |
| `0x8184f4` | `0x818a30` | `QRING_DispatchCommandPacket` | changed | caller |
| `0x8188c0` | `0x818e18` | `BP_EstimateFromHeartRate` | same | exact |
| `0x818a30` | `0x818f88` | `FLASH_ReadData` | same | exact |
| `0x818a5e` | `0x818fb6` | `FLASH_EraseSector` | same | exact |
| `0x818a76` | `0x818fce` | `FLASH_WriteDataArea` | same | exact |
| `0x818a94` | `0x818fec` | `SYS_StartSoftwareTimer` | same | exact |
| `0x818b74` | `0x8190cc` | `BLE_GenerateRandomMacAddress` | same | exact |
| `0x818f3c` | `0x819494` | `OTA_CheckRequestValidity` | same | exact |
| `0x819cbc` | `0x81a21c` | `SLEEP_PostMinuteEvent` | same | exact |
| `0x819d0c` | `0x81a26c` | `SLEEP_ProcessMinute` | same | exact |
| `0x819de4` | `0x81a344` | `SLEEP_HandleWakeCheckState` | same | exact |
| `0x819eb4` | `0x81a414` | `SLEEP_HandleAsleepState` | same | exact |
| `0x819fb0` | `0x81a510` | `SLEEP_HandleAwakeState` | same | exact |
| `0x81a178` | `0x81a6d8` | `SLEEP_IsDaytime` | same | exact |
| `0x81a194` | `0x81a6f4` | `QRING_HandleCommand77` | same | exact |
| `0x81a2d8` | `0x81a838` | `QRING_HandleTodayTotals` | same | exact |
| `0x81a352` | `0x81a8b2` | `QRING_HandleCommand44` | same | exact |
| `0x81a37c` | `0x81a8dc` | `QRING_HandleSyncActivity` | same | exact |
| `0x81a514` | `0x81aa74` | `QRING_HandleCommand46` | same | exact |
| `0x81a6f8` | `0x81ac58` | `SPO2_StartPeriodicMeasurement` | same | exact |
| `0x81a74c` | `0x81acac` | `V2_SendSpo2History` | same | exact |
| `0x81a79c` | `0x81acfc` | `SPO2_UpdateHourMaxMin` | same | exact |
| `0x81a7e0` | `0x81ad40` | `SPO2_FlushHourToLog` | same | exact |
| `0x81a814` | `0x81ad74` | `LOG_ReadSpo2Day` | same | exact |
| `0x81a898` | `0x81adf8` | `SPO2_StoreHourlyValueStub` | same | callee |
| `0x81a8b8` | `0x81ae18` | `STEP_GetRecentStepCount` | same | exact |
| `0x81a8cc` | `0x81ae2c` | `ACT_WriteHourlyEntry` | same | exact |
| `0x81a974` | `0x81aed4` | `SLEEP_IsAsleep` | same | callee |
| `0x81a9f0` | `0x81af50` | `ACT_BuildHourlyEntry` | same | exact |
| `0x81ab00` | `0x81b060` | `ACT_RebuildTodayTotals` | same | exact |
| `0x81abc4` | `0x81b124` | `SLEEP_AppendStageSegment` | changed | caller |
| `0x81aec4` | `0x81b468` | `LOG_ReadSleepDay` | same | exact |
| `0x81af10` | `0x81b4b4` | `ACT_AddTodayCalories` | same | exact |
| `0x81af20` | `0x81b4c4` | `ACT_AddTodayDistance` | same | exact |
| `0x81af30` | `0x81b4d4` | `ACT_AddTodaySteps` | same | exact |
| `0x81b5d4` | `0x81bb78` | `MATH_ComputeSquareRoot` | same | exact |
| `0x81b6c8` | `0x81bc6c` | `STK8321_ClearInterrupts` | same | exact |
| `0x81b730` | `0x81bcd4` | `STK8321_EnableSlopeWakeup` | same | exact |
| `0x81b798` | `0x81bd3c` | `STK8321_ReadRegister` | same | exact |
| `0x81b7d0` | `0x81bd74` | `STK8321_WriteRegister` | same | exact |
| `0x81b7ec` | `0x81bd90` | `STK8321_Initialize` | same | exact |
| `0x81b8d4` | `0x81be78` | `SETTINGS_IsAutoSpo2Enabled` | same | exact |
| `0x81ba14` | `0x81bfb8` | `SETTINGS_IsAutoHeartRateEnabled` | same | exact |
| `0x81ba34` | `0x81bfd8` | `SETTINGS_IsAutoStressEnabled` | same | exact |
| `0x81bbe8` | `0x81c18c` | `SETTINGS_FillDefaults` | same | exact |
| `0x81bcfc` | `0x81c2a0` | `SETTINGS_CheckBlockValid` | same | exact |
| `0x81bd98` | `0x81c33c` | `SETTINGS_StoreUserProfile` | same | exact |
| `0x81bdd4` | `0x81c378` | `SETTINGS_SaveIfChanged` | same | exact |
| `0x81be28` | `0x81c3cc` | `SETTINGS_ResetToDefaults` | same | exact |
| `0x81be60` | `0x81c404` | `SYS_PowerOffDevice` | same | exact |
| `0x81beec` | `0x81c490` | `V2_HandleRebootCommand` | same | exact |
| `0x81bf28` | `0x81c4cc` | `SPO2_TickPeriodicMeasurement` | same | exact |
| `0x81bf60` | `0x81c504` | `HR_TickPeriodicMeasurement` | same | exact |
| `0x81c0f2` | `0x81c696` | `LOG_EraseRegion` (was `LOG_RecycleOldestEraseUnit`: it erases every 4 KB sector of a region that holds a record, so the whole region) | same | exact |
| `0x81c17e` | `0x81c722` | `LOG_FindDayRecord` | same | exact |
| `0x81c1dc` | `0x81c780` | `LOG_WriteDayRecord` | same | exact |
| `0x81c24c` | `0x81c7f0` | `TIME_ConvertUnixToDeviceTime` | same | exact |
| `0x81c390` | `0x81c934` | `V2_OnGattWriteRequest` | changed | order |
| `0x81c3ce` | `0x81c972` | `QRING_OnGattCompleteEvent` | same | order |
| `0x81c3e4` | `0x81c988` | `QRING_InitGattProfile` | same | order |
| `0x81c47c` | `0x81ca20` | `QRING_OnGattReadRequest` | same | order |
| `0x81c4c4` | `0x81ca68` | `QRING_OnGattWriteRequest` | changed | order |
| `0x81c500` | `0x81caa4` | `RTC_GetTicks32k` | same | exact |
| `0x81c50c` | `0x81cab0` | `VC30F_ReadRegisters` | same | caller |
| `0x81c548` | `0x81caec` | `VC30F_WriteRegisters` | same | caller |
| `0x81c818` | `0x81cde4` | `BATT_StartMonitorTimer` | same | exact |
| `0x81cab0` | `0x81d07c` | `VC30F_AdjustSlotForSignalLevel` | same | exact |
| `0x81cdb4` | `0x81d380` | `VC30F_CalibrateOscillator` | same | exact |
| `0x81cf90` | `0x81d55c` | `VC30F_DropSlot` | same | exact |
| `0x81d134` | `0x81d700` | `VC30F_GetControlStatusBit` | same | exact |
| `0x81d15c` | `0x81d728` | `VC30F_ReadPpgSamples` | same | exact |
| `0x81d1ac` | `0x81d778` | `VC30F_GetWearState` | same | exact |
| `0x81d258` | `0x81d824` | `VC30F_ParseFifoForWorkMode` | changed (switch table: mode 7 removed) | exact |
| `0x81d304` | `0x81d8c0` | `VC30F_SetLedIndicator` | same | exact |
| `0x81d40c` | `0x81d9c8` | `QRING_OnFindDeviceTimer` | changed | order |
| `0x81d89c` | `0x81dda8` | `VC30F_ConfigureWorkMode` | changed | callee |
| `0x81da68` | `0x81df48` | `caseD_a1` | same | exact |
| `0x81dac8` | `0x81dfa8` | `caseD_d1` | same | exact |
| `0x81db18` | `0x81dff8` | `caseD_f9` | same | callee |
| `0x81db24` | `0x81e004` | `caseD_ff` | same | exact |
| `0x81dca2` | `0x81e182` | `VC30F_StartSampling` | same | exact |
| `0x81dd94` | `0x81e274` | `VC30F_SetFifoThresholdAndSlots` | same | exact |
| `0x81e2e4` | `0x81e788` | `VC30F_LearnCalibrationLevel` | changed | caller |
| `0x81e3b8` | `0x81e8bc` | `VC30F_ResetCalibrationLearner` | changed | order |
| `0x81e3f0` | `0x81e8f4` | `VC30F_ReadMode8Samples` | changed | caller |
| `0x81e4a8` | `0x81e9a4` | `VC30F_ApplyFactoryMode8` | same | exact |
| `0x81e58e` | `0x81ea8a` | `VC30F_IsWorn` | same | exact |
| `0x81e634` | `0x81eb34` | `VC30F_ProcessSampleBatch` | changed | callee |
| `0x81e8ec` | `0x81eddc` | `VC30F_ResetSensor` | same | callee |
| `0x81e93c` | `0x81ee1c` | `Reset_Handler` | same | exact |
| `0x81e94c` | `0x81ee2c` | `SYS_ApplicationEntryInit` | same | exact |

## Unmatched 3.00.06 functions (removed or rewritten)

19 functions. `0x101ea4` FUN_00101ea4, `0x805d4e` FUN_00805d4e, `0x808462` FUN_00808462, `0x8087a8` FUN_008087a8, `0x8087f8` FUN_008087f8, `0x808ae8` FUN_00808ae8, `0x80a2c8` QRING_HandleManualMeasurement, `0x80a7ae` FUN_0080a7ae, `0x80a904` FUN_0080a904, `0x80a918` FUN_0080a918, `0x80a922` FUN_0080a922, `0x80a932` thunk_FUN_0080a93a, `0x80eb0c` FUN_0080eb0c, `0x81198c` FUN_0081198c, `0x812cfc` FUN_00812cfc, `0x818084` FUN_00818084, `0x81d7ec` VC30F_ComputeMode7ScaledValue, `0x81e8f4` FUN_0081e8f4, `0x81e904` FUN_0081e904

**Artefacts in the two lists below** (found by the 2026-12-23 review): some entries are not real changes but differences in how Ghidra split functions in the two projects. `0x101ea4` (the RAM HardFault loop) is in both lists at the same address. 3.00.06 `0x80a932` is 3.00.17 `0x80ada4` (the scatter-load copy, entry +0xC of `Region$$Table` in both). 3.00.06 `0x818084` is 3.00.17 `0x8185c4` (the stress-region erase, descriptor `0x81f44c` / `0x81f918`). 3.00.06 `0x813f28` (left inside `0x813efc` in the 3.00.06 project) is 3.00.17 `0x814420`. The matcher's pair `0x81053e` ↔ `0x810900` is false: they write different charger registers with opposite polarity ([stk8321.md](stk8321.md)).

## New 3.00.17 functions

36 functions. `0x101ea4`, `0x80a210`, `0x80a230`, `0x80a2e8`, `0x80a3c4`, `0x80a3d8`, `0x80a3e8`, `0x80a438`, `0x80a448`, `0x80a470`, `0x80a490`, `0x80a50c`, `0x80a6a0`, `0x80a6c8`, `0x80a6f0`, `0x80a70c`, `0x80a834`, `0x80abf0`, `0x80ada4`, `0x80ae28`, `0x80c2e0`, `0x80c492`, `0x80e6dc`, `0x80f0fc`, `0x811f6c`, `0x8120b4`, `0x812ce8`, `0x812cf8`, `0x812dac`, `0x812de8`, `0x812e14`, `0x812e70`, `0x814420`, `0x818590`, `0x8185c4`, `0x81ede4`

## Data and RAM addresses cited in the 3.00.06 notes

RAM addresses are mapped by comparing the literal-pool words of matched functions (each vote is one matched load); flash tables by searching for their bytes. Addresses outside the image or RAM data (peripherals, the stack top, the bootloader) are the same in both versions and are left out.

| 3.00.06 | 3.00.17 | Evidence |
| --- | --- | --- |
| `0x100000` | — | not referenced by matched code (stack, bootloader or fixed address) |
| `0x100100` | `0x100100` | 14 of 14 votes |
| `0x101ea4` | `0x101ea4` | unmoved (fixed RAM area) |
| `0x1033ba` | — | not referenced by matched code (stack, bootloader or fixed address) |
| `0x103a7c` | `0x103a7c` | 3 of 3 votes |
| `0x103d54` | `0x103d54` | 18 of 20 votes |
| `0x103d64` | `0x103d64` | 43 of 45 votes |
| `0x1041e0` | `0x104250` | 36 of 47 votes |
| `0x10420c` | `0x10427c` | 54 of 65 votes |
| `0x104232` | `0x1042a2` | 56 of 67 votes |
| `0x104250` | `0x1042c0` | 56 of 67 votes |
| `0x104254` | `0x1042c4` | 56 of 67 votes |
| `0x104288` | `0x1042f8` | 65 of 76 votes |
| `0x10428a` | `0x1042fa` | 65 of 76 votes |
| `0x10428c` | `0x1042fc` | 71 of 82 votes |
| `0x10428e` | `0x1042fe` | 71 of 82 votes |
| `0x10428f` | `0x1042ff` | 71 of 82 votes |
| `0x104291` | `0x104301` | 71 of 81 votes |
| `0x104294` | `0x104304` | 96 of 106 votes |
| `0x104354` | `0x1043c4` | 114 of 115 votes |
| `0x104f54` | `0x104fc4` | 49 of 49 votes |
| `0x105c18` | `0x105c88` | 42 of 42 votes |
| `0x105e1c` | `0x105e8c` | 6 of 6 votes |
| `0x105fac` | `0x10601c` | 47 of 47 votes |
| `0x10615c` | `0x1061cc` | 38 of 38 votes |
| `0x106a2c` | `0x106a9c` | 19 of 19 votes |
| `0x106f44` | `0x106fb4` | 14 of 14 votes |
| `0x107560` | `0x1075d0` | 3 of 3 votes |
| `0x107ba4` | `0x107c14` | 15 of 15 votes |
| `0x109260` | `0x1092d8` | 61 of 62 votes |
| `0x109310` | `0x109388` | 91 of 93 votes |
| `0x109338` | `0x1093b0` | 95 of 97 votes |
| `0x10936c` | `0x1093e4` | 95 of 110 votes |
| `0x109371` | `0x1093e9` | 95 of 110 votes |
| `0x109398` | `0x109410` | 95 of 131 votes |
| `0x109470` | `0x1094dc` | exact pool match (1); nearby bases split the wider vote |
| `0x109471` | `0x1094dd` | follows `0x109470` |
| `0x1098d0` | `0x10993c` | 15 of 17 votes |
| `0x1098d4` | `0x109940` | 15 of 23 votes |
| `0x1098ea` | `0x109956` | 15 of 23 votes |
| `0x109904` | `0x109980` | 6 exact pool matches |
| `0x109970` | `0x1099ec` | 42 of 58 votes |
| `0x1099a0` | `0x109a1c` | 42 of 58 votes |
| `0x109b10` | `0x109b8c` | 95 of 96 votes |
| `0x109b21` | `0x109b9d` | 111 of 112 votes |
| `0x109b22` | `0x109b9e` | 111 of 112 votes |
| `0x109b28` | `0x109ba4` | 141 of 142 votes |
| `0x109c28` | `0x109ca4` | 92 of 92 votes |
| `0x10bfa0` | `0x10c3a8` | 16 of 16 votes |
| `0x128000` | — | not referenced by matched code (stack, bootloader or fixed address) |
| `0x128008` | — | not referenced by matched code (stack, bootloader or fixed address) |
| `0x128219` | `0x128219` | unmoved (fixed RAM area) |
| `0x12940c` | — | not referenced by matched code (stack, bootloader or fixed address) |
| `0x129dc8` | — | not referenced by matched code (stack, bootloader or fixed address) |
| `0x12a1d8` | `0x12a1d8` | 12 of 12 votes |
| `0x12dabb` | — | not referenced by matched code (stack, bootloader or fixed address) |
| `0x12dac4` | `0x12dac4` | 10 of 10 votes |
| `0x12dac8` | `0x12dac8` | 10 of 10 votes |
| `0x12f5cc` | `0x12f5cc` | unmoved (fixed RAM area) |
| `0x12ffff` | — | not referenced by matched code (stack, bootloader or fixed address) |
| `0x804ea4` | `0x804ea4` | same 16 bytes found once |
| `0x816afc` | `0x816ff4` | same 16 bytes found once |
| `0x81a0e4` | `0x81a644` | same 16 bytes found once |
| `0x81ee5c` | `0x81f33c` | V1 attribute table; same layout, pointers shifted by 0x4E0 |
| `0x81ee90` | `0x81f370` | same 16 bytes found once |
| `0x81eebc` | `0x81f39c` | same 16 bytes found once |
| `0x81eee8` | `0x81f3c8` | V1 profile callbacks (11 votes) |
| `0x81eef8` | `0x81f3d8` | V1 message handler table (labelled `g_V1MessageHandlers`) |
| `0x81ef44` | `0x81f424` | same 16 bytes found once |
| `0x81ef70` | `0x81f450` | same 16 bytes found once |
| `0x81efac` | `0x81f48c` | V2 message handler table (`g_V2MessageHandlers`) |
| `0x81f058` | `0x81f538` | command table 0x00–0x2C (`g_QringCommandTable`); same 45 handlers |
| `0x81f184` | `0x81f664` | same 16 bytes found once |
| `0x81f3fc` | `0x81f8c8` | same 16 bytes found once |
| `0x81f408` | `0x81f8d4` | same 16 bytes found once |
| `0x81f414` | `0x81f8e0` | same 16 bytes found once |
| `0x81f44c` | `0x81f918` | stress log descriptor (same contents) |
| `0x81f458` | `0x81f930` | sleep stage table (`g_SleepStageTable`); 144 entries, contents changed; pointer at `0x81b3d8` |
| `0x81f4e8` | `0x81f9c0` | same 16 bytes found once |
| `0x81f4f4` | `0x81f9cc` | same 16 bytes found once |
| `0x81f560` | `0x81fa38` | user-profile defaults, same 8 bytes |
| `0x81f8dc` | `0x81fd70` | same 16 bytes found once |
| `0x81f99c` | `0x81fe30` | `Region$$Table` (scatter loader) |


Code addresses inside functions (for example `0x81c746`) are not listed: find the enclosing function in the table above. In a `same` function the offset from the entry is the same; in a `changed` one, use the area notes.

**New in 3.00.17, not in 3.00.06:** HRV log descriptor `0x81f924` (flash `0x79000`), battery curve table `0x81fa40`, HRV state `0x109944`, HRV enable flag at settings RAM `0x104366`. See the area notes.

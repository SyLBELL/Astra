# ASTRA — Phase 1: Hardware Profiling

Detects and reports the real Camera2 capabilities of the device (all logical and physical cameras),
then verifies RAW/DNG behaviour with a real manual capture.

## Build
1. Android Studio (Ladybug or newer) → Open this folder. Let it create the Gradle wrapper / sync.
2. Enable USB debugging on the phone, connect, Run `app`.

## Test procedure
1. Grant camera permission. The app scans all cameras automatically.
2. On the main camera card, run **Test RAW 1 s**, then **Test RAW <max>** with the phone on a table, lens covered.
3. Tap **Export report**. Pull files:
   Files are saved in the phone's `Download/ASTRA/` folder (JSON report + DNGs). No adb needed.
4. Open the DNG in RawTherapee/darktable/Lightroom to confirm it decodes.

## Phase 1 validation checklist
- RAW + MANUAL_SENSOR present on the main camera?
- Requested exposure == actual exposure (no "HAL changed exposure" note)?
- Wall time ≥ exposure time?
- Largest RAW resolution vs pixel array (binned 12 MP vs 108 MP)?
- Measured DNG size (feeds storage estimation in Phase 3).
- Build.MODEL string (update `DeviceProfiles.isInfinixGt30Pro()` if the profile did not match).

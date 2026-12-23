# Handoff — Infinix camera validation

- Date: 2026-12-23
- Agent: Codex
- Branch: main (local validation)
- Commit or pull request: none

## Task

Validate capture, focus, white balance and exposure on the reference Infinix.

## Changes

Added this report and updated project status. No application source changes.

## Achievements

- Infinix X6873, Android 16 (SDK 36), camera 0 configured RAW 4000 × 3000 and JPEG 3968 × 2976.
- JPEG capture saved successfully at 16.67 ms, ISO 1600 and 2.716 D.
- Manual RAW capture requested 8 s, ISO 800 and 0 D. The capture result reported 8 s, ISO 800 and 0 D, with 8.226 s wall time.
- A second manual RAW capture reported 2.467846 D after requesting 2.468 D, at 8 s and ISO 800.
- Automatic exposure captured a RAW at approximately 20 ms and ISO 1423. The UI displayed a -1.0 EV compensation setting. The manual shutter displayed in the request log is ignored in auto mode.
- White balance controls exposed Auto and daylight presets. The UI accepted preset selection and offered the automatic white balance lock.

## Verification

Built a debug APK locally using a temporary application ID suffix and installed it alongside the existing app. Captured and inspected the app's device logs for JPEG and RAW. Logs at 08:30, 08:34, 08:36 and 08:37 local time record successful outcomes. Original app and captured files were preserved.

## Open issues

White balance selection was checked in the UI. The capture log does not include actual AWB mode or lock state, so HAL application and color accuracy remain unverified. Exposure compensation and AE lock need a controlled light comparison. The daylight scene cannot establish infinity focus on stars or astrophotography quality. Focus distance reported by the HAL is not an optical calibration.

## Next steps

At night, aim at a star field and compare focus sweep and infinity using star size. In stable lighting, compare exposure compensation and AE lock, and inspect JPEG colors across white balance presets. Record requested and actual Camera2 AWB and AE states in a future diagnostic log.

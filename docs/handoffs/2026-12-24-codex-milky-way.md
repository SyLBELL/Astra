# Handoff — Milky Way timelapse preset

- Date and time (UTC) 2026-12-24
- Agent or contributor Codex
- Branch `codex/milky-way-timelapse`
- Commit or pull request Not published

## Task

Add a configurable Milky Way timelapse preset and assess LOG video support.

## Changes

- Added `MilkyWayPreset.kt` and its unit tests.
- Updated `PlanViewModel.kt`, `TimelapseScreen.kt`, `Params.kt` and `SessionRunner.kt`.
- Updated the user guide, screenshot plan and project status.

## Achievements

The preset initializes a conservative shutter limit using the available optical estimate, sets a night exposure target and keeps controls editable. The current video pipeline remains JPEG to H.264 or HEVC. Optional DNG capture retains separate RAW frames for external grading.

## Verification

`gradle :app:assembleDebug :app:testDebugUnitTest --no-daemon` passed locally with Gradle 8.9 and JDK 17. The SDK analytics access warning was non-fatal. No device test was run.

## Open issues

Sky quality, actual star motion and camera behavior remain unverified on hardware. Native LOG or high-bit-depth video encoding is not implemented.

## Next steps

Test a short night-sky sequence on Infinix, verify focus and review RAW storage needs. Evaluate a high-bit-depth RAW-to-video workflow separately.

# Handoff — Long Expos shutter range

- Date and time (UTC) 2026-12-24
- Agent or contributor Codex
- Branch `codex/long-expos-shutter-range`
- Commit or pull request Not published

## Task

Allow shorter shutter selections in Long Expos down to 1/4000 s when supported.

## Changes

- Removed the 1/4 s UI restriction in `AstroCaptureScreen.kt`.
- Added directional shutter stepping in `Stops.kt` and unit tests in `ShutterStepTest.kt`.
- Updated the user guide, screenshot plan and project status.

## Achievements

Shutter choices follow Camera2 limits. Stepping from a preset between listed values moves in the requested direction.

## Verification

`gradle :app:assembleDebug :app:testDebugUnitTest --no-daemon` passed locally. The SDK analytics access warning was non-fatal.

## Open issues

Actual short exposures on Infinix remain unverified.

## Next steps

Verify 1/4000 s capture and reported exposure on a supported device. The branch also contains uncommitted Milky Way work from the preceding task.

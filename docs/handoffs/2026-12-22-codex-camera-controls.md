# Handoff — camera controls

- Date (UTC) 2026-12-22
- Agent Codex
- Branch main
- Commit or pull request Pending

## Task

Address the camera control gaps identified in the project review.

## Changes

- CameraEngine.kt reads sensor, exposure compensation and lock capabilities and applies supported Camera2 settings.
- CameraControlsDialog.kt and CameraScreen.kt expose white balance, automatic exposure compensation and independent locks.
- CameraViewModel.kt preserves locked focus and uses manual exposure for validation tests.

## Achievements

The camera menu now provides controls based on reported capabilities. Manual focus lock is enforced by the view model.

## Verification

The Android debug build succeeded after the final changes using `gradle :app:assembleDebug --no-daemon --offline`. Device testing remains pending.

## Open issues

Camera2 behavior and lock effectiveness need testing on the Infinix X6873. Session recovery and full-resolution memory usage remain unverified on the device.

## Next steps

Test manual and automatic exposure, white balance presets and locks on the reference phone. Compare requested settings with capture results.

# Handoff — Live session camera UI

- Date: 2026-12-24 UTC
- Agent: Codex
- Branch: `codex/live-session-camera-ui`
- Commit or pull request: pending

## Task

Move capture starts and progress back to the main camera, reorder features, and group Gallery by session.

## Changes

- `MainActivity.kt`, `CameraScreen.kt`, `AstroCaptureScreen.kt`, `StartrailScreen.kt`, `TimelapseScreen.kt`, `SessionScreen.kt`: apply settings and return to Camera, start from the main shutter, rename Long Expos and reorder the feature bar.
- `CameraEngine.kt`, `SessionRunner.kt`, `SessionService.kt`: share the session camera with the preview, preserve capture streams when the device rejects preview combinations, and expose shutter, wait and task timing.
- `GalleryRepo.kt`, `GalleryScreen.kt`: group photos by MediaStore folder and open Stacking from Gallery.
- `docs/user-guide/`: update feature instructions and screenshot plan.

## Achievements

The app builds with the new navigation, progress overlay and folder view. The session uses one Camera2 owner and reconnects the preview without stopping capture.

## Verification

`gradle :app:assembleDebug --no-daemon` with the local Gradle 8.9 toolchain succeeded. Hardware behavior and visual layout have not been checked on Infinix.

## Open issues

Camera stream combinations vary by device. If preview cannot coexist with the required streams, capture continues without live preview and the overlay reports it. The ETA for fixed frame counts is an estimate.

## Next steps

On Infinix, start a short Long Expos, Star trail and Timelapse run. Check preview, shutter and interval bars, pause/resume, Gallery folders, and returning to Camera after a session ends.

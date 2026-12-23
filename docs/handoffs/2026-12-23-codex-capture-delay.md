# Handoff — Camera controls and capture delay

- Date 2026-12-23 UTC
- Agent Codex
- Branch codex/capture-delay-controls
- Commit or pull request not published

## Task

Place preview switches below the preview, move Gallery alongside the camera modes, and delay user-triggered captures by 10 seconds.

## Changes

- CameraScreen.kt and FeatureNavigationBar.kt arrange Grid, Peak, Stars, Level and Lock below the preview and Gallery beside Shoot, Focus and Check.
- CameraViewModel.kt manages a cancellable countdown for manual shutter presses.
- CaptureDelay.kt defines the duration and countdown rounding.
- SessionRunner.kt waits once before the first task of a new session. Subsequent frames retain their existing intervals.
- CaptureDelayTest.kt checks countdown boundaries.

## Achievements

The shutter displays the countdown and can cancel it. Leaving the camera screen cancels a pending manual capture. Resumed sessions with recorded frames skip the initial delay.

## Verification

Gradle 8.9 :app:assembleDebug :app:testDebugUnitTest --offline --no-daemon passed locally.

## Open issues

Layout, touch behavior and actual timing remain unverified on the Infinix.

## Next steps

Check the controls and countdown on the device, then confirm that a short interval session delays only its first capture.

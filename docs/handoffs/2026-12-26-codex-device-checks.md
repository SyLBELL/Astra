# Handoff — Infinix UI and hot-pixel checks

- Date 2026-12-26 UTC, device logs dated 2026-12-27 local time
- Agent Codex
- Branch `codex/focus-check-control-area`
- Base commit `4afc355`

## Task

Validate the Focus and Check layout, shortest shutter and hot-pixel correction on the connected reference device.

## Changes

Updated `docs/PROJECT_STATUS.md` and added this handoff. The Focus result message in `CameraScreen.kt` now scrolls vertically so a long weak-peak warning remains readable in the compact panel.

## Achievements

On Infinix X6873, Android 16, Focus and Check replaced the navigation rows below the preview. Check produced a RAW and reported HAL exposure 2 s at ISO 800. The 1/4000 s test also matched the HAL report. Auto sweep completed in approximately 25 s with a weak peak on the test scene. The scene did not establish optical star focus.

A Long Expos session recorded ten RAWs at 2 s, ISO 800, 4 s interval. Two stacks used the same ten frames with alignment, rejection, background extraction, colour calibration and denoising disabled. Calibration frames were unavailable. With correction on, the report counted 770 candidates. Comparing the linear TIFFs found 757 of 3,000,000 RGB pixels with a channel difference greater than 256 on the 16-bit scale. The comparison shows an output change, not proof that every candidate is a defective sensor pixel. RAW originals were retained.

## Verification

Device logs include `session_20261227_023200`, `process_stack_20261227_023749`, `process_stack_20261227_023849`, `check_frame_20261227_024403`, `check_frame_20261227_024638` and `focus_sweep_20261227_024456` in the app's experimental log folders. TIFF comparison files remain in ignored `.toolchain/hot-pixel-test/`. The device build's exact commit was not independently established.

GitHub PR-event workflows for `4afc3550a754d8606055d21e206e9c0cf48594a8` succeeded for [Android](https://github.com/SyLBELL/Astra/actions/runs/51995687658) and [host tests](https://github.com/SyLBELL/Astra/actions/runs/51995687663).

The local `gradle :app:assembleDebug :app:testDebugUnitTest --no-daemon` passed after the message scrolling change. Device verification of that change is pending. The installed APK and local debug APK have different signing certificates, so the installed app was left unchanged.

## Open issues

Night-sky preset quality, true star focus and long uninterrupted sessions remain unverified. The test scene was unsuitable for assessing star registration. Colour noise in original RAWs needs separate evaluation.

## Next steps

Collect a short night-sky sequence when convenient. Verify star focus and preset quality, then check long-session interruption and thermal behavior before a stable release.

# Project status

## Field imaging tools

The camera's Field tools panel adds a low-resolution live preview stack, offline plate solving, optional capture quality monitoring and pause, a star-only focus sweep, a dark-frame library, red night vision, a sensor-based target finder and session quality reports. Dark library sets reference existing RAWs and require matching camera geometry, ISO and exposure. Temperature matching is unavailable. Plate solving and pointing are experimental and require on-device checks under a real sky. Preview stacking is monochrome and does not replace RAW processing. See the [field tools handoff](handoffs/2026-12-26-codex-field-tools.md).

## OLED protection

During sustained session capture, the foreground activity covers the display with black after 60 seconds. Tapping wakes the controls for another minute while capture continues. Device verification of screen brightness, touch and session continuity remains pending. See [the handoff](handoffs/2026-12-26-codex-oled-protection.md).

## Infinix UI and hot-pixel checks

On the Infinix X6873 (Android 16), Focus and Check replaced the two navigation rows below the preview. A test frame reported 2 s / ISO 800 from the HAL, and a second reported 1/4000 s / ISO 800. Auto sweep completed, but reported a weak focus peak on the test scene. Optical infinity and star focus still require a night-sky test. A controlled stack of ten RAWs detected 770 hot-pixel candidates with correction enabled. The originals were retained. See [the device handoff](handoffs/2026-12-26-codex-device-checks.md) for settings and limitations.

## Session panel motion

Feature panels and session progress slide up from the bottom and close downward. Session actions use visible buttons, and the camera preview no longer repeats exposure values. The transition keeps the live camera texture outside a full-screen blur layer. Motion and touch behavior on Infinix remain unverified. See [the handoff](handoffs/2026-12-24-codex-session-panel-motion.md).

## Camera interface refresh

The camera now keeps feature settings in scrollable translucent panels. Planned exposure values appear in the camera controls, manual focus can be adjusted during supported capture tasks, and the session overlay offers an abort control and a minute estimate. Observatory plots local time and distinguishes daylight, twilight and astronomical night. Gallery uses the camera safe area. Device checks for layout, blur, focus and session interruption remain pending. See [the handoff](handoffs/2026-12-24-codex-glass-camera.md).

## Evidence

- Integration commit 474607c compiled locally with Kotlin, JNI and C++ for the configured Android ABIs.
- GitHub Actions run [51113931311](https://github.com/SyLBELL/Astra/actions/runs/51113931311) succeeded on commit 6a554bd and produced the debug APK artifact.
- Earlier Infinix X6873 observations are recorded below. On 2026-12-23, basic JPEG and RAW capture, manual 8 s exposure and reported focus positions were checked on the Infinix X6873. Auto exposure and white balance controls were exercised in the UI. See [the device handoff](handoffs/2026-12-23-codex-infinix-camera-validation.md) for limits.

## Feature status

| Area | Implementation | Verification |
| --- | --- | --- |
| Hardware profiling | Camera2 capability reports and RAW tests | Earlier reference-device observations |
| Camera | Manual shutter, ISO, focus, preview, RAW/JPEG and focus assistant | Build verified; independent controls need further work |
| Capture | Interval, scheduling, calibration and resource checks | Build verified; device testing pending |
| Stacking | Average, median, sigma, weighted and maximum methods | Build verified; synthetic regression tests available |
| Startrail | Maximum, comet, circular and foreground finishing | 60-frame daylight capture and automatic JPEG processing verified on Infinix; night-sky quality pending |
| Timelapse | Manual and adaptive capture, MediaCodec/MediaMuxer | 65-frame daylight partial capture and H.264 rendering verified on Infinix; complete uninterrupted run pending |
| Observatory | Sun/Moon calculations, weather and planning | Build verified; numerical and live checks remain important |
| Sessions | Foreground service, Room state, pause and resume | Build verified; interruption recovery needs device testing |

## Reference device observations

The previously tested Infinix X6873 exposed cameras 0 and 1, with 4000 × 3000 RAW, exposures up to 30 s and analog ISO up to 1024. Focus calibration was reported as uncalibrated. These observations apply to the tested unit and firmware. See [hardware profile](HARDWARE_PROFILE.md). Inspect Camera2 and actual capture results on other devices or firmware.

## Open work

- Validate integrated capture, processing and recovery on the reference device. Investigate camera ownership while a session runs and stale session status. See the [device test](handoffs/2026-12-23-codex-daylight-timelapse-startrail.md).
- Verify actual white balance and AE lock behavior and exposure compensation under controlled lighting. Validate optical infinity focus on stars. Manual focus lock is enforced in the app.
- Measure full-resolution stacking memory and tune thread limits on the device.
- Real DNG decoding and single-frame processing passed on three Infinix captures. Night-sky sequences and preset quality comparisons remain pending. See [the RAW diagnostic handoff](handoffs/2026-12-23-codex-real-raw-validation.md).
- Host and Infinix Android microbenchmarks of OpenCV, LibRaw and GPU options are complete. Keep the C++ default pending real-sky and end-to-end measurements. See [backend evaluation](BACKEND_EVALUATION.md).

Update this file with reproducible evidence and distinguish build success from functional and hardware verification.

## Contributor tooling verification

The Android debug build succeeded locally after the documentation and host-test updates. The modified host Java test compiled and the C++ trail test passed a syntax check. The [Linux host workflow](https://github.com/SyLBELL/Astra/actions/runs/51119714836) succeeded on commit 4d52ff4.

On branch `antigravity/session-recovery` (merged in PR #1, `e12e1b9`), session recovery after process death was hardened (`SessionService`, `SessionRunner`, `SessionRecovery`, `AstraPrefs`, `FrameDao`, `MainActivity`), and verified with `gradle :app:assembleDebug :app:testDebugUnitTest --no-daemon` (Gradle 8.9) and `bash tools/host_tests/run_all.sh`.

On branch `antigravity/stacking-ram`, native full-resolution stacking peak RAM in `app/src/main/cpp/stack.cpp` was reduced by replacing per-thread full-res `Acc` and `warped` buffers with 64-row strip accumulation into a single shared `Acc`, skipping `wt` for `MAXP` and `b` on the final `SIGMA` iteration, releasing `Acc`/`sq`/`sum`/`sg` promptly, using `std::move` instead of copying, and using `uint64_t` strip-budget math (96 MiB budget) in `medianStack`. Host peak RSS benchmark on 4x `4000×3000` raw frames (`T=4`): `average` 529.5 → 214.7 MiB (−59.5%), `sigma` 849.8 → 317.7 MiB (−62.6%), `max` 529.4 → 203.3 MiB (−61.6%). Device interruption recovery and on-device memory/thermal profiling remain pending hardware verification.



## Branding build verification

The adaptive icon, splash resources and About screen build successfully with local Gradle 8.9. Unit tests passed. Launcher masking and themed icons remain unverified on hardware. See [branding handoff](handoffs/2026-12-23-codex-branding.md).

## Capture delay build verification

The camera control layout and 10-second capture delay build successfully with local Gradle 8.9. Unit tests passed. Device timing and layout remain unverified. See [capture delay handoff](handoffs/2026-12-23-codex-capture-delay.md).

## Observatory chart verification

The chart clipping fix builds and unit tests pass locally. Device visual verification remains pending. See [chart handoff](handoffs/2026-12-23-codex-observatory-chart.md).

## Full altitude plot verification

The expanded Observatory plot and feature screen insets build successfully and unit tests pass locally. Device visual verification remains pending. See [plot handoff](handoffs/2026-12-23-codex-full-altitude-plot.md).

## Log folder verification

New logs and hardware reports are grouped in category subfolders. Gallery also groups legacy files without moving them. Local Gradle 8.9 debug build and unit tests passed. Device verification remains pending. See [log folder handoff](handoffs/2026-12-23-codex-log-folders.md).

## Camera session interface

Long Expos, Star trail and Timelapse return to Camera with settings ready; the main shutter starts capture. A scrollable overlay shows frame counts, shutter and wait progress, and the task finish estimate. Gallery groups photos by folder and opens Stacking. The session camera attempts to provide a live preview while preserving capture streams. Device verification of stream combinations and the new layout remains pending. See [the handoff](handoffs/2026-12-24-codex-live-session-camera-ui.md).

## First-run permissions

A setup screen exposes camera, notification, location and battery exemption status on first launch. Camera access is required; other choices can be revisited from About. System settings remain user controlled. Device verification is pending. See [handoff](handoffs/2026-12-24-codex-permission-setup.md).

## Milky Way timelapse preset

A configurable night-sky preset uses a conservative shutter cap and a stable night exposure target. The local debug build and unit tests passed. Device and sky validation remain pending. Video rendering currently uses JPEG frames; optional DNG capture is separate. See [handoff](handoffs/2026-12-24-codex-milky-way.md).

## Long Expos shutter range

Long Expos exposes the hardware-supported shutter stops down to 1/4000 s. The local debug build and unit tests passed. Device capture verification remains pending. See [handoff](handoffs/2026-12-24-codex-long-expos-shutter.md).

## Focus and Check panels

Focus and Check replace the two camera navigation rows with compact diagnostic panels below the preview. The local debug build and unit tests passed. Device layout verification remains pending. See [handoff](handoffs/2026-12-24-codex-focus-check-panels.md).

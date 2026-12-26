# Field imaging tools

- Date UTC 2026-12-26
- Agent Codex
- Branch `codex/field-imaging-tools`
- Commit or pull request pending

## Task

Add the eight requested field imaging features to ASTRA.

## Changes

- `app/src/main/java/com/astra/app/astro/PlateSolver.kt` implements offline triangle matching and verification.
- `app/src/main/java/com/astra/app/field/` adds preview stacking, capture quality monitoring, dark library lookup, reports, pointing and settings.
- `app/src/main/assets/sky/` and `tools/sky/build_catalog.py` provide the adapted HYG catalog, triangle index, attribution and generation script.
- `AstraApp.kt`, `MainActivity.kt`, `CameraViewModel.kt`, `camera/CameraEngine.kt`, `camera/RawAnalyzer.kt` and `session/SessionRunner.kt` connect settings, preview sampling, focus and capture monitoring.
- `process/Jobs.kt`, `process/Processing.kt` and `ui/StackingScreen.kt` support selecting compatible darks for stacking.
- `ui/FieldToolsScreen.kt`, `ui/CameraScreen.kt`, `ui/Theme.kt` and `ui/AboutScreen.kt` provide the controls, night palette and catalog attribution.
- `app/src/test/java/com/astra/app/field/` covers synthetic solving, preview stacking, quality alerts and azimuth wrapping.
- `docs/PROJECT_STATUS.md`, `docs/user-guide/features.md` and `docs/user-guide/screenshot-plan.md` document usage and verification needs.

## Achievements

The camera exposes Field tools for live preview stacking, plate solving, Smart Capture Guard, Auto Star Focus, the dark library, night vision, Target Finder and quality reports. Original RAWs remain separate.

## Verification

`gradle :app:assembleDebug :app:testDebugUnitTest --no-daemon` succeeded locally. All 18 unit tests passed, including a synthetic catalog solve. `git diff --check` passed. The build includes the existing native targets. No phone or night-sky test was performed for these features.

## Open issues

Live stacking is a low-resolution monochrome translation-only preview. Plate solving is experimental, bounded to eight seconds and sensitive to distortion and sparse fields. Pointing depends on sensor calibration. Dark matching cannot check temperature. The capture guard is opt-in and can flag natural changes. Existing OLED and device-check work remains in the working tree.

## Next steps

Test the preview and solver on a known star field, verify focus and pointing on the Infinix, then validate guard pause/resume and dark subtraction with disposable test sessions. Capture the Field tools screenshot when the device is available.

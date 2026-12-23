# Handoff — ASTRA branding

- Date 2026-12-23 UTC
- Agent Codex
- Branch codex/astra-branding
- Commit or pull request not published

## Task

Integrate the existing Figma icon and horizontal lockup into Android.

## Changes

- Exported the original icon and lockup to design/.
- Added a reproducible SVG-to-VectorDrawable conversion script.
- Added adaptive and Android 13 monochrome icons, splash themes and manifest references.
- Added an About screen and navigation to it.

## Achievements

The launcher and splash use the icon mark on #0B1026. The horizontal lockup is displayed on About. The original path data is retained in the generated drawables, with uniform scaling of the adaptive foreground to fit the safe zone.

## Verification

Gradle 8.9 :app:assembleDebug :app:testDebugUnitTest --offline --no-daemon succeeded locally. Device launcher, themed icon and splash appearance remain untested.

## Open issues

Check launcher masking and the About lockup on the reference device.

## Next steps

Inspect the launcher on Android 13 or later with themed icons enabled and disabled.

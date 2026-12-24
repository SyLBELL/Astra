# Handoff — first-run permissions

- Date and time (UTC) 2026-12-24
- Agent or contributor Codex
- Branch `codex/first-run-permissions`
- Commit or pull request Not published

## Task

Expose permission setup on first launch, including background battery use.

## Changes

- Added `PermissionSetup.kt` with camera, notification, location and battery status and user-initiated system requests.
- Updated `MainActivity.kt` to gate first launch on camera access and setup completion.
- Added a shortcut in `AboutScreen.kt` and reused the battery settings helper in `SessionScreen.kt`.
- Updated the user guide, screenshot plan and project status.

## Achievements

Optional permissions can be skipped. Users can revisit setup from About. Android controls battery exemption and notification availability.

## Verification

`gradle :app:assembleDebug :app:testDebugUnitTest --no-daemon` passed locally with Gradle 8.9 and JDK 17. Android SDK analytics reported a non-fatal access warning. No device permission dialogs were tested.

## Open issues

First-run dialogs and battery settings require verification on Infinix. Manufacturer-specific background restrictions may remain active.

## Next steps

Test a fresh installation and permission denial, then return from system settings and verify the displayed statuses.

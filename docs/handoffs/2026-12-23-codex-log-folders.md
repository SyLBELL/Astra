# Handoff — Organized log folders

- Date 2026-12-23 UTC
- Agent Codex
- Branch codex/organized-logs
- Commit or pull request not published

## Task

Separate ASTRA logs and reports into categories in storage and Gallery.

## Changes

- LogCategory.kt maps log names to categories.
- ExperimentLog.kt writes new logs under category subfolders.
- ProbeViewModel.kt places hardware exports in Hardware.
- GalleryScreen.kt presents category lists and groups legacy files by name.
- LogCategoryTest.kt covers category mapping.
- User guide and screenshot plan describe the new organization.

## Achievements

New logs have separate folders for crash, camera, focus, exposure, sessions, processing, observatory and hardware. Existing files remain in place and are visible by category in Gallery.

## Verification

Gradle build and unit test results are recorded in project status.

## Open issues

Subfolder visibility through MediaStore and Gallery has not been checked on the Infinix.

## Next steps

Create a short capture and export a hardware report on the device, then check the folders and Gallery.

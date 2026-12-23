# ASTRA contributor guide

ASTRA is an Android astrophotography application using Kotlin, Jetpack Compose, Camera2, C++/JNI, Room, WorkManager and foreground services. Read [project status](docs/PROJECT_STATUS.md) and [architecture](docs/ARCHITECTURE.md) before changing behavior.

## Working in this repository

- Inspect the current code and the nearest AGENTS.md before editing. Preserve unrelated changes.
- Keep camera acquisition separate from post-processing. Inspect Camera2 capabilities before enabling controls.
- Preserve original RAW files by default. Any explicit deletion must be clearly confirmed by the user.
- Keep JNI declarations and C++ exports in sync. Update both sides when changing a contract.
- Consider memory, storage, battery and thermal limits for long jobs. Avoid retaining full-resolution frames for an entire session.
- When changing a user-facing feature, update the relevant [user guide](docs/user-guide/README.md) and screenshot plan. Mark device verification as pending when it has not been performed.
- Treat device measurements as specific to the tested unit. Validate other devices through Camera2.
- Use a branch per task and coordinate changes to shared contracts. Open a pull request for review when publishing changes.

## Verification

Build with JDK 17, Gradle 8.9, Android SDK 35, NDK 26.3.11579264 and CMake 3.22.1.

```bash
gradle :app:assembleDebug --no-daemon
```

For native host regression tests, use Linux with a C++17 compiler, JDK and Python dependencies described in [testing](docs/TESTING.md). Run `bash tools/host_tests/run_all.sh`.

Report commands actually run, results and limitations. A successful build does not establish hardware behavior. Record device, settings and observations for hardware tests.

## Handoff

For each completed task that changes the repository, add a separate entry under `docs/handoffs/` using `docs/handoffs/TEMPLATE.md`. Include the agent, task, branch, changed files, achievements, verification, unresolved issues and next steps. Link the commit or pull request when available.

Update `docs/PROJECT_STATUS.md` when project status or verification evidence changes. Avoid claiming untested features are hardware verified.

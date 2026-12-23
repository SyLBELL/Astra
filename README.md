# ASTRA

Android astrophotography application for manual Camera2 capture, RAW sequences, stacking, startrails, timelapse and observation planning.

## User guide

See the [ASTRA user guide](docs/user-guide/README.md) and [screenshot plan](docs/user-guide/screenshot-plan.md).

## Build

Use JDK 17, Gradle 8.9, Android SDK 35, NDK 26.3.11579264 and CMake 3.22.1.

```bash
gradle :app:assembleDebug --no-daemon
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. GitHub Actions also publishes the APK as `astra-debug-apk`.

## Contribute

Read [AGENTS.md](AGENTS.md), [CONTRIBUTING.md](CONTRIBUTING.md), [contributors](CONTRIBUTORS.md) and [agent handoffs](docs/handoffs/README.md). See [project status](docs/PROJECT_STATUS.md), [architecture](docs/ARCHITECTURE.md), [hardware profile](docs/HARDWARE_PROFILE.md) and [testing](docs/TESTING.md). The [original brief](docs/REQUIREMENTS.md) records the initial requirements.

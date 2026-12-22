# AGENTS.md — ASTRA Android Astrophotography Project

## 1. Repository Migration Context
- **Package**: `com.astra.app` (Kotlin + Jetpack Compose + Native C++ via JNI).
- **Working Base**: Phases 1 & 2 are already structured and hardware-tested in `app/`.
- **Unorganized Files**: All Phase 3–8 source files from the previous AI session are placed flat inside `incoming_raw/`. They must be moved into their proper Android Gradle/CMake paths, wired into `app/build.gradle.kts`, `AndroidManifest.xml`, and `MainActivity.kt`, and compiled.

## 2. Target Directory Mapping
Move files from `incoming_raw/` to these exact locations (verify `package` and `#include` statements inside each file):

- **Native C++ (`app/src/main/cpp/`)**:
  - `CMakeLists.txt`
  - `Astro.cpp`, `Astro.h`
  - `Common.cpp`, `Common.h`
  - `Core.cpp`, `Core.h`
  - `Dng.cpp`, `Dng.h`
  - `Jni.cpp`
  - `Stack.cpp`, `Stack.h`
  - `Trail.cpp`, `Trail.h`
- **Kotlin App Layer (`app/src/main/java/com/astra/app/` or matching subpackages)**:
  - `Native.kt`, `AstraApp.kt`, `Astro.kt`, `NightPlanner.kt`, `LumaStats.kt`
  - `Entities.kt`, `Prefs.kt`, `Params.kt`
  - `Controllers.kt`, `ResourceGuard.kt`, `SessionRunner.kt`, `SessionService.kt`
  - `Files.kt`, `Jobs.kt`, `VideoEncoder.kt`, `Processing.kt`
  - `Hw.kt`, `Widgets.kt`
  - `PlanViewModel.kt`, `ProcViewModel.kt`, `ObsViewModel.kt`
  - `AstroCaptureScreen.kt`, `Starter.kt`, `TimelapseScreen.kt`, `StartrailScreen.kt`, `StackingScreen.kt`, `ObservatoryScreen.kt`, `SessionScreen.kt`
- **Host Verification Scripts (`tools/host_tests/`)**:
  - `Check_astro.py`, `Eval_stack.py`, `Gen_dng.py`, `Sim_exposure_controller.py`
  - `T.java`, `Native.java`, `Run_all.sh`
  - `Test_astro.cpp`, `Test_master.cpp`, `Test_stack.cpp`, `Test_trail.cpp`

## 3. Verified Target Hardware Constraints (Do Not Break)
- **Device**: Infinix GT 30 Pro (`Build.MODEL` = `"Infinix X6873"`, MediaTek SoC, Android 16, `minSdk = 29`).
- **Cameras**: Only Camera `0` (rear main) and Camera `1` (front) exist in Camera2. Do not add ultrawide lens switching.
- **RAW & Exposure**: Fixed `4000 × 3000` (12 MP) DNG (`24,030,460` bytes/frame), linear exposure up to `30.00 s` (R² = 0.9988), analog ISO ceiling `1024` (max `10240`).
- **Focus & Streams**: `UNCALIBRATED` focus (use HFR sweeps, not fixed `0.0 D`). `RAW + YUV + JPEG` concurrent streams supported; keep noise reduction and hot-pixel correction `OFF` for astro RAW.
- **Storage**: Save all DNG, JPEG, MP4, JSON, and logs via `MediaStore` into `Download/ASTRA/` and `Download/ASTRA experimental log/`.

## 4. Build & Verification Commands
When modifying code, always verify compilation before finishing a task:
```bash
yes | "$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" --licenses > /dev/null || true
"$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" "ndk;26.3.11579264" "cmake;3.22.1"
gradle :app:assembleDebug --no-daemon

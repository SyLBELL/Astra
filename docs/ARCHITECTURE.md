# Architecture

## Android application

- `app/src/main/java/com/astra/app/camera/` contains Camera2 acquisition, capability inspection and frame analysis.
- `ui/` contains Compose screens. View models hold camera, planning, observatory and processing state.
- `session/` contains the foreground capture service, task runner, hardware information and resource checks.
- `data/` contains Room entities, database access and preferences.
- `process/` schedules post-capture work through WorkManager and handles output files and video encoding.
- `astro/` contains astronomical calculations and night planning.
- `device/` contains device reporting, MediaStore storage and experiment logs.

## Native processing

`app/src/main/cpp/` builds `astra_native` with CMake. The Kotlin bridge is in `nat/Native.kt` and JNI exports are in `jni.cpp`. Native code handles DNG decoding, calibration, registration, stacking, trails and astronomy calculations.

## Data flow

Capture writes DNG and JPEG files through MediaStore and records session and frame metadata in Room. Post-processing resolves saved files, invokes native routines or the video encoder, and saves outputs separately. Long sessions run through a foreground service with resource checks and a wake lock.

## Shared contracts

Keep JNI signatures, CFA geometry and pixel ranges consistent across Kotlin, C++ and the host JVM test bridge. Changes to persisted Room entities or serialized session parameters require a compatibility and migration assessment.

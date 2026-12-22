# Testing

## Android build

Use JDK 17, Gradle 8.9, SDK platform 35, NDK 26.3.11579264 and CMake 3.22.1.

```bash
gradle :app:assembleDebug --no-daemon
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. The Android workflow publishes it as `astra-debug-apk`.

## Native host tests

On Linux install a C++17 compiler, JDK, Python 3 and the following Python packages in a virtual environment.

```bash
python3 -m venv .venv
source .venv/bin/activate
python3 -m pip install numpy tifffile pillow ephem
export JAVA_HOME=/path/to/jdk
bash tools/host_tests/run_all.sh
```

The script writes synthetic data and binaries under `/tmp/astra-tests`. It exercises astronomy comparisons, DNG generation, stacking, calibration masters, trails, JNI and an exposure-controller simulation. Numerical reports and the Python simulation include diagnostic output. Inspect them when changing algorithms.

## Device checks

On the reference device, inspect Camera2 reports and test RAW capture at supported exposure times. Verify the actual exposure, DNG dimensions and file size. Test focus sweeps on stars, then capture and process a small sequence. Test screen-off operation, pause, resume, cancellation, low storage and thermal behavior under controlled conditions. Record device and firmware details with results.

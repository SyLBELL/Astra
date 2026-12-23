# Handoff — Android backend benchmarks

- Date: 2026-12-23
- Agent: Codex
- Branch: main
- Commit or pull request: pending

## Task

Measure decoder, OpenCV and GPU options on the reference Android device.

## Changes

Added standalone NDK benchmark sources and CMake configuration under `tools/android_bench`. Updated the backend evaluation and project status. The app pipeline is unchanged.

## Achievements

All three DNGs matched LibRaw sample-for-sample. OpenCV CPU warp and OpenGL ES compute ran on the Infinix. Resident GPU warp was faster than the simple CPU loop, while transfer-inclusive GPU time was slower.

## Verification

Built with NDK 26.3.11579264 and CMake 3.22.1 for arm64-v8a. Ran both executables on the device and removed the temporary binaries and libraries. See [the benchmark report](../BACKEND_EVALUATION.md) for measured times and limitations.

## Open issues

Real-sky registration, full-pipeline performance, thermal behavior, battery use and Vulkan remain untested. OpenCV OpenCL was unavailable in the tested Android build.

## Next steps

Benchmark registration on a consistent night-sky sequence. Consider a GPU prototype for multiple resident operations only if end-to-end measurements justify it.

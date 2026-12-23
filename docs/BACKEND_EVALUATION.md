# Processing backend evaluation

## Decision

Keep the existing C++ pipeline as the default. Evaluate OpenCV for selected registration operations, retain LibRaw as a candidate for wider format support, and defer Android GPU integration until a device benchmark demonstrates an end-to-end benefit.

## Evidence

The 2026-12-23 host evaluation used three Infinix X6873 DNGs, eight synthetic star frames and an NVIDIA GeForce RTX 2050. The phone was not used for additional captures.

| Backend | Observation | Decision |
| --- | --- | --- |
| LibRaw 0.22.2 via rawpy 0.28.0 | All three visible CFA arrays matched the uncompressed DNG strip samples exactly. The files are 4000 × 3000, with GBRG and white level 1023. | Keep the current reader for these files. Test LibRaw when compressed DNG or additional cameras are needed. |
| OpenCV 5.1.0 | A blob-centroid and RANSAC experiment had 0.10–0.37 superpixel mean corner error on six synthetic frames. The dim eighth frame produced a false estimate with 107 superpixels of error. Naive SIFT matching was unreliable. | A candidate for registration experiments. Any replacement needs quality gates and comparisons on real sky sequences. |
| OpenCL through OpenCV | For a 2000 × 1500 float RGB affine warp, median host times were 21.17 ms on CPU, 4.89 ms with resident UMat data and 36.45 ms including transfer. Maximum absolute pixel difference was about 0.000068. | Investigate keeping multiple operations resident. This PC result does not establish Android performance. |

The existing native stack test on the same eight synthetic frames reported five used, two rejected and one registration failure. Its reference frame differed from the OpenCV experiment, and the pipelines used different detection and rejection rules. These results do not establish a winner. The OpenCV timing includes a warm-up and eight measured iterations per path. UMat can fall back internally, so the timings do not prove a particular GPU kernel executed.

## Integration considerations

OpenCV offers Android AAR and SDK distributions and uses Apache 2.0 for versions 4.5.0 and later. Measure APK size, supported ABIs and runtime memory before adopting it. [OpenCV Android options](https://opencv.org/opencv4android-usage-models/) and [license](https://opencv.org/LICENSE/).

LibRaw offers LGPL 2.1 or CDDL 1.0 licensing and focuses on RAW decoding and metadata. Review the selected license and any optional codec dependencies before distribution. [LibRaw documentation](https://www.libraw.org/docs/).

Android supports Vulkan compute through the NDK and OpenGL ES 3.1 compute where supported. Query runtime capabilities and measure transfer, synchronization, thermal behavior and CPU fallback on the target device. [Android compute guidance](https://developer.android.com/guide/topics/renderscript/migrate/migrate-vulkan).

## Reproduce

Install numpy, rawpy and opencv-python-headless in a local virtual environment. Generate synthetic inputs with `python tools/host_tests/gen_dng.py <directory> 8 be`. Run `python tools/host_tests/evaluate_backends.py --synthetic-dir <directory> --raw-dir <your-dng-directory> --gpu`. Each input option is independent. The raw comparison expects the uncompressed single-IFD Android DNG layout used here. Keep private RAW files outside Git.

The native comparison uses the existing `tools/host_tests/test_stack.cpp` harness with method 0 and the generated directory. See [testing](TESTING.md) for native compilation flags. The host evaluation did not measure Android APK size, battery, thermal behavior or GPU speed.

## Android reference-device benchmark

On 2026-12-23, standalone NDK executables ran on an Infinix X6873, Android 16, using the existing three DNG files. No application was installed and no camera session was started. The temporary executables and libraries were removed after testing.

| Test | Result |
| --- | --- |
| ASTRA reader vs LibRaw 0.22.1 | All 12 million CFA samples matched for each file. Median read and copy times were 13.84–19.33 ms for ASTRA and 60.09–68.33 ms for LibRaw. |
| OpenCV 5.1.0 CPU | Four-thread affine warp took 4.27 ms. OpenCL was unavailable in this OpenCV build on the device. |
| OpenGL ES compute | Mali-G615 MC6 warp took 6.07 ms with resident buffers and 32.95 ms including upload and readback. |
| Simple C++ CPU warp | 44.52 ms with one thread and 24.02 ms with four threads. |

The warp used 2000 × 1500 float4 pixels. Each result is the median of five runs after warm-up. GPU output differed from the simple CPU reference by at most 0.00000012. OpenCV uses its own interpolation implementation, and its output was not compared pixel-for-pixel in this benchmark. Timings vary between runs. These are isolated operations and do not measure the complete ASTRA stack, sustained temperature, battery use or Vulkan performance.

The results support keeping the current decoder. OpenCV merits a focused CPU registration benchmark on real sky sequences. GPU compute merits a prototype only if several operations can stay resident and reduce total processing time. A single transfer-inclusive warp was slower than the simple four-thread CPU reference.

## Rebuild the Android benchmark

The sources live in `tools/android_bench`. Extract LibRaw 0.22.1 and the official OpenCV 5.1.0 Android AAR outside version control. The CMake project expects the LibRaw source root and the extracted AAR root.

```sh
cmake -S tools/android_bench -B /tmp/astra-android-bench -G Ninja   -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK/build/cmake/android.toolchain.cmake"   -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-26   -DANDROID_STL=c++_shared -DCMAKE_BUILD_TYPE=Release   -DLIBRAW_ROOT=/path/to/LibRaw-0.22.1   -DOPENCV_AAR_ROOT=/path/to/extracted-aar
cmake --build /tmp/astra-android-bench
```

Copy the two executables and the AAR's arm64-v8a `libopencv_java5.so` and `libc++_shared.so` to a temporary Android directory. Run `backend_bench` with one or more readable 4000 × 3000 uncompressed DNG paths and `compute_bench` with no arguments. Set `LD_LIBRARY_PATH` to that directory. Remove only the temporary files after testing.

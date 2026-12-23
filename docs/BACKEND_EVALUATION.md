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

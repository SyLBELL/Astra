# Handoff — Real RAW preset validation

- Date: 2026-12-23
- Agent: Codex
- Branch: main (local)
- Commit or pull request: none

## Task

Start validating ASTRA presets with existing Infinix X6873 RAW captures without occupying the phone.

## Changes

Added this diagnostic report and updated project status. No application source changes. Original DNGs and generated outputs remain in the ignored local .toolchain directory.

## Achievements

Three Android DngCreator DNGs parsed successfully with ASTRA's native reader at 4000 × 3000, CFA 1/2/0/1, white level 1023 and parsed mean black level 64.1. Each produced a 2000 × 1500 TIFF and preview with average, median, sigma, weighted and maximum processing in a single-frame diagnostic. All five methods produced identical TIFF pixels for each single input, as expected.

| Capture | Sensor samples at or above white level |
| --- | --- |
| Auto, approximately 20 ms, ISO 1423 | 0.00% |
| Manual 8 s, ISO 800, infinity | 89.59% |
| Manual 8 s, ISO 800, 2.468 D | 87.90% |

## Verification

Compiled the existing native reader and stack code with MinGW C++17 using a local Windows pread compatibility shim. Ran 15 single-frame runs with alignment, rejection and hot-pixel correction disabled. All exited successfully. Counted clipping directly from the DNG strip samples. These checks exercise decoding and output generation only.

## Open issues

The files are daylight captures with different focus or exposure. The two 8 s ISO 800 captures match the nominal settings of MILKY WAY BASIC and DETAIL, but have severe clipping. Single-frame results cannot establish stacking improvements, star registration, rejection, or the quality of any sky preset. Other preset settings have not been captured for this test.

## Next steps

When convenient, collect a small set of night-sky RAWs with consistent focus, exposure and ISO. Compare registered stacks and clipping, background noise and star shape across methods. Keep originals private and outside Git.

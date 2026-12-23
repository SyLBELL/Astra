# Handoff — Backend evaluation

- Date: 2026-12-23
- Agent: Codex
- Branch: main
- Commit or pull request: pending

## Task

Evaluate OpenCV, LibRaw and GPU options using host diagnostics.

## Changes

Added the optional host diagnostic script and backend evaluation report. Updated project status. No production backend changes.

## Achievements

LibRaw matched all three DNG CFA arrays. OpenCV centroid registration worked on six synthetic comparisons and produced a false estimate for the dim frame. A PC OpenCL warp benefited from resident data but lost time with transfers.

## Verification

Ran the diagnostic script with three real DNGs, eight generated synthetic frames and the RTX 2050 OpenCL probe. Ran the native stack harness on the synthetic frames. See [the evaluation](../BACKEND_EVALUATION.md) for commands, measurements and limitations.

## Open issues

Real sky sequences, Android GPU measurements, APK size and device memory and thermal comparisons remain unverified.

## Next steps

Retain the current C++ default. Collect a consistent night-sky sequence when convenient and compare registration and rejection before considering an optional backend.

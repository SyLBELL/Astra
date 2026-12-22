# Handoff — full-resolution stacking RAM efficiency

- Date and time (UTC): 2026-12-22 18:02 UTC
- Agent or contributor: Antigravity
- Branch: `antigravity/stacking-ram`
- Commit or pull request: Pending PR creation

## Task

Reduce peak RAM usage during full-resolution native stacking without changing JNI contracts, CFA geometry, numerical semantics, camera controls, or original RAW file handling.

## Changes

- `app/src/main/cpp/stack.cpp`:
  - `Acc`: added optional `needWt` flag (skipped for `MAXP`) and `release()` helper calling `clear()` + `shrink_to_fit()`.
  - `runPass`: eliminated per-thread full-resolution `Acc` (`48–84 MiB/thread` at 12 MP) and per-thread full-resolution `warped` (`36 MiB/thread` at 12 MP). Threads now decode each frame once into `src[tid]`, warp into a reusable `64`-row `stripBuf[tid]` (`~1.5 MiB/thread` at 12 MP), and accumulate directly into a single shared `out` (`Acc`) guarded by per-strip `std::mutex`. Added `Prog::ok()` cancellation check per strip and `needBOverride` to skip sum-of-squares allocation on the final `SIGMA` iteration.
  - `medianStack`: changed strip budget to `96 MiB` and switched `bytesPerRow` arithmetic to `uint64_t` to avoid 32-bit overflow on `armeabi-v7a` / `x86`.
  - `runStack`: moved `a.a` / `mu` into `result` instead of copying, normalized `SUM` in-place, freed `SUMSQ` accumulator immediately after `finish(a, true)`, and skipped `needSg` / `b` allocation on the final `SIGMA` iteration.
  - `buildMaster`: released `sq` immediately after computing `sg`, moved `mu` into `out`, and released `sum`/`sg`/`raw` before flat normalization/save.
- `docs/PROJECT_STATUS.md`: recorded PR #1 merge commit (`e12e1b9`) and `antigravity/stacking-ram` benchmark/verification evidence.

## Achievements

Host peak RSS benchmark (Linux, `-O2`, 4× synthetic `4000×3000` raw frames, superpixel `2000×1500`, `threads=4`, pre-seeded registration cache, `align=false`, `hotPixel=false`):

| Method | `main` Peak RSS (Time) | `antigravity/stacking-ram` Peak RSS (Time) | Change |
| --- | --- | --- | --- |
| `average` (0) | 529.5 MiB (0.67s) | 214.7 MiB (0.45s) | −59.5% RAM, 1.49× faster |
| `sigma` (2) | 849.8 MiB (1.51s) | 317.7 MiB (0.88s) | −62.6% RAM, 1.72× faster |
| `max` (4) | 529.4 MiB (0.64s) | 203.3 MiB (0.46s) | −61.6% RAM, 1.39× faster |

Numerical regression outputs from `bash tools/host_tests/run_all.sh` match `main` identically across all 5 stacking methods (`average` 0.08 px / 0.00325, `median` 0.07 px / 0.00325, `sigma` 0.08 px / 0.00333, `weighted` 0.08 px / 0.00325, `max` 0.12 px / 0.00371).

## Verification

- `PATH="/home/antigravity/SyLBELL/Astra/.venv/bin:$PATH" bash tools/host_tests/run_all.sh`: exit 0 (`ALL DONE`).
- Host 12 MP peak RSS benchmark (`main` vs `antigravity/stacking-ram`, `g++ -O2 -std=c++17 -pthread`): results above.
- `gradle :app:assembleDebug :app:testDebugUnitTest --no-daemon` (Gradle 8.9): `BUILD SUCCESSFUL` across `arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`.
- Not run: On-device Android heap/PSS/thermal profiling on Infinix X6873.

## Open issues

- Hardware verification pending for both PR #1 (process-kill recovery) and this change (on-device PSS, thermal behavior, and thread-count tuning on Infinix X6873).
- Task #3 (user-held) has not been started.

## Next steps

1. Wait for user direction before starting task #3.
2. When hardware is available, benchmark `threads=1..4` with real 4000×3000 DNG sequences on Infinix X6873.

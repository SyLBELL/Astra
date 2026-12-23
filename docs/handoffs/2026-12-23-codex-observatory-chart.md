# Handoff — Observatory chart clipping

- Date 2026-12-23 UTC
- Agent Codex
- Branch codex/observatory-chart-clipping
- Commit or pull request not published

## Task

Fix altitude curves drawing over the chart caption in Observatory.

## Changes

ObservatoryScreen.kt clips the canvas to its bounds, limits the night shading to the plot and adds caption spacing.

## Achievements

The plot no longer draws below the chart when altitude is below -30 degrees.

## Verification

Gradle 8.9 :app:assembleDebug :app:testDebugUnitTest --offline --no-daemon passed locally.

## Open issues

The visual fix has not been checked on the Infinix.

## Next steps

Open Observatory on the device and verify curves stay inside the plot.

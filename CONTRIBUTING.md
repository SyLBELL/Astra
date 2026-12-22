# Contributing to ASTRA

Human contributors and AI agents can use the same workflow.

1. Read AGENTS.md and docs/PROJECT_STATUS.md.
2. Choose one issue or clearly scoped task. Create a branch such as `codex/camera-controls` or `feature/session-recovery`.
3. Coordinate changes to JNI, Room schemas and session formats with other contributors.
4. Run relevant checks from docs/TESTING.md and add a handoff using docs/handoffs/TEMPLATE.md.
5. Open a pull request describing the change, tests, hardware evidence and remaining limitations.

## Suggested areas

- Camera2, RAW capture, focus and capability reporting
- Native decoding, stacking, registration and startrail rendering
- Session scheduling, recovery and resource monitoring
- Compose screens and navigation
- Astronomy, weather and observation planning
- Automated tests and device validation

## Reporting a device result

Include the device model, Android version, camera ID, reported capabilities, capture settings, expected result and observed result. Share sample frames only with permission and avoid including location metadata unintentionally.

## Attribution

Record documented contributions in [CONTRIBUTORS.md](CONTRIBUTORS.md) and link the relevant handoff or pull request.

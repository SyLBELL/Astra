> Original project brief, retained for traceability. Hardware assumptions in this brief must be checked against Camera2 and the reference-device observations in PROJECT_STATUS.md.

# PROJECT ASTRA
## Advanced Smartphone Telescope & RAW Astrophotography

### 1. PROJECT OVERVIEW

Develop a professional Android astrophotography application named **ASTRA (Advanced Smartphone Telescope & RAW Astrophotography)**.

ASTRA is designed to transform an Android smartphone into an automated astronomical imaging station.

The application must provide extensive manual camera control, RAW/DNG acquisition, automated capture sequences, astronomical image stacking, star alignment, adaptive astro timelapse, startrail generation, and autonomous overnight observation sessions.

The application must prioritize hardware-level camera capabilities rather than relying on the smartphone manufacturer's computational photography.

Primary reference device:
- Device: Infinix GT 30 Pro
- Main camera: 108 MP
- Aperture: f/1.89
- Ultrawide camera: 8 MP
- Primary camera: Main sensor
- Camera interface: Android Camera2 API

Important: Do not assume all advertised hardware specifications correspond to actual Camera2 capabilities. Perform hardware capability detection before enabling features.

---

# 2. TECHNOLOGY STACK

Use the following technologies:

| Component | Technology |
|---|---|
| Programming Language | Kotlin |
| UI Framework | Jetpack Compose |
| Camera Interface | Camera2 API |
| Image Processing | OpenCV |
| Native Processing | C++ |
| RAW Processing | DNG / LibRaw |
| Video Encoding | MediaCodec |
| Video Multiplexing | MediaMuxer |
| GPU Acceleration | Vulkan / OpenGL ES |
| Database | Room |
| Background Tasks | WorkManager |
| Long-running Capture | Foreground Service |
| Native Integration | Android NDK / JNI |

Architecture requirements:
- Modular architecture.
- Separation between camera acquisition and image processing.
- Native processing for computationally expensive operations.
- Efficient memory management.
- Persistent capture session state.
- Recovery after application interruption.
- Storage-aware processing.
- Thermal-aware operation.

---

# 3. DEVICE PROFILE: INFINIX GT 30 PRO

Create a dedicated hardware profile:

`INFINIX_GT30_PRO_MAIN_108MP`

The application must inspect Camera2 characteristics:

- SENSOR_INFO_PIXEL_ARRAY_SIZE
- SENSOR_INFO_ACTIVE_ARRAY_SIZE
- SENSOR_INFO_EXPOSURE_TIME_RANGE
- SENSOR_INFO_SENSITIVITY_RANGE
- LENS_INFO_MINIMUM_FOCUS_DISTANCE
- LENS_INFO_AVAILABLE_FOCAL_LENGTHS
- REQUEST_AVAILABLE_CAPABILITIES_RAW
- REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR
- REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING
- Camera hardware level.

Additional requirements:
- Detect RAW/DNG support.
- Detect maximum exposure duration.
- Detect maximum ISO.
- Detect actual RAW resolution.
- Determine actual DNG file size.
- Detect available physical cameras.
- Detect supported capture combinations.

Never assume that 108 MP JPEG resolution equals RAW output resolution.

If a capability is unavailable, disable the corresponding control and explain the limitation.

---

# 4. CAMERA CONTROL ENGINE

Implement extensive manual camera controls.

Required controls:

- Manual shutter speed.
- Manual ISO.
- Manual focus.
- White balance.
- Exposure compensation.
- Lens selection.
- RAW/DNG capture.
- JPEG capture.
- Exposure lock.
- Focus lock.
- White balance lock.
- Histogram.
- Focus peaking.
- Digital zoom.
- Composition grid.
- Level indicator.
- Star detection overlay.

Additional features:

### Star Focus Assistant

Develop an automatic focusing assistant that:
1. Detects bright stars.
2. Magnifies the detected star region.
3. Evaluates star sharpness.
4. Provides focus feedback.
5. Identifies the optimal focus position.

### Exposure Validator

Analyze test exposures and determine:
- Star trailing.
- Star roundness.
- Focus sharpness.
- Background brightness.
- Highlight clipping.
- Noise levels.

Recommend the optimal shutter speed and ISO based on actual camera performance.

---

# 5. ASTRO CAPTURE ENGINE

Implement an automated RAW acquisition system.

Features:
- Intervalometer.
- Scheduled capture.
- Continuous capture.
- Exposure bracketing.
- Automatic dark frame capture.
- Flat frame capture.
- Bias frame capture.
- Capture progress monitoring.
- Storage estimation.
- Thermal monitoring.
- Battery monitoring.

### Preset 1: MILKY WAY BASIC

Initial experimental configuration:

| Parameter | Value |
|---|---|
| Camera | Main |
| Exposure | 8 seconds |
| ISO | 800 |
| Format | RAW/DNG |
| Focus | Manual Infinity |
| Interval | 9 seconds |
| Frames | 120 |
| Integration | 16 minutes |
| Stacking | Average |

### Preset 2: MILKY WAY DETAIL

| Parameter | Value |
|---|---|
| Exposure | 8 seconds |
| ISO | 800 |
| Interval | 9 seconds |
| Frames | 240 |
| Integration | 32 minutes |
| Stacking | Sigma Clipping |

### Preset 3: DEEP SKY ENTRY

| Parameter | Value |
|---|---|
| Exposure | 8 seconds |
| ISO | 1600 |
| Interval | 9 seconds |
| Frames | 300 |
| Integration | 40 minutes |
| Stacking | Sigma Clipping |

### Preset 4: DEEP SKY LONG

| Parameter | Value |
|---|---|
| Exposure | 8 seconds |
| ISO | 1600 |
| Interval | 9 seconds |
| Frames | 600 |
| Integration | 80 minutes |
| Stacking | Weighted Average |

### Preset 5: DEEP SKY LOW NOISE

| Parameter | Value |
|---|---|
| Exposure | 5 seconds |
| ISO | 800 |
| Interval | 9 seconds |
| Frames | 600 |
| Integration | 50 minutes |
| Stacking | Sigma Clipping |

All presets must be configurable and validated against actual hardware limitations.

Potential astronomical targets:
- Pleiades (M45).
- Orion Nebula (M42).
- Hyades.
- Beehive Cluster (M44).
- Andromeda Galaxy (M31).
- Lagoon Nebula (M8).
- Omega Centauri (NGC 5139).

Do not promise detailed deep-sky imaging without tracking equipment. Explain realistic detection and resolution limitations.

---

# 6. IMAGE STACKING ENGINE

Develop a native image-processing pipeline.

Processing pipeline:

RAW DECODING
→ CALIBRATION
→ STAR DETECTION
→ IMAGE REGISTRATION
→ IMAGE ALIGNMENT
→ STACKING
→ NOISE REDUCTION
→ COLOR CALIBRATION
→ FINAL IMAGE

Required stacking algorithms:

1. Average Stacking.
2. Median Stacking.
3. Sigma Clipping.
4. Weighted Average.
5. Maximum Intensity Stacking.

Implement star detection and registration using OpenCV or suitable astronomical image-processing algorithms.

Additional requirements:
- Subpixel alignment.
- Outlier rejection.
- Hot pixel correction.
- Dark frame subtraction.
- Flat field correction.
- Background extraction.
- Gradient removal.
- Color calibration.
- Noise reduction.
- 16-bit TIFF export.

Preserve original RAW files.

Do not destructively overwrite source images.

---

# 7. ASTRO TIMELAPSE ENGINE

Create two primary operating modes.

## A. Manual Timelapse

Allow users to configure:

- Exposure.
- ISO.
- Focus.
- White balance.
- Capture interval.
- Total duration.
- Output FPS.
- Video resolution.
- Output format.

Supported output FPS:
- 24 FPS.
- 30 FPS.
- 60 FPS, if supported by the encoding pipeline.

Calculate expected frame count and final video duration.

## B. Adaptive Auto Timelapse

Develop an autonomous exposure-ramping system that does not require continuous user interaction.

Two dedicated presets:

### Sunset → Night

Automatically capture the transition through:

1. Sunset.
2. Golden Hour.
3. Blue Hour.
4. Nautical Twilight.
5. Astronomical Twilight.
6. Night.
7. Optional Milky Way capture.

### Night → Sunrise

Automatically capture:

1. Night.
2. Astronomical Twilight.
3. Nautical Twilight.
4. Civil Twilight.
5. Sunrise.

The system must automatically adjust:

- Shutter speed.
- ISO.
- Exposure compensation.
- White balance.
- Capture interval.

Use two combined control systems:

1. Time-based astronomical transition prediction.
2. Real-time image brightness analysis.

Implement histogram-based metering instead of relying exclusively on average image brightness.

### Exposure Ramping

Develop a smooth exposure controller to avoid visible brightness flickering.

Requirements:
- Smooth ISO transitions.
- Smooth exposure transitions.
- Avoid abrupt brightness changes.
- Prevent overexposure.
- Prevent unnecessary exposure oscillation.
- Account for changing atmospheric conditions.

Allow the user to configure exposure limits and ISO limits.

### Timelapse Processing

Generate:
- Sunset-to-night video.
- Night-to-sunrise video.
- Milky Way timelapse.
- Custom astronomical timelapse.

Use MediaCodec and MediaMuxer for video generation.

---

# 8. STARTRAIL ENGINE

Develop an automated startrail acquisition and processing system.

### Startrail Basic Preset

| Parameter | Value |
|---|---|
| Exposure | 5 seconds |
| ISO | 800 |
| Interval | 6 seconds |
| Frames | 600 |
| Duration | 60 minutes |
| Format | RAW |

### Startrail Extended Preset

| Parameter | Value |
|---|---|
| Exposure | 5 seconds |
| ISO | 800 |
| Interval | 6 seconds |
| Duration | 120 minutes |
| Frames | 1200 |

### Startrail Processing

Pipeline:

RAW DECODING
→ IMAGE REGISTRATION
→ ALIGNMENT
→ MAXIMUM INTENSITY STACKING
→ COLOR CORRECTION
→ FINAL STARTRAIL IMAGE

Implement:

- Maximum Intensity Stacking.
- Lighten Blending.
- Circular Startrail.
- Linear Startrail.
- Comet Effect.
- Foreground Masking.
- Startrail Color Enhancement.

Mathematical maximum stacking:

I_final(x,y) = max(I_1, I_2, ..., I_n)

The system must preserve the movement of stars rather than aligning them into stationary points.

---

# 9. ADAPTIVE STARTRAIL

Implement an intelligent startrail capture mode.

The system should analyze:
- Sky brightness.
- Background exposure.
- Moonlight.
- Highlight clipping.
- Sensor temperature.
- Capture quality.

Automatically recommend:
- Exposure.
- ISO.
- Interval.
- Total capture duration.

Support configurable capture limits.

Automatically stop or pause when:
- Storage is nearly full.
- Device temperature becomes unsafe.
- Battery reaches a critical threshold.
- Severe overexposure occurs.
- Capture errors persist.

---

# 10. OBSERVATORY DASHBOARD

Create an astronomical observation dashboard.

Display:

- Moon phase.
- Moon illumination.
- Moonrise and moonset.
- Sunrise and sunset.
- Astronomical twilight.
- Galactic Center visibility.
- Cloud coverage.
- Light pollution estimation.
- Bortle scale.
- Recommended observation window.

Implement a Capture Recommendation system.

Example:

SKY CONDITIONS:
- Darkness: Excellent.
- Cloud Coverage: 5%.
- Moon Illumination: 12%.
- Milky Way Visibility: Good.

Recommendation:
Suitable for Milky Way photography.

Allow users to configure their observation location and target.

---

# 11. ALL-NIGHT OBSERVATORY SESSION

Create an autonomous session manager that combines multiple ASTRA features.

Example schedule:

17:00–18:30
Sunset Timelapse.

18:30–19:00
Astronomical Twilight Monitoring.

19:00–20:00
Milky Way Capture.

20:00–21:00
Startrail Capture.

21:00–04:00
Deep Sky / Startrail Sessions.

04:00–05:30
Sunrise Timelapse.

The schedule must be calculated dynamically based on:
- Date.
- Geographic coordinates.
- Sunset.
- Sunrise.
- Twilight periods.
- Target astronomical object.
- User-defined capture priorities.

Users must be able to modify, pause, resume, or cancel sessions.

The application must maintain capture state even when the screen is turned off.

Use a foreground service, wakelock management, persistent session storage, and recovery mechanisms.

Do not assume the application can capture RAW and video simultaneously. Detect supported camera stream combinations and schedule operations accordingly.

---

# 12. STORAGE AND THERMAL MANAGEMENT

Implement a resource management system.

Features:

- Estimate RAW storage requirements.
- Monitor available storage.
- Monitor battery level.
- Monitor battery temperature.
- Monitor device thermal status.
- Pause image processing during acquisition.
- Process images in batches.
- Release memory after each batch.
- Save intermediate processing states.
- Resume interrupted processing.

Prefer processing RAW images after capture rather than performing expensive stacking during acquisition.

Never load hundreds of full-resolution RAW images into memory simultaneously.

---

# 13. APPLICATION UI

Use a professional dark astronomical interface.

Primary navigation:

1. Camera.
2. Astro Capture.
3. Timelapse.
4. Startrail.
5. Stacking.
6. Observatory.
7. Gallery.

Design requirements:
- Dark AMOLED-friendly interface.
- Clear manual camera controls.
- Real-time capture status.
- Histogram visualization.
- Exposure indicators.
- Storage estimation.
- Session timeline.
- Processing progress.
- Device temperature monitoring.

The interface should resemble professional astronomical imaging software rather than a conventional smartphone camera application.

---

# 14. DEVELOPMENT ROADMAP

Develop the application incrementally.

PHASE 1 — HARDWARE PROFILING
- Camera2 integration.
- Hardware capability detection.
- RAW support validation.
- Manual exposure testing.
- Camera benchmark.

PHASE 2 — CAMERA ENGINE
- Manual controls.
- RAW capture.
- Focus assistant.
- Exposure validation.

PHASE 3 — CAPTURE ENGINE
- Intervalometer.
- Scheduled capture.
- Capture management.
- Storage monitoring.

PHASE 4 — STACKING ENGINE
- RAW decoding.
- Star detection.
- Alignment.
- Average stacking.
- Sigma clipping.

PHASE 5 — STARTRAIL
- Maximum intensity stacking.
- Automatic capture.
- Startrail rendering.

PHASE 6 — TIMELAPSE
- Manual timelapse.
- Adaptive exposure.
- Sunset-to-night.
- Night-to-sunrise.

PHASE 7 — OBSERVATORY
- Astronomical calculations.
- Weather integration.
- Observation planning.

PHASE 8 — AUTONOMOUS SESSION
- All-night scheduling.
- Task orchestration.
- Session recovery.
- Thermal management.

---

# 15. CRITICAL DEVELOPMENT RULES

1. Never assume hardware capabilities without inspecting Camera2 metadata.
2. Never hardcode unsupported camera parameters.
3. Never discard original RAW files.
4. Prioritize image quality over processing speed.
5. Implement memory-efficient image processing.
6. Keep camera acquisition independent from stacking.
7. Use native processing for computationally expensive algorithms.
8. Validate every capture preset using real images.
9. Provide realistic astrophotography limitations.
10. Ensure long-running sessions are recoverable.
11. Avoid excessive battery consumption.
12. Do not implement all features in a single development step.

Start with Phase 1: build a working Android application that detects and reports the complete camera hardware capabilities of the Infinix GT 30 Pro.

Generate actual working code, not just conceptual examples.

For every development phase:
- Explain the architecture.
- Identify required Android permissions.
- Implement the code.
- Explain important technical decisions.
- Provide build and testing instructions.
- Validate the implementation before proceeding.

The final objective is to transform the Infinix GT 30 Pro into a portable, semi-autonomous astrophotography station using its native camera hardware.
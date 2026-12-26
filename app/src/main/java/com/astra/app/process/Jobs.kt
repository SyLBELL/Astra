package com.astra.app.process

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable

@Serializable
data class StackOpts(
    val libraryDarkSessionId: Long = 0L,
    val method: Int = 2,            // 0 average, 1 median, 2 sigma clipping, 3 weighted average, 4 maximum
    val kappa: Float = 3f,
    val iterations: Int = 1,
    val align: Boolean = true,
    val rejectBad: Boolean = true,
    val hotPixel: Boolean = true,
    val bgExtract: Boolean = true,
    val colorCal: Boolean = true,
    val denoise: Int = 1,
    val threads: Int = 2,
    val useDark: Boolean = true,
    val useFlat: Boolean = true,
    val useBias: Boolean = true,
    val kind: String = "L",
)

@Serializable
data class TrailOpts(
    val mode: Int = 0,              // 0 maximum, 1 lighten (keeps colour), 2 comet
    val decay: Float = 0.97f,
    val stabilize: Boolean = false,
    val horizon: Float = 0.75f,
    val hotPixel: Boolean = true,
    val threads: Int = 2,
    val kind: String = "L",
)

/** Interactive finishing options; positions are fractions of the image size. */
@Serializable
data class FinishOpts(
    val circular: Boolean = false,
    val poleX: Float = 0.5f, val poleY: Float = 0.5f,
    val extendDeg: Float = 90f,
    val dir: Int = 1,
    val fgMask: Boolean = false,
    val x1: Float = 0f, val y1: Float = 0.75f, val x2: Float = 1f, val y2: Float = 0.75f,
    val feather: Float = 0.03f,
    val fgBelow: Boolean = true,
    val bgExtract: Boolean = false,
    val saturation: Float = 1.25f,
    val boost: Float = 1.0f,
)

@Serializable
data class VideoOpts(
    val fps: Int = 30,
    val width: Int = 1920,
    val hevc: Boolean = false,
    val deflicker: Boolean = true,
)

/** type: STACK | TRAIL | VIDEO */
@Serializable
data class ProcessJob(
    val type: String,
    val sessionId: Long,
    val stack: StackOpts = StackOpts(),
    val trail: TrailOpts = TrailOpts(),
    val video: VideoOpts = VideoOpts(),
)

data class ProcState(
    val running: Boolean = false,
    val title: String = "",
    val stage: String = "",
    val percent: Int = 0,
    val message: String = "",
    val ok: Boolean = true,
    val finishedMs: Long = 0,
)

/** Progress of the processing job that runs in the WorkManager worker (same process as the UI). */
object ProcessHub {
    val state = MutableStateFlow(ProcState())
    @Volatile var cancelRequested = false
}

class ProcResult(val ok: Boolean, val message: String)

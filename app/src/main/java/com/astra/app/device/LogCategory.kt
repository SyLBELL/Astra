package com.astra.app.device

/** Shared folder names for new logs and the Gallery's grouping of older logs. */
enum class LogCategory(val folder: String) {
    CRASH("Crash"),
    CAMERA("Camera"),
    FOCUS("Focus"),
    EXPOSURE("Exposure"),
    SESSIONS("Sessions"),
    PROCESSING("Processing"),
    OBSERVATORY("Observatory"),
    HARDWARE("Hardware"),
    OTHER("Other");

    companion object {
        fun fromName(name: String): LogCategory {
            val n = name.lowercase(java.util.Locale.ROOT)
            return when {
                n == "crash" || n.startsWith("crash_") || n.startsWith("crash.") -> CRASH
                n.startsWith("focus_") -> FOCUS
                n.startsWith("check_") || n.startsWith("linearity") -> EXPOSURE
                n.startsWith("camera_") || n.startsWith("capture") -> CAMERA
                n.startsWith("session") -> SESSIONS
                n.startsWith("process_") -> PROCESSING
                n.startsWith("sky_") -> OBSERVATORY
                n.startsWith("astra_hardware_report") -> HARDWARE
                else -> OTHER
            }
        }
    }
}

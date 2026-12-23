package com.astra.app.device

import org.junit.Assert.assertEquals
import org.junit.Test

class LogCategoryTest {
    @Test
    fun groupsNewAndLegacyNames() {
        val cases = mapOf(
            "crash_20261223_112200.log" to LogCategory.CRASH,
            "camera_session_20261223_112200.log" to LogCategory.CAMERA,
            "capture_20261223_112200.log" to LogCategory.CAMERA,
            "focus_sweep_20261223_112200.log" to LogCategory.FOCUS,
            "check_frame_20261223_112200.log" to LogCategory.EXPOSURE,
            "linearity_20261223_112200.log" to LogCategory.EXPOSURE,
            "session_20261223_112200.log" to LogCategory.SESSIONS,
            "process_stack_20261223_112200.log" to LogCategory.PROCESSING,
            "sky_measure_20261223_112200.log" to LogCategory.OBSERVATORY,
            "astra_hardware_report_123.json" to LogCategory.HARDWARE,
            "unknown.txt" to LogCategory.OTHER,
        )
        cases.forEach { (name, category) -> assertEquals(name, category, LogCategory.fromName(name)) }
    }
}

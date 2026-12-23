package com.astra.app.device

import android.content.Context
import android.os.Build
import android.os.SystemClock
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Development logs: every experiment (capture, focus sweep, exposure check, linearity test, camera
 * session, crash) writes a text file to its category under Download/ASTRA experimental log/.
 */
object ExperimentLog {
    const val FOLDER = "ASTRA experimental log"
    const val APP_VERSION = "0.4.0-phase2"

    fun begin(context: Context, feature: String): RunLog = RunLog(context.applicationContext, feature)
}

class RunLog(private val ctx: Context, private val feature: String) {
    private val t0 = SystemClock.elapsedRealtime()
    private val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
    private val sb = StringBuilder()
    private var done = false

    init {
        sb.append("ASTRA experimental log: ").append(feature).append('\n')
        sb.append("Started: ").append(Date()).append('\n')
        sb.append("App ${ExperimentLog.APP_VERSION} | ${Build.MANUFACTURER} ${Build.MODEL} | Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})\n\n")
    }

    @Synchronized
    fun log(msg: String) {
        if (done) return
        sb.append("[+%7d ms] ".format(SystemClock.elapsedRealtime() - t0)).append(msg).append('\n')
    }

    /** Writes the file and returns its path, or null if writing failed. A log can be finished once. */
    @Synchronized
    fun finish(outcome: String): String? {
        if (done) return null
        log("OUTCOME: $outcome")
        done = true
        return try {
            PublicStorage.saveToDownloads(ctx, "${feature}_$stamp.log", "text/plain", "${ExperimentLog.FOLDER}/${LogCategory.fromName(feature).folder}") {
                it.write(sb.toString().toByteArray())
            }.path
        } catch (e: Exception) {
            null
        }
    }
}

package com.astra.app.field

import android.content.Context
import com.astra.app.data.AstraDb
import com.astra.app.data.FrameEntity

data class QualityReport(val frames: Int, val rawFrames: Int, val maxClip: Float, val medianHfr: Float?, val medianStars: Int?, val events: List<String>) {
    fun text(): String = buildString {
        appendLine("Frames: $frames ($rawFrames RAW)")
        appendLine("Maximum recorded clipping: %.2f%%".format(maxClip*100))
        appendLine("Median HFR: ${medianHfr?.let { "%.2f px".format(it) } ?: "not measured"}")
        appendLine("Median detected stars: ${medianStars ?: "not measured"}")
        appendLine("Guard events: ${events.size}")
        events.forEach { appendLine(it) }
    }
    companion object {
        fun from(frames: List<FrameEntity>, events: List<String>): QualityReport {
            val lights=frames.filter { it.kind.startsWith("L") || it.kind == "T" }
            val hfr=lights.map { it.hfr }.filter { it > 0 }.sorted()
            val stars=lights.map { it.stars }.filter { it > 0 }.sorted()
            return QualityReport(lights.size,lights.count { it.rawPath != null },lights.maxOfOrNull { it.clip } ?: 0f,
                hfr.takeIf { it.isNotEmpty() }?.let { it[it.size/2] },stars.takeIf { it.isNotEmpty() }?.let { it[it.size/2] },events)
        }
        suspend fun load(ctx: Context, id: Long) = from(AstraDb.get(ctx).frames().allFor(id),QualityEvents.read(ctx,id))
    }
}

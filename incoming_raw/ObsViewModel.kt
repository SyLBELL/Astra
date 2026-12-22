package com.astra.app

import android.annotation.SuppressLint
import android.app.Application
import android.location.LocationManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.astra.app.astro.Advice
import com.astra.app.astro.Astro
import com.astra.app.astro.CloudSample
import com.astra.app.astro.NightInfo
import com.astra.app.astro.NightPlanner
import com.astra.app.astro.PlanOptions
import com.astra.app.astro.Recommendation
import com.astra.app.astro.SkyQuality
import com.astra.app.astro.Weather
import com.astra.app.camera.CameraEngine
import com.astra.app.camera.ManualSettings
import com.astra.app.data.AstraPrefs
import com.astra.app.device.ExperimentLog
import com.astra.app.session.Hw
import com.astra.app.session.Orientation
import com.astra.app.session.SessionFactory
import com.astra.app.session.SessionHub
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/** Observatory dashboard: location, night events, weather, sky quality and the all-night plan. */
class ObsViewModel(app: Application) : AndroidViewModel(app) {
    private val ctx = app
    var latText by mutableStateOf(if (AstraPrefs.hasLocation) "%.4f".format(Locale.US, AstraPrefs.lat) else "")
    var lonText by mutableStateOf(if (AstraPrefs.hasLocation) "%.4f".format(Locale.US, AstraPrefs.lon) else "")
    var locName by mutableStateOf(AstraPrefs.locationName)
    var dayOffset by mutableIntStateOf(0)
    var info by mutableStateOf<NightInfo?>(null)
    var targetIdx by mutableIntStateOf(-1)
    var clouds by mutableStateOf<List<CloudSample>?>(null)
    var cloudStatus by mutableStateOf("")
    var skyLines by mutableStateOf<List<String>>(emptyList())
    var busy by mutableStateOf(false)
    var message by mutableStateOf("")
    var bortleOverride by mutableIntStateOf(AstraPrefs.bortleOverride)

    var optSunset by mutableStateOf(true)
    var optSunrise by mutableStateOf(true)
    var optAvoidMoon by mutableStateOf(true)
    var optMilkyWay by mutableStateOf(true)
    var optTarget by mutableStateOf(true)
    var optTrail by mutableStateOf(true)
    var optDarks by mutableIntStateOf(0)
    var optFlats by mutableIntStateOf(0)
    var optBias by mutableIntStateOf(0)

    init { if (AstraPrefs.hasLocation) refresh() }

    fun saveLocation(): Boolean {
        val la = latText.replace(',', '.').toDoubleOrNull()
        val lo = lonText.replace(',', '.').toDoubleOrNull()
        if (la == null || lo == null || abs(la) > 90 || abs(lo) > 180) { message = "Enter a latitude (-90 to 90) and a longitude (-180 to 180)."; return false }
        AstraPrefs.lat = la; AstraPrefs.lon = lo; AstraPrefs.locationName = locName
        message = "Location saved."
        refresh()
        return true
    }

    @SuppressLint("MissingPermission")
    fun useGps(): Boolean {
        val lm = ctx.getSystemService(LocationManager::class.java)
        val best = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
            .mapNotNull { try { lm.getLastKnownLocation(it) } catch (e: Exception) { null } }.maxByOrNull { it.time }
        if (best == null) { message = "No location known yet. Open a maps app once, or type the coordinates."; return false }
        latText = "%.4f".format(Locale.US, best.latitude); lonText = "%.4f".format(Locale.US, best.longitude)
        return saveLocation()
    }

    fun refresh() {
        if (!AstraPrefs.hasLocation) return
        viewModelScope.launch {
            busy = true
            val ref = System.currentTimeMillis() + dayOffset * 86_400_000L
            info = withContext(Dispatchers.Default) { Astro.nightInfo(ref, AstraPrefs.lat, AstraPrefs.lon) }
            busy = false
        }
    }

    fun loadWeather() {
        if (!AstraPrefs.hasLocation) return
        viewModelScope.launch {
            cloudStatus = "Loading forecast..."
            val r = withContext(Dispatchers.IO) { Weather.cloudCover(AstraPrefs.lat, AstraPrefs.lon) }
            clouds = r
            cloudStatus = if (r == null) "Offline: no forecast." else "Forecast loaded."
        }
    }

    fun cloudAverage(): Int? {
        val i = info ?: return null
        val c = clouds ?: return null
        val w = i.darkWindow ?: com.astra.app.astro.Window(i.sunset ?: i.windowStartMs, i.sunrise ?: i.windowEndMs)
        return Weather.average(c, w.startMs, w.endMs)
    }

    fun bortle(): Int = if (bortleOverride > 0) bortleOverride else if (AstraPrefs.skyRate > 0f) SkyQuality.bortleFromRate(AstraPrefs.skyRate) else 6
    fun bortleSource(): String = if (bortleOverride > 0) "set by you" else if (AstraPrefs.skyRate > 0f) "estimated from your camera (uncalibrated)" else "unknown, assuming 6"

    fun setBortle(v: Int) { bortleOverride = v.coerceIn(0, 9); AstraPrefs.bortleOverride = bortleOverride }

    fun recommendation(): Recommendation? {
        val i = info ?: return null
        return Advice.recommend(i, bortle(), cloudAverage(), AstraPrefs.lat, AstraPrefs.lon)
    }

    /** Takes one RAW test frame and derives the sky brightness rate (needs the camera to be free). */
    fun measureSky() {
        if (SessionHub.running) { message = "A capture session is using the camera."; return }
        viewModelScope.launch {
            busy = true
            skyLines = listOf("Measuring...")
            val log = ExperimentLog.begin(ctx, "sky_measure")
            try {
                val hw = Hw.get(ctx)
                val e = CameraEngine(ctx, hw.cameraId)
                e.startHeadless()
                if (!e.awaitReady(15_000)) { skyLines = listOf("Camera not available: ${e.state.value.error ?: "timeout"}"); log.finish("camera unavailable"); busy = false; return@launch }
                delay(1500)
                val st = ManualSettings(4_000_000_000L.coerceIn(hw.expMinNs, hw.expMaxNs), 800.coerceIn(hw.isoMin, hw.isoMax), AstraPrefs.infinityDiopters, 1, 1f)
                val rep = e.captureAnalyzed(st, false, "Sky measurement")
                val range = e.rawRange
                e.stop()
                val rate = SkyQuality.rate(rep.stats.bgDn, range, st.exposureNs, st.iso)
                AstraPrefs.skyRate = rate; AstraPrefs.skyStars = rep.stats.starCount; AstraPrefs.skyMeasuredMs = System.currentTimeMillis()
                skyLines = listOf(
                    "Sky level %.2f%% of the range at %.0f s ISO %d, %d stars found.".format(rep.stats.bgDn / range * 100, st.exposureNs / 1e9, st.iso, rep.stats.starCount),
                    "Estimated Bortle class %d (%s). Uncalibrated: point the camera at the sky away from lights, and compare with your own judgement.".format(SkyQuality.bortleFromRate(rate), SkyQuality.describe(SkyQuality.bortleFromRate(rate))),
                )
                log.log("bg=${rep.stats.bgDn} rate=$rate stars=${rep.stats.starCount}")
                log.finish("OK")
            } catch (ex: Exception) {
                skyLines = listOf("Measurement failed: ${ex.message}")
                log.log(ex.stackTraceToString()); log.finish("FAILED")
            }
            busy = false
        }
    }

    suspend fun planNight(): Long {
        val i = info ?: error("Set your location first")
        val hw = Hw.get(ctx)
        val pr = ArrayList<String>()
        if (optMilkyWay) pr += "MILKY_WAY"
        if (optTarget && targetIdx >= 0) pr += "TARGET"
        if (optTrail) pr += "STARTRAIL"
        val tgt = Astro.TARGETS.getOrNull(targetIdx)
        val tasks = NightPlanner.plan(i, AstraPrefs.lat, AstraPrefs.lon, hw.limits(),
            PlanOptions(optSunset, optSunrise, pr, tgt, optAvoidMoon, optDarks, optFlats, optBias))
        if (tasks.isEmpty()) error("Nothing to schedule for this night with these options")
        val date = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(i.windowStartMs + 12 * 3600_000L))
        val meta = Hw.meta(ctx, hw, tgt?.name ?: "", "NIGHT", AstraPrefs.autoProcess, Orientation.sample(ctx))
        return SessionFactory.create(ctx, "Night $date", "NIGHT", meta, tasks)
    }
}

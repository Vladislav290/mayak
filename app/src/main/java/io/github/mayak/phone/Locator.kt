package io.github.mayak.phone

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.GnssMeasurementRequest
import android.location.GnssMeasurementsEvent
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.Granularity
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import io.github.mayak.core.Fix
import io.github.mayak.core.FixFusion
import io.github.mayak.core.Patience
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Finds the phone as well as its hardware allows, and only while somebody asks. Google's fused provider brings satellites,
 * Wi-Fi, cell towers and Bluetooth beacons together; the bare GPS runs next to it, because under open sky it is often
 * better than the mix. Both streams go into [FixFusion].
 */
class Locator(private val c: Context) {
    private val lm = c.getSystemService(LocationManager::class.java)
    private val fused by lazy { LocationServices.getFusedLocationProviderClient(c) }

    fun has(p: String) = c.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    val fine get() = has(Manifest.permission.ACCESS_FINE_LOCATION)
    val allowed get() = fine || has(Manifest.permission.ACCESS_COARSE_LOCATION)
    val background get() = has(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
    val on get() = lm.isLocationEnabled
    val google by lazy { GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(c) == ConnectionResult.SUCCESS }

    private fun fix(l: Location, sats: Int, from: String, sky: String = ""): Fix {
        val age = (SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos) / 1_000_000
        return Fix(
            l.latitude, l.longitude, if (l.hasAccuracy()) l.accuracy else 100f, System.currentTimeMillis() - age.coerceAtLeast(0),
            if (l.hasAltitude()) l.altitude else null, if (l.hasSpeed()) l.speed else null, if (l.hasBearing()) l.bearing else null, from, sats, sky,
        )
    }

    /** The newest position in memory, without waiting for anything: this is what makes the first answer instant. */
    @SuppressLint("MissingPermission")
    fun known(): Fix? = if (!allowed) null else lm.getProviders(true).mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.filter { !it.isMock }.maxByOrNull { it.elapsedRealtimeNanos }?.let { fix(it, 0, "last") }

    /** A cheap position for planned updates: Wi-Fi and cells, no satellites unless there is nothing else. */
    @SuppressLint("MissingPermission")
    suspend fun quick(): Fix? {
        if (!allowed) return null
        val ask = CurrentLocationRequest.Builder().setPriority(Priority.PRIORITY_BALANCED_POWER_ACCURACY).setMaxUpdateAgeMillis(300_000).setDurationMillis(12_000).build()
        val l = if (!google) null else withTimeoutOrNull(13_000) { suspendCancellableCoroutine<Location?> { k -> fused.getCurrentLocation(ask, null).addOnCompleteListener { k.resume(if (it.isSuccessful) it.result else null) } } }
        return l?.takeIf { !it.isMock }?.let { fix(it, 0, "google") } ?: burst(15_000) {}
    }

    /** What the phone already knows, at no cost. */
    @SuppressLint("MissingPermission")
    suspend fun last(): Fix? {
        if (!allowed) return null
        val g = if (!google) null else withTimeoutOrNull(2500) {
            suspendCancellableCoroutine<Location?> { k -> fused.lastLocation.addOnCompleteListener { k.resume(if (it.isSuccessful) it.result else null) } }
        }
        val own = lm.getProviders(true).mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
        return (own + listOfNotNull(g)).filter { !it.isMock }.maxByOrNull { it.elapsedRealtimeNanos }?.let { fix(it, 0, "last") }
    }

    /** Satellites whose signal is strong enough to be of use, whether or not there is a position yet. */
    @Volatile private var heard = 0
    private var helpedAt = 0L

    /** Fresh time and orbits spare a cold receiver half a minute. The system fetches them; asked for at most every three hours. */
    private fun help() {
        val now = SystemClock.elapsedRealtime()
        if (helpedAt != 0L && now - helpedAt < 3 * 3_600_000L) return
        helpedAt = now
        for (x in listOf("force_time_injection", "force_psds_injection")) runCatching { lm.sendExtraCommand(LocationManager.GPS_PROVIDER, x, null) }
    }

    /** Raw fixes from every source, for as long as they are collected. [full] keeps the receiver on all systems and bands without its power-saving pauses. */
    @SuppressLint("MissingPermission")
    fun stream(everyMs: Long = 1000, full: Boolean = false): Flow<Fix> = callbackFlow {
        var sats = 0; var sky = ""
        fun send(l: Location, from: String) { if (!l.isMock) trySend(fix(l, sats, from, sky)) }
        val raw = object : GnssMeasurementsEvent.Callback() {}
        heard = 0
        val looper = Looper.getMainLooper()
        val gnss = object : GnssStatus.Callback() {
            override fun onSatelliteStatusChanged(s: GnssStatus) {
                val all = 0 until s.satelliteCount; val used = all.filter(s::usedInFix)
                sats = used.size; heard = all.count { s.getCn0DbHz(it) >= 20f }
                sky = used.groupingBy { system(s.getConstellationType(it)) }.eachCount().entries.sortedByDescending { it.value }.joinToString("") { "${it.key}${it.value}" }
            }
        }
        val call = object : LocationCallback() { override fun onLocationResult(r: LocationResult) { r.locations.forEach { send(it, "google") } } }
        val gps = LocationListener { send(it, "gps") }
        val net = LocationListener { send(it, "net") }
        fun listen(provider: String, l: LocationListener) { runCatching { if (lm.isProviderEnabled(provider)) lm.requestLocationUpdates(provider, everyMs, 0f, l, looper) } }
        if (google) {
            val ask = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, everyMs).setMinUpdateIntervalMillis(everyMs / 2).setMaxUpdateAgeMillis(0)
                .setWaitForAccurateLocation(false).setGranularity(if (fine) Granularity.GRANULARITY_FINE else Granularity.GRANULARITY_PERMISSION_LEVEL).build()
            fused.requestLocationUpdates(ask, call, looper).addOnFailureListener { listen(LocationManager.NETWORK_PROVIDER, net) }
        } else listen(LocationManager.NETWORK_PROVIDER, net)
        if (fine) {
            runCatching { lm.registerGnssStatusCallback(c.mainExecutor, gnss) }
            if (full) { help(); runCatching { lm.registerGnssMeasurementsCallback(GnssMeasurementRequest.Builder().setFullTracking(true).build(), c.mainExecutor, raw) } }
            listen(LocationManager.GPS_PROVIDER, gps)
        }
        awaitClose {
            if (google) fused.removeLocationUpdates(call)
            lm.removeUpdates(gps); lm.removeUpdates(net); lm.unregisterGnssStatusCallback(gnss); if (full) runCatching { lm.unregisterGnssMeasurementsCallback(raw) }
        }
    }

    /**
     * One search. [better] is called with the first position and then whenever it got clearly more exact. Ends as soon as
     * waiting longer would not help: good enough, no progress for a while, or [maxMs] is over.
     */
    suspend fun burst(maxMs: Long = 65_000, better: suspend (Fix) -> Unit): Fix? {
        val mix = FixFusion()
        var told = Float.MAX_VALUE
        val began = SystemClock.elapsedRealtime()
        var gainAt = began
        var top = Float.MAX_VALUE
        withTimeoutOrNull(maxMs) {
            stream(full = true).takeWhile { raw ->
                val f = mix.add(raw)
                val now = SystemClock.elapsedRealtime()
                if (f.acc < top * 0.9f) { top = f.acc; gainAt = now }
                if (f.acc < told * 0.65f) { told = f.acc; better(f) }
                val exact = f.acc <= 5f && mix.count >= 5
                !exact && !Patience.over(top, now - gainAt, now - began, heard)
            }.collect {}
        }
        return mix.best
    }

    private fun system(type: Int) = when (type) {
        GnssStatus.CONSTELLATION_GPS -> "G"; GnssStatus.CONSTELLATION_GLONASS -> "R"; GnssStatus.CONSTELLATION_GALILEO -> "E"; GnssStatus.CONSTELLATION_BEIDOU -> "C"
        GnssStatus.CONSTELLATION_QZSS -> "J"; GnssStatus.CONSTELLATION_IRNSS -> "I"; else -> "S"
    }
}
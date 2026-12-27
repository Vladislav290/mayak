package io.github.mayak.near

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.ParcelUuid
import io.github.mayak.phone.AlarmLoop
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** The name under which the lost phone calls over Bluetooth. New for every search, so it cannot be used to follow anyone. */
internal fun callSign(session: String) = ParcelUuid(UUID(0x6d6179616b4e8001L, java.lang.Long.parseUnsignedLong(session, 16)))

/** The lost phone's part of the close search: a Bluetooth call and the sound ruler, for five minutes at most. */
class NearBeacon(private val c: Context, private val scope: CoroutineScope) {
    private val sound = AlarmLoop(c)
    private var job: Job? = null
    private val call = object : AdvertiseCallback() {}
    private val ad get() = c.getSystemService(BluetoothManager::class.java)?.adapter?.takeIf { it.isEnabled }?.bluetoothLeAdvertiser

    /** False when Bluetooth is off or not allowed; the sound works all the same. */
    @SuppressLint("MissingPermission")
    fun start(session: String, loud: Boolean): Boolean {
        stop()
        sound.start(Pulse(loud).period(), if (loud) 0.8f else 1f)
        val radio = runCatching {
            check(c.checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) == PackageManager.PERMISSION_GRANTED)
            ad!!.startAdvertising(
                AdvertiseSettings.Builder().setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY).setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH).setConnectable(false).build(),
                AdvertiseData.Builder().addServiceUuid(callSign(session)).build(), call,
            )
        }.isSuccess
        job = scope.launch { delay(300_000); stop() }
        return radio
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        job?.cancel(); job = null
        sound.stop()
        runCatching { ad?.stopAdvertising(call) }
    }
}

/** What the seeker sees. [metres] is null until something is received; [arrow] is where to go relative to the phone's top edge. */
data class NearView(
    val radio: Boolean = false, val sound: Boolean = false, val hold: Boolean = false, val metres: Float? = null, val exact: Boolean = false,
    val arrow: Float? = null, val trend: Float = 0f, val steps: Int = 0,
) {
    /** 0 far, 1 at the phone. */
    val warmth: Float get() = metres?.let { (1f - (it - 0.3f) / 11f).coerceIn(0f, 1f) } ?: 0f
}

/** The seeker's part: listens to Bluetooth and to the sweeps, counts steps, and works out where the phone is. */
class NearFinder(private val c: Context, private val scope: CoroutineScope) : SensorEventListener {
    private val flow = MutableStateFlow(NearView())
    val view: StateFlow<NearView> get() = flow
    private val radio = RadioRange()
    private val track = RangeTrack()
    private val solver = WalkSolver()
    private val feet = StepMeter()
    private var spot: Spot? = null
    @Volatile private var heading = 0.0
    private var job: Job? = null
    private val history = ArrayDeque<Pair<Long, Double>>()
    private val sm = c.getSystemService(SensorManager::class.java)
    private val scanner get() = c.getSystemService(BluetoothManager::class.java)?.adapter?.takeIf { it.isEnabled }?.bluetoothLeScanner
    private val hits = object : ScanCallback() {
        override fun onScanResult(type: Int, r: ScanResult) { radio.add(r.rssi); radioAt = System.currentTimeMillis(); show() }
    }
    @Volatile private var radioAt = 0L
    private var steps = 0

    private fun has(p: String) = c.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun start(session: String, loud: Boolean) {
        stop()
        if (has(Manifest.permission.BLUETOOTH_SCAN)) runCatching {
            scanner?.startScan(
                listOf(ScanFilter.Builder().setServiceUuid(callSign(session)).build()),
                ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).setReportDelay(0).build(), hits,
            )
        }
        for (kind in listOf(Sensor.TYPE_GAME_ROTATION_VECTOR, Sensor.TYPE_ACCELEROMETER)) sm.getDefaultSensor(kind)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        job = scope.launch(Dispatchers.Default) { if (has(Manifest.permission.RECORD_AUDIO)) listen(Pulse(loud)) }
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        job?.cancel(); job = null
        runCatching { scanner?.stopScan(hits) }
        sm.unregisterListener(this)
        track.reset(); solver.clear(); spot = null; history.clear(); steps = 0
        flow.value = NearView()
    }

    @SuppressLint("MissingPermission")
    private suspend fun listen(pulse: Pulse) {
        val fs = Pulse.FS.toInt()
        // The raw microphone, without the filters that clean up speech and would remove the sweeps
        val raw = c.getSystemService(AudioManager::class.java).getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        val min = AudioRecord.getMinBufferSize(fs, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = runCatching {
            AudioRecord(if (raw) MediaRecorder.AudioSource.UNPROCESSED else MediaRecorder.AudioSource.VOICE_RECOGNITION, fs, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min * 4, 48000))
        }.getOrNull() ?: return
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); return }
        val ear = SonarEar(pulse) { h ->
            if (track.add(h)) synchronized(solver) {
                solver.hear(track.metres)
                solver.solve(radio.metres().takeUnless(Double::isNaN))?.let { spot = it }
            } else if (track.phase == RangeTrack.Phase.SILENT) synchronized(solver) { solver.clear(); spot = null }
            show()
        }
        try {
            rec.startRecording()
            val buf = ShortArray(2400)
            while (currentCoroutineContext().isActive) { val n = rec.read(buf, 0, buf.size); if (n > 0) ear.feed(buf, n) else break }
        } finally { runCatching { rec.stop() }; rec.release() }
    }

    private fun show() {
        val now = System.currentTimeMillis()
        val heard = track.phase != RangeTrack.Phase.SILENT
        val ready = track.phase == RangeTrack.Phase.READY
        val air = radio.metres().takeUnless(Double::isNaN)
        val s = synchronized(solver) { spot }
        val aimed = ready && s != null && s.sure
        val exact = aimed && s!!.tight
        val metres = when {
            exact -> (track.metres - s!!.offset).coerceAtLeast(0.05)
            // The direction is there and the distance is not yet: Bluetooth and the walk settle on a middle
            aimed && air != null -> kotlin.math.sqrt(air.coerceAtLeast(0.3) * (track.metres - s!!.offset).coerceIn(0.3, 40.0))
            else -> air
        }
        val line = if (ready) track.metres else air
        if (line != null) { history.addLast(now to line); while (history.size > 1 && now - history.first().first > 1600) history.removeFirst() }
        val trend = if (history.size > 2) (history.last().second - history.first().second).toFloat() else 0f
        flow.update {
            NearView(
                radio = air != null && now - radioAt < 6000, sound = heard, hold = heard && !ready, metres = metres?.toFloat(), exact = exact,
                arrow = if (aimed && s!!.distance > 0.5) ((Math.toDegrees(atan2(s.east, s.north) - heading) + 540) % 360 - 180).toFloat() else null,
                trend = trend, steps = steps,
            )
        }
    }

    private val m = FloatArray(9)

    override fun onSensorChanged(e: SensorEvent) {
        if (e.sensor.type == Sensor.TYPE_GAME_ROTATION_VECTOR) {
            SensorManager.getRotationMatrixFromVector(m, e.values)
            // Ahead is the top edge of a phone held flat, or the back of a phone held upright
            val flat = hypot(m[1], m[4]) >= hypot(m[2], m[5])
            val east = if (flat) m[1] else -m[2]; val north = if (flat) m[4] else -m[5]
            heading = atan2(east.toDouble(), north.toDouble())
            show()
        } else {
            val step = feet.feed(e.values[0], e.values[1], e.values[2], e.timestamp)
            if (step > 0) { steps++; synchronized(solver) { solver.walk(step * sin(heading), step * cos(heading)) } }
        }
    }

    override fun onAccuracyChanged(s: Sensor?, a: Int) = Unit
}
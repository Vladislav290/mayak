package io.github.mayak.phone

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/** Plays a looped sound on the alarm stream, which is heard in silent mode too, and puts the volume back afterwards. */
class AlarmLoop(c: Context) {
    private val am = c.getSystemService(AudioManager::class.java)
    private var track: AudioTrack? = null
    private var before = -1

    fun start(pcm: ShortArray, volume: Float) {
        stop()
        val top = am.getStreamMaxVolume(AudioManager.STREAM_ALARM)
        before = am.getStreamVolume(AudioManager.STREAM_ALARM)
        runCatching { am.setStreamVolume(AudioManager.STREAM_ALARM, (top * volume).toInt().coerceIn(1, top), 0) }
        track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(48000).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(pcm.size * 2).build().apply {
                write(pcm, 0, pcm.size)
                setLoopPoints(0, pcm.size, -1)
                // The loudspeaker, even when headphones are plugged in or paired
                am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.type == android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }?.let(::setPreferredDevice)
                play()
            }
    }

    fun stop() {
        track?.runCatching { pause(); release() }
        track = null
        if (before >= 0) runCatching { am.setStreamVolume(AudioManager.STREAM_ALARM, before, 0) }
        before = -1
    }
}

/** The lost phone calls out: sound, vibration and blinking flash together. */
class Siren(private val c: Context, private val scope: CoroutineScope) {
    private val loop = AlarmLoop(c)
    private val vib = c.getSystemService(VibratorManager::class.java).defaultVibrator
    private val cam = c.getSystemService(CameraManager::class.java)
    private var job: Job? = null
    private val flow = MutableStateFlow(false)
    val on: StateFlow<Boolean> get() = flow

    fun start(seconds: Int) {
        stop()
        flow.value = true
        loop.start(call, 1f)
        val beat = longArrayOf(0, 120, 90, 120, 90, 260, 520)
        runCatching {
            vib.vibrate(VibrationEffect.createWaveform(beat, intArrayOf(0, 160, 0, 200, 0, 255, 0), 0), VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
        }
        job = scope.launch {
            val torch = runCatching {
                cam.cameraIdList.firstOrNull {
                    val i = cam.getCameraCharacteristics(it)
                    i.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true && i.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
                }
            }.getOrNull()
            val end = System.currentTimeMillis() + seconds * 1000L
            var lit = false
            try {
                while (isActive && System.currentTimeMillis() < end) {
                    lit = !lit
                    if (torch != null) runCatching { cam.setTorchMode(torch, lit) }
                    delay(if (lit) 90 else 310)
                }
            } finally {
                if (torch != null) runCatching { cam.setTorchMode(torch, false) }
            }
            quiet()
        }
    }

    fun stop() { job?.cancel(); job = null; quiet() }

    private fun quiet() {
        if (!flow.value) return
        loop.stop(); vib.cancel(); Notes.hush(c)
        flow.value = false
    }

    private companion object {
        /** Bright rising calls with a noisy edge: ears tell the direction of such a sound much better than of a pure tone. */
        val call by lazy {
            val fs = 48000; val out = ShortArray(fs * 6 / 5); val rnd = java.util.Random(1)
            for (hit in 0 until 3) {
                val from = hit * fs * 13 / 100; var p = 0.0
                for (i in 0 until fs * 11 / 100) {
                    val t = i / fs.toDouble(); val f = 1900 + hit * 420 + 9000 * t
                    p += 2 * PI * f / fs
                    val env = (1 - exp(-t * 900)) * exp(-t * 14)
                    val v = (sin(p) + 0.4 * sin(2 * p) + 0.25 * sin(3 * p) + 0.35 * (rnd.nextDouble() * 2 - 1) * exp(-t * 60)) * env * 0.62
                    out[from + i] = (v.coerceIn(-1.0, 1.0) * 32000).toInt().toShort()
                }
            }
            out
        }
    }
}
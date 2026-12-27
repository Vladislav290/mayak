package io.github.mayak.phone

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibrationEffect.Composition.PRIMITIVE_CLICK
import android.os.VibrationEffect.Composition.PRIMITIVE_LOW_TICK
import android.os.VibrationEffect.Composition.PRIMITIVE_QUICK_FALL
import android.os.VibrationEffect.Composition.PRIMITIVE_QUICK_RISE
import android.os.VibrationEffect.Composition.PRIMITIVE_SLOW_RISE
import android.os.VibrationEffect.Composition.PRIMITIVE_THUD
import android.os.VibrationEffect.Composition.PRIMITIVE_TICK
import android.os.Vibrator
import android.os.VibratorManager
import io.github.mayak.core.Prefs
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

/**
 * Touch and sound as one thing. Each event is drawn as a curve of strength over time and played with the best the motor
 * offers: real envelopes (Android 16), composed primitives, or plain amplitude steps. Null context means a silent copy for tests.
 */
class Feel(c: Context?, private val prefs: () -> Prefs) {
    private val vib: Vibrator? = c?.getSystemService(VibratorManager::class.java)?.defaultVibrator?.takeIf { it.hasVibrator() }
    private val touch = VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH)
    private val rich = vib?.areAllPrimitivesSupported(PRIMITIVE_CLICK, PRIMITIVE_TICK, PRIMITIVE_LOW_TICK, PRIMITIVE_QUICK_RISE, PRIMITIVE_QUICK_FALL, PRIMITIVE_SLOW_RISE, PRIMITIVE_THUD) == true
    private val soft = vib?.hasAmplitudeControl() == true
    private val envelopes = Build.VERSION.SDK_INT >= 36 && vib?.areEnvelopeEffectsSupported() == true
    private val player = if (c == null) null else Executors.newSingleThreadExecutor { Thread(it, "sounds").apply { isDaemon = true } }

    init { player?.execute { Sounds.tap; Sounds.wave; Sounds.ping } }

    private fun buzz(e: VibrationEffect?) { if (e != null && prefs().haptics) runCatching { vib?.vibrate(e, touch) } }

    private fun play(pcm: () -> ShortArray, volume: Float = 1f) {
        if (!prefs().sounds) return
        player?.execute {
            runCatching {
                val data = pcm()
                val t = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(Sounds.FS).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                    .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(data.size * 2).build()
                t.write(data, 0, data.size)
                t.setVolume(volume)
                t.notificationMarkerPosition = data.size / 2 - 1
                t.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
                    override fun onMarkerReached(a: AudioTrack) { a.release() }
                    override fun onPeriodicNotification(a: AudioTrack) = Unit
                }, android.os.Handler(android.os.Looper.getMainLooper()))
                t.play()
            }
        }
    }

    /** Primitives when the motor has them, else [curve] sampled every 12 ms, else a plain tick. */
    private fun shape(ms: Int, compose: (VibrationEffect.Composition.() -> Unit)?, curve: (Double) -> Double): VibrationEffect = when {
        rich && compose != null -> VibrationEffect.startComposition().apply(compose).compose()
        soft -> { val n = (ms / 12).coerceAtLeast(2); VibrationEffect.createWaveform(LongArray(n) { 12 }, IntArray(n) { (curve(it * 12.0 / ms).coerceIn(0.0, 1.0) * 255).toInt() }, -1) }
        else -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
    }

    fun tick(strength: Float = 0.5f) = buzz(shape(24, { addPrimitive(PRIMITIVE_TICK, strength) }) { strength * (1 - it) })
    fun tap() { buzz(shape(24, { addPrimitive(PRIMITIVE_CLICK, 0.55f) }) { 0.6 * (1 - it) }); play({ Sounds.tap }) }
    fun drop() { buzz(shape(90, { addPrimitive(PRIMITIVE_LOW_TICK, 0.5f); addPrimitive(PRIMITIVE_TICK, 0.35f, 40) }) { 0.5 * exp(-it * 4) }); play({ Sounds.drop }) }

    /** The big button: resistance while the finger goes down, a release when it lets go. */
    fun press() = buzz(shape(60, { addPrimitive(PRIMITIVE_QUICK_RISE, 0.45f) }) { 0.55 * it })

    /** A wave under the finger: it gathers, breaks, and runs out in smaller and smaller ripples. */
    fun wave(strength: Float = 1f, sound: Boolean = true) {
        if (sound) play({ Sounds.wave }, strength)
        buzz(waveEffect(strength))
    }

    private fun waveEffect(k: Float): VibrationEffect {
        if (Build.VERSION.SDK_INT >= 36 && envelopes) runCatching {
            return VibrationEffect.BasicEnvelopeBuilder().setInitialSharpness(0.05f)
                .addControlPoint(0.25f * k, 0.08f, 180).addControlPoint(0.75f * k, 0.22f, 260).addControlPoint(0.30f * k, 0.55f, 90)
                .addControlPoint(0.42f * k, 0.30f, 110).addControlPoint(0.12f * k, 0.12f, 160).addControlPoint(0.20f * k, 0.10f, 140).addControlPoint(0f, 0.02f, 260).build()
        }
        return shape(1100, {
            addPrimitive(PRIMITIVE_SLOW_RISE, 0.55f * k)
            addPrimitive(PRIMITIVE_QUICK_FALL, 0.7f * k)
            for (i in 0 until 7) addPrimitive(PRIMITIVE_LOW_TICK, (0.5f * 0.74f.pow(i) * k).coerceAtLeast(0.03f), 28 + i * 16)
        }) { t -> k * waveCurve(t) }
    }

    /** The answer arrived. */
    fun found() {
        play({ Sounds.found })
        buzz(shape(520, {
            addPrimitive(PRIMITIVE_THUD, 0.8f); addPrimitive(PRIMITIVE_QUICK_RISE, 0.5f, 40); addPrimitive(PRIMITIVE_CLICK, 1f)
            for (i in 0 until 4) addPrimitive(PRIMITIVE_TICK, 0.6f - i * 0.13f, 45 + i * 12)
        }) { t -> if (t < 0.12) 1.0 else 0.75 * exp(-(t - 0.12) * 5) * (0.5 + 0.5 * sin(2 * PI * 7 * t)) })
    }

    fun link() { play({ Sounds.link }); buzz(shape(300, { addPrimitive(PRIMITIVE_CLICK, 0.6f); addPrimitive(PRIMITIVE_THUD, 0.8f, 130) }) { t -> if (t < 0.15 || t in 0.5..0.75) 0.85 else 0.0 }) }
    fun lock() { play({ Sounds.lock }); buzz(shape(130, { addPrimitive(PRIMITIVE_TICK, 0.7f); addPrimitive(PRIMITIVE_CLICK, 1f, 60) }) { t -> if (t < 0.2 || t > 0.6) 0.9 else 0.0 }) }
    fun fail() { play({ Sounds.fail }); buzz(shape(260, { addPrimitive(PRIMITIVE_THUD, 0.5f); addPrimitive(PRIMITIVE_LOW_TICK, 0.7f, 110) }) { t -> if (t < 0.25) 0.6 else if (t in 0.55..0.8) 0.4 else 0.0 }) }

    /** One beat of the close search. [warmth] 0..1 makes it fuller, sharper and higher. */
    fun beat(warmth: Float, sound: Boolean) {
        if (sound) play({ Sounds.steps[(warmth * 11).toInt().coerceIn(0, 11)] }, 0.45f + 0.55f * warmth)
        buzz(
            if (warmth > 0.8f) shape(70, { addPrimitive(PRIMITIVE_CLICK, 0.6f + 0.4f * warmth); addPrimitive(PRIMITIVE_LOW_TICK, 0.5f, 30) }) { 1 - it * 0.9 }
            else shape(110, { addPrimitive(PRIMITIVE_LOW_TICK, 0.25f + 0.75f * warmth); addPrimitive(PRIMITIVE_LOW_TICK, 0.12f + 0.4f * warmth, 70) }) { t -> (0.2 + 0.7 * warmth) * exp(-t * 3.5) },
        )
    }

    companion object {
        /** Strength of a breaking wave over its length, both from 0 to 1. */
        fun waveCurve(t: Double): Double {
            val swell = if (t < 0.42) (t / 0.42).pow(2.2) * 0.8 else 0.8 * exp(-(t - 0.42) * 9)
            val ripple = if (t > 0.42) 0.38 * exp(-(t - 0.42) * 4.2) * (0.5 + 0.5 * sin(2 * PI * 5.5 * (t - 0.42))).pow(2) else 0.0
            return (swell + ripple).coerceIn(0.0, 1.0)
        }

        /** Milliseconds between two beats of the close search. */
        fun beatGap(warmth: Float): Long = (1150 * exp(-2.3 * warmth)).toLong().coerceIn(110, 1150)
    }
}
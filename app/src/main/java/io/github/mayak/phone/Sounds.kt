package io.github.mayak.phone

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Every sound of the app is computed here: soft wooden notes, like a felt mallet on a marimba. Low pitch, rounded attack,
 * quick natural decay, quiet. No base tone goes above 1 kHz; a test keeps the energy above 2.5 kHz next to nothing.
 * The siren and the sound ruler of the close search are made elsewhere: those have to be heard.
 */
object Sounds {
    const val FS = 48000
    private class Note(val at: Double, val hz: Double, val level: Double = 1.0, val ring: Double = 0.16)

    private fun pcm(sec: Double, f: (Double) -> Double): ShortArray {
        val n = (sec * FS).toInt(); val fade = 0.05 * FS; val out = ShortArray(n * 2)
        for (i in 0 until n) { val s = (f(i.toDouble() / FS) * min(1.0, (n - 1 - i) / fade) * Short.MAX_VALUE).toInt().coerceIn(-32768, 32767).toShort(); out[i * 2] = s; out[i * 2 + 1] = s }
        return out
    }

    private fun play(sec: Double, vararg notes: Note): ShortArray = pcm(sec) { now ->
        var v = 0.0
        for (o in notes) {
            val t = now - o.at
            if (t < 0) continue
            val rise = if (t < 0.012) 0.5 - 0.5 * cos(PI * t / 0.012) else 1.0
            v += o.level * rise * (exp(-t / o.ring) * sin(2 * PI * o.hz * t) + 0.12 * exp(-t / (o.ring * 0.35)) * sin(4 * PI * o.hz * t))
        }
        v * 0.14
    }

    private const val G3 = 196.0; private const val C4 = 261.63; private const val E4 = 329.63; private const val G4 = 392.0; private const val A4 = 440.0; private const val C5 = 523.25; private const val E5 = 659.25

    /** A breath of the sea: dark noise that swells and goes. */
    val wave by lazy {
        val rnd = java.util.Random(4); var a = 0.0; var b = 0.0; var c = 0.0
        pcm(1.3) { t ->
            val env = sin(PI * (t / 1.3).pow(0.7)).coerceAtLeast(0.0).pow(2); val open = 0.006 + 0.03 * env
            a += (rnd.nextGaussian() - a) * open; b += (a - b) * open; c += (b - c) * open
            (c * 0.5 + sin(2 * PI * 92.0 * t) * 0.05) * env
        }
    }
    val ping by lazy { play(0.9, Note(0.0, A4, 0.75, 0.24)) }
    val drop by lazy { play(0.35, Note(0.0, E4, 0.75, 0.08)) }
    val tap by lazy { play(0.14, Note(0.0, C4, 0.6, 0.035)) }
    val found by lazy { play(1.3, Note(0.0, C4, 0.8, 0.22), Note(0.13, E4, 0.8, 0.24), Note(0.26, G4, 0.85, 0.28), Note(0.42, E5, 0.5, 0.34)) }
    val link by lazy { play(0.7, Note(0.0, G4, 0.8), Note(0.13, C5, 0.85, 0.2)) }
    val lock by lazy { play(0.4, Note(0.0, G3, 0.9, 0.05), Note(0.08, G4, 0.6, 0.09)) }
    val fail by lazy { play(0.5, Note(0.0, E4, 0.7, 0.09), Note(0.12, C4, 0.8, 0.13)) }

    private val scale = intArrayOf(0, 2, 4, 7, 9)

    /** Notes for "warmer": the closer, the higher, always in tune with each other. */
    val steps by lazy { List(12) { i -> play(0.3, Note(0.0, 174.61 * 2.0.pow((i / 5 * 12 + scale[i % 5]) / 12.0), 0.8, 0.07)) } }
    val all get() = mapOf("wave" to wave, "ping" to ping, "drop" to drop, "tap" to tap, "found" to found, "link" to link, "lock" to lock, "fail" to fail) + steps.mapIndexed { i, p -> "step$i" to p }
}

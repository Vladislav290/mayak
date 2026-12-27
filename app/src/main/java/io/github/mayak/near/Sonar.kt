package io.github.mayak.near

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Sound as a ruler. The lost phone plays one short sweep exactly four times a second. The moment each sweep reaches the
 * microphone shifts by 2.9 ms for every metre walked, so steps towards or away from the phone are measured in centimetres.
 * The clocks of the two phones are not in step, which is why the first number is a change of distance, not a distance;
 * [WalkSolver] turns changes along a walked path into a place.
 */
class Pulse(val loud: Boolean) {
    /** Quiet: hardly audible, 5 to 10 metres. Loud: a bird-like chirp that gets out of pockets and sofas. */
    val from = if (loud) 2800.0 else 16500.0
    val to = if (loud) 8800.0 else 20500.0

    private fun phase(t: Double) = 2 * PI * (from * t + (to - from) * t * t / (2 * LEN / FS))
    private fun window(i: Int): Double { // soft edges, or the speaker would click
        val edge = LEN * 0.18
        val k = minOf(i, LEN - 1 - i) / edge
        return if (k >= 1) 1.0 else 0.5 - 0.5 * cos(PI * k)
    }

    /** One period, ready to be looped without a seam. */
    fun period(level: Double = 0.95): ShortArray = ShortArray(PERIOD).also { out ->
        for (i in 0 until LEN) out[i] = (sin(phase(i / FS)) * window(i) * level * Short.MAX_VALUE).roundToInt().toShort()
    }

    internal fun template(re: DoubleArray, im: DoubleArray) {
        for (i in 0 until LEN) { val p = phase(i / FS); re[i] = sin(p) * window(i); im[i] = -cos(p) * window(i) }
    }

    companion object {
        const val FS = 48000.0
        const val PERIOD = 12000
        const val LEN = 2400
        const val SOUND = 343.0
        const val LAP = PERIOD / FS * SOUND
    }
}

/** In-place radix-2 FFT with its tables made once. */
internal class Fft(private val n: Int) {
    private val c = DoubleArray(n / 2) { cos(2 * PI * it / n) }
    private val s = DoubleArray(n / 2) { sin(2 * PI * it / n) }

    fun run(re: DoubleArray, im: DoubleArray, back: Boolean = false) {
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { val a = re[i]; re[i] = re[j]; re[j] = a; val b = im[i]; im[i] = im[j]; im[j] = b }
        }
        var len = 2
        while (len <= n) {
            val half = len / 2; val step = n / len
            var i = 0
            while (i < n) {
                for (k in 0 until half) {
                    val wr = c[k * step]; val wi = if (back) s[k * step] else -s[k * step]
                    val a = i + k; val b = a + half
                    val xr = re[b] * wr - im[b] * wi; val xi = re[b] * wi + im[b] * wr
                    re[b] = re[a] - xr; im[b] = im[a] - xi; re[a] += xr; im[a] += xi
                }
                i += len
            }
            len = len shl 1
        }
        if (back) for (i in 0 until n) { re[i] /= n.toDouble(); im[i] /= n.toDouble() }
    }
}

/** One sweep as heard: when inside the period it came, how far it stands out of the noise, how strong it was. */
class Heard(val index: Long, val lag: Double, val clarity: Double, val level: Double)

/** Finds the sweeps in the microphone stream with a matched filter. */
class SonarEar(pulse: Pulse, private val onHeard: (Heard) -> Unit) {
    private val size = 16384
    private val fft = Fft(size)
    private val hr = DoubleArray(size); private val hi = DoubleArray(size)
    private val buf = ShortArray(Pulse.PERIOD + Pulse.LEN)
    private var fill = 0
    private var index = 0L
    private val re = DoubleArray(size); private val im = DoubleArray(size); private val env = DoubleArray(Pulse.PERIOD)

    init { pulse.template(hr, hi); fft.run(hr, hi) }

    fun feed(data: ShortArray, count: Int = data.size) {
        var at = 0
        while (at < count) {
            val take = minOf(count - at, buf.size - fill)
            data.copyInto(buf, fill, at, at + take)
            fill += take; at += take
            if (fill == buf.size) {
                look()
                buf.copyInto(buf, 0, Pulse.PERIOD, buf.size)
                fill = Pulse.LEN
                index++
            }
        }
    }

    private fun look() {
        re.fill(0.0); im.fill(0.0)
        for (i in buf.indices) re[i] = buf[i] / 32768.0
        fft.run(re, im)
        for (i in 0 until size) { // times the conjugate of the template
            val r = re[i] * hr[i] + im[i] * hi[i]; val m = im[i] * hr[i] - re[i] * hi[i]
            re[i] = r; im[i] = m
        }
        fft.run(re, im, back = true)
        var top = 0; var sum = 0.0
        for (i in 0 until Pulse.PERIOD) { env[i] = hypot(re[i], im[i]); sum += env[i]; if (env[i] > env[top]) top = i }
        val peak = env[top]
        // Echoes come later than the straight path and can be louder; the first clear bump within 5 metres before the top wins
        var first = top
        for (back in ECHO downTo 1) {
            val i = (top - back + Pulse.PERIOD) % Pulse.PERIOD
            if (env[i] > peak * 0.5 && env[i] >= env[(i + 1) % Pulse.PERIOD] && env[i] >= env[(i - 1 + Pulse.PERIOD) % Pulse.PERIOD]) { first = i; break }
        }
        val a = env[(first - 1 + Pulse.PERIOD) % Pulse.PERIOD]; val b = env[first]; val c = env[(first + 1) % Pulse.PERIOD]
        val bend = a - 2 * b + c
        val shift = if (abs(bend) > 1e-12) (0.5 * (a - c) / bend).coerceIn(-0.5, 0.5) else 0.0
        val mean = sum / Pulse.PERIOD
        onHeard(Heard(index, first + shift, if (mean > 0) peak / mean else 0.0, peak))
    }

    companion object {
        private const val ECHO = 700
        /** Below this a "sweep" is only noise. */
        const val CLEAR = 9.0
    }
}

/** Makes one continuous line of metres out of the arrival times: unwraps periods, removes clock drift, ignores echo jumps. */
class RangeTrack {
    enum class Phase { SILENT, HOLD, READY }

    var phase = Phase.SILENT
        private set
    var metres = 0.0
        private set
    private var last = Double.NaN
    private var lastIndex = 0L
    private var line = 0.0
    private var drift = 0.0
    private var skipped = 0
    private var missed = 0
    private val still = ArrayList<DoubleArray>()
    private val recent = ArrayDeque<Double>()

    /** Feeds one period; true when [metres] has a new value to be trusted. */
    fun add(h: Heard): Boolean {
        if (h.clarity < SonarEar.CLEAR) {
            if (++missed > 12) reset()
            return false
        }
        missed = 0
        val raw = h.lag / Pulse.FS * Pulse.SOUND
        if (last.isNaN()) { last = raw; lastIndex = h.index; phase = Phase.HOLD; still += doubleArrayOf(h.index.toDouble(), 0.0); return false }
        val gap = (h.index - lastIndex).coerceAtLeast(1)
        var d = raw - last
        d -= Pulse.LAP * Math.round(d / Pulse.LAP)
        // Nobody walks faster than 2.5 m/s here: a bigger step is an echo taking over, unless it stays
        if (abs(d - drift * gap) > 0.62 * gap) {
            if (++skipped < 5) return false
            d = drift * gap // the new path is accepted as it is, the line goes on without a jump
        }
        skipped = 0
        last = raw; lastIndex = h.index
        line += d
        if (phase == Phase.HOLD) {
            still += doubleArrayOf(h.index.toDouble(), line)
            if (still.size > HOLD) still.removeAt(0)
            if (still.size == HOLD) {
                val mx = still.sumOf { it[0] } / HOLD; val my = still.sumOf { it[1] } / HOLD
                val k = still.sumOf { (it[0] - mx) * (it[1] - my) } / still.sumOf { (it[0] - mx) * (it[0] - mx) }
                val off = sqrt(still.sumOf { p -> (p[1] - my - k * (p[0] - mx)).let { it * it } } / HOLD)
                // Quartz is good to about 0.01 %. More than that means the person is walking already
                if (abs(k) < MAX_DRIFT && off < 0.03) { drift = k; phase = Phase.READY; origin = h.index; base = line }
            }
            return false
        }
        val v = line - base - drift * (h.index - origin)
        recent.addLast(v); if (recent.size > 3) recent.removeFirst()
        metres = recent.sorted()[recent.size / 2]
        return true
    }

    private var origin = 0L
    private var base = 0.0

    fun reset() {
        phase = Phase.SILENT; last = Double.NaN; line = 0.0; drift = 0.0; skipped = 0; missed = 0; metres = 0.0
        still.clear(); recent.clear()
    }

    companion object {
        private const val HOLD = 12
        private const val MAX_DRIFT = Pulse.LAP * 1e-4
    }
}

/**
 * Where the phone is, in metres from the seeker. [sure] is false while a mirrored place would fit as well. The direction is
 * known long before the distance: [tight] tells that the distance is pinned down too.
 */
class Spot(val east: Double, val north: Double, val sure: Boolean, val error: Double, val offset: Double, val tight: Boolean) {
    val distance get() = hypot(east, north)
}

/**
 * Walks give the direction. Every pair (place on the path, change of distance) draws a curve; the one point where all
 * curves meet is the phone. A straight walk leaves two such points, left and right, until the path bends.
 */
class WalkSolver {
    private class Obs(val x: Double, val y: Double, val r: Double)
    private val seen = ArrayList<Obs>()
    var x = 0.0; private set
    var y = 0.0; private set

    fun walk(dx: Double, dy: Double) { x += dx; y += dy }
    fun clear() { seen.clear() }

    fun hear(r: Double) {
        val l = seen.lastOrNull()
        if (l != null && hypot(l.x - x, l.y - y) < 0.12) { seen[seen.size - 1] = Obs(x, y, (l.r * 3 + r) / 4); return }
        seen += Obs(x, y, r)
        if (seen.size > 120) seen.removeAt(0)
    }

    private fun cost(tx: Double, ty: Double, radio: Double?): DoubleArray {
        var b = 0.0
        for (o in seen) b += o.r - hypot(tx - o.x, ty - o.y)
        b /= seen.size
        var e = 0.0
        for (o in seen) { // Huber: a single bad echo must not drag the answer away
            val d = abs(o.r - hypot(tx - o.x, ty - o.y) - b)
            e += if (d < 0.25) d * d else 0.5 * d - 0.0625
        }
        e /= seen.size
        if (radio != null) { val k = ln((hypot(tx - x, ty - y) + 0.3) / (radio + 0.3)); e += 0.012 / seen.size * k * k }
        return doubleArrayOf(e, b)
    }

    /** [radio] is the rough distance by Bluetooth; it only weighs in where sound leaves a choice. */
    fun solve(radio: Double? = null): Spot? {
        if (seen.size < 6) return null
        val spread = maxOf(seen.maxOf { it.x } - seen.minOf { it.x }, seen.maxOf { it.y } - seen.minOf { it.y })
        if (spread < 1.2) return null
        class Try(val x: Double, val y: Double, val e: Double)
        val cx = seen.sumOf { it.x } / seen.size; val cy = seen.sumOf { it.y } / seen.size
        val tries = ArrayList<Try>()
        for (ring in 0 until 14) {
            val d = 0.5 * 1.32.pow(ring)
            for (a in 0 until 36) { val tx = cx + d * sin(a * PI / 18); val ty = cy + d * cos(a * PI / 18); tries += Try(tx, ty, cost(tx, ty, radio)[0]) }
        }
        fun polish(t: Try): Try {
            var best = t; var step = maxOf(0.3, hypot(t.x - cx, t.y - cy) * 0.18)
            while (step > 0.02) {
                val next = (0 until 8).map { k -> val tx = best.x + step * sin(k * PI / 4); val ty = best.y + step * cos(k * PI / 4); Try(tx, ty, cost(tx, ty, radio)[0]) }.minBy { it.e }
                if (next.e < best.e) best = next else step /= 2
            }
            return best
        }
        fun way(t: Try) = Math.toDegrees(kotlin.math.atan2(t.x - x, t.y - y))
        fun apart(a: Try, b: Try) = abs((way(a) - way(b) + 540) % 360 - 180)
        val best = polish(tries.minBy { it.e })
        val rival = tries.filter { apart(it, best) > 50 }.minByOrNull { it.e }?.let(::polish)?.takeIf { apart(it, best) > 40 }
        val sure = best.e < 0.03 && (rival == null || rival.e > best.e * 1.8 + 0.0012)
        // How far in and out along the same line would the walk still fit? Only a narrow range deserves a number
        // Steps are never measured exactly, so part of the misfit counts as doubt as well
        val limit = best.e * 1.6 + 0.035 / seen.size
        fun fits(k: Double) = cost(x + (best.x - x) * k, y + (best.y - y) * k, radio)[0] < limit
        val tight = sure && !fits(0.65) && !fits(1.5)
        return Spot(best.x - x, best.y - y, sure, sqrt(best.e), cost(best.x, best.y, radio)[1], tight)
    }
}

/** Steps and their length from the accelerometer alone, so no permission for physical activity is needed. */
class StepMeter {
    private var slow = 9.81
    private var fast = 0.0
    private var hi = 0.0
    private var lo = 0.0
    private var up = false
    private var lastAt = 0L

    /** Length of the step just finished in metres, or 0. */
    fun feed(x: Float, y: Float, z: Float, atNs: Long): Double {
        val a = sqrt((x * x + y * y + z * z).toDouble())
        slow += (a - slow) * 0.02
        fast += (a - slow - fast) * 0.25
        if (up) { hi = maxOf(hi, fast) } else lo = minOf(lo, fast)
        if (!up && fast > 0.7) { up = true; hi = fast }
        else if (up && fast < -0.35) {
            up = false
            val swing = hi - lo
            lo = fast
            val gap = (atNs - lastAt) / 1e9
            if (gap > 0.28) {
                lastAt = atNs
                if (gap < 2.0) return (0.47 * swing.coerceAtLeast(0.0).pow(0.25)).coerceIn(0.35, 0.95)
            }
        }
        return 0.0
    }
}

/** Distance by Bluetooth strength: rough, but there from the first second and through walls. */
class RadioRange {
    private var x = Double.NaN
    private var p = 0.0
    val rssi get() = x

    fun add(rssi: Int): Double {
        if (x.isNaN()) { x = rssi.toDouble(); p = 25.0 } else {
            p += 0.9
            val k = p / (p + 30.0)
            x += k * (rssi - x); p *= 1 - k
        }
        return metres()
    }

    fun metres() = if (x.isNaN()) Double.NaN else 10.0.pow((-60.0 - x) / 24.0).coerceIn(0.1, 40.0)
}
package io.github.mayak

import io.github.mayak.near.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*
import kotlin.random.Random

class SonarTest {
    /** What the microphone would record while the seeker follows [path]: noise, echoes, another clock and a moving distance. */
    private fun record(pulse: Pulse, seconds: Double, noise: Double, ppm: Double, gain: Double = 0.02, start: Double = 0.1234, distance: (Double) -> Double): ShortArray {
        val n = (seconds * Pulse.FS).toInt()
        val one = pulse.period().map { it / 32768.0 }.toDoubleArray()
        val out = DoubleArray(n)
        val rnd = Random(7)
        val paths = listOf(0.0 to 1.0, 1.7 to 0.45, 3.1 to 0.6)
        for (i in 0 until n) {
            val t = i / Pulse.FS
            for ((extra, amp) in paths) {
                val at = (t * (1 + ppm * 1e-6) - (distance(t) + extra) / Pulse.SOUND + start) * Pulse.FS
                if (at < 0) continue
                val u = at % Pulse.PERIOD; val k = u.toInt(); val f = u - k
                if (k < Pulse.LEN) out[i] += amp * gain * (one[k] * (1 - f) + one[(k + 1) % Pulse.PERIOD] * f)
            }
            out[i] += noise * (rnd.nextDouble() + rnd.nextDouble() + rnd.nextDouble() - 1.5)
        }
        return ShortArray(n) { (out[it].coerceIn(-1.0, 1.0) * 32767).toInt().toShort() }
    }

    @Test fun walkedMetresAreMeasuredToCentimetres() {
        for (loud in listOf(false, true)) {
            val pulse = Pulse(loud)
            // Stands for 4 s, then walks from 8 m to 3 m at 1 m/s and stops; the clocks differ by 35 ppm
            val dist = { t: Double -> if (t < 4) 8.0 else max(3.0, 8.0 - (t - 4)) }
            val track = RangeTrack(); val at = ArrayList<Pair<Double, Double>>(); var ready = -1.0
            SonarEar(pulse) { h -> if (track.add(h)) { if (ready < 0) ready = h.index * 0.25; at += h.index * 0.25 to track.metres } }.feed(record(pulse, 12.0, 0.01, 35.0, distance = dist))
            assertTrue("ready while standing, was $ready", ready in 2.5..4.0)
            val end = at.last().second
            println("loud=$loud: walked -5 m, heard ${"%.3f".format(end)} m, ready after $ready s")
            assertEquals(-5.0, end, 0.12)
        }
    }

    @Test fun silenceIsNotAPhone() {
        val track = RangeTrack(); var any = false
        val rnd = Random(3)
        SonarEar(Pulse(false)) { any = track.add(it) || any }.feed(ShortArray(48000 * 6) { (rnd.nextDouble(-1.0, 1.0) * 6000).toInt().toShort() })
        assertFalse(any); assertEquals(RangeTrack.Phase.SILENT, track.phase)
    }

    @Test fun aBentWalkShowsTheDirection() {
        var worst = 0.0; var worstM = 0.0; var tight = 0; var loose = 0.0; var tightClose = 0; var close = 0
        val rnd = Random(11)
        for (trial in 0 until 40) {
            val a = trial * 9.0 * PI / 180; val far = 2.5 + trial % 7
            val tx = far * sin(a); val ty = far * cos(a)
            val s = WalkSolver(); val hidden = rnd.nextDouble(-30.0, 30.0)
            var px = 0.0; var py = 0.0
            fun go(dx: Double, dy: Double, steps: Int) = repeat(steps) {
                px += dx; py += dy
                // Step length and heading are never exact
                s.walk(dx * rnd.nextDouble(0.9, 1.12) + rnd.nextDouble(-0.03, 0.03), dy * rnd.nextDouble(0.9, 1.12) + rnd.nextDouble(-0.03, 0.03))
                s.hear(hypot(tx - px, ty - py) + hidden + rnd.nextDouble(-0.03, 0.03))
            }
            go(0.0, 0.6, 4); go(0.6, 0.0, 4)
            val spot = s.solve(far * rnd.nextDouble(0.6, 1.6))
            assertNotNull(spot)
            val want = Math.toDegrees(atan2(tx - px, ty - py)); val got = Math.toDegrees(atan2(spot!!.east, spot.north))
            val real = hypot(tx - px, ty - py)
            if (real > 1.0) { worst = max(worst, abs((want - got + 540) % 360 - 180)); if (spot.tight) { tight++; worstM = max(worstM, abs(real - spot.distance) / (real + 1)) } else loose = max(loose, abs(real - spot.distance)) }
            // Then follows the arrow; near the phone the distance has to become exact
            repeat(((real - 1.2) / 0.6).toInt()) { go(0.6 * (tx - px) / hypot(tx - px, ty - py), 0.6 * (ty - py) / hypot(tx - px, ty - py), 1) }
            val end = s.solve(null)!!; val left = hypot(tx - px, ty - py); close++
            if (end.tight) { tightClose++; assertTrue("at the phone: $left m, said ${end.distance}", abs(end.distance - left) < 0.4 * (left + 1)) }
        }
        println("direction: worst ${"%.1f".format(worst)} deg; distance given as exact $tight times of 40, worst error ${"%.0f".format(worstM * 100)} %, held back ones up to ${"%.1f".format(loose)} m off; exact near the phone $tightClose of $close")
        assertTrue("exact distance was off by $worstM", worstM < 0.35)
        assertTrue("worst angle $worst", worst < 20)
    }

    @Test fun aStraightWalkAdmitsItDoesNotKnowTheSide() {
        val s = WalkSolver()
        repeat(8) { s.walk(0.0, 0.6); s.hear(hypot(4.0, 5.0 - s.y)) }
        assertFalse(s.solve(5.0)!!.sure)
        repeat(4) { s.walk(0.6, 0.0); s.hear(hypot(4.0 - s.x, 5.0 - s.y)) }
        val r = s.solve(3.0)!!
        assertTrue(r.sure); assertEquals(1.6, r.east, 0.3)
    }

    @Test fun stepsAreCounted() {
        val m = StepMeter(); var n = 0; var len = 0.0
        for (i in 0 until 100 * 10) { val t = i / 100.0; val a = 9.81 + 2.4 * sin(2 * PI * 1.8 * t); val l = m.feed(0f, 0f, a.toFloat(), (t * 1e9).toLong() + 5_000_000_000); if (l > 0) { n++; len += l } }
        println("steps $n of 18, mean length ${"%.2f".format(len / n)}")
        assertTrue(n in 16..19); assertEquals(0.67, len / n, 0.12)
        val calm = StepMeter(); repeat(1000) { assertEquals(0.0, calm.feed(0f, 0.05f, 9.8f + (it % 3) * 0.05f, it * 10_000_000L), 0.0) }
    }

    @Test fun strongerRadioIsCloser() {
        val near = RadioRange(); val far = RadioRange()
        repeat(20) { near.add(-52); far.add(-86) }
        assertTrue(near.metres() < 1.0); assertTrue(far.metres() > 8.0)
    }
}
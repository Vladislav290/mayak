package io.github.mayak

import io.github.mayak.phone.Feel
import io.github.mayak.phone.Sounds
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class FeelTest {
    @Test fun aWaveGathersBreaksAndRunsOut() {
        val c = (0..100).map { Feel.waveCurve(it / 100.0) }
        assertTrue(c.all { it in 0.0..1.0 }); assertEquals(0.0, c[0], 1e-9)
        assertTrue("breaks near the middle", c.indexOf(c.max()) in 35..60); assertTrue("runs out", c.last() < 0.06)
        assertTrue((1..40).all { c[it] >= c[it - 1] })
    }

    @Test fun closerMeansFaster() { val g = (0..10).map { Feel.beatGap(it / 10f) }; assertEquals(g.sortedDescending(), g); assertTrue(g.first() > 1000 && g.last() < 130) }

    /** Quiet, soft at both ends, and no squeak: what lies above 2.5 kHz is next to nothing. */
    @Test fun soundsAreSoftAndDoNotSqueak() {
        for ((name, pcm) in Sounds.all) {
            val top = pcm.maxOf { abs(it.toInt()) }; assertTrue("$name level $top", top in 900..7000)
            assertTrue("$name ends softly", pcm.takeLast(8).all { abs(it.toInt()) < 60 }); assertTrue("$name starts softly", pcm.take(20).all { abs(it.toInt()) < 200 })
            val x = DoubleArray(pcm.size / 2) { pcm[it * 2].toDouble() }; val k = 1 - kotlin.math.exp(-2 * Math.PI * 2500 / Sounds.FS); var low = DoubleArray(x.size)
            // Three gentle filters in a row take the low part away; what stays is the squeak
            var rest = x; repeat(3) { var y = 0.0; low = DoubleArray(rest.size) { i -> y += (rest[i] - y) * k; y }; rest = DoubleArray(rest.size) { i -> rest[i] - low[i] } }
            val share = rest.sumOf { it * it } / x.sumOf { it * it }; assertTrue("$name squeaks: $share", share < 0.02)
        }
    }
}

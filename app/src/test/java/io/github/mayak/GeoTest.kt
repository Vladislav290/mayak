package io.github.mayak

import io.github.mayak.core.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class GeoTest {
    @Test fun distancesAndDirections() {
        val salzburg = Fix(47.8095, 13.0550, 5f, 0); val vienna = Fix(48.2082, 16.3738, 5f, 0)
        assertEquals(250.5, Geo.metres(salzburg, vienna) / 1000, 2.0)
        assertEquals(78.5, Geo.bearing(salzburg, vienna), 1.5)
        for (p in Geo.ring(47.8, 13.05, 120.0)) assertEquals(120.0, Geo.metres(47.8, 13.05, p[1], p[0]), 0.5)
    }

    @Test fun fusionBeatsSingleFixesAndDropsReflections() {
        val rnd = Random(5); var fused = 0.0; var single = 0.0
        repeat(200) {
            val f = FixFusion(); val m = 1 / 111_195.0
            repeat(12) { k ->
                val acc = rnd.nextDouble(6.0, 18.0)
                var la = 47.8 + rnd.nextDouble(-acc, acc) * m; val lo = 13.05 + rnd.nextDouble(-acc, acc) * m / 0.67
                if (k == 7) la += 160 * m
                val fix = Fix(la, lo, if (k == 7) 45f else acc.toFloat(), k * 1000L)
                f.add(fix)
                if (k == 11) single += Geo.metres(47.8, 13.05, fix.lat, fix.lon)
            }
            fused += Geo.metres(47.8, 13.05, f.best!!.lat, f.best!!.lon)
        }
        println("mean error: single ${"%.1f".format(single / 200)} m, fused ${"%.1f".format(fused / 200)} m")
        assertTrue(fused < single * 0.6)
    }

    @Test fun searchWaitsForSatellitesAwayFromWifi() {
        assertFalse("a cell tower only, satellites are coming", Patience.over(900f, 30_000, 31_000, 7)); assertTrue(Patience.over(900f, 46_000, 60_000, 7))
        assertTrue("indoors nothing more will come", Patience.over(900f, 26_000, 27_000, 0)); assertTrue(Patience.over(8f, 6_100, 9_000, 12)); assertFalse(Patience.over(8f, 6_100, 7_000, 12))
    }

    @Test fun satelliteSystemsTravelWithThePosition() {
        val f = FixFusion(); f.add(Fix(47.8, 13.0, 9f, 0, sats = 5, sky = "G5")); val b = f.add(Fix(47.8, 13.0, 5f, 1000, sats = 19, sky = "G8R5E6"))
        assertEquals("G8R5E6", b.sky); assertEquals(b, Fix.of(b.toJson())); assertEquals("GPS 8 · ГЛОНАСС 5 · Galileo 6", io.github.mayak.ui.Say.sky(b).replace("GLONASS", "ГЛОНАСС")); assertEquals("", io.github.mayak.ui.Say.sky(Fix(1.0, 2.0, 3f, 4)))
    }

    @Test fun fusionFollowsAWalkingPhone() {
        val f = FixFusion()
        repeat(20) { f.add(Fix(47.8 + it * 5 / 111_195.0, 13.05, 6f, it * 1000L, speed = 5f)) }
        assertTrue(Geo.metres(47.8 + 95 / 111_195.0, 13.05, f.best!!.lat, f.best!!.lon) < 6)
    }
}
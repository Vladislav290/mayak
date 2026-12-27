package io.github.mayak

import io.github.mayak.core.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class StyleTest {
    /** Every combination gives a style whose layers and sources fit together. A few are written out to be looked at in a browser. */
    @Test fun everyMapIsComplete() {
        val out = File(System.getProperty("shots")!!, "styles").apply { mkdirs() }
        for (kind in MapKind.entries - MapKind.AUTO) for (houses in listOf(true, false)) for (relief in listOf(true, false)) for (black in listOf(true, false)) for (cc in listOf("at", "hu")) {
            val look = MapLook(kind, black, houses, relief, cc)
            val text = StyleForge.forge(File("src/main/assets/styles/${look.base}.json").readText(), look)
            val j = JSONObject(text); val sources = j.getJSONObject("sources"); val layers = j.getJSONArray("layers")
            val ids = HashSet<String>(); val used = HashSet<String>()
            for (i in 0 until layers.length()) { val l = layers.getJSONObject(i); assertTrue("twice ${l["id"]}", ids.add(l.getString("id"))); if (l.has("source")) { used += l.getString("source"); assertTrue(sources.has(l.getString("source"))) } }
            assertEquals(used, sources.keys().asSequence().toSet())
            assertEquals(houses, "houses" in ids)
            assertEquals(relief && kind != MapKind.TOPO, "hills" in ids)
            assertTrue(StyleForge.credit(look).contains("OpenStreetMap"))
            if (houses && relief && cc == "at" && (!black || kind == MapKind.DARK)) File(out, "${kind.name.lowercase()}${if (black) "-black" else ""}.json").writeText(text)
        }
    }
}
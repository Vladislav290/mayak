package io.github.mayak.core

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** One measured position. [acc] is the radius in metres that holds the phone two times out of three. */
data class Fix(
    val lat: Double, val lon: Double, val acc: Float, val at: Long,
    val alt: Double? = null, val speed: Float? = null, val course: Float? = null, val source: String = "", val sats: Int = 0,
    /** Satellites in use by system, for example G8R5E6C4: GPS, GLONASS, Galileo, BeiDou. */
    val sky: String = "",
) {
    fun toJson(): JSONObject = JSONObject().put("la", lat).put("lo", lon).put("ac", acc.toDouble()).put("at", at).put("sr", source).put("st", sats).put("sy", sky).also { j ->
        alt?.let { j.put("al", it) }; speed?.let { j.put("sp", it.toDouble()) }; course?.let { j.put("co", it.toDouble()) }
    }

    companion object {
        fun of(j: JSONObject?): Fix? = j?.let {
            val la = it.optDouble("la"); val lo = it.optDouble("lo")
            if (la.isNaN() || lo.isNaN() || la !in -90.0..90.0 || lo !in -180.0..180.0) return null
            fun num(k: String) = it.optDouble(k).takeUnless(Double::isNaN)
            Fix(la, lo, it.optDouble("ac", 100.0).toFloat(), it.optLong("at"), num("al"), num("sp")?.toFloat(), num("co")?.toFloat(), it.optString("sr"), it.optInt("st"), it.optString("sy").take(40))
        }
    }
}

/** How far a search has come, as told by the phone being looked for. */
enum class Stage { SEEN, LAST, FIX, FINAL, FAIL, OK }

/** What one phone wants to be told by another without asking each time: its place every [every] minutes, and when it crosses the edge of [zone]. */
data class Watch(val every: Int = 0, val zone: Zone? = null) {
    val idle get() = every == 0 && zone == null
    fun toJson(): JSONObject = JSONObject().put("ev", every).also { j -> zone?.let { j.put("zn", it.toJson()) } }

    companion object {
        fun of(j: JSONObject?) = if (j == null) Watch() else Watch(j.optInt("ev").let { if (it <= 0) 0 else it.coerceIn(15, 1440) }, Zone.of(j.optJSONObject("zn")))
    }
}

/** A circle on the ground: a home, a district, a town. */
data class Zone(val lat: Double, val lon: Double, val radius: Double, val name: String) {
    fun toJson(): JSONObject = JSONObject().put("la", lat).put("lo", lon).put("r", radius).put("nm", name)

    /**
     * Inside or outside after [fix], given what it was before. The edge has a width, and a fix too rough to tell changes
     * nothing, so a phone lying near the edge does not send a message every few minutes.
     */
    fun holds(fix: Fix, was: Boolean?): Boolean? {
        val d = Geo.metres(lat, lon, fix.lat, fix.lon); val edge = maxOf(40.0, radius * 0.05)
        return when {
            d - fix.acc > radius + (if (was == true) edge else 0.0) -> false
            d + fix.acc < radius - (if (was == false) edge else 0.0) -> true
            else -> was
        }
    }

    companion object {
        fun of(j: JSONObject?): Zone? = j?.let { Fix.of(it)?.let { f -> Zone(f.lat, f.lon, it.optDouble("r", 1000.0).coerceIn(150.0, 100_000.0), it.optString("nm").take(60)) } }
    }
}

data class Report(
    val stage: Stage, val fix: Fix? = null, val battery: Int = -1, val charging: Boolean = false, val net: String = "",
    val error: String = "", val at: Long = System.currentTimeMillis(), val live: Boolean = false, val ringing: Boolean = false,
    /** Not an answer but news: "auto" a planned update, "out" / "in" the zone was left or entered, "watch" / "unwatch" the other side agreed or stopped. */
    val event: String = "",
    /** For "heard": which request this belongs to, and on the seeker's side the name of the phone that heard it. */
    val about: String = "", val by: String = "",
) {
    fun toJson(): JSONObject = JSONObject().put("ab", about).put("by", by).put("sg", stage.name).put("ba", battery).put("ch", charging).put("ne", net).put("er", error)
        .put("ra", at).put("li", live).put("ri", ringing).put("ek", event).also { j -> fix?.let { j.put("fx", it.toJson()) } }

    companion object {
        fun of(j: JSONObject) = Report(
            Stage.entries.firstOrNull { it.name == j.optString("sg") } ?: Stage.FAIL, Fix.of(j.optJSONObject("fx")), j.optInt("ba", -1),
            j.optBoolean("ch"), j.optString("ne"), j.optString("er"), j.optLong("ra"), j.optBoolean("li"), j.optBoolean("ri"), j.optString("ek"), j.optString("ab"), j.optString("by").take(40),
        )
    }
}

/** A paired phone. The switches say what that phone may do to this one. */
data class Peer(
    val id: String, val name: String, val inbox: String, val key: ByteArray, val color: Int = 0, val server: String = "", val linked: Boolean = false,
    val mayFind: Boolean = true, val mayRing: Boolean = true, val last: Report? = null, val fix: Fix? = null, val address: String = "",
    val country: String = "", val trail: List<Fix> = emptyList(),
    /** What this phone wants from that one, and whether that one has agreed. */
    val mine: Watch = Watch(), val agreed: Boolean = false,
    /** What that phone wants from this one. It works only while [mayWatch] is on, which only the person holding this phone can switch. */
    val theirs: Watch = Watch(), val mayWatch: Boolean = false, val inside: Boolean? = null, val toldAt: Long = 0,
) {
    val watched get() = mayWatch && !theirs.idle

    fun toJson(): JSONObject = JSONObject().put("id", id).put("nm", name).put("ib", inbox).put("ky", Seal.b64(key)).put("cl", color).put("sv", server)
        .put("ln", linked).put("mf", mayFind).put("mr", mayRing).put("ad", address).put("cc", country)
        .put("mw", mine.toJson()).put("ag", agreed).put("tw", theirs.toJson()).put("my", mayWatch).put("ta", toldAt)
        .put("tr", JSONArray(trail.map { it.toJson() })).also { j -> inside?.let { j.put("in", it) }; last?.let { j.put("ls", it.toJson()) }; fix?.let { j.put("fx", it.toJson()) } }

    override fun equals(other: Any?) = other is Peer && toJson().toString() == other.toJson().toString()
    override fun hashCode() = id.hashCode()

    companion object {
        fun of(j: JSONObject) = Peer(
            j.getString("id"), j.getString("nm"), j.getString("ib"), Seal.unb64(j.getString("ky")), j.optInt("cl"), j.optString("sv"), j.optBoolean("ln"),
            j.optBoolean("mf", true), j.optBoolean("mr", true), j.optJSONObject("ls")?.let(Report::of), Fix.of(j.optJSONObject("fx")), j.optString("ad"),
            j.optString("cc"), j.optJSONArray("tr")?.let { a -> (0 until a.length()).mapNotNull { Fix.of(a.getJSONObject(it)) } } ?: emptyList(),
            Watch.of(j.optJSONObject("mw")), j.optBoolean("ag"), Watch.of(j.optJSONObject("tw")), j.optBoolean("my"), if (j.has("in")) j.optBoolean("in") else null, j.optLong("ta"),
        )
    }
}

enum class ThemeMode { SYSTEM, LIGHT, DARK, AMOLED }
enum class MapKind { AUTO, DETAIL, LIGHT, BRIGHT, DARK, NIGHT, SATELLITE, TOPO, CLASSIC }

data class Prefs(
    val theme: ThemeMode = ThemeMode.SYSTEM, val hue: Int = -1, val map: MapKind = MapKind.AUTO, val buildings: Boolean = true, val relief: Boolean = false,
    val tilt: Boolean = true, val listen: Boolean = true, val lastWords: Boolean = false, val haptics: Boolean = true, val sounds: Boolean = true,
    val loudPulse: Boolean = false, val server: String = "", val tail: String = "", val onlyMine: Boolean = false, val hz: Int = 120, val lock: String = "", val owner: Boolean = false, val guardVpn: Boolean = false, val holdVpn: Boolean = false, val welcomed: Boolean = false, val mesh: Boolean = true,
) {
    fun toJson(): JSONObject = JSONObject().put("th", theme.name).put("hu", hue).put("mp", map.name).put("bl", buildings).put("rl", relief).put("ti", tilt)
        .put("li", listen).put("lw", lastWords).put("hp", haptics).put("so", sounds).put("lp", loudPulse).put("sv", server).put("tl", tail).put("om", onlyMine).put("hz", hz).put("lk", lock).put("ow", owner).put("gv", guardVpn).put("hv", holdVpn).put("wl", welcomed).put("ms", mesh)

    companion object {
        fun of(j: JSONObject?) = Prefs().let { d ->
            if (j == null) d else Prefs(
                ThemeMode.entries.firstOrNull { it.name == j.optString("th") } ?: d.theme, j.optInt("hu", -1),
                MapKind.entries.firstOrNull { it.name == j.optString("mp") } ?: d.map, j.optBoolean("bl", d.buildings), j.optBoolean("rl", d.relief),
                j.optBoolean("ti", d.tilt), j.optBoolean("li", d.listen), j.optBoolean("lw", d.lastWords), j.optBoolean("hp", d.haptics),
                j.optBoolean("so", d.sounds), j.optBoolean("lp", d.loudPulse), j.optString("sv"), j.optString("tl"), j.optBoolean("om"), j.optInt("hz", d.hz), j.optString("lk"), j.optBoolean("ow"), j.optBoolean("gv"), j.optBoolean("hv"), j.optBoolean("wl"), j.optBoolean("ms", true),
            )
        }
    }
}

/** A QR code that is on screen right now and still waits for the other phone. */
data class Invite(val key: ByteArray, val until: Long)

object Geo {
    private const val R = 6_371_008.8

    fun metres(a: Fix, b: Fix) = metres(a.lat, a.lon, b.lat, b.lon)

    fun metres(la1: Double, lo1: Double, la2: Double, lo2: Double): Double {
        val p1 = Math.toRadians(la1); val p2 = Math.toRadians(la2)
        val h = sin((p2 - p1) / 2).let { it * it } + cos(p1) * cos(p2) * sin(Math.toRadians(lo2 - lo1) / 2).let { it * it }
        return 2 * R * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }

    /** Compass direction from a to b, 0 to 360. */
    fun bearing(a: Fix, b: Fix): Double {
        val p1 = Math.toRadians(a.lat); val p2 = Math.toRadians(b.lat); val d = Math.toRadians(b.lon - a.lon)
        return (Math.toDegrees(atan2(sin(d) * cos(p2), cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(d))) + 360) % 360
    }

    /** A circle on the ground as [lon, lat] corners, for the accuracy ring on the map. */
    fun ring(lat: Double, lon: Double, metres: Double, corners: Int = 64): List<DoubleArray> = (0..corners).map { i ->
        val a = 2 * PI * i / corners
        doubleArrayOf(lon + Math.toDegrees(metres * sin(a) / (R * cos(Math.toRadians(lat)))), lat + Math.toDegrees(metres * cos(a) / R))
    }
}

/** When a search has got all it will get. */
object Patience {
    /**
     * [acc] metres reached, [still] ms without progress, [all] ms since the start, [heard] satellites with a usable signal.
     * Without Wi-Fi around the first position comes from a cell tower and is rough. If satellites are in sight, it pays to
     * wait until they give a position: a cold start takes half a minute and more.
     */
    fun over(acc: Float, still: Long, all: Long, heard: Int): Boolean =
        all > 8_000 && still > when { acc < 15f -> 6_000; acc < 40f -> 14_000; heard >= 4 -> 45_000; else -> 25_000 }
}

/**
 * Turns a burst of fixes from Google's fused provider and the bare GPS into one position. A phone that lies still is
 * averaged with better fixes weighing more; a moving one follows the newest fix. Jumps that no phone could make are dropped.
 */
class FixFusion {
    private val kept = ArrayList<Fix>()
    val count get() = kept.size
    var best: Fix? = null
        private set

    fun add(f: Fix): Fix {
        val prev = best
        if (prev != null) {
            val gap = Geo.metres(prev, f)
            // Far outside both circles and worse than what we have: a reflection between houses, not a movement
            if (gap > (prev.acc + f.acc) * 2.5 && f.acc > prev.acc * 0.8f && (f.speed ?: 0f) < 1.5f) return prev
            if ((f.speed ?: 0f) > 1.8f || gap > (prev.acc + f.acc) * 1.5) kept.clear()
        }
        kept += f
        if (kept.size > 40) kept.removeAt(0)
        val floor = kept.minOf { it.acc }
        // Poor fixes add noise and no knowledge once good ones exist
        val good = kept.filter { it.acc <= floor * 2.5f }
        var w = 0.0; var la = 0.0; var lo = 0.0
        for (g in good) { val k = 1.0 / (g.acc.coerceAtLeast(1f).toDouble() * g.acc.coerceAtLeast(1f)); w += k; la += g.lat * k; lo += g.lon * k }
        // Fixes a second apart share most of their error, so averaging may promise only a little more than the best of them
        val acc = (floor * (1f - 0.04f * (good.size - 1).coerceAtMost(8))).coerceAtLeast(1.5f)
        val top = good.minBy { it.acc }
        return Fix(la / w, lo / w, acc, f.at, top.alt ?: f.alt, f.speed, f.course, top.source, kept.maxOf { it.sats }, kept.maxBy { it.sats }.sky).also { best = it }
    }
}
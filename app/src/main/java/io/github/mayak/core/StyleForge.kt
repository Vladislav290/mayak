package io.github.mayak.core

import org.json.JSONArray
import org.json.JSONObject

/** What the map should look like. [kind] is never AUTO here. */
data class MapLook(val kind: MapKind, val black: Boolean = false, val buildings: Boolean = true, val relief: Boolean = false, val country: String = "", val russian: Boolean = true) {
    val dark get() = kind == MapKind.DARK || kind == MapKind.NIGHT || kind == MapKind.SATELLITE

    /** The style file this look starts from. */
    val base get() = when (kind) {
        MapKind.BRIGHT -> "bright"; MapKind.LIGHT -> "positron"; MapKind.DARK -> "dark"; MapKind.NIGHT -> "fiord"; else -> "liberty"
    }

    companion object {
        fun of(p: Prefs, dark: Boolean, country: String, russian: Boolean = true) = MapLook(
            if (p.map != MapKind.AUTO) p.map else if (dark) MapKind.DARK else MapKind.DETAIL,
            p.theme == ThemeMode.AMOLED, p.buildings, p.relief, country, russian,
        )
    }
}

/** Builds the final map style out of an open base style: 3D houses, hill shading, true black, aerial photos, Russian place names. */
object StyleForge {
    private const val PLANET = "https://tiles.openfreemap.org/planet"

    private class Photo(val url: String, val maxZoom: Int, val credit: String)

    private val EUROPE = Photo("https://tiles.maps.eox.at/wmts/1.0.0/s2cloudless_3857/default/g/{z}/{y}/{x}.jpg", 14, "Sentinel-2 cloudless by EOX")
    private fun wmts(base: String, layer: String, style: String, set: String, m: String = "{z}") =
        "$base?SERVICE=WMTS&REQUEST=GetTile&VERSION=1.0.0&LAYER=$layer&STYLE=$style&TILEMATRIXSET=$set&FORMAT=image/jpeg&TILEMATRIX=$m&TILEROW={y}&TILECOL={x}"

    /** Open aerial photos of the national map offices, 20 to 30 cm per pixel. Elsewhere the Sentinel satellites have to do. */
    private val NATIONAL = mapOf(
        "at" to Photo("https://mapsneu.wien.gv.at/basemap/bmaporthofoto30cm/normal/google3857/{z}/{y}/{x}.jpeg", 19, "basemap.at"),
        "ch" to Photo("https://wmts.geo.admin.ch/1.0.0/ch.swisstopo.swissimage/default/current/3857/{z}/{x}/{y}.jpeg", 19, "swisstopo"),
        "cz" to Photo("https://ags.cuzk.gov.cz/arcgis1/rest/services/ORTOFOTO_WM/MapServer/tile/{z}/{y}/{x}", 19, "ČÚZK"),
        "fr" to Photo(wmts("https://data.geopf.fr/wmts", "ORTHOIMAGERY.ORTHOPHOTOS", "normal", "PM"), 19, "IGN-F/Géoportail"),
        "nl" to Photo("https://service.pdok.nl/hwh/luchtfotorgb/wmts/v1_0/Actueel_orthoHR/EPSG:3857/{z}/{x}/{y}.jpeg", 19, "Beeldmateriaal.nl / PDOK"),
        "es" to Photo(wmts("https://www.ign.es/wmts/pnoa-ma", "OI.OrthoimageCoverage", "default", "GoogleMapsCompatible"), 19, "PNOA © IGN"),
        "pl" to Photo(wmts("https://mapy.geoportal.gov.pl/wss/service/PZGIK/ORTO/WMTS/StandardResolution", "ORTOFOTOMAPA", "default", "EPSG:3857", "EPSG:3857:{z}"), 19, "GUGiK"),
    )

    fun sharpPhotos(country: String) = country.lowercase() in NATIONAL

    fun credit(look: MapLook): String {
        val osm = "© OpenStreetMap"
        val map = when (look.kind) {
            MapKind.TOPO -> "$osm, SRTM | OpenTopoMap (CC-BY-SA)"
            MapKind.CLASSIC -> osm
            MapKind.SATELLITE -> listOfNotNull(NATIONAL[look.country.lowercase()]?.credit, EUROPE.credit, "OpenFreeMap © OpenMapTiles", osm).joinToString(" · ")
            else -> "OpenFreeMap © OpenMapTiles · $osm"
        }
        return if (look.relief) "$map · Mapzen terrain" else map
    }

    fun forge(baseText: String, look: MapLook): String {
        val style = JSONObject(baseText)
        val sources = style.getJSONObject("sources")
        var layers = (0 until style.getJSONArray("layers").length()).map { style.getJSONArray("layers").getJSONObject(it) }
        fun raster(p: Photo) = JSONObject().put("type", "raster").put("tiles", JSONArray(listOf(p.url))).put("tileSize", 256).put("maxzoom", p.maxZoom).put("attribution", p.credit)
        fun picture(id: String) = JSONObject().put("id", id).put("type", "raster").put("source", id)

        when (look.kind) {
            MapKind.TOPO, MapKind.CLASSIC -> {
                val topo = look.kind == MapKind.TOPO
                sources.put("sheet", raster(Photo(if (topo) "https://tile.opentopomap.org/{z}/{x}/{y}.png" else "https://tile.openstreetmap.org/{z}/{x}/{y}.png", if (topo) 17 else 19, credit(look))))
                layers = listOf(JSONObject().put("id", "ground").put("type", "background").put("paint", JSONObject().put("background-color", "#e9e5dc")), picture("sheet"))
            }
            MapKind.SATELLITE -> {
                sources.put("space", raster(EUROPE))
                val sharp = NATIONAL[look.country.lowercase()]
                if (sharp != null) sources.put("photo", raster(sharp))
                val names = layers.filter { it.optString("type") == "symbol" && it.optString("source-layer") in setOf("place", "transportation_name", "water_name") }.onEach { l ->
                    val paint = l.optJSONObject("paint") ?: JSONObject().also { l.put("paint", it) }
                    paint.put("text-color", "#ffffff").put("text-halo-color", "rgba(0,0,0,0.75)").put("text-halo-width", 1.6).put("text-halo-blur", 0.4)
                }
                val roads = JSONObject().put("id", "photo-roads").put("type", "line").put("source", "openmaptiles").put("source-layer", "transportation").put("minzoom", 11)
                    .put("filter", JSONArray("""["in",["get","class"],["literal",["motorway","trunk","primary","secondary","tertiary"]]]"""))
                    .put("paint", JSONObject().put("line-color", "rgba(255,236,190,0.55)").put("line-width", JSONArray("""["interpolate",["exponential",1.5],["zoom"],11,0.7,18,9]""")))
                layers = listOf(JSONObject().put("id", "ground").put("type", "background").put("paint", JSONObject().put("background-color", "#0b1210")), picture("space")) +
                    listOfNotNull(if (sharp != null) picture("photo").put("minzoom", 10) else null) + roads + names
            }
            else -> Unit
        }
        // The open dark style is meant as a backdrop; here streets and names have to be readable at night
        if (look.kind == MapKind.DARK) for (l in layers) {
            val paint = l.optJSONObject("paint") ?: continue
            val id = l.optString("id")
            when {
                l.optString("type") == "line" && id.startsWith("highway") -> paint.put("line-color", when { "motorway" in id && "casing" !in id -> "#6b6149"; "major" in id && "casing" !in id -> "#4b5558"; "casing" in id -> "#15191a"; else -> "#343b3e" })
                l.optString("type") == "line" && id.startsWith("railway") -> paint.put("line-color", "#2b3133")
                l.optString("type") == "symbol" && paint.has("text-color") -> paint.put("text-color", if (l.optString("source-layer") == "place") "#dfe9e6" else "#9fb0ab").put("text-halo-color", "rgba(0,0,0,0.85)").put("text-halo-width", 1.2)
                id == "water" -> paint.put("fill-color", "#12303a")
                id == "waterway" -> paint.put("line-color", "#12303a")
            }
        }
        if (look.black && look.kind == MapKind.DARK) for (l in layers) {
            val paint = l.optJSONObject("paint") ?: continue
            when {
                l.optString("type") == "background" -> paint.put("background-color", "#000000")
                l.optString("id") == "water" -> paint.put("fill-color", "#0a2229")
                l.optString("source-layer") in setOf("landuse", "landcover", "park") -> paint.put("fill-color", "#050a07")
            }
        }
        if (look.russian) for (l in layers) if (l.optString("source-layer") == "place") l.optJSONObject("layout")?.takeIf { it.has("text-field") }
            ?.put("text-field", JSONArray("""["coalesce",["get","name:ru"],["get","name:latin"],["get","name"]]"""))

        if (look.relief && look.kind != MapKind.TOPO) {
            sources.put("hills", JSONObject().put("type", "raster-dem").put("tiles", JSONArray(listOf("https://s3.amazonaws.com/elevation-tiles-prod/terrarium/{z}/{x}/{y}.png"))).put("encoding", "terrarium").put("tileSize", 256).put("maxzoom", 14))
            val shade = JSONObject().put("id", "hills").put("type", "hillshade").put("source", "hills").put(
                "paint",
                JSONObject().put("hillshade-exaggeration", if (look.dark) 0.65 else 0.45).put("hillshade-shadow-color", if (look.dark) "#000000" else "#4a4338")
                    .put("hillshade-highlight-color", if (look.dark) "#5d6b66" else "#ffffff").put("hillshade-accent-color", if (look.dark) "#101614" else "#8a8272"),
            )
            val at = layers.indexOfFirst { it.optString("type") in setOf("line", "symbol", "fill-extrusion") || it.optString("id").startsWith("building") }.let { if (it < 0) layers.size else it }
            layers = layers.take(at) + shade + layers.drop(at)
        }

        layers = layers.filter { it.optString("type") != "fill-extrusion" }
        if (look.buildings) {
            if (!sources.has("openmaptiles")) sources.put("openmaptiles", JSONObject().put("type", "vector").put("url", PLANET))
            val (low, high) = when {
                look.kind == MapKind.SATELLITE -> "#d8d4cb" to "#f4f1ea"
                look.black && look.kind == MapKind.DARK -> "#14181a" to "#3a464a"
                look.kind == MapKind.DARK -> "#23282b" to "#4a565b"
                look.kind == MapKind.NIGHT -> "#4a5674" to "#7f90b5"
                look.kind == MapKind.LIGHT -> "#e3e6e6" to "#c3cccd"
                else -> "#e8e1d6" to "#cdbfae"
            }
            val houses = JSONObject().put("id", "houses").put("type", "fill-extrusion").put("source", "openmaptiles").put("source-layer", "building").put("minzoom", 14)
                .put("filter", JSONArray("""["!",["has","hide_3d"]]""")).put(
                    "paint",
                    JSONObject().put("fill-extrusion-color", JSONArray("""["interpolate",["linear"],["coalesce",["get","render_height"],5],0,"$low",60,"$high"]"""))
                        // They grow out of the ground while zooming in
                        .put("fill-extrusion-height", JSONArray("""["interpolate",["linear"],["zoom"],14,0,15.2,["coalesce",["get","render_height"],5]]"""))
                        .put("fill-extrusion-base", JSONArray("""["interpolate",["linear"],["zoom"],14,0,15.2,["coalesce",["get","render_min_height"],0]]"""))
                        .put("fill-extrusion-opacity", if (look.kind == MapKind.SATELLITE) 0.55 else 0.9),
                )
            val at = layers.indexOfFirst { it.optString("type") == "symbol" }.let { if (it < 0) layers.size else it }
            layers = layers.take(at) + houses + layers.drop(at)
        }
        val used = layers.mapNotNull { it.optString("source").ifEmpty { null } }.toSet()
        for (k in sources.keys().asSequence().toList()) if (k !in used) sources.remove(k)
        return style.put("layers", JSONArray(layers)).toString()
    }
}
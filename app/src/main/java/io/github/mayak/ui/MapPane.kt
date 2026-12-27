package io.github.mayak.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.mayak.core.Fix
import io.github.mayak.core.Geo
import io.github.mayak.core.MapLook
import io.github.mayak.core.StyleForge
import io.github.mayak.core.Zone
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.*
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon
import kotlin.math.pow

/** A phone on the map. */
data class Mark(val id: String, val fix: Fix, val color: Color, val letter: String, val chosen: Boolean, val me: Boolean = false)

/** A wish to move the camera; a new [n] repeats it. */
data class Focus(val n: Int, val points: List<Fix>, val zoom: Double = 16.3)

/** Tests put a drawn stand-in here: the real map needs a GPU and the network. */
val LocalMapStandIn = staticCompositionLocalOf<(@Composable (MapLook, List<Mark>, Modifier) -> Unit)?> { null }

@Composable
fun MapPane(
    look: MapLook, marks: List<Mark>, trail: List<Fix>, zone: Zone?, focus: Focus?, calling: Boolean, tilt: Boolean, hz: Int, bottom: Dp, modifier: Modifier = Modifier, onPick: (String) -> Unit,
) {
    LocalMapStandIn.current?.let { it(look, marks, modifier); return }
    val c = LocalContext.current
    val density = LocalDensity.current
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    val pick by rememberUpdatedState(onPick)
    val view = remember {
        MapLibre.getInstance(c)
        MapView(c, MapLibreMapOptions.createFromAttributes(c).logoEnabled(false).attributionEnabled(false).compassEnabled(false).maxPitchPreference(72.0)
            .camera(CameraPosition.Builder().target(LatLng(48.2, 16.4)).zoom(3.6).build())).apply { onCreate(null) }
    }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val watch = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> view.onStart(); Lifecycle.Event.ON_RESUME -> view.onResume()
                Lifecycle.Event.ON_PAUSE -> view.onPause(); Lifecycle.Event.ON_STOP -> view.onStop(); else -> Unit
            }
        }
        owner.lifecycle.addObserver(watch)
        view.getMapAsync { m ->
            m.addOnMapClickListener { at ->
                val p = m.projection.toScreenLocation(at); val r = 26 * density.density
                m.queryRenderedFeatures(RectF(p.x - r, p.y - r, p.x + r, p.y + r * 2), "phones").firstOrNull()?.getStringProperty("id")?.let { pick(it); true } ?: false
            }
            map = m
        }
        onDispose { owner.lifecycle.removeObserver(watch); view.onPause(); view.onStop(); view.onDestroy() }
    }
    AndroidView({ view }, modifier.background(if (look.dark) Color(0xFF0B0F0E) else Color(0xFFE9E6DF)))

    LaunchedEffect(map, look) {
        val m = map ?: return@LaunchedEffect
        val base = c.assets.open("styles/${look.base}.json").bufferedReader().use { it.readText() }
        style = null
        m.setStyle(Style.Builder().fromJson(StyleForge.forge(base, look))) { s -> s.dress(); style = s }
    }
    LaunchedEffect(style, marks, trail) {
        val s = style ?: return@LaunchedEffect
        for (m in marks) s.addImage("p-${m.id}", pin(m, density.density))
        (s.getSource("phones") as? GeoJsonSource)?.setGeoJson(FeatureCollection.fromFeatures(marks.map { m ->
            Feature.fromGeometry(Point.fromLngLat(m.fix.lon, m.fix.lat)).apply {
                addStringProperty("id", m.id); addStringProperty("icon", "p-${m.id}"); addStringProperty("color", hex(m.color)); addNumberProperty("rank", if (m.chosen) 1 else 0)
            }
        }))
        (s.getSource("circles") as? GeoJsonSource)?.setGeoJson(FeatureCollection.fromFeatures(marks.filter { it.fix.acc > 3 }.map { m ->
            Feature.fromGeometry(Polygon.fromLngLats(listOf(Geo.ring(m.fix.lat, m.fix.lon, m.fix.acc.toDouble()).map { Point.fromLngLat(it[0], it[1]) }))).apply { addStringProperty("color", hex(m.color)) }
        }))
        (s.getSource("trail") as? GeoJsonSource)?.setGeoJson(
            if (trail.size < 2) FeatureCollection.fromFeatures(emptyList<Feature>())
            else FeatureCollection.fromFeature(Feature.fromGeometry(LineString.fromLngLats(trail.map { Point.fromLngLat(it.lon, it.lat) })).apply { addStringProperty("color", hex(marks.firstOrNull { it.chosen }?.color ?: Color.Gray)) }),
        )
    }
    LaunchedEffect(style, zone) {
        (style?.getSource("zone") as? GeoJsonSource)?.setGeoJson(
            if (zone == null) FeatureCollection.fromFeatures(emptyList<Feature>())
            else FeatureCollection.fromFeature(Feature.fromGeometry(Polygon.fromLngLats(listOf(Geo.ring(zone.lat, zone.lon, zone.radius, 96).map { Point.fromLngLat(it[0], it[1]) })))),
        )
    }
    // Rings run out from the chosen phone while it is being called; nothing is drawn between searches
    LaunchedEffect(style, calling, marks.firstOrNull { it.chosen }) {
        val s = style ?: return@LaunchedEffect
        val rings = (0..2).mapNotNull { s.getLayer("ring$it") as? CircleLayer }
        val at = marks.firstOrNull { it.chosen }
        if (!calling || at == null) { rings.forEach { it.setProperties(visibility(Property.NONE)) }; return@LaunchedEffect }
        (s.getSource("call") as? GeoJsonSource)?.setGeoJson(Point.fromLngLat(at.fix.lon, at.fix.lat))
        rings.forEach { it.setProperties(visibility(Property.VISIBLE), circleColor(at.color.toArgb()), circleStrokeColor(at.color.toArgb())) }
        while (true) withFrameMillis { t ->
            rings.forEachIndexed { i, l ->
                val k = ((t / 2400f) + i / 3f) % 1f; val out = 1 - (1 - k).pow(2.2f)
                l.setProperties(circleRadius(18 + 130 * out), circleOpacity(0.16f * (1 - k)), circleStrokeOpacity(0.75f * (1 - k)), circleStrokeWidth(2.4f * (1 - k)))
            }
        }
    }
    // A new position lands: the marker springs up from its point
    val chosen = marks.firstOrNull { it.chosen }
    LaunchedEffect(style, chosen?.id, chosen?.fix?.at) {
        val layer = style?.getLayer("phones") as? SymbolLayer ?: return@LaunchedEffect
        if (chosen != null) androidx.compose.animation.core.Animatable(0.35f).animateTo(1f, androidx.compose.animation.core.spring(0.42f, 260f)) { layer.setProperties(iconSize(org.maplibre.android.style.expressions.Expression.switchCase(org.maplibre.android.style.expressions.Expression.eq(get("id"), chosen.id), org.maplibre.android.style.expressions.Expression.literal(value), org.maplibre.android.style.expressions.Expression.literal(1f)))) }
    }
    LaunchedEffect(map, focus) {
        val m = map ?: return@LaunchedEffect
        val f = focus ?: return@LaunchedEffect
        if (f.points.isEmpty()) return@LaunchedEffect
        val side = with(density) { 56.dp.roundToPx() }; val low = with(density) { bottom.roundToPx() }
        m.setPadding(0, side, 0, low)
        val pitch = if (tilt) 58.0 else 0.0
        val spread = f.points.maxOf { Geo.metres(f.points.first(), it) }
        if (f.points.size == 1 || spread < 25) {
            val p = f.points.first()
            // The accuracy circle has to fit: a rough position is shown from higher up
            val zoom = minOf(f.zoom, 21.5 - kotlin.math.log2(p.acc.coerceAtLeast(5f).toDouble()))
            m.animateCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder().target(LatLng(p.lat, p.lon)).zoom(zoom).tilt(pitch).bearing(if (tilt) m.cameraPosition.bearing + 24 else 0.0).build()), 1700)
        } else m.animateCamera(CameraUpdateFactory.newLatLngBounds(LatLngBounds.Builder().includes(f.points.map { LatLng(it.lat, it.lon) }).build(), side, side, side, side), 1200)
    }
    LaunchedEffect(map, hz) { map?.let { view.setMaximumFps(if (hz == 0) 120 else hz) } }
    LaunchedEffect(map, tilt) {
        val m = map ?: return@LaunchedEffect
        m.animateCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder(m.cameraPosition).tilt(if (tilt) 58.0 else 0.0).bearing(if (tilt) m.cameraPosition.bearing else 0.0).build()), 700)
    }
}

/** Adds our own layers on top of whatever style was loaded. */
private fun Style.dress() {
    addSource(GeoJsonSource("zone")); addSource(GeoJsonSource("circles")); addSource(GeoJsonSource("trail")); addSource(GeoJsonSource("call")); addSource(GeoJsonSource("phones"))
    val color = org.maplibre.android.style.expressions.Expression.toColor(get("color"))
    addLayer(FillLayer("zone-fill", "zone").withProperties(fillColor("#FFC457"), fillOpacity(0.09f)))
    addLayer(LineLayer("zone-edge", "zone").withProperties(lineColor("#FFB02E"), lineWidth(2.4f), lineDasharray(arrayOf(2.2f, 1.6f))))
    addLayer(FillLayer("circle", "circles").withProperties(fillColor(color), fillOpacity(0.16f)))
    addLayer(LineLayer("circle-edge", "circles").withProperties(lineColor(color), lineOpacity(0.7f), lineWidth(1.6f)))
    addLayer(LineLayer("trail-line", "trail").withProperties(lineColor(color), lineWidth(4.5f), lineOpacity(0.75f), lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND), lineDasharray(arrayOf(0.2f, 1.9f))))
    for (i in 0..2) addLayer(CircleLayer("ring$i", "call").withProperties(visibility(Property.NONE)))
    addLayer(SymbolLayer("phones", "phones").withProperties(iconImage(get("icon")), iconAnchor(Property.ICON_ANCHOR_BOTTOM), iconAllowOverlap(true), iconIgnorePlacement(true), symbolSortKey(get("rank"))))
}

private fun hex(c: Color) = "#%06X".format(c.toArgb() and 0xFFFFFF)

/** The marker: a drop in the phone's colour with its first letter, or a plain dot for this phone. */
internal fun pin(m: Mark, d: Float): Bitmap {
    val r = (if (m.me) 11 else if (m.chosen) 24 else 19) * d
    val b = Bitmap.createBitmap((r * 2 + 8 * d).toInt(), (r * (if (m.me) 2f else 2.5f) + 8 * d).toInt(), Bitmap.Config.ARGB_8888)
    val cv = Canvas(b); val p = Paint(Paint.ANTI_ALIAS_FLAG); val x = b.width / 2f; val y = r + 4 * d
    p.setShadowLayer(3.5f * d, 0f, 1.5f * d, 0x66000000)
    p.color = -1
    if (!m.me) cv.drawPath(android.graphics.Path().apply { moveTo(x - r * 0.42f, y + r * 0.8f); lineTo(x, y + r * 1.42f); lineTo(x + r * 0.42f, y + r * 0.8f); close() }, p)
    cv.drawCircle(x, y, r, p)
    p.clearShadowLayer()
    p.color = m.color.toArgb()
    cv.drawCircle(x, y, r - 3 * d, p)
    if (!m.me) {
        p.color = if (m.color.luminance() > 0.45f) 0xFF10201C.toInt() else -1
        p.typeface = Typeface.create(Typeface.DEFAULT, 700, false); p.textSize = r * 1.02f; p.textAlign = Paint.Align.CENTER
        cv.drawText(m.letter, x, y - (p.ascent() + p.descent()) / 2, p)
    }
    return b
}

private fun Color.luminance() = 0.2126f * red.pow(2.2f) + 0.7152f * green.pow(2.2f) + 0.0722f * blue.pow(2.2f)
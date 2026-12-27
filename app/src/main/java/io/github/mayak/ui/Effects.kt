package io.github.mayak.ui

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin

/** Seconds since the first frame; runs only while [on]. */
@Composable
fun clock(on: Boolean = true): () -> Float {
    var t by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(on) { if (on) { val from = t; var first = 0L; while (true) withFrameMillis { if (first == 0L) first = it; t = from + (it - first) / 1000f } } }
    return { t }
}

/**
 * Deep water seen from above, computed per pixel. Slow light moves through it, every touch sends a real ring over the
 * surface that bends the light, and the whole of it warms up with the distance.
 */
private const val WATER = """
uniform float2 size; uniform float t; uniform float warm; uniform float3 deep; uniform float3 lit; uniform float3 hot;
uniform float4 drop[5];
float swell(float2 p) {
    float v = 0.0; float a = 0.5;
    for (int i = 0; i < 4; i++) { v += a * sin(p.x * 1.3 + 1.7 * sin(p.y * 0.9 + t * 0.21) + t * 0.23); p = float2(p.x * 1.25 - p.y * 1.15, p.x * 1.15 + p.y * 1.25) + 1.7; a *= 0.52; }
    return v;
}
half4 main(float2 at) {
    float2 p = at / size.x;
    float2 bend = float2(0.0); float shine = 0.0;
    for (int i = 0; i < 5; i++) {
        float age = drop[i].z; if (age <= 0.0 || age > 3.0) continue;
        float2 d = p - drop[i].xy; float r = length(d) + 0.0001;
        float w = r - age * 0.55;
        float ring = sin(w * 62.0) * exp(-w * w * 170.0) * exp(-age * 1.5);
        bend += d / r * ring * 0.055; shine += max(ring, 0.0) * 0.32;
    }
    float2 c = p - float2(0.5, 0.42 * size.y / size.x); float far = length(c);
    float call = sin(far * 30.0 + t * (1.6 + 3.4 * warm)) * exp(-far * 2.6);
    float h = swell((p + bend) * 3.2) + call * (0.12 + 0.20 * warm);
    float light = pow(clamp(h * 0.5 + 0.5, 0.0, 1.0), 3.0);
    float3 col = mix(deep, lit, clamp(0.22 + 0.62 * light, 0.0, 1.0));
    col = mix(col, hot, clamp(warm * warm * (0.72 - far * 0.55) + light * warm * 0.16, 0.0, 1.0));
    col += shine * mix(lit, float3(1.0), 0.5);
    col *= 1.0 - 0.20 * smoothstep(0.55, 1.35, far);
    // A grain finer than the eye keeps the slow gradients from showing steps on dark screens
    float grain = fract(sin(dot(at, float2(12.9898, 78.233))) * 43758.5453) - 0.5;
    return half4(half3(col + grain * 0.012), 1.0);
}
"""

@RequiresApi(33)
private class Water {
    val shader = RuntimeShader(WATER)
    val brush = ShaderBrush(shader)
}

/** Fills the background with [WATER]; phones before Android 13 get a calm gradient and drawn rings instead. */
fun Modifier.deepWater(warm: () -> Float, deep: Color, lit: Color, hot: Color, onTouch: () -> Unit): Modifier = composed {
    val time = clock()
    val drops = remember { mutableStateListOf<Triple<Float, Float, Float>>() }
    val touch by rememberUpdatedState(onTouch)
    val water = remember { if (Build.VERSION.SDK_INT >= 33) runCatching { Water() }.getOrNull() else null }
    val feel = Modifier.pointerInput(Unit) { awaitEachGesture { val d = awaitFirstDown(requireUnconsumed = false); drops += Triple(d.position.x, d.position.y, time()); if (drops.size > 5) drops.removeAt(0); touch() } }
    if (Build.VERSION.SDK_INT >= 33 && water != null) feel.drawWithContent {
        val s = water.shader; val now = time()
        s.setFloatUniform("size", size.width, size.height); s.setFloatUniform("t", now + 20f); s.setFloatUniform("warm", warm())
        for ((n, c) in listOf("deep" to deep, "lit" to lit, "hot" to hot)) s.setFloatUniform(n, c.red, c.green, c.blue)
        val d = FloatArray(20)
        drops.forEachIndexed { i, (x, y, born) -> d[i * 4] = x / size.width; d[i * 4 + 1] = y / size.width; d[i * 4 + 2] = now - born + 0.001f }
        s.setFloatUniform("drop", d)
        drawRect(water.brush)
        drawContent()
    } else feel.drawWithContent {
        val w = warm()
        drawRect(Brush.radialGradient(listOf(androidx.compose.ui.graphics.lerp(lit, hot, w), deep), Offset(size.width / 2, size.height * 0.4f), size.height * 0.9f))
        for ((x, y, born) in drops) { val a = time() - born; if (a < 2f) drawCircle(Color.White.copy(alpha = 0.25f * (1 - a / 2)), size.width * 0.5f * a, Offset(x, y), style = Stroke(3.dp.toPx())) }
        drawContent()
    }
}

/** The big button turns into a glass of water while it waits: two layers of waves that rise with the progress. */
fun Modifier.liquid(level: Float, color: Color): Modifier = composed {
    val time = clock(level > 0f)
    val up by androidx.compose.animation.core.animateFloatAsState(level, spring(0.75f, 40f), label = "level")
    drawWithContent {
        if (up > 0.001f) for (row in 0..1) {
            val y = size.height * (1.06f - up * 0.92f) + row * 5.dp.toPx(); val t = time() * (1.5f + row * 0.8f)
            drawPath(Path().apply {
                moveTo(0f, size.height); lineTo(0f, y); var x = 0f
                while (x <= size.width + 8) { lineTo(x, y + 4.dp.toPx() * sin(x / 46.dp.toPx() * 2.2f + t + row * 2f) + 2.dp.toPx() * sin(x / 21.dp.toPx() - t * 0.7f)); x += 6f }
                lineTo(size.width, size.height); close()
            }, color.copy(alpha = 0.13f + row * 0.09f))
        }
        drawContent()
    }
}

private class Spark(val angle: Float, val speed: Float, val size: Float, val spin: Float, val color: Int)

/** A burst of light at the moment of success. [shot] changes to fire; the first value is only remembered. */
@Composable
fun Sparks(shot: Any?, colors: List<Color>, modifier: Modifier = Modifier, from: Offset = Offset(0.5f, 0.5f), count: Int = 46) {
    val k = remember { Animatable(1f) }
    val first = remember { shot }
    val all = remember(shot) { val r = kotlin.random.Random(shot.hashCode()); List(count) { Spark(r.nextFloat() * 2 * PI.toFloat(), 0.25f + r.nextFloat().pow(1.6f), 2.2f + 4.2f * r.nextFloat(), r.nextFloat() - 0.5f, r.nextInt(colors.size)) } }
    LaunchedEffect(shot) { if (shot != first && shot != null) { k.snapTo(0f); k.animateTo(1f, tween(1500, easing = LinearEasing)) } }
    Canvas(modifier) {
        val t = k.value; if (t >= 1f) return@Canvas
        val c = Offset(size.width * from.x, size.height * from.y); val reach = size.maxDimension * 0.62f
        val out = 1 - (1 - t).pow(3)
        for (i in 0..1) { val q = (t * 1.5f - i * 0.18f).coerceIn(0f, 1f); if (q > 0f && q < 1f) drawCircle(colors[i % colors.size].copy(alpha = 0.55f * (1 - q)), reach * (1 - (1 - q).pow(2.4f)), c, style = Stroke((10 * (1 - q) + 1).dp.toPx())) }
        for (s in all) {
            val a = s.angle + s.spin * t; val r = reach * s.speed * out
            val at = Offset(c.x + r * cos(a), c.y + r * sin(a) + 90.dp.toPx() * t * t)
            val fade = (1 - t).pow(1.3f) * (0.75f + 0.25f * sin(t * 40 + s.angle * 9))
            drawCircle(colors[s.color].copy(alpha = (0.28f * fade).coerceIn(0f, 1f)), s.size.dp.toPx() * 2.6f, at)
            drawCircle(colors[s.color].copy(alpha = fade.coerceIn(0f, 1f)), s.size.dp.toPx() * (1 - 0.5f * t), at)
        }
    }
}

/** The page opens as a growing circle of water from where it was asked for. */
fun Modifier.reveal(from: Offset): Modifier = composed {
    val k = remember { Animatable(0f) }
    LaunchedEffect(Unit) { k.animateTo(1f, tween(620, easing = FastOutSlowInEasing)) }
    drawWithContent {
        if (k.value >= 1f) drawContent() else {
            val c = Offset(size.width * from.x, size.height * from.y)
            val r = hypot(maxOf(c.x, size.width - c.x), maxOf(c.y, size.height - c.y)) * k.value
            clipPath(Path().apply { addOval(androidx.compose.ui.geometry.Rect(c, r)) }) { this@drawWithContent.drawContent() }
            drawCircle(Color.White.copy(alpha = 0.5f * (1 - k.value)), r, c, style = Stroke(5.dp.toPx()))
        }
    }
}

/** Items slide in one after the other. */
fun Modifier.arrive(order: Int, key: Any?): Modifier = composed {
    val k = remember(key) { Animatable(0f) }
    LaunchedEffect(key) { kotlinx.coroutines.delay(order * 45L); k.animateTo(1f, spring(0.72f, 260f)) }
    graphicsLayer { alpha = k.value.coerceIn(0f, 1f); translationY = (1 - k.value) * 26.dp.toPx() }
}

/** Figures that roll like a counter: only the characters that changed move, up when the value grows and down when it falls. */
@Composable
fun Rolling(text: String, style: TextStyle, color: Color, growing: Boolean) {
    Row(Modifier.clearAndSetSemantics { this.text = AnnotatedString(text) }) {
        text.forEachIndexed { i, ch ->
            // Counted from the right, so that units stay in place when tens appear
            androidx.compose.runtime.key(text.length - i) {
                AnimatedContent(ch, transitionSpec = {
                    val way = if (growing) 1 else -1
                    (slideInVertically(spring(0.8f, 380f)) { it / 2 * way } + fadeIn(tween(160))) togetherWith (slideOutVertically(spring(0.8f, 380f)) { -it / 2 * way } + fadeOut(tween(120))) using SizeTransform(clip = false)
                }, label = "roll") { Text(it.toString(), style = style, color = color, maxLines = 1) }
            }
        }
    }
}
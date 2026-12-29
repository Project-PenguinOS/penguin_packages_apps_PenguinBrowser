/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.penguin.browser.ui

import android.content.ContentResolver
import android.database.ContentObserver
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Penguin Laboratory's Liquid Glass settings: the look that all glass shares, and the browser's own switch. */
@Immutable
data class GlassLook(
    val on: Boolean = true,
    /** Blur, frost and highlight are 0-2 of the default, and tint goes from -1, darkest, to 1, lightest. */
    val blur: Float = 1f,
    val tint: Float = 0f,
    val frost: Float = 1f,
    val highlight: Float = 1f,
    /** How far the edge bends what is behind it, 1 at the default. */
    val refraction: Float = 1f,
    val lens: Lens? = null,
) {
    /** The Liquid lens, with its values mapped as SurfaceFlinger maps them. */
    @Immutable
    data class Lens(val depth: Dp, val bend: Dp, val chroma: Float, val frost: Float)

    fun wash() = if (tint >= 0f) Color.White.copy(alpha = 0.35f * tint) else Color.Black.copy(alpha = 0.45f * -tint)

    fun rim(alpha: Float) = Color.White.copy(alpha = (alpha * highlight).coerceIn(0f, 1f))

    companion object {
        private const val KEY = "penguin_liquid_glass_"
        private const val PLACE = "place_browser"
        val keys = listOf(PLACE, "blur", "tint", "frost", "highlight", "refraction", "lens", "lens_depth", "lens_bend", "lens_chroma", "lens_frost").map { KEY + it }

        fun read(from: ContentResolver): GlassLook {
            fun get(name: String, usual: Int, range: IntRange) = Settings.Secure.getInt(from, KEY + name, usual).coerceIn(range) / 100f
            fun on(name: String, usual: Int) = Settings.Secure.getInt(from, KEY + name, usual) != 0
            return GlassLook(
                on(PLACE, 1),
                get("blur", 100, 0..200),
                get("tint", 0, -100..100),
                get("frost", 100, 0..200),
                get("highlight", 100, 0..200),
                get("refraction", 60, 0..100) / 0.6f,
                if (!on("lens", 0)) null
                else Lens((3 + get("lens_depth", 50, 0..100) * 13).dp, (get("lens_bend", 60, 0..100) * 32).dp, get("lens_chroma", 12, 0..100) * 1.2f, get("lens_frost", 0, 0..100)),
            )
        }
    }
}

val LocalGlassLook = staticCompositionLocalOf { GlassLook() }

/** The look now, followed as it changes in Penguin Laboratory. */
@Composable
fun rememberGlassLook(): GlassLook {
    val resolver = LocalContext.current.contentResolver
    var look by remember { mutableStateOf(GlassLook.read(resolver)) }
    DisposableEffect(resolver) {
        val observer =
            object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(self: Boolean) {
                    look = GlassLook.read(resolver)
                }
            }
        GlassLook.keys.forEach { resolver.registerContentObserver(Settings.Secure.getUriFor(it), false, observer) }
        look = GlassLook.read(resolver)
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    return look
}

/** What the page shows, recorded so that glass can draw it. */
@Stable
class Backdrop(val layer: GraphicsLayer) {
    var origin by mutableStateOf(Offset.Zero)

    /** Grows whenever the page redraws; reading it in a draw block follows the page. */
    var frame by mutableIntStateOf(0)
}

@Composable
fun rememberBackdrop(): Backdrop {
    val layer = rememberGraphicsLayer()
    return remember(layer) { Backdrop(layer) }
}

fun Modifier.backdropSource(backdrop: Backdrop): Modifier =
    onGloballyPositioned { backdrop.origin = it.positionInRoot() }
        .drawWithContent {
            backdrop.layer.record { this@drawWithContent.drawContent() }
            drawLayer(backdrop.layer)
        }

// Pulls what's under the rim of a rounded shape in towards the middle, as the edge of a lens does.
private const val LENS =
    """
uniform shader content;
uniform float2 size;
uniform float radius;
uniform float depth;
half4 main(float2 p) {
    float2 c = size * 0.5;
    float2 q = abs(p - c) - (c - radius);
    float d = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - radius;
    float t = clamp(1.0 + d / depth, 0.0, 1.0);
    float2 dir = p - c;
    dir = dir / max(length(dir), 1.0);
    return content.eval(p - dir * t * t * depth * 0.55);
}
"""

// The Liquid lens as SurfaceFlinger draws it.
private const val LIQUID_LENS =
    """
uniform shader content;
uniform float2 size;
uniform float radius;
uniform float bevel;
uniform float refraction;
uniform float chromatic;
half4 main(float2 xy) {
    float2 hs = size * 0.5;
    float2 c = xy - hs;
    float minHalf = max(min(hs.x, hs.y), 0.0);
    float r = clamp(radius, 0.0, minHalf);
    float2 k = abs(c) - hs + r;
    float sd = length(max(k, 0.0)) + min(max(k.x, k.y), 0.0) - r;
    float h = min(bevel, minHalf * 0.5);
    half4 base = content.eval(xy);
    half3 color = base.rgb;
    if (h >= 1.0 && -sd < h) {
        float x = clamp(1.0 + min(sd, 0.0) / h, 0.0, 1.0);
        float bend = 1.0 - sqrt(max(1.0 - x * x, 0.0));
        float2 q = abs(c) - hs + min(r * 1.5, minHalf);
        float2 n = (q.x >= 0.0 || q.y >= 0.0)
            ? normalize(max(q, 0.0) + 0.0001)
            : (q.x >= q.y ? float2(1.0, 0.0) : float2(0.0, 1.0));
        n *= float2(c.x < 0.0 ? -1.0 : 1.0, c.y < 0.0 ? -1.0 : 1.0);
        float2 dir = normalize(n + c / max(length(c), 0.001));
        float disp = min(bend * refraction * h / bevel, minHalf + min(sd, 0.0));
        float2 at = xy - dir * disp;
        float2 split = dir * bend * chromatic * 0.3 * h;
        color = half3(content.eval(at + split).r, content.eval(at).g, content.eval(at - split).b);
    }
    half luma = dot(color, half3(0.2126, 0.7152, 0.0722));
    color = mix(half3(luma), color, 1.5);
    return half4(clamp(color, half3(0.0), half3(1.0)), base.a);
}
"""

/**
 * Glass over [backdrop] as Penguin Laboratory has it set, or a plain surface if the browser's glass is off there.
 * [least] is the blur it keeps even under the clear lens, for glass with text to read.
 */
@Composable
fun Glass(
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
    radius: Dp = 24.dp,
    tint: Color,
    least: Dp = 0.dp,
    content: @Composable BoxScope.() -> Unit = {},
) {
    val look = LocalGlassLook.current
    val shape = RoundedCornerShape(radius)
    if (!look.on) {
        Box(modifier.background(tint.copy(alpha = 1f), shape), content = content)
        return
    }
    var origin by remember { mutableStateOf(Offset.Zero) }
    val soft = remember { RuntimeShader(LENS) }
    val liquid = remember { RuntimeShader(LIQUID_LENS) }
    Box(modifier.onGloballyPositioned { origin = it.positionInRoot() }) {
        Box(
            Modifier.matchParentSize()
                .graphicsLayer {
                    clip = true
                    this.shape = shape
                    val lens = look.lens
                    val shader = if (lens != null) liquid else soft
                    shader.setFloatUniform("size", size.width, size.height)
                    shader.setFloatUniform("radius", radius.toPx().coerceAtMost(size.minDimension / 2f))
                    if (lens != null) {
                        shader.setFloatUniform("bevel", lens.depth.toPx().coerceAtLeast(1f))
                        shader.setFloatUniform("refraction", lens.bend.toPx())
                        shader.setFloatUniform("chromatic", lens.chroma)
                    } else shader.setFloatUniform("depth", (14.dp.toPx() * look.refraction).coerceAtLeast(0.5f))
                    val bend = RenderEffect.createRuntimeShaderEffect(shader, "content")
                    // The lens is clear unless frosted.
                    val blur = (10.dp.toPx() * look.blur * (lens?.frost ?: 1f)).coerceAtLeast(least.toPx())
                    renderEffect =
                        (if (blur > 0.5f) RenderEffect.createChainEffect(bend, RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP)) else bend)
                            .asComposeRenderEffect()
                }
                .drawBehind {
                    backdrop.frame
                    drawRect(tint.copy(alpha = 1f))
                    translate(backdrop.origin.x - origin.x, backdrop.origin.y - origin.y) {
                        drawLayer(backdrop.layer)
                    }
                }
        )
        Box(
            Modifier.matchParentSize()
                .background(tint.copy(alpha = (tint.alpha * look.frost).coerceIn(0f, 1f)), shape)
                .background(look.wash(), shape)
                .drawWithCache {
                    val outline = shape.createOutline(size, layoutDirection, this)
                    val rim = Brush.verticalGradient(0f to look.rim(0.5f), 0.5f to look.rim(0.1f), 1f to look.rim(0.34f))
                    val stroke = Stroke(width = 0.8.dp.toPx())
                    onDrawBehind { drawOutline(outline, rim, style = stroke) }
                }
        )
        content()
    }
}

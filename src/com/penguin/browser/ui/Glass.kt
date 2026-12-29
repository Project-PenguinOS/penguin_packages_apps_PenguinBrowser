/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.penguin.browser.ui

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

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

/** Glass over [backdrop]. */
@Composable
fun Glass(
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
    radius: Dp = 24.dp,
    blur: Dp = 14.dp,
    tint: Color,
    content: @Composable BoxScope.() -> Unit = {},
) {
    val density = LocalDensity.current
    val shape = RoundedCornerShape(radius)
    var origin by remember { mutableStateOf(Offset.Zero) }
    val lens = remember { RuntimeShader(LENS) }
    Box(modifier.onGloballyPositioned { origin = it.positionInRoot() }) {
        Box(
            Modifier.matchParentSize()
                .graphicsLayer {
                    clip = true
                    this.shape = shape
                    val r = with(density) { radius.toPx() }.coerceAtMost(size.minDimension / 2f)
                    lens.setFloatUniform("size", size.width, size.height)
                    lens.setFloatUniform("radius", r)
                    lens.setFloatUniform("depth", with(density) { 16.dp.toPx() })
                    val b = with(density) { blur.toPx() }
                    renderEffect =
                        RenderEffect.createChainEffect(
                                RenderEffect.createRuntimeShaderEffect(lens, "content"),
                                RenderEffect.createBlurEffect(b, b, Shader.TileMode.CLAMP),
                            )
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
                .background(tint, shape)
                .drawWithCache {
                    val outline = shape.createOutline(size, layoutDirection, this)
                    val rim =
                        Brush.verticalGradient(
                            0f to Color.White.copy(alpha = 0.5f),
                            0.5f to Color.White.copy(alpha = 0.1f),
                            1f to Color.White.copy(alpha = 0.34f),
                        )
                    val stroke = Stroke(width = 0.8.dp.toPx())
                    onDrawBehind { drawOutline(outline, rim, style = stroke) }
                }
        )
        content()
    }
}

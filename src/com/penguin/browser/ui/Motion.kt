/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.penguin.browser.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

fun mix(a: Float, b: Float, p: Float) = a + (b - a) * p

fun GraphicsLayerScope.soften(r: Float) {
    renderEffect = if (r > 0.5f) BlurEffect(r, r) else null
}

/** The page's way between the full screen (1) and its tile in the grid (0). */
class Flight(start: Float) {
    val open = Animatable(start, visibilityThreshold = 0.003f)
    val tiles = HashMap<Any, Rect>()
    var tile by mutableStateOf<Rect?>(null)

    val moving get() = open.value > 0f && open.value < 1f

    suspend fun go(to: Float) = open.animateTo(to, spring(1f, 270f, 0.003f))

    /** [left], [top] and [right] are what bars take around the page. */
    fun GraphicsLayerScope.page(top: Float, left: Float, right: Float) {
        val p = open.value.coerceIn(0f, 1f)
        if (p == 1f) return
        if (p == 0f) { alpha = 0f; return }
        val to = tile ?: Rect(size.width * 0.22f, size.height * 0.25f, size.width * 0.78f, size.height * 0.75f)
        if (tile == null) alpha = (p * 2.5f).coerceAtMost(1f)
        val wide = size.width - left - right
        val s = mix(to.width / wide, 1f, p)
        val cut = mix(top, 0f, p)
        val near = mix(left, 0f, p)
        val end = mix(top + to.height * wide / to.width, size.height, p).coerceAtMost(size.height)
        transformOrigin = TransformOrigin(0f, 0f)
        scaleX = s
        scaleY = s
        translationX = mix(to.left, 0f, p) - near * s
        translationY = mix(to.top, 0f, p) - cut * s
        clip = true
        shape = Cut(near, mix(size.width - right, size.width, p), cut, end, mix(24.dp.toPx(), 48.dp.toPx(), p) / s)
    }

    fun GraphicsLayerScope.behind() {
        if (!moving) return
        val p = (open.value * 2.4f).coerceIn(0f, 1f)
        soften(p * 12.dp.toPx())
        alpha = 1f - p * 0.35f
    }
}

private class Cut(val left: Float, val right: Float, val top: Float, val bottom: Float, val r: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density) =
        Outline.Rounded(RoundRect(left, top, right, bottom, CornerRadius(r)))
}

/** A menu that grows out of a round button at the top of the screen. */
@Composable
fun BoxScope.Popover(on: Boolean, backdrop: Backdrop, end: Boolean, inset: Dp, top: Dp, width: Dp, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val grow = remember { Animatable(0f) }
    LaunchedEffect(on) { if (on) grow.animateTo(1f, spring(0.76f, 380f)) else grow.animateTo(0f, spring(1f, 700f, 0.01f)) }
    val seen by remember(on) { derivedStateOf { on || grow.value > 0f } }
    androidx.activity.compose.BackHandler(on, close)
    if (!seen) return
    var tall by remember { mutableIntStateOf(0) }
    val side = if (end) Alignment.TopEnd else Alignment.TopStart
    if (on) Box(Modifier.fillMaxSize().clickable(null, null, onClick = close))
    Glass(
        backdrop,
        Modifier.align(side).padding(top = top, start = if (end) 0.dp else inset, end = if (end) inset else 0.dp).layout { m, _ ->
            val g = grow.value.coerceAtLeast(0f)
            val b = 46.dp.toPx()
            val p = m.measure(Constraints.fixed(mix(b, width.toPx(), g).roundToInt(), mix(b, tall.toFloat().coerceAtLeast(b), g).roundToInt()))
            layout(p.width, p.height) { p.place(0, 0) }
        },
        30.dp, tint = LocalInk.current.card.copy(alpha = 0.84f),
    ) {
        Box(Modifier.matchParentSize().clip(RoundedCornerShape(30.dp))) {
            Column(
                Modifier.align(side).wrapContentSize(side, unbounded = true).width(width).heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.62f).dp).onSizeChanged { tall = it.height }
                    .graphicsLayer {
                        val g = grow.value.coerceIn(0f, 1f)
                        alpha = ((g - 0.25f) / 0.5f).coerceIn(0f, 1f)
                        soften((1 - g) * 14.dp.toPx())
                        scaleX = mix(0.6f, 1f, g)
                        scaleY = scaleX
                        transformOrigin = TransformOrigin(if (end) 1f else 0f, 0f)
                    }
                    .verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
                content = content,
            )
        }
    }
}

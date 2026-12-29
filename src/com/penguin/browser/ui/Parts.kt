/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.penguin.browser.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class Ink(val dark: Boolean, val text: Color, val faint: Color, val ground: Color, val card: Color, val glass: Color, val accent: Color)

val DayInk = Ink(false, Color(0xFF12262C), Color(0xFF5C777D), Color(0xFFEAF5F4), Color(0xFFFFFFFF), Color(0xFFF4FBFA).copy(alpha = 0.68f), Color(0xFF12808C))
val NightInk = Ink(true, Color(0xFFE6F1F1), Color(0xFF8FA9AD), Color(0xFF0D1719), Color(0xFF1B2A2D), Color(0xFF1C2C30).copy(alpha = 0.66f), Color(0xFF66D3D3))
val DuskInk = Ink(true, Color(0xFFEDEBFA), Color(0xFFA5A0C6), Color(0xFF15132A), Color(0xFF252142), Color(0xFF241F45).copy(alpha = 0.7f), Color(0xFFB3A4FF))

val LocalInk = staticCompositionLocalOf { DayInk }

val profileColors = listOf(Color(0xFF12808C), Color(0xFFE8763A), Color(0xFF6C5CE0), Color(0xFF2E9E5B), Color(0xFFD1467A), Color(0xFFB58A1B))

@Composable
fun T(
    text: String, modifier: Modifier = Modifier, size: TextUnit = 16.sp, color: Color = LocalInk.current.text,
    weight: FontWeight = FontWeight.Normal, lines: Int = 1, align: TextAlign = TextAlign.Start,
) = BasicText(text, modifier, TextStyle(color = color, fontSize = size, fontWeight = weight, textAlign = align), maxLines = lines, overflow = TextOverflow.Ellipsis)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.press(label: String? = null, long: (() -> Unit)? = null, enabled: Boolean = true, tap: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val down by source.collectIsPressedAsState()
    val over by source.collectIsHoveredAsState()
    val focused by source.collectIsFocusedAsState()
    return this
        .drawWithContent { drawContent(); if (down || focused) drawRect(Color.Gray.copy(alpha = 0.16f)) else if (over) drawRect(Color.Gray.copy(alpha = 0.09f)) }
        .combinedClickable(source, null, enabled, onClickLabel = null, role = Role.Button, onLongClick = long, onClick = tap)
        .then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier)
}

@Composable
fun Card(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(LocalInk.current.card.copy(alpha = 0.86f)), content = content)

@Composable
fun Line(
    title: String, glyph: Glyph? = null, detail: String? = null, value: String? = null, danger: Boolean = false,
    long: (() -> Unit)? = null, trailing: (@Composable () -> Unit)? = null, tap: (() -> Unit)? = null,
) {
    val ink = LocalInk.current
    val color = if (danger) Color(0xFFE0533D) else ink.text
    Row(
        Modifier.fillMaxWidth().then(if (tap != null) Modifier.press(long = long, tap = tap) else Modifier).heightIn(min = 54.dp).padding(horizontal = 16.dp, vertical = 9.dp),
        Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
    ) {
        if (glyph != null) Icon(glyph, 23.dp, if (danger) color else ink.accent)
        Column(Modifier.weight(1f)) {
            T(title, color = color, lines = 2)
            if (detail != null) T(detail, size = 13.sp, color = ink.faint, lines = 2)
        }
        if (value != null) T(value, size = 15.sp, color = ink.faint)
        trailing?.invoke()
    }
}

@Composable
fun Switch(title: String, on: Boolean, glyph: Glyph? = null, detail: String? = null, set: (Boolean) -> Unit) =
    Line(title, glyph, detail, trailing = { Knob(on) }) { set(!on) }

@Composable
fun Knob(on: Boolean) {
    val ink = LocalInk.current
    val track by animateColorAsState(if (on) ink.accent else ink.faint.copy(alpha = 0.35f))
    val x by animateDpAsState(if (on) 21.dp else 3.dp)
    Box(Modifier.size(46.dp, 28.dp).clip(CircleShape).background(track)) {
        Box(Modifier.offset(x, 3.dp).size(22.dp).background(Color.White, CircleShape))
    }
}

@Composable
fun <X> Choice(title: String, options: List<Pair<X, String>>, now: X, set: (X) -> Unit) {
    val ink = LocalInk.current
    Column(Modifier.padding(16.dp, 11.dp)) {
        T(title)
        Row(Modifier.padding(top = 9.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(7.dp)) {
            options.forEach { (v, name) -> Chip(name, v == now) { set(v) } }
        }
    }
}

@Composable
fun Chip(name: String, on: Boolean = false, glyph: Glyph? = null, long: (() -> Unit)? = null, tap: () -> Unit) {
    val ink = LocalInk.current
    val front = if (on) (if (ink.dark) Color(0xFF0B1C20) else Color.White) else ink.text
    Row(
        Modifier.clip(CircleShape).background(if (on) ink.accent else ink.faint.copy(alpha = 0.16f)).press(long = long, tap = tap).padding(14.dp, 9.dp),
        Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
    ) {
        if (glyph != null) Icon(glyph, 17.dp, front)
        T(name, size = 14.sp, color = front, weight = FontWeight.Medium)
    }
}

@Composable
fun Heading(text: String, action: String? = null, tap: () -> Unit = {}) =
    Row(Modifier.fillMaxWidth().padding(6.dp, 20.dp, 6.dp, 9.dp), verticalAlignment = Alignment.CenterVertically) {
        T(text, Modifier.weight(1f), 15.sp, LocalInk.current.faint, FontWeight.SemiBold)
        if (action != null) T(action, Modifier.press(tap = tap), 15.sp, LocalInk.current.accent, FontWeight.SemiBold)
    }

@Composable
fun Field(value: String, hint: String, modifier: Modifier = Modifier, lines: Boolean = false, set: (String) -> Unit) {
    val ink = LocalInk.current
    Box(modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(ink.faint.copy(alpha = 0.14f)).padding(16.dp, 13.dp)) {
        if (value.isEmpty()) T(hint, color = ink.faint)
        BasicTextField(value, set, Modifier.fillMaxWidth(), textStyle = TextStyle(color = ink.text, fontSize = 16.sp), singleLine = !lines, cursorBrush = SolidColor(ink.accent))
    }
}

@Composable
fun Button(text: String, modifier: Modifier = Modifier, main: Boolean = true, tap: () -> Unit) {
    val ink = LocalInk.current
    Box(
        modifier.clip(CircleShape).background(if (main) ink.accent else ink.faint.copy(alpha = 0.18f)).press(tap = tap).padding(22.dp, 13.dp),
        Alignment.Center,
    ) { T(text, color = if (main) (if (ink.dark) Color(0xFF0B1C20) else Color.White) else ink.text, weight = FontWeight.SemiBold) }
}

@Composable
fun Round(glyph: Glyph, label: String, size: Dp = 46.dp, enabled: Boolean = true, long: (() -> Unit)? = null, tap: () -> Unit) {
    val ink = LocalInk.current
    val source = remember { MutableInteractionSource() }
    val down by source.collectIsPressedAsState()
    val over by source.collectIsHoveredAsState()
    val glow by animateFloatAsState(if (down) 1f else 0f, if (down) spring(0.7f, 1400f) else spring(0.6f, 260f))
    Box(
        Modifier.size(size).graphicsLayer { scaleX = 1f + glow * 0.14f; scaleY = scaleX }.clip(CircleShape)
            .drawWithContent { if (over && enabled) drawRect(Color.Gray.copy(alpha = 0.14f)); drawContent(); if (glow > 0.01f) drawRect(Color.White.copy(alpha = (glow * 0.34f).coerceIn(0f, 1f))) }
            .combinedClickable(source, null, enabled, role = Role.Button, onLongClick = long, onClick = tap).semantics { contentDescription = label },
        Alignment.Center,
    ) {
        Icon(glyph, 23.dp, if (enabled) ink.text else ink.faint.copy(alpha = 0.4f))
    }
}

/** A row of choices in one pill, with the chosen one raised. */
@Composable
fun Segments(glyphs: List<Pair<Glyph, String>>, now: Int, modifier: Modifier = Modifier, set: (Int) -> Unit) {
    val ink = LocalInk.current
    val quick by animateFloatAsState(now.toFloat(), spring(0.9f, 700f))
    val slow by animateFloatAsState(now.toFloat(), spring(0.9f, 300f))
    Row(modifier.fillMaxWidth().clip(CircleShape).background(ink.faint.copy(alpha = 0.16f)).padding(4.dp).drawBehind {
        val w = size.width / glyphs.size
        drawRoundRect(ink.accent, Offset(minOf(quick, slow) * w, 0f), Size((kotlin.math.abs(quick - slow) + 1) * w, size.height), CornerRadius(size.height / 2))
    }) {
        glyphs.forEachIndexed { i, (g, name) ->
            Box(Modifier.weight(1f).clip(CircleShape).press(name) { set(i) }.padding(vertical = 9.dp), Alignment.Center) {
                Icon(g, 23.dp, if (i == now) (if (ink.dark) Color(0xFF0B1C20) else Color.White) else ink.text)
            }
        }
    }
}

/** A site's own icon on a tile, or its first letter. */
@Composable
fun SiteTile(host: String, icon: android.graphics.Bitmap?, size: Dp) {
    val color = profileColors[Math.floorMod(host.hashCode(), profileColors.size)]
    Box(Modifier.size(size).clip(RoundedCornerShape(size * 0.34f)).background(if (icon != null) LocalInk.current.card else color), Alignment.Center) {
        if (icon != null) androidx.compose.foundation.Image(icon.asImageBitmap(), null, Modifier.size(size * 0.56f))
        else T(host.take(1).uppercase(), size = (size.value * 0.43f).sp, color = Color.White, weight = FontWeight.Bold)
    }
}

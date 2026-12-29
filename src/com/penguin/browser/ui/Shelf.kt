/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.penguin.browser.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.penguin.browser.core.Browser
import com.penguin.browser.core.Sheet

/** A glass panel over the side of a wide window: the groups with their tabs, and what was saved. */
@Composable
fun Shelf(b: Browser, desk: Desk, backdrop: Backdrop, top: Dp, bottom: Dp) {
    androidx.activity.compose.BackHandler(b.shelf) { b.shelf = false }
    if (b.shelf) Box(Modifier.fillMaxSize().clickable(null, null) { b.shelf = false })
    AnimatedVisibility(b.shelf, enter = slideInHorizontally(spring(0.9f, 400f)) { -it }, exit = slideOutHorizontally(spring(1f, 700f)) { -it }) {
        val ink = LocalInk.current
        // The library's part that is open, or null for the list of everything.
        var part by remember { mutableStateOf<Int?>(null) }
        var spread by remember { mutableStateOf(false) }
        val from = remember { b.active to b.active?.url }
        LaunchedEffect(b.active, b.active?.url) { if (b.active !== from.first || b.active?.url != from.second) b.shelf = false }
        val sheet = { s: Sheet -> b.shelf = false; desk.spot = null; b.sheet = s }
        Box(Modifier.padding(8.dp, top + 2.dp, 8.dp, maxOf(bottom, 8.dp)).width(336.dp).fillMaxHeight().clickable(null, null) {}) {
            Glass(backdrop, Modifier.fillMaxSize(), 28.dp, tint = ink.ground.copy(alpha = 0.86f), least = 24.dp) {
                Column(Modifier.fillMaxSize().padding(horizontal = 10.dp)) {
                    Row(Modifier.fillMaxWidth().height(58.dp), verticalAlignment = Alignment.CenterVertically) {
                        val now = part
                        if (now != null) Round(Glyph.BACK, "Back") { part = null }
                        T(if (now != null) startParts[now + 1].second else "", Modifier.weight(1f).padding(start = 4.dp), 19.sp, weight = FontWeight.Bold)
                        if (now == null && !b.private) Round(Glyph.ADD, "New group") { b.shelf = false; b.openGroup(b.addGroup("Group ${b.groups.size + 1}")) }
                        Round(Glyph.SIDE, "Close") { b.shelf = false }
                    }
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 14.dp)) {
                        val now = part
                        if (now != null) { LibrarySheet(b, now); return@Column }
                        b.places.forEach { g ->
                            val on = g.id == b.group
                            var at by remember { mutableStateOf(Rect.Zero) }
                            Item(
                                if (g.id == Browser.PRIVATE) Glyph.MASK else Glyph.TABS, g.name, "${b.tabs.count { it.group == g.id }}", on, if (on && spread) 90f else 0f,
                                Modifier.onGloballyPositioned { at = it.boundsInRoot() },
                                { if (on) b.place = Offset(at.right, at.top) },
                            ) { if (on) spread = !spread else b.openGroup(g.id) }
                            if (on && spread) b.shown.forEach { t ->
                                Row(
                                    Modifier.padding(start = 16.dp).fillMaxWidth().height(42.dp).clip(RoundedCornerShape(13.dp)).then(if (t === b.active) Modifier.background(ink.text.copy(alpha = 0.08f)) else Modifier)
                                        .press(t.name) { b.shelf = false; b.select(t) }.padding(horizontal = 12.dp),
                                    Arrangement.spacedBy(11.dp), Alignment.CenterVertically,
                                ) { Mark(b, t, 18.dp); T(t.name, Modifier.weight(1f), 14.sp) }
                            }
                        }
                        Heading("Saved")
                        listOf(1, 2, 3).forEach { i -> Item(startParts[i].first, startParts[i].second) { part = i - 1 } }
                        Item(Glyph.DOWNLOAD, "Downloads") { sheet(Sheet.DOWNLOADS) }
                        Heading("Browser")
                        if (!b.prefs.aside) Item(Glyph.SIDE, "Tabs down the side") { b.shelf = false; b.prefs.aside = true }
                        Item(Glyph.HIDE, "Auto-hide", TUCKS.first { it.first == b.prefs.tuck }.second) { b.nextTuck() }
                        Item(Glyph.PERSON, "Profiles", b.prefs.profiles.firstOrNull { it.id == b.profile }?.name) { sheet(Sheet.PROFILES) }
                        Item(Glyph.GEAR, "Settings") { sheet(Sheet.SETTINGS) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Item(glyph: Glyph, name: String, value: String? = null, on: Boolean = false, turned: Float = 0f, modifier: Modifier = Modifier, long: (() -> Unit)? = null, tap: () -> Unit) {
    val ink = LocalInk.current
    Row(
        modifier.fillMaxWidth().height(50.dp).clip(RoundedCornerShape(25.dp)).then(if (on) Modifier.background(ink.text.copy(alpha = 0.1f)) else Modifier).press(name, long, tap = tap).padding(horizontal = 14.dp),
        Arrangement.spacedBy(13.dp), Alignment.CenterVertically,
    ) {
        Icon(glyph, 23.dp, ink.accent)
        T(name, Modifier.weight(1f), 16.sp, weight = if (on) FontWeight.SemiBold else FontWeight.Normal)
        if (value != null) T(value, size = 14.sp, color = ink.faint)
        Icon(Glyph.FORWARD, 14.dp, ink.faint, Modifier.rotate(turned))
    }
}

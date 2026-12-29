/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.penguin.browser.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.zIndex
import com.penguin.browser.core.*
import kotlinx.coroutines.launch

@Composable
private fun Segment(name: String, on: Boolean, spot: (Float, Float) -> Unit, long: (() -> Unit)? = null, tap: () -> Unit) {
    val ink = LocalInk.current
    Box((if (on) Modifier.onGloballyPositioned { spot(it.positionInParent().x, it.positionInParent().x + it.size.width) } else Modifier).height(42.dp).clip(CircleShape).press(long = long, tap = tap).padding(horizontal = 20.dp), Alignment.Center) {
        T(name, size = 15.sp, color = if (on) ink.text else ink.faint, weight = FontWeight.SemiBold)
    }
}

private enum class Ask { NEW_GROUP, RENAME, MOVE }

@Composable
fun TabGrid(b: Browser, top: Dp, nav: Dp, bottom: Dp, flight: Flight) {
    val ink = LocalInk.current
    var find by remember { mutableStateOf("") }
    var held by remember { mutableStateOf<Tab?>(null) }
    val scope = rememberCoroutineScope()
    var more by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf<Ask?>(null) }
    var name by remember { mutableStateOf("") }
    var dragging by remember { mutableStateOf<Tab?>(null) }
    var offset by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    val state = rememberLazyGridState((b.shown.indexOf(b.active) - 2).coerceAtLeast(0))
    val locked = b.private && !b.unlocked && b.prefs.lockPrivate
    var searching by remember { mutableStateOf(false) }
    var filtering by remember { mutableStateOf(false) }
    var topic by remember(b.group) { mutableStateOf<Topic?>(null) }
    val topics = b.shown.filter { !it.start }.groupBy { Topic.of(it) }.filter { (t, l) -> t != null && l.size > 1 }
    val backdrop = rememberBackdrop()
    androidx.activity.compose.BackHandler(searching) { searching = false; find = "" }
    val away by animateFloatAsState(if (searching) 1f else 0f, spring(1f, 270f))
    val haze by animateFloatAsState(if (searching && find.isEmpty()) 1f else 0f, spring(1f, 270f))
    val list = b.shown.filter { topic == null || Topic.of(it) == topic }.filter { find.isEmpty() || it.title.contains(find, true) || it.url.contains(find, true) }

    val segments: @Composable (Modifier) -> Unit = { m ->
            Glass(backdrop, m, 26.dp, tint = ink.glass) {
                val l = remember { Animatable(0f) }; val l2 = remember { Animatable(0f) }; val r = remember { Animatable(0f) }; val r2 = remember { Animatable(0f) }
                val spot = { x: Float, y: Float ->
                    if (l.targetValue != x || r.targetValue != y) scope.launch {
                        if (r.value == 0f) { l.snapTo(x); l2.snapTo(x); r.snapTo(y); r2.snapTo(y) }
                        else { launch { l.animateTo(x, spring(0.9f, 700f)) }; launch { r.animateTo(y, spring(0.9f, 700f)) }; launch { l2.animateTo(x, spring(0.9f, 320f)) }; launch { r2.animateTo(y, spring(0.9f, 320f)) } }
                    }
                }
                val groups = b.groups.filter { it.profile == if (b.private) "Default" else b.profile }
                Row(Modifier.fillMaxSize().clip(CircleShape).horizontalScroll(rememberScrollState()).padding(5.dp).drawBehind { if (r.value > 0f) drawRoundRect(ink.card, Offset(minOf(l.value, l2.value), 0f), Size(maxOf(r.value, r2.value) - minOf(l.value, l2.value), size.height), CornerRadius(size.height / 2)) }, if (groups.size > 1) Arrangement.Start else Arrangement.SpaceEvenly, Alignment.CenterVertically) {
                    Segment("Private", b.private, spot) { b.openGroup(Browser.PRIVATE) }
                    groups.forEach { g ->
                        val n = b.tabs.count { it.group == g.id }
                        Segment(if (groups.size == 1) "$n ${if (n == 1) "tab" else "tabs"}" else "${g.name} $n", g.id == b.group, spot, { b.openGroup(g.id); name = g.name; ask = Ask.RENAME }) { b.openGroup(g.id) }
                    }
                }
            }
    }
    val finish: @Composable (Dp) -> Unit = { size ->
            Box(Modifier.size(size).clip(CircleShape).background(ink.accent).press("Done") { if (!locked) b.grid = false }, Alignment.Center) { Icon(Glyph.CHECK, 26.dp, if (ink.dark) Color(0xFF0B1C20) else Color.White) }
    }

    Box(Modifier.fillMaxSize().background(ink.ground).then(if (b.wide) Modifier.background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(ink.accent.copy(alpha = 0.26f), ink.accent.copy(alpha = 0.05f)))) else Modifier).clickable(null, null) {}) {
        if (locked) {
            Column(Modifier.align(Alignment.Center).padding(30.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Glyph.LOCK, 54.dp, ink.accent)
                T("Private tabs are locked", Modifier.padding(0.dp, 16.dp), 21.sp, weight = FontWeight.Bold)
                Button("Unlock") { b.unlockHere() }
            }
        } else {
            LazyVerticalGrid(
                GridCells.Adaptive(if (b.wide) 268.dp else 150.dp), Modifier.fillMaxSize().backdropSource(backdrop).graphicsLayer { soften(haze * 11.dp.toPx()); alpha = 1f - haze * 0.45f }, state,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(14.dp, top + 70.dp, 14.dp, nav + if (b.wide) 24.dp else 110.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                items(list, { it.id }) { t ->
                    val lift = dragging === t
                    Column(
                        (if (lift) Modifier.zIndex(1f).graphicsLayer { translationX = offset.x; translationY = offset.y; scaleX = 1.05f; scaleY = 1.05f } else Modifier.animateItem())
                            .pointerInput(t) {
                                var moved = false
                                detectDragGesturesAfterLongPress(
                                    onDragStart = {
                                        dragging = t; offset = androidx.compose.ui.geometry.Offset.Zero; moved = false
                                        scope.launch { kotlinx.coroutines.delay(220); if (dragging === t && !moved) held = t }
                                    },
                                    onDragEnd = { if (!moved) held = t; dragging = null; b.save() },
                                    onDragCancel = { dragging = null },
                                ) { change, d ->
                                    change.consume()
                                    offset += d
                                    if (!moved && offset.getDistance() > 14.dp.toPx()) { moved = true; held = null }
                                    val me = state.layoutInfo.visibleItemsInfo.firstOrNull { it.key == t.id } ?: return@detectDragGesturesAfterLongPress
                                    val x = me.offset.x + me.size.width / 2 + offset.x
                                    val y = me.offset.y + me.size.height / 2 + offset.y
                                    val over = state.layoutInfo.visibleItemsInfo.firstOrNull { it.key != t.id && x > it.offset.x && x < it.offset.x + it.size.width && y > it.offset.y && y < it.offset.y + it.size.height }
                                    val to = over?.let { o -> list.firstOrNull { it.id == o.key } }
                                    if (to != null && to.pinned == t.pinned) {
                                        offset += androidx.compose.ui.geometry.Offset((me.offset.x - over.offset.x).toFloat(), (me.offset.y - over.offset.y).toFloat())
                                        b.move(t, to)
                                    }
                                }
                            },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        DisposableEffect(t.id) { onDispose { flight.tiles.remove(t.id) } }
                        Box(
                            Modifier.fillMaxWidth().aspectRatio(if (b.wide) 1.65f else 0.72f).onGloballyPositioned { flight.tiles[t.id] = Rect(it.positionInRoot(), it.size.toSize()) }
                                .graphicsLayer { alpha = if (t === b.active && flight.moving) 0f else 1f }.clip(RoundedCornerShape(24.dp)).background(ink.card)
                                .border(if (t === b.active) 2.5.dp else 0.5.dp, if (t === b.active) ink.accent else ink.faint.copy(alpha = 0.3f), RoundedCornerShape(24.dp))
                                .press("Open ${t.name}") { if (dragging == null && held == null) { b.select(t); b.grid = false } }
                        ) {
                            val thumb = t.thumb
                            if (t.start) Floe(Modifier.align(Alignment.Center).size(110.dp, 70.dp))
                            else if (thumb != null) Image(thumb.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter)
                            else T(Address.host(t.url), Modifier.align(Alignment.Center).padding(10.dp), color = ink.faint)
                            Box(Modifier.align(Alignment.TopEnd).padding(7.dp).size(32.dp).clip(CircleShape).background(ink.ground.copy(alpha = 0.85f)).press("Close ${t.name}") { b.close(t) }, Alignment.Center) { Icon(Glyph.CLOSE, 17.dp, ink.text) }
                            if (t.pinned) Box(Modifier.align(Alignment.TopStart).padding(7.dp).size(32.dp).clip(CircleShape).background(ink.accent), Alignment.Center) { Icon(Glyph.PIN, 17.dp, ink.card) }
                        }
                        Row(Modifier.padding(6.dp, 7.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                            (t.icon ?: b.icons[Address.host(t.url)])?.let { Image(it.asImageBitmap(), null, Modifier.size(15.dp)) }
                            T(t.name, size = 13.sp, weight = FontWeight.Medium)
                        }
                    }
                }
            }
            Box(Modifier.fillMaxWidth().height(top + 26.dp).background(androidx.compose.ui.graphics.Brush.verticalGradient(0f to ink.ground.copy(alpha = 0.92f), 0.55f to ink.ground.copy(alpha = 0.7f), 1f to Color.Transparent)))
            if (b.wide) Row(Modifier.fillMaxWidth().graphicsLayer { translationY = -away * (top + 70.dp).toPx() }.padding(14.dp, top + 6.dp, 14.dp, 0.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.width(170.dp), Arrangement.spacedBy(9.dp)) {
                    Glass(backdrop, Modifier.size(46.dp), 23.dp, tint = ink.glass) { Round(Glyph.MENU, "Tab tools") { more = true } }
                    if (topics.isNotEmpty()) Glass(backdrop, Modifier.size(46.dp), 23.dp, tint = ink.glass) { Round(Glyph.FILTER, "Filter tabs") { filtering = true } }
                }
                Row(Modifier.weight(1f), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
                    segments(Modifier.weight(1f, false).widthIn(max = 540.dp).height(48.dp))
                    topic?.let { t -> Chip(t.label, true, Glyph.CLOSE) { topic = null } }
                }
                Row(Modifier.width(170.dp), Arrangement.spacedBy(9.dp, Alignment.End)) {
                    Glass(backdrop, Modifier.height(46.dp), 23.dp, tint = ink.glass) { Row { Round(Glyph.ADD, "New tab", long = { more = true }) { b.newTab(null); b.grid = false }; Round(Glyph.FIND, "Search tabs") { searching = true } } }
                    finish(46.dp)
                }
            }
            else Row(Modifier.fillMaxWidth().graphicsLayer { translationY = -away * (top + 70.dp).toPx() }.padding(14.dp, top + 8.dp, 14.dp, 0.dp), Arrangement.spacedBy(9.dp), Alignment.CenterVertically) {
                Glass(backdrop, Modifier.size(46.dp), 23.dp, tint = ink.glass) { Round(Glyph.FIND, "Search tabs") { searching = true } }
                if (topics.isNotEmpty()) Glass(backdrop, Modifier.size(46.dp), 23.dp, tint = ink.glass) { Round(Glyph.FILTER, "Filter tabs") { filtering = true } }
                topic?.let { t -> Chip(t.label, true, Glyph.CLOSE) { topic = null } }
                Spacer(Modifier.weight(1f))
                Glass(backdrop, Modifier.size(46.dp), 23.dp, tint = ink.glass) { Round(Glyph.MENU, "Tab tools") { more = true } }
            }
        }
        if (!b.wide || locked) Row(Modifier.align(Alignment.BottomCenter).widthIn(max = 640.dp).fillMaxWidth().graphicsLayer { translationY = away * (nav + 80.dp).toPx() }.padding(14.dp, 0.dp, 14.dp, nav + 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Glass(backdrop, Modifier.size(52.dp), 26.dp, tint = ink.glass) { Round(Glyph.ADD, "New tab", 52.dp, enabled = !locked, long = { more = true }) { b.newTab(null); b.grid = false } }
            segments(Modifier.weight(1f).height(52.dp))
            finish(52.dp)
        }
        AnimatedVisibility(searching, Modifier.align(Alignment.BottomCenter), enter = slideInVertically(spring(1f, 270f)) { it } + fadeIn(tween(120)), exit = slideOutVertically(spring(1f, 420f)) { it } + fadeOut(tween(160))) {
            val focus = remember { androidx.compose.ui.focus.FocusRequester() }
            LaunchedEffect(Unit) { focus.requestFocus() }
            Row(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(14.dp, 0.dp, 14.dp, bottom + 10.dp), Arrangement.spacedBy(9.dp)) {
                Glass(backdrop, Modifier.weight(1f).height(54.dp), 27.dp, tint = ink.card.copy(alpha = 0.6f)) {
                Row(Modifier.fillMaxSize().padding(start = 18.dp, end = 5.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    Icon(Glyph.FIND, 21.dp, ink.accent)
                    Box(Modifier.weight(1f)) {
                        if (find.isEmpty()) T("Find a tab", color = ink.faint)
                        androidx.compose.foundation.text.BasicTextField(find, { find = it }, Modifier.fillMaxWidth().focusRequester(focus), singleLine = true,
                            textStyle = androidx.compose.ui.text.TextStyle(color = ink.text, fontSize = 16.sp), cursorBrush = androidx.compose.ui.graphics.SolidColor(ink.accent))
                    }
                }
                }
                Glass(backdrop, Modifier.size(54.dp), 27.dp, tint = ink.card.copy(alpha = 0.6f)) { Round(Glyph.CLOSE, "Stop searching", 54.dp) { searching = false; find = "" } }
            }
        }
        if (!locked) Popover(filtering, backdrop, false, 69.dp, top + 8.dp, 262.dp, { filtering = false }) {
            T("Show only", Modifier.padding(20.dp, 8.dp), 14.sp, ink.faint)
            topics.forEach { (t, l) -> Line(t!!.label, value = "${l.size}") { topic = t; filtering = false } }
            Line("Make a group from each", Glyph.TABS) {
                val sets = topics.map { (t, l) -> t!!.label to l }
                sets.forEach { (n, l) -> val g = b.groups.firstOrNull { it.name == n && it.profile == b.profile }?.id ?: b.addGroup(n); l.forEach { it.group = g } }
                filtering = false; topic = null; b.save()
                b.active?.let { b.group = it.group }
            }
        }

        held?.let { t ->
            Drawer({ held = null }, bottom) {
                T(t.name, Modifier.padding(6.dp, 4.dp, 6.dp, 12.dp), 18.sp, weight = FontWeight.Bold)
                Card {
                    Line(if (t.pinned) "Unpin" else "Pin", Glyph.PIN) { t.pinned = !t.pinned; held = null; b.save() }
                    if (!t.start) Line("Copy address", Glyph.COPY) { b.copy(Address.clean(t.url)); held = null }
                    if (!t.private) Line("Move to a group", Glyph.TABS) { ask = Ask.MOVE }
                    if (!t.start) Line("Share", Glyph.SHARE) { b.share(Address.clean(t.url), t.title); held = null }
                    Line("Close the others", Glyph.CLOSE) { b.select(t); b.shown.filter { it !== t && !it.pinned }.forEach(b::close); held = null }
                    Line("Close", Glyph.TRASH, danger = true) { b.close(t); held = null }
                }
            }
        }
        if (!locked) Popover(more, backdrop, !b.wide, 14.dp, top + 8.dp, 272.dp, { more = false }) {
                Line("New group", Glyph.ADD) { more = false; name = ""; ask = Ask.NEW_GROUP }
                if (!b.private) Line("Profiles", Glyph.PERSON, value = b.prefs.profiles.firstOrNull { it.id == b.profile }?.name) { more = false; b.sheet = Sheet.PROFILES }
                Line("Sort by site", Glyph.UP) { b.arrange(true); more = false }
                Line("Sort by title", Glyph.TEXT) { b.arrange(false); more = false }
                Line("Copy all addresses", Glyph.COPY) { b.copy(b.shown.filter { !it.start }.joinToString("\n") { Address.clean(it.url) }); more = false }
                Line("Close all ${b.shown.count { !it.pinned }}", Glyph.TRASH, danger = true) { b.closeAll(); more = false }
                if (!b.private && b.groups.count { it.profile == b.profile } > 1)
                    Line("Delete this group", Glyph.TRASH, danger = true) { more = false; b.question = Question("Delete this group?", "Its ${b.shown.size} tabs will be closed.", "Delete") { b.deleteGroup(b.group) } }
            if (b.closed.isNotEmpty() && !b.private) { T("Closed a moment ago", Modifier.padding(20.dp, 10.dp, 20.dp, 4.dp), 14.sp, ink.faint); b.closed.take(8).forEach { c -> Line(c.title, Glyph.HISTORY, Address.host(c.url)) { more = false; b.reopen(c) } } }
        }
        when (ask) {
            Ask.NEW_GROUP -> Drawer({ ask = null }, bottom) {
                Heading("New group"); Field(name, "Name") { name = it }
                Button("Create", Modifier.fillMaxWidth().padding(top = 14.dp)) { b.openGroup(b.addGroup(name)); ask = null }
            }
            Ask.RENAME -> Drawer({ ask = null }, bottom) {
                Heading("Rename group"); Field(name, "Name") { name = it }
                Button("Save", Modifier.fillMaxWidth().padding(top = 14.dp)) { b.renameGroup(b.group, name); ask = null }
            }
            Ask.MOVE -> Drawer({ ask = null }, bottom) {
                val t = held
                Card {
                    b.groups.filter { it.profile == b.profile && it.id != b.group }.forEach { g ->
                        Line(g.name, Glyph.TABS) { if (t != null) { t.group = g.id; if (b.active === t) { b.active = null; b.openGroup(b.group) } }; ask = null; held = null; b.save() }
                    }
                    Line("New group", Glyph.ADD) { if (t != null) { t.group = b.addGroup("Group ${b.groups.size + 1}"); b.active = null; b.openGroup(t.group) }; ask = null; held = null; b.save() }
                }
            }
            null -> {}
        }
    }
}

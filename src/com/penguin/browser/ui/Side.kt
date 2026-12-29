/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.penguin.browser.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.penguin.browser.core.Address
import com.penguin.browser.core.Browser
import com.penguin.browser.core.Prefs
import com.penguin.browser.core.Question
import com.penguin.browser.core.Sheet
import com.penguin.browser.core.Tab
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

const val SLIM = 68
private val WIDTHS = 208f..400f

/** The tabs and tools of a wide window, down its side. Its edge can be dragged; pushed in far enough it shows icons only. */
@Composable
fun SideBar(b: Browser, tab: Tab, desk: Desk, top: Dp, bottom: Dp, modifier: Modifier = Modifier, rail: Boolean = false, full: Boolean = false) {
    var pulled by remember { mutableStateOf<Float?>(null) }
    val now = (pulled ?: b.prefs.side.toFloat()).let { if (full && it < WIDTHS.start) 264f else it }
    val slim = rail || now < WIDTHS.start * 0.7f
    val hover = remember { MutableInteractionSource() }
    val over by hover.collectIsHoveredAsState()
    LaunchedEffect(over) { if (rail && over) { delay(280); desk.bring(true) } }
    Box(modifier.hoverable(hover).width((if (slim) SLIM.toFloat() else now.coerceIn(WIDTHS)).dp).fillMaxHeight()) {
        Column(Modifier.fillMaxSize().background(LocalInk.current.ground).clickable(null, null) {}.padding(top = top + 2.dp, bottom = maxOf(bottom, 8.dp))) {
            if (slim) Slim(b, tab, desk, rail) else Full(b, tab, desk, now)
        }
        Box(
            Modifier.align(Alignment.CenterEnd).width(12.dp).fillMaxHeight().pointerHoverIcon(PointerIcon(android.view.PointerIcon.TYPE_HORIZONTAL_DOUBLE_ARROW)).pointerInput(rail) {
                if (rail) detectHorizontalDragGestures { c, d -> c.consume(); if (d > 0) desk.bring(false) }
                else detectHorizontalDragGestures(
                    onDragStart = { pulled = b.prefs.side.toFloat() },
                    onDragCancel = { pulled = null },
                    onDragEnd = {
                        pulled?.let { b.prefs.side = if (it < WIDTHS.start * 0.7f) SLIM else it.coerceIn(WIDTHS).roundToInt() }
                        pulled = null
                    },
                ) { c, d -> c.consume(); pulled = (pulled ?: 0f) + d.toDp().value }
            }
        )
    }
}

/** The side bar over the page, when it is hidden or only a [rail]. A hidden one comes with a mouse at the edge of the window, or a tap or a pull on the handle there. */
@Composable
fun BoxScope.SidePeek(b: Browser, tab: Tab, desk: Desk, top: Dp, bottom: Dp, rail: Boolean) {
    val ink = LocalInk.current
    LaunchedEffect(b.active) { if (!desk.mouse) desk.peek = false }
    if (!desk.peek && !rail) {
        Box(Modifier.width(6.dp).fillMaxHeight().pointerInput(Unit) {
            awaitPointerEventScope { while (true) { val e = awaitPointerEvent(); if (e.type == PointerEventType.Enter && e.changes[0].type == PointerType.Mouse) desk.bring(true) } }
        })
        Box(
            Modifier.align(Alignment.CenterStart).size(28.dp, 150.dp).systemGestureExclusion()
                .pointerInput(Unit) { detectHorizontalDragGestures { c, d -> c.consume(); if (d > 0) desk.bring(false) } }
                .press("Show the tabs") { desk.bring(false) },
            Alignment.CenterStart,
        ) { Handle(Glyph.FORWARD, RoundedCornerShape(topEnd = 12.dp, bottomEnd = 12.dp), Modifier.size(20.dp, 72.dp)) }
    }
    AnimatedVisibility(desk.peek, enter = fadeIn(), exit = fadeOut()) { Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.16f)).clickable(null, null) { desk.peek = false }) }
    AnimatedVisibility(desk.peek, enter = slideInHorizontally(spring(0.9f, 420f)) { -it }, exit = slideOutHorizontally(spring(1f, 700f)) { -it }) {
        val shape = RoundedCornerShape(topEnd = 22.dp, bottomEnd = 22.dp)
        SideBar(
            b, tab, desk, top, bottom,
            Modifier.shadow(20.dp, shape).border(0.5.dp, ink.faint.copy(alpha = 0.25f), shape).pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent()
                        val c = e.changes[0]
                        if (e.type == PointerEventType.Exit && c.type == PointerType.Mouse && c.position.x >= size.width) desk.peek = false
                    }
                }
            },
            full = b.prefs.tuck == Prefs.SHRINK,
        )
    }
}

@Composable
private fun Stay(b: Browser) = Act(Glyph.SIDE, if (b.away) "Keep the tabs here" else "Hide the tabs") { if (b.away) b.tuck("") else b.hideBar() }

@Composable
private fun ColumnScope.Full(b: Browser, tab: Tab, desk: Desk, width: Float) {
    val ink = LocalInk.current
    val open = { r: Rect, s: Sheet -> desk.spot = Offset(r.center.x, r.bottom); b.sheet = s }
    Row(Modifier.fillMaxWidth().height(46.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Stay(b)
        Spacer(Modifier.weight(1f))
        Act(Glyph.BACK, "Back", tab.canBack || tab.reader != null || tab.parent in b.tabs, { open(it, Sheet.HISTORY_BACK) }) { b.back() }
        Act(Glyph.FORWARD, "Forward", tab.canForward, { open(it, Sheet.HISTORY_FORWARD) }) { b.forward() }
        if (tab.loading) Act(Glyph.CLOSE, "Stop") { tab.page?.stopLoading(); tab.loading = false }
        else Act(Glyph.RELOAD, "Reload", !tab.start) { b.reload() }
    }
    Row(
        Modifier.padding(10.dp, 2.dp).fillMaxWidth().height(42.dp).clip(RoundedCornerShape(14.dp)).background(ink.faint.copy(alpha = 0.14f)).drawBehind {
            if (tab.loading) drawRect(ink.accent.copy(alpha = 0.22f), size = Size(size.width * tab.progress.coerceIn(0.06f, 1f), size.height))
        }.padding(horizontal = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val safe = Address.safe(tab.url)
        if (tab.start) Box(Modifier.size(36.dp), Alignment.Center) { Icon(Glyph.FIND, 17.dp, ink.faint) }
        else Small(if (safe) Glyph.LOCK else Glyph.OPEN_LOCK, "About this site", if (safe) ink.faint else Color(0xFFE0533D)) { open(it, Sheet.PRIVACY) }
        Box(Modifier.weight(1f).fillMaxHeight().press("Address", long = { if (!tab.start) { b.copy(Address.clean(tab.url)); b.say("Address copied") } }) { b.editing = true }, Alignment.CenterStart) {
            T(if (tab.start) "Search or address" else b.site(tab.url), size = 14.sp, color = if (tab.start) ink.faint else ink.text)
        }
        if (tab.readable || tab.reader != null) Small(Glyph.READER, "Reader", if (tab.reader != null) ink.accent else ink.faint) { if (tab.reader != null) tab.reader = null else b.showReader(tab) }
        if (b.extensions.all.isNotEmpty()) Small(Glyph.PUZZLE, "Extensions", ink.faint) { open(it, Sheet.EXTENSIONS) }
        if (!tab.start) Small(Glyph.BOOKMARK, "Bookmark", ink.faint) { open(it, Sheet.BOOKMARK) }
    }

    AnimatedContent(b.group, Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp).turns(b), transitionSpec = { turn(b, initialState, targetState) }) { group ->
        val mine = b.tabs.filter { it.group == group }
        val state = rememberLazyListState()
        val lift = remember { Lift(b, state) }
        val rest = mine.filter { !it.pinned }
        LaunchedEffect(b.active, rest.size) {
            val i = rest.indexOf(b.active)
            val seen = state.layoutInfo.visibleItemsInfo.firstOrNull { it.key == b.active?.id }
            if (i >= 0 && (seen == null || seen.offset < 0 || seen.offset + seen.size > state.layoutInfo.viewportEndOffset)) state.animateScrollToItem(i + 1)
        }
        Column(Modifier.fillMaxSize()) {
            mine.filter { it.pinned }.chunked((width / 66).toInt().coerceIn(3, 5)).let { rows ->
                val across = rows.firstOrNull()?.size ?: 0
                rows.forEach { row ->
                    Row(Modifier.fillMaxWidth().padding(10.dp, 3.dp), Arrangement.spacedBy(6.dp)) {
                        row.forEach { t -> Pinned(b, t, Modifier.weight(1f).height(48.dp)) }
                        repeat(across - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
            val name = b.places.firstOrNull { it.id == group }?.name.orEmpty()
            var at by remember { mutableStateOf(Rect.Zero) }
            Row(
                Modifier.padding(10.dp, 4.dp).fillMaxWidth().height(36.dp).onGloballyPositioned { at = it.boundsInRoot() }.clip(RoundedCornerShape(11.dp)).press("Group $name") { b.place = Offset(at.center.x, at.bottom) }.padding(start = 11.dp, end = 9.dp),
                Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
            ) {
                T(name, Modifier.weight(1f), 13.sp, if (b.private) ink.accent else ink.faint, FontWeight.SemiBold)
                Icon(Glyph.DOWN, 15.dp, ink.faint)
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), state, PaddingValues(10.dp, 0.dp, 10.dp, 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                item("new") {
                    Row(Modifier.fillMaxWidth().height(40.dp).clip(RoundedCornerShape(12.dp)).press("New tab") { b.newTab(null) }.padding(horizontal = 11.dp), Arrangement.spacedBy(11.dp), Alignment.CenterVertically) {
                        Icon(Glyph.ADD, 18.dp, ink.faint)
                        T("New tab", size = 14.sp, color = ink.faint)
                    }
                }
                items(rest, { it.id }) { t -> SideTab(b, t, if (lift.tab === t) Modifier.zIndex(1f).graphicsLayer { translationY = lift.offset } else Modifier.animateItem(), lift) }
            }
        }
    }

    Row(Modifier.fillMaxWidth().height(46.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Act(Glyph.LIBRARY, "Library") { open(it, Sheet.LIBRARY) }
        Act(Glyph.DOWNLOAD, "Downloads") { open(it, Sheet.DOWNLOADS) }
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
            b.places.forEach { g ->
                val on = g.id == b.group
                Box(Modifier.size(28.dp).clip(CircleShape).background(if (on) ink.accent else ink.faint.copy(alpha = 0.16f)).press(g.name) { if (!on) b.openGroup(g.id) }, Alignment.Center) {
                    val front = if (!on) ink.text else if (ink.dark) Color(0xFF0B1C20) else Color.White
                    if (g.id == Browser.PRIVATE) Icon(Glyph.MASK, 16.dp, front) else T(g.name.take(1).uppercase(), size = 13.sp, color = front, weight = FontWeight.Bold)
                }
            }
        }
        Act(Glyph.MENU, "Page tools") { open(it, Sheet.MENU) }
    }
}

@Composable
private fun ColumnScope.Slim(b: Browser, tab: Tab, desk: Desk, rail: Boolean) {
    val ink = LocalInk.current
    val open = { r: Rect, s: Sheet -> desk.spot = Offset(r.right, r.top); b.sheet = s }
    val state = rememberLazyListState()
    val lift = remember { Lift(b, state) }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (rail) Act(Glyph.SIDE, "Show the tabs") { desk.bring(false) } else Stay(b)
        Act(Glyph.BACK, "Back", tab.canBack || tab.reader != null || tab.parent in b.tabs, { open(it, Sheet.HISTORY_BACK) }) { b.back() }
        if (tab.loading) Act(Glyph.CLOSE, "Stop") { tab.page?.stopLoading(); tab.loading = false }
        else Act(Glyph.RELOAD, "Reload", !tab.start) { b.reload() }
        Act(Glyph.FIND, "Search or type an address") { b.editing = true }
    }
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), state, PaddingValues(10.dp, 8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        items(b.shown, { it.id }) { t ->
            Pinned(b, t, (if (lift.tab === t) Modifier.zIndex(1f).graphicsLayer { translationY = lift.offset } else Modifier.animateItem()).fillMaxWidth().height(46.dp), lift, t.pinned)
        }
        item("new") { Box(Modifier.fillMaxWidth(), Alignment.Center) { Act(Glyph.ADD, "New tab") { b.newTab(null) } } }
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Act(if (b.private) Glyph.MASK else Glyph.TABS, "Groups") { b.place = Offset(it.right, it.top) }
        Act(Glyph.MENU, "Page tools") { open(it, Sheet.MENU) }
    }
}

@Composable
private fun SideTab(b: Browser, t: Tab, modifier: Modifier, lift: Lift) {
    val ink = LocalInk.current
    val on = t === b.active
    val hover = remember { MutableInteractionSource() }
    val over by hover.collectIsHoveredAsState()
    val shape = RoundedCornerShape(12.dp)
    var place by remember { mutableStateOf(Rect.Zero) }
    val open = { p: Offset -> b.menu = t to place.topLeft + p }
    Row(
        modifier.fillMaxWidth().height(42.dp).onGloballyPositioned { place = it.boundsInRoot() }.hoverable(hover).buttons(t, open) { b.close(t) }.slides(t, true, { lift.start(t) }, { lift.by(t, it) }, open, lift::end)
            .then(if (on) Modifier.shadow(2.dp, shape).background(ink.card, shape) else Modifier).clip(shape).press(t.name) { b.select(t) }.padding(start = 11.dp, end = 5.dp),
        Arrangement.spacedBy(11.dp), Alignment.CenterVertically,
    ) {
        Mark(b, t, 18.dp)
        T(t.name, Modifier.weight(1f), 14.sp, if (on) ink.text else ink.text.copy(alpha = 0.78f), if (on) FontWeight.Medium else FontWeight.Normal)
        if (b.listening === t) Icon(Glyph.LISTEN, 15.dp, ink.accent)
        if (on || over) Box(Modifier.size(30.dp).clip(CircleShape).press("Close ${t.name}") { b.close(t) }, Alignment.Center) { Icon(Glyph.CLOSE, 13.dp, ink.faint) }
    }
}

/** A tab as its icon alone. */
@Composable
private fun Pinned(b: Browser, t: Tab, modifier: Modifier, lift: Lift? = null, marked: Boolean = false) {
    val ink = LocalInk.current
    val on = t === b.active
    val shape = RoundedCornerShape(14.dp)
    var place by remember { mutableStateOf(Rect.Zero) }
    val open = { p: Offset -> b.menu = t to place.topLeft + p }
    Box(
        modifier.onGloballyPositioned { place = it.boundsInRoot() }.buttons(t, open) { b.close(t) }.then(if (lift != null) Modifier.slides(t, true, { lift.start(t) }, { lift.by(t, it) }, open, lift::end) else Modifier)
            .clip(shape).background(if (on) ink.card else ink.faint.copy(alpha = 0.1f)).then(if (on) Modifier.border(1.5.dp, ink.accent, shape) else Modifier)
            .press(t.name, long = if (lift == null) ({ open(Offset(place.width / 2, place.height)) }) else null) { b.select(t) },
        Alignment.Center,
    ) {
        Mark(b, t, 21.dp)
        if (marked) Box(Modifier.align(Alignment.TopEnd).padding(7.dp).size(5.dp).background(ink.accent, CircleShape))
    }
}

/** Swiping across the tabs turns to the next group. */
private fun Modifier.turns(b: Browser) =
    pointerInput(b) {
        var x = 0f
        detectHorizontalDragGestures(onDragStart = { x = 0f }, onDragEnd = {
            if (abs(x) > 56.dp.toPx()) b.places.let { l -> l.getOrNull(l.indexOfFirst { it.id == b.group } + if (x < 0) 1 else -1) }?.let { b.openGroup(it.id) }
        }) { c, d -> c.consume(); x += d }
    }

private fun turn(b: Browser, from: Long, to: Long) = run {
    val way = b.places.let { l -> if (l.indexOfFirst { it.id == to } > l.indexOfFirst { it.id == from }) 1 else -1 }
    (slideInHorizontally(spring(1f, 420f)) { way * it } + fadeIn()) togetherWith (slideOutHorizontally(spring(1f, 420f)) { -way * it } + fadeOut())
}

@Composable
fun GroupMenu(b: Browser, done: () -> Unit) {
    val group = b.group
    if (!b.private) {
        var name by remember { mutableStateOf(b.places.firstOrNull { it.id == group }?.name.orEmpty()) }
        Field(name, "Name of this group") { name = it; b.renameGroup(group, it) }
        Spacer(Modifier.height(10.dp))
    }
    Card {
        b.places.filter { it.id != group }.forEach { g ->
            Line(g.name, if (g.id == Browser.PRIVATE) Glyph.MASK else Glyph.TABS, value = "${b.tabs.count { it.group == g.id }}") { done(); b.openGroup(g.id) }
        }
        if (!b.private) Line("New group", Glyph.ADD) { done(); b.openGroup(b.addGroup("Group ${b.groups.size + 1}")) }
        if (!b.private) Line("Profiles", Glyph.PERSON, value = b.prefs.profiles.firstOrNull { it.id == b.profile }?.name) { done(); b.sheet = Sheet.PROFILES }
    }
    Spacer(Modifier.height(10.dp))
    Card {
        Line("See all tabs", Glyph.START) { done(); b.openGrid() }
        Line("Sort by site", Glyph.UP) { done(); b.arrange(true) }
        Line("Tabs along the top", Glyph.SIDE) { done(); b.prefs.aside = false }
        Line("Auto-hide", Glyph.HIDE, value = TUCKS.first { it.first == b.prefs.tuck }.second) { b.nextTuck() }
        Line("Close all ${b.shown.count { !it.pinned }}", Glyph.CLOSE) { done(); b.closeAll() }
        if (!b.private && b.groups.count { it.profile == b.profile } > 1)
            Line("Delete this group", Glyph.TRASH, danger = true) { done(); b.question = Question("Delete this group?", "Its ${b.shown.size} tabs will be closed.", "Delete") { b.deleteGroup(group) } }
    }
}

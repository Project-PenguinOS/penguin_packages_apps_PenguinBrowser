/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.penguin.browser.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.penguin.browser.core.Address
import com.penguin.browser.core.Browser
import com.penguin.browser.core.Prefs
import com.penguin.browser.core.Sheet
import com.penguin.browser.core.Tab
import kotlin.math.abs
import kotlin.math.roundToInt

/** The layout of wide windows: a toolbar and tabs along the top, or down the side, and menus that open where they were asked for. */
@Stable
class Desk {
    /** Where the menu that is open came from, or null for the middle of the window. */
    var spot by mutableStateOf<Offset?>(null)

    /** Where the address is, which the editor opens over. */
    var address by mutableStateOf(Rect.Zero)

    /** Whether the hidden bar is out over the page, and whether a mouse brought it, which then takes it away by leaving. */
    var peek by mutableStateOf(false)
    var mouse = false

    fun bring(mouse: Boolean) { this.mouse = mouse; peek = true }
}

/** What the tabs can do to leave the page more room. */
internal val TUCKS = listOf("" to "Off", Prefs.SHRINK to "Shrink", Prefs.HIDE to "Hide")

internal fun Browser.nextTuck() = tuck(TUCKS[(TUCKS.indexOfFirst { it.first == prefs.tuck } + 1) % TUCKS.size].first)

/** A tab on its way to another place in a list. */
@Stable
class Lift(private val b: Browser, private val state: LazyListState) {
    var tab by mutableStateOf<Tab?>(null)
    var offset by mutableFloatStateOf(0f)

    fun start(t: Tab) { b.select(t); tab = t; offset = 0f }

    fun by(t: Tab, d: Float) {
        offset += d
        val all = state.layoutInfo.visibleItemsInfo
        val me = all.firstOrNull { it.key == t.id } ?: return
        val x = me.offset + me.size / 2 + offset
        val over = all.firstOrNull { it.key != t.id && x > it.offset && x < it.offset + it.size } ?: return
        val to = b.shown.firstOrNull { it.id == over.key } ?: return
        // Only once this would be under the pointer in its new place too.
        if (to.pinned == t.pinned && (if (over.offset > me.offset) x > over.offset + over.size - me.size else x < over.offset + me.size)) {
            offset += (me.offset - over.offset).toFloat()
            b.move(t, to)
        }
    }

    fun end() { tab = null; b.save() }
}

/** Null in windows that aren't wide. */
val LocalDesk = staticCompositionLocalOf<Desk?> { null }

/** Where a [Drawer] of a wide window opens, or null for the middle. */
val LocalSpot = compositionLocalOf<Offset?> { null }

private val TOOLS = 58.dp
val STRIP = 46.dp
val DESK_HEIGHT = TOOLS + STRIP

/** The toolbar and the tabs. As its [height] goes down, first the toolbar folds away and then the tabs. */
@Composable
fun DeskBar(b: Browser, tab: Tab, desk: Desk, top: Dp, color: Color, height: () -> Dp) {
    val base = LocalInk.current
    val ground by animateColorAsState(if (b.private) base.ground else color, tween(220))
    val ink = if (b.private || color == base.ground) base else if (color.luminance() > 0.36f) DayInk else NightInk
    CompositionLocalProvider(LocalInk provides ink) {
        Column(Modifier.fillMaxWidth().drawBehind {
            drawRect(ground)
            drawRect(ink.text.copy(alpha = 0.1f), Offset(0f, size.height - 0.7.dp.toPx()), Size(size.width, 0.7.dp.toPx()))
        }.pointerInput(desk) {
            awaitPointerEventScope {
                while (true) {
                    val e = awaitPointerEvent()
                    val c = e.changes[0]
                    if (e.type == PointerEventType.Exit && c.type == PointerType.Mouse && c.position.y >= size.height) desk.peek = false
                }
            }
        }.padding(top = top)) {
            Box(Modifier.folds { (height() - STRIP) / TOOLS }) { Tools(b, tab, desk) }
            Box(Modifier.folds { height() / STRIP }) { Strip(b, desk) }
        }
    }
}

/** Slides up under its own top edge until only [part] of it is left. */
private fun Modifier.folds(part: () -> Float) =
    graphicsLayer { clip = true; alpha = part().coerceIn(0f, 1f) }.layout { m, c ->
        val p = m.measure(c)
        val h = (p.height * part().coerceIn(0f, 1f)).roundToInt()
        layout(p.width, h) { p.place(0, h - p.height) }
    }

/** The way to a hidden toolbar: a mouse at the top of the window, or a tap or a pull on the handle there. */
@Composable
fun BoxScope.TopPeek(desk: Desk, top: Dp, show: () -> Unit) {
    Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(top + 6.dp).pointerInput(desk) {
        awaitPointerEventScope { while (true) { val e = awaitPointerEvent(); if (e.type == PointerEventType.Enter && e.changes[0].type == PointerType.Mouse) desk.bring(true) } }
    })
    Box(
        Modifier.align(Alignment.TopCenter).padding(top = top).size(170.dp, 28.dp).pointerInput(desk) { detectVerticalDragGestures { c, d -> c.consume(); if (d > 0) show() } }
            .press("Show the bar", tap = show),
        Alignment.TopCenter,
    ) { Handle(Glyph.DOWN, RoundedCornerShape(bottomStart = 12.dp, bottomEnd = 12.dp), Modifier.size(72.dp, 20.dp)) }
}

@Composable
internal fun Handle(glyph: Glyph, shape: RoundedCornerShape, modifier: Modifier) {
    val ink = LocalInk.current
    Box(modifier.shadow(4.dp, shape).background(ink.card, shape).border(0.5.dp, ink.faint.copy(alpha = 0.35f), shape), Alignment.Center) { Icon(glyph, 14.dp, ink.accent) }
}

/** What the buttons of the toolbar stand on. */
@Composable
private fun Modifier.pod(): Modifier {
    val ink = LocalInk.current
    return clip(CircleShape).background(ink.text.copy(alpha = 0.075f)).border(0.8.dp, Brush.verticalGradient(listOf(ink.text.copy(alpha = 0.2f), ink.text.copy(alpha = 0.07f))), CircleShape)
}

/** Hears the other two buttons of a mouse. */
internal fun Modifier.buttons(key: Any, right: (Offset) -> Unit, middle: () -> Unit) =
    pointerInput(key) {
        awaitPointerEventScope {
            while (true) {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                if (e.type != PointerEventType.Press) continue
                if (e.buttons.isSecondaryPressed) right(e.changes[0].position) else if (e.buttons.isTertiaryPressed) middle() else continue
                e.changes.forEach { it.consume() }
            }
        }
    }

/** Whether the pointer moves away before it is let go. */
private suspend fun AwaitPointerEventScope.leaves(id: PointerId, from: Offset): Boolean {
    while (true) {
        val c = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == id } ?: return false
        if (!c.pressed) return false
        if ((c.position - from).getDistance() > viewConfiguration.touchSlop) return true
    }
}

/** Dragging along a list: at once with a mouse, after a hold with a finger. A hold that goes nowhere is a [hold]. */
internal fun Modifier.slides(key: Any, down: Boolean, lift: () -> Unit, by: (Float) -> Unit, hold: (Offset) -> Unit, drop: () -> Unit) =
    pointerInput(key) {
        awaitEachGesture {
            val first = awaitFirstDown(false, PointerEventPass.Initial)
            val mouse = first.type == PointerType.Mouse
            if (mouse && !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
            val left = if (mouse) leaves(first.id, first.position) else withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { leaves(first.id, first.position) }
            if (left != if (mouse) true else null) return@awaitEachGesture
            var moved = mouse
            if (moved) lift()
            var way = 0f
            while (true) {
                val c = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == first.id } ?: break
                val d = (c.position - c.previousPosition).let { if (down) it.y else it.x }
                c.consume()
                if (!c.pressed) break
                way += d
                if (!moved && abs(way) > viewConfiguration.touchSlop) { moved = true; lift() }
                if (moved) by(d)
            }
            if (moved) drop() else hold(first.position)
        }
    }

@Composable
private fun Strip(b: Browser, desk: Desk) {
    val ink = LocalInk.current
    val tabs = b.shown
    val state = rememberLazyListState()
    val lift = remember { Lift(b, state) }
    LaunchedEffect(b.active, tabs.size) {
        val i = tabs.indexOf(b.active)
        val seen = state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == i }
        if (i >= 0 && (seen == null || seen.offset < 0 || seen.offset + seen.size > state.layoutInfo.viewportEndOffset)) state.animateScrollToItem(i)
    }
    BoxWithConstraints(Modifier.fillMaxWidth().height(STRIP).padding(12.dp, 0.dp, 12.dp, 9.dp).clip(CircleShape).background(ink.text.copy(alpha = 0.085f))) {
        val pins = tabs.count { it.pinned }
        val each = ((maxWidth - PIN * pins) / (tabs.size - pins).coerceAtLeast(1)).coerceAtLeast(132.dp)
        LazyRow(Modifier.fillMaxSize(), state) {
            itemsIndexed(tabs, { _, t -> t.id }) { i, t ->
                var place by remember { mutableStateOf(Rect.Zero) }
                val open = { p: Offset -> b.menu = t to Offset(place.left + p.x, place.bottom) }
                StripTab(
                    b, t, if (t.pinned) PIN else each, i > 0 && t !== b.active && tabs[i - 1] !== b.active,
                    (if (lift.tab === t) Modifier.zIndex(1f).graphicsLayer { translationX = lift.offset } else Modifier.animateItem())
                        .onGloballyPositioned { place = it.boundsInRoot() }
                        .buttons(t, open) { b.close(t) }
                        .slides(t, false, { lift.start(t) }, { lift.by(t, it) }, open, lift::end),
                )
            }
        }
    }
}

private val PIN = 54.dp

@Composable
private fun StripTab(b: Browser, t: Tab, width: Dp, divided: Boolean, modifier: Modifier) {
    val ink = LocalInk.current
    val on = t === b.active
    val hover = remember { MutableInteractionSource() }
    val over by hover.collectIsHoveredAsState()
    Box(
        modifier.width(width).fillMaxHeight().hoverable(hover)
            .drawBehind { if (divided) drawRect(ink.text.copy(alpha = 0.16f), Offset(0f, size.height * 0.24f), Size(0.8.dp.toPx(), size.height * 0.52f)) }
            .then(if (on) Modifier.pod() else Modifier.clip(CircleShape)).press(t.name) { if (on) b.compact = false else b.select(t) },
        Alignment.Center,
    ) {
        if (t.pinned) { Mark(b, t, 18.dp); return@Box }
        Row(Modifier.padding(horizontal = 34.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Mark(b, t, 17.dp)
            T(t.name, Modifier.weight(1f, false), 13.sp, ink.text.copy(alpha = if (on) 1f else 0.72f), if (on) FontWeight.SemiBold else FontWeight.Medium)
            if (b.listening === t) Icon(Glyph.LISTEN, 15.dp, ink.accent)
        }
        if (on || over) Box(Modifier.align(Alignment.CenterStart).padding(start = 3.dp).size(31.dp).clip(CircleShape).press("Close ${t.name}") { b.close(t) }, Alignment.Center) {
            Box(Modifier.size(18.dp).background(ink.text.copy(alpha = 0.78f), CircleShape), Alignment.Center) { Icon(Glyph.CLOSE, 11.dp, if (ink.dark) Color(0xFF14242B) else Color.White) }
        }
    }
}

/** What stands for a tab: its site's icon, or a turning ring while it loads. */
@Composable
internal fun Mark(b: Browser, t: Tab, size: Dp) =
    Box(Modifier.size(size), Alignment.Center) {
        val icon = b.iconOf(t)
        if (t.loading) Spin()
        else if (icon != null) Image(icon.asImageBitmap(), null, Modifier.size(size).clip(RoundedCornerShape(4.dp)))
        else Icon(if (t.start) Glyph.START else Glyph.READER, size, LocalInk.current.faint)
    }

@Composable
private fun Spin() {
    val ink = LocalInk.current
    val turn by rememberInfiniteTransition().animateFloat(0f, 360f, infiniteRepeatable(tween(850, easing = LinearEasing)))
    Canvas(Modifier.size(15.dp)) { drawArc(ink.accent, turn, 250f, false, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round)) }
}

@Composable
fun TabMenu(b: Browser, t: Tab, done: () -> Unit) {
    val list = b.shown
    Card {
        if (!t.start) Line("Reload", Glyph.RELOAD) { done(); b.select(t); b.reload() }
        if (!t.start) Line("Duplicate", Glyph.TABS) { done(); b.newTab(t.url, private = t.private, from = t) }
        Line(if (t.pinned) "Unpin" else "Pin", Glyph.PIN) { done(); t.pinned = !t.pinned; b.save() }
        b.groups.filter { !t.private && it.profile == t.profile && it.id != t.group }.forEach { g ->
            Line("Move to ${g.name}", Glyph.TABS) { done(); t.group = g.id; if (t === b.active) b.select(t); b.save() }
        }
        if (!t.start) Line("Copy address", Glyph.COPY) { done(); b.copy(Address.clean(t.url)); b.say("Address copied") }
    }
    Spacer(Modifier.height(10.dp))
    Card {
        Line("Close", Glyph.CLOSE) { done(); b.close(t) }
        val others = list.filter { it !== t && !it.pinned }
        if (others.isNotEmpty()) Line("Close the others", Glyph.TRASH) { done(); b.select(t); others.forEach(b::close) }
        val after = list.drop(list.indexOf(t) + 1).filter { !it.pinned }
        if (after.isNotEmpty()) Line(if (b.prefs.aside) "Close those below" else "Close those to the right", if (b.prefs.aside) Glyph.DOWN else Glyph.FORWARD) { done(); b.select(t); after.forEach(b::close) }
        Line(if (b.prefs.aside) "Tabs along the top" else "Tabs down the side", Glyph.SIDE) { done(); b.prefs.aside = !b.prefs.aside }
        b.closed.firstOrNull()?.takeIf { !b.private }?.let { c -> Line("Reopen ${c.title}", Glyph.HISTORY) { done(); b.reopen(c) } }
    }
}

@Composable
private fun Tools(b: Browser, tab: Tab, desk: Desk) {
    val open = { r: Rect, s: Sheet -> desk.spot = Offset(r.center.x, r.bottom); b.sheet = s }
    BoxWithConstraints(Modifier.fillMaxWidth().height(TOOLS).padding(horizontal = 12.dp)) {
        Row(Modifier.align(Alignment.CenterStart), Arrangement.spacedBy(9.dp), Alignment.CenterVertically) {
            Box(Modifier.pod()) { Act(Glyph.SIDE, "Groups and saved pages") { b.shelf = true } }
            Row(Modifier.pod().animateContentSize(), verticalAlignment = Alignment.CenterVertically) {
                Act(Glyph.BACK, "Back", tab.canBack || tab.reader != null || tab.parent in b.tabs, { open(it, Sheet.HISTORY_BACK) }) { b.back() }
                if (tab.canForward) Act(Glyph.FORWARD, "Forward", true, { open(it, Sheet.HISTORY_FORWARD) }) { b.forward() }
            }
        }
        Where(b, tab, desk, open, Modifier.align(Alignment.Center).width((maxWidth - if (b.extensions.all.isEmpty()) 316.dp else 404.dp).coerceIn(200.dp, 580.dp)))
        Row(Modifier.align(Alignment.CenterEnd).pod().padding(horizontal = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            if (b.extensions.all.isNotEmpty()) Act(Glyph.PUZZLE, "Extensions") { open(it, Sheet.EXTENSIONS) }
            Act(Glyph.SHARE, "Share", !tab.start) { b.share() }
            Act(Glyph.ADD, "New tab") { b.newTab(null) }
            Act(Glyph.TABS, "All tabs") { b.openGrid() }
        }
    }
}

/** A button of the toolbar, which tells where it is. */
@Composable
internal fun Act(glyph: Glyph, label: String, enabled: Boolean = true, long: ((Rect) -> Unit)? = null, tap: (Rect) -> Unit) {
    var at by remember { mutableStateOf(Rect.Zero) }
    val held by rememberUpdatedState(long)
    Box(Modifier.onGloballyPositioned { at = it.boundsInRoot() }.then(if (long != null) Modifier.buttons(label, { held?.invoke(at) }) {} else Modifier)) {
        Round(glyph, label, 44.dp, enabled, long?.let { { it(at) } }) { tap(at) }
    }
}

@Composable
private fun Where(b: Browser, tab: Tab, desk: Desk, open: (Rect, Sheet) -> Unit, modifier: Modifier) {
    val ink = LocalInk.current
    Row(
        modifier.height(44.dp).onGloballyPositioned { desk.address = it.boundsInRoot() }.pod().drawBehind {
            if (tab.loading) drawRect(ink.accent.copy(alpha = 0.24f), size = Size(size.width * tab.progress.coerceIn(0.06f, 1f), size.height))
        }.padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Small(Glyph.MENU, "Page tools", ink.text) { open(it, Sheet.MENU) }
        Row(
            Modifier.weight(1f).fillMaxHeight().press(
                if (tab.start) "Search or type an address" else "Address: ${b.site(tab.url)}",
                long = { if (!tab.start) { b.copy(Address.clean(tab.url)); b.say("Address copied") } },
            ) { b.editing = true },
            Arrangement.Center, Alignment.CenterVertically,
        ) {
            if (!tab.start && !Address.safe(tab.url)) Icon(Glyph.OPEN_LOCK, 15.dp, Color(0xFFE0533D), Modifier.padding(end = 5.dp))
            if (b.listening === tab) Icon(Glyph.LISTEN, 16.dp, ink.accent, Modifier.padding(end = 5.dp))
            T(if (tab.start) "Search or type an address" else b.site(tab.url), size = 16.sp, color = ink.text.copy(alpha = if (tab.start) 0.6f else 1f), weight = FontWeight.Medium)
        }
        if (tab.readable || tab.reader != null) Small(Glyph.READER, "Reader", if (tab.reader != null) ink.accent else ink.text) { if (tab.reader != null) tab.reader = null else b.showReader(tab) }
        if (tab.start) Spacer(Modifier.width(36.dp))
        else if (tab.loading) Small(Glyph.CLOSE, "Stop", ink.text) { tab.page?.stopLoading(); tab.loading = false }
        else Small(Glyph.RELOAD, "Reload", ink.text) { b.reload() }
    }
}

@Composable
internal fun Small(glyph: Glyph, label: String, color: Color, tap: (Rect) -> Unit) {
    var at by remember { mutableStateOf(Rect.Zero) }
    Box(Modifier.size(36.dp).onGloballyPositioned { at = it.boundsInRoot() }.clip(CircleShape).press(label) { tap(at) }, Alignment.Center) { Icon(glyph, 18.dp, color) }
}

/** Typing an address right where it stands, with what it may mean in a card below. */
@Composable
fun DeskEditor(desk: Desk, aside: Boolean, bottom: Dp, close: () -> Unit, input: @Composable (TextUnit, Modifier) -> Unit, finds: @Composable ColumnScope.() -> Unit) {
    val ink = LocalInk.current
    val focus = LocalFocusManager.current
    val shape = RoundedCornerShape(26.dp)
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black.copy(alpha = if (aside) 0.24f else 0f)).clickable(null, null, onClick = close)) {
        // A side bar is too narrow to type in, so there it opens in the middle.
        val at = if (!aside) desk.address else with(LocalDensity.current) {
            val w = minOf(680.dp, maxWidth - 40.dp).toPx()
            Rect(Offset((constraints.maxWidth - w) / 2, constraints.maxHeight * 0.11f), Size(w, 46.dp.toPx()))
        }
        val density = LocalDensity.current
        Column(
            Modifier.layout { m, c ->
                val grow = 6.dp.roundToPx()
                val x = at.left.roundToInt() - grow
                val y = at.top.roundToInt() - grow
                val w = at.width.roundToInt() + 2 * grow
                val p = m.measure(Constraints(w, w, 0, (c.maxHeight - y - bottom.roundToPx() - 10.dp.roundToPx()).coerceIn(0, 640.dp.roundToPx())))
                layout(c.maxWidth, c.maxHeight) { p.place(x, y) }
            }.shadow(18.dp, shape).background(ink.ground).border(0.5.dp, ink.faint.copy(alpha = 0.3f), shape).clickable(null, null) {}
                .onPreviewKeyEvent {
                    val way = if (it.key == Key.DirectionDown) FocusDirection.Down else if (it.key == Key.DirectionUp) FocusDirection.Up else return@onPreviewKeyEvent false
                    if (it.type == KeyEventType.KeyDown) focus.moveFocus(way)
                    true
                }
        ) {
            Row(Modifier.padding(6.dp).fillMaxWidth().height(with(density) { at.height.toDp() }).clip(CircleShape).background(ink.card).border(1.5.dp, ink.accent, CircleShape).padding(start = 14.dp, end = 3.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Icon(Glyph.FIND, 18.dp, ink.accent)
                input(15.sp, Modifier.weight(1f))
                Round(Glyph.CLOSE, "Cancel", 34.dp, tap = close)
            }
            Column(Modifier.weight(1f, false).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp).padding(bottom = 12.dp), content = finds)
        }
    }
}

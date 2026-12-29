/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.penguin.browser.ui

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets as ViewInsets
import android.view.WindowInsetsController
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import com.penguin.browser.core.Address
import com.penguin.browser.core.Browser
import com.penguin.browser.core.Prefs
import com.penguin.browser.core.Reading
import com.penguin.browser.core.Sheet
import com.penguin.browser.core.Tab
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Holds the page of the tab in front and tells when it draws. */
private class Holder(context: Context, private val drawn: () -> Unit) : FrameLayout(context) {
    init {
        setOnApplyWindowInsetsListener { _, _ -> ViewInsets.CONSUMED }
    }

    fun show(v: View?) {
        if (v != null && v.parent === this && childCount == 1) return
        removeAllViews()
        if (v == null) return
        (v.parent as? ViewGroup)?.removeView(v)
        addView(v, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    override fun onDescendantInvalidated(child: View, target: View) {
        super.onDescendantInvalidated(child, target)
        drawn()
    }
}

@Composable
fun BrowserScreen(b: Browser) {
    val ink = if (b.private) DuskInk else if (isSystemInDarkTheme()) NightInk else DayInk
    val desk = remember { Desk() }.takeIf { b.wide }
    CompositionLocalProvider(LocalInk provides ink, LocalGlassLook provides rememberGlassLook(), LocalDesk provides desk) {
        val tab = b.active
        val backdrop = rememberBackdrop()
        val density = LocalDensity.current
        val scope = rememberCoroutineScope()
        val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        val nav = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        val ime = with(density) { WindowInsets.ime.getBottom(this).toDp() }
        val slide = remember { Animatable(0f) }
        val flight = remember { Flight(if (b.grid) 0f else 1f) }
        val front by remember { derivedStateOf { flight.open.value > 0f } }
        val below by remember { derivedStateOf { flight.open.value < 1f } }
        val flying by remember { derivedStateOf { flight.moving } }
        LaunchedEffect(b.grid) {
            val id = b.active?.id
            if (b.grid) for (i in 0..5) { if (flight.tiles[id ?: 0] != null) break; withFrameNanos {} }
            flight.tile = flight.tiles[id ?: 0]
            flight.go(if (b.grid) 0f else 1f)
        }
        // What the bar along the top takes.
        val aside = desk != null && b.prefs.aside && !b.fullscreen
        val hides = b.prefs.tuck == Prefs.HIDE
        val gone = b.hidden || hides
        val rail = aside && !gone && b.prefs.tuck == Prefs.SHRINK
        val head =
            when {
                b.fullscreen || aside -> 0.dp
                desk == null -> if (b.prefs.layout != "top" || b.hidden || hides && b.compact) 0.dp else 62.dp
                b.editing || b.finding -> DESK_HEIGHT
                b.hidden -> 0.dp
                !b.compact || b.prefs.tuck.isEmpty() || tab == null || tab.start -> DESK_HEIGHT
                else -> if (hides) 0.dp else STRIP
            }
        // The page is laid out once for each move of the bar, and only slides along while the bar moves.
        val bar = remember { Animatable(head, Dp.VectorConverter) }
        var room by remember { mutableStateOf(head) }
        LaunchedEffect(head) {
            if (head < room) room = head
            bar.animateTo(head, spring(1f, 480f))
            room = head
        }
        val peek = animateDpAsState(if (desk?.peek == true) DESK_HEIGHT else 0.dp, spring(1f, 480f))
        val barred by remember { derivedStateOf { bar.value > 0.dp || peek.value > 0.dp } }
        LaunchedEffect(aside, b.hidden, b.compact, b.prefs.tuck) { desk?.peek = false }
        // What stays free beside the page.
        val left = if (!aside) 0.dp else if (gone) 8.dp else if (rail) SLIM.dp else b.prefs.side.dp
        val edge = if (aside) 8.dp else 0.dp
        val strip =
            when {
                tab == null || tab.start || tab.error != null || tab.warning != null -> ink.ground
                tab.reader != null -> if (ink.dark) Color(0xFF10191C) else Color(0xFFF7FAF9)
                else -> tab.color?.let { Color(it) } ?: ink.ground
            }

        val lightStrip = if (b.grid || aside || desk != null && b.private) !ink.dark else strip.luminance() > if (desk != null) 0.36f else 0.5f
        LaunchedEffect(lightStrip, androidx.compose.ui.platform.LocalConfiguration.current) {
            val m = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
            b.activity.window.insetsController?.setSystemBarsAppearance(if (lightStrip) m else 0, m)
        }
        LaunchedEffect(b.private) { b.activity.setRecentsScreenshotEnabled(!b.private) }

        BackHandler(!(tab == null || !b.grid && b.sheet == null && !b.editing && !b.finding && !b.picking && b.pressed == null && b.question == null && b.extensions.popup == null &&
            b.markup == null && !b.fullscreen && tab.page?.selection?.shown != true && tab.reader == null && tab.warning == null && !tab.canBack && tab.parent !in b.tabs)) {
            when {
                b.fullscreen -> b.leaveFullscreen()
                b.question != null -> { b.question?.no?.invoke(); b.question = null }
                b.extensions.popup != null -> b.extensions.closePopup()
                b.markup != null -> b.markup = null
                b.pressed != null -> b.pressed = null
                b.sheet != null -> b.sheet = null
                b.editing -> b.editing = false
                tab?.page?.selection?.shown == true -> tab.page?.selection?.clear()
                b.grid -> if (!b.private || b.unlocked) b.grid = false else b.openGroup(b.defaultGroup("Default"))
                b.finding -> b.endFind()
                b.picking -> b.endPicking(false)
                else -> b.back()
            }
        }

        Box(Modifier.fillMaxSize().background(ink.ground)) {
            if (b.grid || below) Box(Modifier.zIndex(0.5f).graphicsLayer { with(flight) { behind() } }) { TabGrid(b, top, nav, maxOf(nav, ime), flight) }
            val lead = with(density) { (top + head).toPx() }
            Box(Modifier.fillMaxSize().zIndex(if (front) 1f else 0f).graphicsLayer { with(flight) { page(lead, with(density) { left.toPx() }, with(density) { edge.toPx() }) } }) {
            Box(Modifier.fillMaxSize().backdropSource(backdrop).drawBehind { drawRect(if (aside || desk != null && b.private) ink.ground else strip) }) {
                Box(
                    Modifier.fillMaxSize().padding(left, if (b.fullscreen) 0.dp else top + room, edge, if (desk != null && !b.fullscreen) maxOf(nav, ime, edge) else ime)
                        .then(if (aside) Modifier.clip(RoundedCornerShape(16.dp)).background(strip) else Modifier)
                        .graphicsLayer { translationX = slide.value; translationY = if (b.fullscreen) 0f else (bar.value - room).toPx() }
                ) {
                    if (tab != null) Content(b, tab, backdrop)
                }
                if (slide.value != 0f) b.step(if (slide.value > 0) -1 else 1)?.let { Neighbour(it, slide.value, top) }
            }
            if (flying) tab?.thumb?.let { t ->
                Image(t.asImageBitmap(), null, Modifier.fillMaxSize().padding(left, top + head, edge, 0.dp).graphicsLayer { alpha = (1 - flight.open.value * 2.2f).coerceIn(0f, 1f) },
                    contentScale = ContentScale.FillWidth, alignment = Alignment.TopCenter)
            }
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = ((flight.open.value - 0.75f) * 4).coerceIn(0f, 1f) }) {
            if (aside) {
                if (tab != null) AnimatedVisibility(!gone, enter = slideInHorizontally(spring(1f, 420f)) { -it }, exit = slideOutHorizontally(spring(1f, 700f)) { -it }) { SideBar(b, tab, desk!!, top, nav, rail = rail) }
            } else if (desk != null) { if (tab != null && barred && !b.fullscreen) DeskBar(b, tab, desk, top, strip) { maxOf(bar.value, peek.value) } }
            else if (tab != null && ime == 0.dp && !b.fullscreen && !b.editing && !b.finding && !b.picking)
                AnimatedVisibility(!(gone && b.compact), enter = fadeIn(tween(160)), exit = fadeOut(tween(160))) { Box(Modifier.fillMaxSize()) { Bar(b, tab, backdrop, nav, top, slide) } }
            }
            }
            Box(Modifier.fillMaxSize().zIndex(2f)) {
            if (b.pull > 0f) Puller(b, top + head)
            if (aside) { if (tab != null && (gone || rail) && !b.grid) SidePeek(b, tab, desk!!, top, nav, rail) }
            else if (desk != null) { if (head == 0.dp && !desk.peek && !b.fullscreen && !b.grid) TopPeek(desk, top) { b.hidden = false; b.compact = false } }
            else if (gone && b.compact)
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(nav + 14.dp).press("Show the bar") { b.hidden = false; b.compact = false })
            if (!b.grid && !b.editing && !b.finding && !b.fullscreen) {
                val over = maxOf(nav, 8.dp) + if (desk != null) 22.dp else if (b.prefs.layout == "bottom") 160.dp else 74.dp
                if (tab?.guardable == true) GuardPill(b, tab, over) else AddPill(b, over)
            }
            if (b.finding) FindBar(b, backdrop, if (desk != null) top + head else maxOf(nav, ime))
            if (b.picking) PickBar(b, backdrop, nav)

            AnimatedVisibility(b.editing, enter = fadeIn(tween(200)), exit = fadeOut(tween(230))) { Editor(b, backdrop, top, maxOf(nav, ime)) }
            if (desk != null) Shelf(b, desk, backdrop, top, nav)
            Sheets(b, nav, ime)
            b.markup?.let { Markup(b, it, top, nav) }
            Toast(b, nav)
            }
        }
    }
}

@Composable
private fun Content(b: Browser, tab: Tab, backdrop: Backdrop) {
    val ink = LocalInk.current
    Box(Modifier.fillMaxSize()) {
        if (!tab.start) {
            LaunchedEffect(tab, tab.page) { if (tab.page == null && tab.error == null && tab.warning == null) b.page(tab) }
            AndroidView({ Holder(it) { backdrop.frame++ } }, Modifier.fillMaxSize(), update = { it.show(tab.page) }, onRelease = { it.show(null) })
        }
        when {
            tab.warning != null -> Notice("This site isn't private", "${Address.host(tab.warning!!)} doesn't encrypt its connection. Anyone on the same network can see or change what you do there.", "Go back", { tab.warning = null }, "Open anyway") { b.allowHttp(tab) }
            tab.error != null -> Notice("Can't open this page", tab.error!!, "Try again", b::reload, if (tab.canBack) "Go back" else null) { b.back() }
            tab.start -> StartPage(b, tab.private)
            tab.reader != null -> ReaderView(b, tab.reader!!)
        }
    }
}

@Composable
private fun Notice(title: String, text: String, yes: String, act: () -> Unit, other: String?, alt: () -> Unit) {
    val ink = LocalInk.current
    Column(Modifier.fillMaxSize().background(ink.ground).padding(34.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        Floe(Modifier.size(210.dp, 120.dp), sad = true)
        T(title, Modifier.padding(top = 22.dp), 22.sp, weight = FontWeight.Bold, lines = 2, align = TextAlign.Center)
        T(text, Modifier.padding(top = 10.dp, bottom = 26.dp), 16.sp, ink.faint, lines = 6, align = TextAlign.Center)
        Button(yes, tap = act)
        if (other != null) Button(other, Modifier.padding(top = 10.dp), main = false, tap = alt)
    }
}

@Composable
private fun ReaderView(b: Browser, html: String) {
    val zoom = b.prefs.zoom
    AndroidView(
        { Reading(it, b) },
        Modifier.fillMaxSize(),
        update = { it.show(html, zoom) },
        onRelease = { it.destroy() },
    )
}

@Composable
private fun Neighbour(t: Tab, x: Float, top: Dp) {
    val ink = LocalInk.current
    Box(Modifier.fillMaxSize().padding(top = top).graphicsLayer { translationX = x + if (x > 0) -size.width - 40f else size.width + 40f }.clip(RoundedCornerShape(28.dp)).background(ink.card)) {
        val thumb = t.thumb
        if (thumb != null) Image(thumb.asImageBitmap(), null, Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth, alignment = Alignment.TopCenter)
        else T(t.name, Modifier.align(Alignment.Center), 20.sp, ink.faint)
    }
}

@Composable
private fun BoxScope.Puller(b: Browser, top: Dp) {
    val ink = LocalInk.current
    val full = Browser.PULL * LocalDensity.current.density
    val p = (b.pull / full).coerceAtMost(1.2f)
    Box(
        Modifier.align(Alignment.TopCenter).padding(top = top + (p * 34).dp).size(44.dp).graphicsLayer { alpha = p.coerceAtMost(1f); rotationZ = p * 270 }
            .background(if (p >= 1f) ink.accent else ink.card, CircleShape),
        Alignment.Center,
    ) { Icon(Glyph.RELOAD, 22.dp, if (p >= 1f) ink.card else ink.text) }
}

@Composable
private fun BoxScope.Bar(b: Browser, tab: Tab, backdrop: Backdrop, nav: Dp, top: Dp, slide: Animatable<Float, *>) {
    val ink = LocalInk.current
    val scope = rememberCoroutineScope()
    val layout = b.prefs.layout
    val shrink by animateFloatAsState(if (b.compact && !tab.start) 1f else 0f, spring(0.85f, 380f))
    val c = shrink.coerceIn(0f, 1f)
    val density = LocalDensity.current.density
    val width = LocalDensity.current.run { androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.dp.toPx() }

    val drag =
        Modifier.pointerInput(b) {
            var x = 0f
            var y = 0f
            var axis = 0
            detectDragGestures(
                onDragStart = { x = 0f; y = 0f; axis = 0 },
                onDragCancel = { scope.launch { slide.animateTo(0f) } },
                onDragEnd = {
                    if (axis == 2) { if (y < -36 * density) b.openGrid(); return@detectDragGestures }
                    val by = if (x > 0) -1 else 1
                    val next = b.step(by)
                    val far = abs(x) > width * 0.22f
                    scope.launch {
                        when {
                            far && next != null -> {
                                slide.animateTo(if (x > 0) width + 40f else -width - 40f, spring(1f, 500f))
                                b.select(next)
                                slide.snapTo(0f)
                            }
                            far && by == 1 && !tab.start -> { slide.animateTo(-width, spring(1f, 500f)); b.newTab(null); slide.snapTo(0f) }
                            else -> slide.animateTo(0f)
                        }
                    }
                },
            ) { change, d ->
                change.consume()
                x += d.x
                y += d.y
                if (axis == 0 && maxOf(abs(x), abs(y)) > 8 * density) axis = if (abs(x) > abs(y)) 1 else 2
                if (axis == 1) scope.launch { slide.snapTo(if (b.step(if (x > 0) -1 else 1) == null) x * 0.3f else x) }
            }
        }

    val address: @Composable (Modifier) -> Unit = { m ->
        val h = lerp(50.dp, 34.dp, c)
        Glass(backdrop, m.height(h).then(drag), radius = 25.dp, tint = ink.glass) {
            Row(Modifier.fillMaxSize().clip(CircleShape).drawBehind {
                if (tab.loading) drawRect(ink.accent.copy(alpha = 0.22f), size = Size(size.width * tab.progress.coerceIn(0.08f, 1f), size.height))
            }, verticalAlignment = Alignment.CenterVertically) {
                if (c < 0.5f) Round(Glyph.MENU, "Page tools") { b.sheet = Sheet.MENU }
                Row(
                    Modifier.weight(1f).fillMaxSize().press(
                        if (tab.start) "Search or enter an address" else "Address: ${b.site(tab.url)}",
                        long = { if (b.compact) b.toTop() else if (!tab.start) { b.copy(Address.clean(tab.url)); b.say("Address copied") } },
                    ) { if (b.compact) b.compact = false else b.editing = true },
                    Arrangement.Center, Alignment.CenterVertically,
                ) {
                    if (!tab.start && !Address.safe(tab.url)) Icon(Glyph.OPEN_LOCK, 15.dp, Color(0xFFE0533D), Modifier.padding(end = 4.dp))
                    if (b.listening === tab) Icon(Glyph.LISTEN, 16.dp, ink.accent, Modifier.padding(end = 5.dp))
                    T(if (tab.start) "Search or address" else b.site(tab.url), size = if (c > 0.5f) 14.sp else 16.sp, color = if (tab.start) ink.faint else ink.text, weight = FontWeight.Medium)
                }
                if (c < 0.5f) {
                    if (tab.start) Spacer(Modifier.width(46.dp))
                    else if (tab.loading) Round(Glyph.CLOSE, "Stop") { tab.page?.stopLoading(); tab.loading = false }
                    else if (tab.readable && tab.reader == null) Round(Glyph.READER, "Reader", long = b::reload) { b.showReader(tab) }
                    else Round(Glyph.RELOAD, "Reload", tap = b::reload)
                }
            }
        }
    }
    val tabsButton: @Composable () -> Unit = {
        Box {
            Round(Glyph.TABS, "All tabs", 50.dp, long = { b.newTab(null) }, tap = b::openGrid)
        }
    }
    val back: @Composable () -> Unit = { Round(Glyph.BACK, "Back", 50.dp, tab.canBack || tab.reader != null || tab.parent in b.tabs, { b.sheet = Sheet.HISTORY_BACK }) { b.back() } }

    if (layout == "compact" || b.hidden) {
        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = maxOf(nav, 8.dp) + lerp(6.dp, 0.dp, c)),
            Arrangement.Center, Alignment.CenterVertically,
        ) {
            val side = lerp(58.dp, 0.dp, c)
            if (c < 0.98f) Box(Modifier.width(side).graphicsLayer { alpha = 1 - c; scaleX = 1 - c * 0.4f; scaleY = scaleX }) { Glass(backdrop, Modifier.size(50.dp), 25.dp, tint = ink.glass) { back() } }
            address(Modifier.weight(1f).padding(horizontal = lerp(0.dp, 104.dp, c)))
            if (c < 0.98f) Box(Modifier.width(side).graphicsLayer { alpha = 1 - c; scaleX = 1 - c * 0.4f; scaleY = scaleX }, Alignment.CenterEnd) { Glass(backdrop, Modifier.size(50.dp), 25.dp, tint = ink.glass) { tabsButton() } }
        }
        return
    }
    if (layout == "top") address(Modifier.align(Alignment.TopCenter).padding(top = top + 6.dp, start = 12.dp, end = 12.dp).fillMaxWidth())
    Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = maxOf(nav, 8.dp) + 2.dp), Arrangement.spacedBy(7.dp)) {
        val tabs = b.shown
        if (layout == "bottom") {
            if (tabs.size > 1) TabStrip(b, tabs, backdrop)
            address(Modifier.fillMaxWidth())
        }
        Glass(backdrop, Modifier.fillMaxWidth().height(50.dp), 25.dp, tint = ink.glass) {
            Row(Modifier.fillMaxSize().padding(horizontal = 6.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                back()
                Round(Glyph.FORWARD, "Forward", 50.dp, tab.canForward, { b.sheet = Sheet.HISTORY_FORWARD }) { b.forward() }
                Round(Glyph.SHARE, "Share", 50.dp, !tab.start) { b.share() }
                Round(Glyph.LIBRARY, "Library", 50.dp, long = { if (!tab.start) b.sheet = Sheet.BOOKMARK }) { b.sheet = Sheet.LIBRARY }
                tabsButton()
            }
        }
    }
}

@Composable
private fun TabStrip(b: Browser, tabs: List<Tab>, backdrop: Backdrop) {
    val ink = LocalInk.current
    Glass(backdrop, Modifier.fillMaxWidth().height(38.dp), 19.dp, tint = ink.glass) {
        LazyRow(Modifier.fillMaxSize().clip(CircleShape).padding(3.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            items(tabs, { it.id }) { t ->
                Row(
                    Modifier.widthIn(80.dp, 170.dp).height(32.dp).clip(CircleShape).background(if (t === b.active) ink.card else Color.Transparent).press { b.select(t) }.padding(horizontal = 12.dp),
                    Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
                ) {
                    T(t.name, Modifier.weight(1f, false), 13.sp)
                    if (t === b.active) Icon(Glyph.CLOSE, 14.dp, ink.faint, Modifier.press("Close tab") { b.close(t) })
                }
            }
        }
    }
}

@Composable
private fun BoxScope.FindBar(b: Browser, backdrop: Backdrop, edge: Dp) {
    val ink = LocalInk.current
    val place = if (LocalDesk.current != null) Modifier.align(Alignment.TopEnd).padding(12.dp, edge + 8.dp).width(400.dp) else Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(12.dp, 0.dp, 12.dp, edge + 8.dp)
    var text by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Glass(backdrop, place.height(54.dp), 27.dp, tint = ink.card.copy(alpha = 0.92f), least = 14.dp) {
        Row(Modifier.fillMaxSize().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).padding(start = 14.dp)) {
                if (text.isEmpty()) T("Find in page", color = ink.faint)
                androidx.compose.foundation.text.BasicTextField(
                    text, { text = it; b.find(it) }, Modifier.fillMaxWidth().focusRequester(focus),
                    textStyle = androidx.compose.ui.text.TextStyle(color = ink.text, fontSize = 16.sp), singleLine = true,
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions { b.active?.page?.findNext(true) },
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(ink.accent),
                )
            }
            if (text.isNotEmpty()) T("${b.found.first} of ${b.found.second}", size = 14.sp)
            Round(Glyph.UP, "Previous", 42.dp) { b.active?.page?.findNext(false) }
            Round(Glyph.DOWN, "Next", 42.dp) { b.active?.page?.findNext(true) }
            Round(Glyph.CLOSE, "Done", 42.dp, tap = b::endFind)
        }
    }
}

@Composable
private fun BoxScope.PickBar(b: Browser, backdrop: Backdrop, nav: Dp) {
    Glass(backdrop, Modifier.align(Alignment.BottomCenter).widthIn(max = 560.dp).fillMaxWidth().padding(12.dp, 0.dp, 12.dp, nav + 8.dp).height(62.dp), 31.dp, tint = LocalInk.current.glass) {
        Row(Modifier.fillMaxSize().padding(start = 20.dp, end = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            T("Tap anything to make it go away", Modifier.weight(1f), 14.sp, lines = 2)
            Button("Undo", main = false) { b.endPicking(false) }
            Button("Done") { b.endPicking(true) }
        }
    }
}

@Composable
private fun BoxScope.Toast(b: Browser, nav: Dp) {
    val ink = LocalInk.current
    val text = b.toast ?: return
    LaunchedEffect(text) { delay(2200); b.toast = null }
    Box(Modifier.align(Alignment.BottomCenter).padding(24.dp, 0.dp, 24.dp, nav + 74.dp).clip(CircleShape).background(ink.text).padding(18.dp, 11.dp)) { T(text, size = 14.sp, color = ink.ground, lines = 2) }
}

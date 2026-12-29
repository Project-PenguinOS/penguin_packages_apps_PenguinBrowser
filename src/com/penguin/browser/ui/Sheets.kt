/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.penguin.browser.ui

import android.app.DownloadManager
import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.penguin.browser.core.*
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** Something that slides over the page from below; a tap beside it puts it away. */
/** Set while a drawer is on its way out; call it when the drawer is gone. */
val LocalLeave = androidx.compose.runtime.compositionLocalOf<(() -> Unit)?> { null }

@Composable
fun Drawer(close: () -> Unit, bottom: Dp, content: @Composable ColumnScope.() -> Unit) {
    val ink = LocalInk.current
    val rise = remember { androidx.compose.animation.core.Animatable(1f) }
    val leave = LocalLeave.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var tall by remember { mutableStateOf(1) }
    val desk = LocalDesk.current
    androidx.activity.compose.BackHandler(leave == null, close)
    LaunchedEffect(leave != null) {
        if (leave == null) rise.animateTo(0f, androidx.compose.animation.core.spring(0.86f, 420f))
        else { rise.animateTo(1f, androidx.compose.animation.core.spring(1f, 700f, 0.01f)); leave() }
    }
    if (desk != null) {
        Float(close, bottom, rise, content)
        return
    }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.34f * (1 - rise.value.coerceIn(0f, 1f)))).clickable(null, null, onClick = close)) {
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.86f).dp)
                .onSizeChanged { tall = it.height.coerceAtLeast(1) }.graphicsLayer { translationY = rise.value * size.height }.clip(RoundedCornerShape(topStart = 34.dp, topEnd = 34.dp)).background(ink.ground).clickable(null, null) {}
        ) {
            Box(
                Modifier.fillMaxWidth().height(24.dp).draggable(
                    androidx.compose.foundation.gestures.rememberDraggableState { d -> scope.launch { rise.snapTo((rise.value + d / tall).coerceAtLeast(0f)) } },
                    androidx.compose.foundation.gestures.Orientation.Vertical,
                    onDragStopped = { v -> if (rise.value > 0.3f || v > 1500f) close() else rise.animateTo(0f) },
                ), Alignment.Center,
            ) { Box(Modifier.size(40.dp, 5.dp).background(ink.faint.copy(alpha = 0.4f), CircleShape)) }
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp, 12.dp, 16.dp, bottom + 18.dp), content = content)
        }
    }
}

/** A [Drawer] in a wide window: a card under what opened it, or in the middle. */
@Composable
private fun Float(close: () -> Unit, bottom: Dp, rise: androidx.compose.animation.core.Animatable<Float, *>, content: @Composable ColumnScope.() -> Unit) {
    val ink = LocalInk.current
    val spot = LocalSpot.current
    val view = androidx.compose.ui.platform.LocalView.current
    LaunchedEffect(Unit) { view.windowInsetsController?.hide(android.view.WindowInsets.Type.ime()) }
    val shape = RoundedCornerShape(28.dp)
    var pivot by remember { mutableStateOf(0.5f) }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = if (spot != null) 0f else 0.34f * (1 - rise.value.coerceIn(0f, 1f)))).clickable(null, null, onClick = close)) {
        Column(
            Modifier.layout { m, c ->
                val gap = 10.dp.roundToPx()
                val low = c.maxHeight - bottom.roundToPx() - gap
                val w = minOf(420.dp.roundToPx(), c.maxWidth - 2 * gap)
                // Under the spot, or as low as it can be if that leaves too little.
                val under = spot == null || spot.y < low - 380.dp.roundToPx()
                val at = if (spot == null) 48.dp.roundToPx() else if (under) spot.y.roundToInt().coerceAtLeast(gap) else gap
                val p = m.measure(androidx.compose.ui.unit.Constraints(w, w, 0, (low - at).coerceIn(0, 760.dp.roundToPx())))
                val from = if (under) at else minOf(spot!!.y.roundToInt(), low - p.height).coerceAtLeast(gap)
                val x = if (spot == null) (c.maxWidth - w) / 2 else (spot.x.roundToInt() - w / 2).coerceIn(gap, c.maxWidth - w - gap)
                pivot = if (spot == null) 0.5f else ((spot.x - x) / w).coerceIn(0f, 1f)
                layout(c.maxWidth, c.maxHeight) { p.place(x, if (spot == null) from + (low - from - p.height) / 2 else from) }
            }.graphicsLayer {
                val g = 1 - rise.value
                alpha = (g * 1.6f).coerceIn(0f, 1f)
                scaleX = 0.9f + 0.1f * g
                scaleY = scaleX
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(pivot, if (spot == null) 0.5f else 0f)
            }.shadow(18.dp, shape).background(ink.ground).border(0.5.dp, ink.faint.copy(alpha = 0.3f), shape).clickable(null, null) {}
                .verticalScroll(rememberScrollState()).padding(14.dp), content = content,
        )
    }
}

@Composable
fun BoxScope.Sheets(b: Browser, nav: Dp, ime: Dp) {
    val bottom = maxOf(nav, ime)
    val done = { b.sheet = null }
    var last by remember { mutableStateOf(b.sheet) }
    b.sheet?.let { last = it }
    val desk = LocalDesk.current
    androidx.compose.runtime.CompositionLocalProvider(LocalLeave provides if (b.sheet == null && last != null) ({ last = null; desk?.spot = null }) else null, LocalSpot provides desk?.spot) { when (last) {
        null -> {}
        Sheet.MENU -> Drawer(done, bottom) { MenuSheet(b) }
        Sheet.CUSTOMISE -> Drawer(done, bottom) { CustomiseSheet(b) }
        Sheet.SITE -> Drawer(done, bottom) { SiteSheet(b) }
        Sheet.SETTINGS -> Drawer(done, bottom) { SettingsSheet(b) }
        Sheet.LIBRARY -> Drawer(done, bottom) { LibrarySheet(b) }
        Sheet.PRIVACY -> Drawer(done, bottom) { PrivacySheet(b) }
        Sheet.DOWNLOADS -> Drawer(done, bottom) { DownloadSheet(b) }
        Sheet.PROFILES -> Drawer(done, bottom) { ProfileSheet(b) }
        Sheet.SCRIPTS -> Drawer(done, bottom) { ScriptSheet(b) }
        Sheet.WATCH -> Drawer(done, bottom) { WatchSheet(b) }
        Sheet.SHORTCUT -> Drawer(done, bottom) { ShortcutSheet(b) }
        Sheet.START -> Drawer(done, bottom) { StartSheet(b) }
        Sheet.BOOKMARK -> Drawer(done, bottom) { BookmarkSheet(b) }
        Sheet.EXTENSIONS -> Drawer(done, bottom) { ExtensionsSheet(b) }
        Sheet.EXTENSION -> Drawer(done, bottom) { ExtensionSheet(b) }
        Sheet.CLEAR -> Drawer(done, bottom) { ClearSheet(b) }
        Sheet.HISTORY_BACK, Sheet.HISTORY_FORWARD -> Drawer(done, bottom) { StepsSheet(b, last == Sheet.HISTORY_BACK) }
    } }
    if (b.private && !b.prefs.lockOffered && b.activity.getSystemService(android.app.KeyguardManager::class.java).isDeviceSecure) {
        val settle = { on: Boolean -> b.prefs.lockPrivate = on; b.prefs.lockOffered = true }
        Drawer({ settle(false) }, bottom) {
            Icon(Glyph.LOCK, 46.dp, LocalInk.current.accent, Modifier.align(Alignment.CenterHorizontally).padding(top = 10.dp))
            T("Keep private tabs behind a lock?", Modifier.fillMaxWidth().padding(6.dp, 16.dp, 6.dp, 6.dp), 21.sp, weight = FontWeight.Bold, lines = 2, align = TextAlign.Center)
            T("When you switch away, only your fingerprint or screen lock opens them again. Settings has a switch for this.", Modifier.padding(12.dp, 0.dp, 12.dp, 22.dp), color = LocalInk.current.faint, lines = 5, align = TextAlign.Center)
            Button("Lock them", Modifier.fillMaxWidth()) { settle(true) }
            Button("Leave them open", Modifier.fillMaxWidth().padding(top = 10.dp), false) { settle(false) }
        }
    }
    b.pressed?.let { p -> androidx.compose.runtime.CompositionLocalProvider(LocalSpot provides p.at) { Drawer({ b.pressed = null }, bottom) { LinkSheet(b, p) } } }
    b.place?.let { at -> androidx.compose.runtime.CompositionLocalProvider(LocalSpot provides at) { Drawer({ b.place = null }, bottom) { GroupMenu(b) { b.place = null } } } }
    b.menu?.let { (t, at) -> androidx.compose.runtime.CompositionLocalProvider(LocalSpot provides at) { Drawer({ b.menu = null }, bottom) { TabMenu(b, t) { b.menu = null } } } }
    b.extensions.popup?.let { p ->
        val at = remember(p) { desk?.spot }
        androidx.compose.runtime.CompositionLocalProvider(LocalSpot provides at) { Drawer(b.extensions::closePopup, bottom) { PopupSheet(b, p) } }
    }
    b.question?.let { q ->
        Drawer({ b.question = null; q.no() }, bottom) {
            T(q.title, Modifier.padding(6.dp, 6.dp), 21.sp, weight = FontWeight.Bold, lines = 2)
            T(q.text, Modifier.padding(6.dp, 4.dp, 6.dp, 20.dp), color = LocalInk.current.faint, lines = 18)
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
                Button(q.noText, Modifier.weight(1f), false) { b.question = null; q.no() }
                Button(q.yesText, Modifier.weight(1f)) { b.question = null; q.yes() }
            }
        }
    }
}

private class Tool(val id: String, val name: String, val glyph: Glyph, val page: Boolean = true, val on: (Browser) -> Boolean = { false }, val run: (Browser) -> Unit)

private val tools =
    listOf(
        Tool("share", "Share", Glyph.SHARE) { it.sheet = null; it.share() },
        Tool("bookmark", "Bookmark", Glyph.BOOKMARK) { it.sheet = Sheet.BOOKMARK },
        Tool("reading", "Read later", Glyph.READING) { b -> b.sheet = null; b.active?.let { b.addReading(it.url, it.name) } },
        Tool("library", "Library", Glyph.LIBRARY, false) { it.sheet = Sheet.LIBRARY },
        Tool("reader", "Reader", Glyph.READER, on = { it.active?.reader != null }) { b -> b.sheet = null; b.active?.let { if (it.reader != null) it.reader = null else b.showReader(it) } },
        Tool("listen", "Listen", Glyph.LISTEN, on = { it.speaking && it.listening === it.active }) { it.sheet = null; it.listen() },
        Tool("find", "Find in page", Glyph.FIND) { it.sheet = null; it.finding = true },
        Tool("translate", "Translate", Glyph.TRANSLATE) { it.sheet = null; it.translate() },
        Tool("hide", "Hide items", Glyph.ERASE) { it.sheet = null; it.startPicking() },
        Tool("desktop", "Desktop site", Glyph.DESKTOP, on = { it.active?.let(it::desktop) == true }) { b -> b.sheet = null; b.active?.let { it.flipped = !it.flipped; b.go(it.url, it) } },
        Tool("dark", "Dark page", Glyph.MOON, on = { it.prefs.dark && it.prefs.site(Address.host(it.active?.url.orEmpty())).dark }) { b ->
            val host = Address.host(b.active?.url.orEmpty())
            if (!b.prefs.dark) b.prefs.dark = true else b.prefs.setSite(host, b.prefs.site(host).let { it.copy(dark = !it.dark) }, !b.private)
            b.active?.page?.applySettings(b.active!!.url)
            if (b.activity.resources.configuration.uiMode and 0x30 != 0x20) b.say("This shows when the phone is in dark mode")
        },
        Tool("bar", "Hide the bar", Glyph.HIDE) { it.sheet = null; it.hideBar() },
        Tool("watch", "Tell me of changes", Glyph.BELL) { it.sheet = Sheet.WATCH },
        Tool("print", "Print or save PDF", Glyph.PRINT) { it.sheet = null; it.print() },
        Tool("draw", "Draw on page", Glyph.PEN) { it.sheet = null; it.draw() },
        Tool("home", "Add to home", Glyph.HOME) { it.sheet = Sheet.SHORTCUT },
        Tool("downloads", "Downloads", Glyph.DOWNLOAD, false) { it.sheet = Sheet.DOWNLOADS },
        Tool("private", "New private tab", Glyph.MASK, false) { it.sheet = null; it.newTab(null, private = true) },
        Tool("extensions", "Extensions", Glyph.PUZZLE, false) { it.sheet = Sheet.EXTENSIONS },
        Tool("scripts", "Scripts", Glyph.CODE, false) { it.sheet = Sheet.SCRIPTS },
    )

private fun order(b: Browser): List<String> = b.prefs.menu.split(',').filter { it.isNotEmpty() }.ifEmpty { tools.map { it.id } }

@Composable
private fun ColumnScope.MenuSheet(b: Browser) {
    val ink = LocalInk.current
    val tab = b.active ?: return
    if (!tab.start) {
        val host = Address.host(tab.url)
        Row(Modifier.fillMaxWidth().padding(6.dp, 4.dp, 0.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { T(tab.name, size = 18.sp, weight = FontWeight.Bold); T(b.site(tab.url), size = 14.sp, color = ink.faint) }
            if (tab.canForward) Round(Glyph.FORWARD, "Forward") { b.sheet = null; b.forward() }
            Round(Glyph.RELOAD, "Reload") { b.sheet = null; b.reload() }
        }
        Card {
            if (Extension.isPage(tab.url)) Line("Part of an extension", Glyph.PUZZLE) { b.extensions.shown = b.extensions.find(Extension.idOf(tab.url)); b.sheet = Sheet.EXTENSION }
            else Line(if (Address.safe(tab.url)) "Connection is encrypted" else "Connection is not encrypted", if (Address.safe(tab.url)) Glyph.LOCK else Glyph.OPEN_LOCK, "${tab.blocked.values.sum()} tracker requests stopped here") { b.sheet = Sheet.PRIVACY }
            Row(Modifier.fillMaxWidth().padding(16.dp, 4.dp, 8.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Glyph.TEXT, 23.dp, ink.accent)
                T("Text size", Modifier.weight(1f).padding(start = 14.dp))
                val site = b.prefs.site(host)
                val now = if (site.zoom > 0) site.zoom else b.prefs.zoom
                val set = { z: Int -> b.prefs.setSite(host, site.copy(zoom = z), !b.private); tab.page?.applySettings(tab.url) ?: Unit }
                Round(Glyph.DOWN, "Smaller", 42.dp) { set((now - 10).coerceAtLeast(50)) }
                T("$now%", Modifier.press("Back to normal") { set(0) }, weight = FontWeight.Medium)
                Round(Glyph.UP, "Larger", 42.dp) { set((now + 10).coerceAtMost(300)) }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
    order(b).mapNotNull { id -> tools.firstOrNull { it.id == id } }.filter { !it.page || !tab.start }.chunked(4).forEach { row ->
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), Arrangement.spacedBy(8.dp)) {
            row.forEach { t ->
                val on = t.on(b)
                Column(
                    Modifier.weight(1f).height(86.dp).clip(RoundedCornerShape(22.dp)).background(if (on) ink.accent else ink.card.copy(alpha = 0.86f)).press { t.run(b) }.padding(6.dp),
                    Arrangement.Center, Alignment.CenterHorizontally,
                ) {
                    Icon(t.glyph, 25.dp, if (on) ink.card else ink.accent)
                    T(t.name, Modifier.padding(top = 7.dp), 12.sp, if (on) ink.card else ink.text, lines = 2, align = TextAlign.Center)
                }
            }
            repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
    Spacer(Modifier.height(8.dp))
    val more = b.extensions.entries(null)
    if (more.isNotEmpty() && !tab.start) {
        Card { more.forEach { (e, name, run) -> Line(name, Glyph.PUZZLE, e.name.takeIf { it != name }) { b.sheet = null; run() } } }
        Spacer(Modifier.height(12.dp))
    }
    Card {
        if (!tab.start) Line("Settings for this site", Glyph.GEAR) { b.sheet = Sheet.SITE }
        Line("Settings", Glyph.GEAR) { b.sheet = Sheet.SETTINGS }
        Line("Arrange these tools", Glyph.PEN) { b.sheet = Sheet.CUSTOMISE }
    }
}

@Composable
private fun ColumnScope.CustomiseSheet(b: Browser) {
    val now = order(b)
    Heading("Shown", "Reset") { b.prefs.menu = "" }
    Card {
        now.forEachIndexed { i, id ->
            val t = tools.firstOrNull { it.id == id } ?: return@forEachIndexed
            Line(t.name, t.glyph, trailing = {
                Row {
                    Round(Glyph.UP, "Move up", 38.dp, i > 0) { b.prefs.menu = now.toMutableList().apply { add(i - 1, removeAt(i)) }.joinToString(",") }
                    Round(Glyph.CLOSE, "Remove", 38.dp, now.size > 1) { b.prefs.menu = (now - id).joinToString(",") }
                }
            })
        }
    }
    val rest = tools.filter { it.id !in now }
    if (rest.isNotEmpty()) { Heading("Not shown"); Card { rest.forEach { t -> Line(t.name, t.glyph, value = "Add") { b.prefs.menu = (now + t.id).joinToString(",") } } } }
}

@Composable
private fun ColumnScope.SiteSheet(b: Browser) {
    val tab = b.active ?: return
    val host = Address.host(tab.url)
    val s = b.prefs.site(host)
    fun set(n: Site, reload: Boolean = false) { b.prefs.setSite(host, n, !tab.private); tab.page?.applySettings(tab.url); if (reload) b.reload() }
    T(host, Modifier.padding(6.dp, 4.dp, 6.dp, 12.dp), 20.sp, weight = FontWeight.Bold)
    Card {
        Switch("Always open the reader", s.reader, Glyph.READER) { set(s.copy(reader = it)) }
        Switch("Always ask for the desktop site", s.desktop, Glyph.DESKTOP) { set(s.copy(desktop = it), true) }
        Switch("Block trackers", s.shield, Glyph.SHIELD, "Turn off if the site doesn't work") { set(s.copy(shield = it), true) }
        Switch("Allow dark page", s.dark, Glyph.MOON) { set(s.copy(dark = it)) }
        Switch("Play protected video", s.guarded, Glyph.LOCK, "Opens the site with Android's WebView") { b.guard(tab, it) }
        if (s.hidden.isNotEmpty()) Line("Bring back ${s.hidden.size} hidden items", Glyph.ERASE) { b.showHidden() }
    }
    Heading("This site may use")
    val o = listOf("" to "General setting", Prefs.ASK to "Ask", Prefs.ALLOW to "Allow", Prefs.DENY to "Don't allow")
    Card {
        Choice("Camera", o, s.camera) { set(s.copy(camera = it)) }
        Choice("Microphone", o, s.microphone) { set(s.copy(microphone = it)) }
        Choice("Location", o, s.location) { set(s.copy(location = it)) }
    }
}

@Composable
private fun ColumnScope.SettingsSheet(b: Browser) {
    val p = b.prefs
    val engines = Engine.entries.map { it.name to it.label }
    T("Settings", Modifier.padding(6.dp, 4.dp), 24.sp, weight = FontWeight.Bold)
    Heading("Search")
    Card {
        Choice("Search with", engines, p.engine) { p.engine = it }
        Choice("In private tabs", listOf("" to "The same") + engines, p.privateEngine) { p.privateEngine = it }
        Switch("Suggest searches while I type", p.suggestions, detail = "Sends what you type to Google") { p.suggestions = it }
        Switch("Show recent searches", p.recentSearches) { p.recentSearches = it; if (!it) p.searches = emptyList() }
    }
    Heading("Tabs")
    Card {
        if (!b.wide) Choice("Bar", listOf("compact" to "Small", "bottom" to "Bottom", "top" to "Top"), p.layout) { p.layout = it }
        else Choice("Tabs", listOf(false to "Along the top", true to "Down the side"), p.aside) { p.aside = it }
        if (b.wide) Choice("Auto-hide the tabs", TUCKS, p.tuck) { b.tuck(it) }
        else Choice("Auto-hide the bar", listOf("" to "Off", Prefs.HIDE to "On"), p.tuck.takeIf { it == Prefs.HIDE }.orEmpty()) { b.tuck(it) }
        Switch("Desktop sites in wide windows", p.desktop) { p.desktop = it; b.active?.takeIf { b.wide && !it.start }?.let { b.reload() } }
        Switch("Open new tabs in the background", p.background) { p.background = it }
        Choice("Close tabs I haven't used for", listOf(0 to "Never", 1 to "A day", 7 to "A week", 30 to "A month"), p.closeAfter) { p.closeAfter = it }
        Line("Profiles", Glyph.PERSON, value = "${p.profiles.size}") { b.sheet = Sheet.PROFILES }
        Switch("Lock private tabs", p.lockPrivate, detail = "Asks for your fingerprint or screen lock") { p.lockPrivate = it }
    }
    Heading("Privacy and safety")
    Card {
        Switch("Block trackers", p.shield) { p.shield = it }
        Switch("Stop sites following me", p.crossSite, detail = "Blocks cookies from other sites on a page") { p.crossSite = it }
        Switch("Block all cookies", !p.cookies, detail = "Most sign-ins stop working") { p.cookies = !it }
        Switch("Block pop-ups", p.popups) { p.popups = it }
        Switch("Warn about unencrypted sites", p.httpWarning) { p.httpWarning = it }
        Line("What was stopped", Glyph.SHIELD) { b.sheet = Sheet.PRIVACY }
    }
    Heading("Sites may use")
    val o = listOf(Prefs.ASK to "Ask", Prefs.ALLOW to "Allow", Prefs.DENY to "Don't allow")
    Card {
        Choice("Camera", o, p.camera) { p.camera = it }
        Choice("Microphone", o, p.microphone) { p.microphone = it }
        Choice("Location", o, p.location) { p.location = it }
    }
    Heading("Pages")
    Card {
        Choice("Text size", listOf(85, 100, 115, 130, 150, 175).map { it to "$it%" }, p.zoom) { p.zoom = it; b.tabs.forEach { t -> t.page?.applySettings(t.url) } }
        Switch("Dark pages", p.dark, detail = "Darkens sites that have no dark mode of their own") { p.dark = it; b.tabs.forEach { t -> t.page?.applySettings(t.url) } }
        Switch("Open articles in the reader", p.reader) { p.reader = it }
        Switch("Keep the reading list offline", p.offline) { p.offline = it }
        Line("Extensions", Glyph.PUZZLE, value = "${b.extensions.all.size}".takeIf { it != "0" }) { b.sheet = Sheet.EXTENSIONS }
        Line("Scripts", Glyph.CODE, "Small programs that change pages") { b.sheet = Sheet.SCRIPTS }
        Line("Filling in forms", Glyph.PEN, "Choose the app that keeps your passwords and addresses") {
            runCatching { b.activity.startActivity(Intent(android.provider.Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE, android.net.Uri.parse("package:none"))) }.onFailure { b.say("Look for Autofill in the phone's settings") }
        }
    }
    Heading("Your data")
    Card {
        Line("Clear history and site data", Glyph.TRASH, danger = true) { b.sheet = Sheet.CLEAR }
        Line("Import", Glyph.DOWNLOAD, "Bookmarks and history from another browser") { b.activity.chooseImport() }
        Line("Export", Glyph.SHARE, "The file isn't encrypted, so keep it safe") { b.activity.chooseExport() }
        Line("Use as the default browser", Glyph.CHECK) {
            val roles = b.activity.getSystemService(android.app.role.RoleManager::class.java)
            if (roles.isRoleHeld(android.app.role.RoleManager.ROLE_BROWSER)) b.say("It already is")
            else @Suppress("DEPRECATION") b.activity.startActivityForResult(roles.createRequestRoleIntent(android.app.role.RoleManager.ROLE_BROWSER), 7)
        }
    }
}

@Composable
private fun ColumnScope.ClearSheet(b: Browser) {
    var span by remember { mutableStateOf(3_600_000L) }
    var all by remember { mutableStateOf(false) }
    T("Clear history", Modifier.padding(6.dp, 4.dp, 6.dp, 12.dp), 22.sp, weight = FontWeight.Bold)
    Card {
        Choice("From the last", listOf(3_600_000L to "Hour", 86_400_000L to "Day", 172_800_000L to "Two days", 0L to "All of it"), span) { span = it }
        if (b.prefs.profiles.size > 1) Switch("In every profile", all) { all = it }
    }
    T("Cookies and site data are cleared completely, whatever time you choose, so you'll be signed out of sites.", Modifier.padding(8.dp, 14.dp), 14.sp, LocalInk.current.faint, lines = 4)
    Button("Clear", Modifier.fillMaxWidth()) { b.clear(if (span == 0L) 0L else System.currentTimeMillis() - span, all); b.sheet = null }
}

@Composable
fun ColumnScope.LibrarySheet(b: Browser, only: Int? = null) {
    var part by remember(only) { mutableStateOf(only ?: 0) }
    var find by remember { mutableStateOf("") }
    var marks by remember { mutableStateOf(emptyList<Entry>()) }
    var past by remember { mutableStateOf(emptyList<Entry>()) }
    var later by remember { mutableStateOf(emptyList<Entry>()) }
    var folder by remember { mutableStateOf<String?>(null) }
    var edit by remember { mutableStateOf<Entry?>(null) }
    LaunchedEffect(b.changes, find) {
        val p = b.profile
        b.load({ Triple(bookmarks(find), history(p, find), reading().filter { find.isEmpty() || it.title.contains(find, true) }) }) { (x, y, z) -> marks = x; past = y; later = z }
    }
    val open = { e: Entry -> b.sheet = null; b.grid = false; b.go(e.url) }
    edit?.let { e ->
        var name by remember(e) { mutableStateOf(e.title) }
        var url by remember(e) { mutableStateOf(e.url) }
        var into by remember(e) { mutableStateOf(e.folder) }
        Heading("Edit bookmark")
        Field(name, "Name") { name = it }
        Field(url, "Address", Modifier.padding(top = 8.dp)) { url = it }
        Field(into, "Folder", Modifier.padding(top = 8.dp)) { into = it }
        Row(Modifier.padding(vertical = 14.dp), Arrangement.spacedBy(10.dp)) {
            Button("Delete", Modifier.weight(1f), false) { b.io { removeBookmark(e.url) }; edit = null }
            Button("Save", Modifier.weight(1f)) { b.io { removeBookmark(e.url); addBookmark(Entry(url.trim(), name, e.time, into.trim())) }; edit = null }
        }
        return
    }
    if (only == null) Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), Arrangement.spacedBy(8.dp)) {
        listOf("Bookmarks", "Read later", "History").forEachIndexed { i, n -> Chip(n, part == i) { part = i } }
    }
    Field(find, "Search") { find = it }
    Spacer(Modifier.height(12.dp))
    when (part) {
        0 -> {
            val folders = marks.map { it.folder }.filter { it.isNotEmpty() }.distinct()
            if (folder == null && find.isEmpty() && marks.isNotEmpty()) {
                Heading("Saved lately")
                Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                    marks.sortedByDescending { it.time }.take(8).forEach { e ->
                        val host = Address.host(e.url)
                        Column(Modifier.width(156.dp).clip(RoundedCornerShape(24.dp)).background(LocalInk.current.card).press(long = { edit = e }) { open(e) }.padding(16.dp)) {
                            SiteTile(host, b.icons[host], 52.dp)
                            T(e.title.ifEmpty { host }, Modifier.padding(top = 14.dp), 15.sp, weight = FontWeight.SemiBold)
                            T(host, size = 13.sp, color = LocalInk.current.faint)
                        }
                    }
                }
                Heading("Everything")
            }
            if (folder != null) Heading(folder!!, "All") { folder = null }
            if (marks.isEmpty()) Card { Line("No bookmarks", Glyph.BOOKMARK) }
            else Card {
                if (folder == null && find.isEmpty()) folders.forEach { f -> Line(f, Glyph.LIBRARY, value = "${marks.count { it.folder == f }}") { folder = f } }
                marks.filter { find.isNotEmpty() || it.folder == folder.orEmpty() }.forEach { e -> Line(e.title.ifEmpty { e.url }, Glyph.BOOKMARK, Address.host(e.url), long = { edit = e }) { open(e) } }
            }
            if (marks.isNotEmpty()) T("Hold a bookmark to edit it", Modifier.padding(8.dp, 10.dp), 13.sp, LocalInk.current.faint)
        }
        1 -> Card {
            if (later.isEmpty()) Line("Nothing saved for later", Glyph.READING)
            later.forEach { e ->
                Line(e.title, Glyph.READING, Address.host(e.url) + if (e.offline != null) " · on this phone" else "", trailing = {
                    Round(Glyph.CLOSE, "Remove", 38.dp) { e.offline?.let { java.io.File(it).delete() }; b.io { removeReading(e.url) } }
                }) { b.sheet = null; b.grid = false; b.openReading(e) }
            }
        }
        2 -> {
            if (past.isEmpty()) Card { Line("No history", Glyph.HISTORY) }
            val days = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM)
            past.take(200).groupBy { days.format(java.util.Date(it.time)) }.forEach { (day, l) ->
                Heading(day)
                Card { l.forEach { e -> Line(e.title.ifEmpty { e.url }, detail = Address.host(e.url), trailing = { Round(Glyph.CLOSE, "Forget", 38.dp) { b.io { forget(e.url) } } }) { open(e) } } }
            }
            if (past.isNotEmpty()) Button("Clear history", Modifier.fillMaxWidth().padding(top = 16.dp), false) { b.sheet = Sheet.CLEAR }
        }
    }
}

@Composable
private fun ColumnScope.BookmarkSheet(b: Browser) {
    val tab = b.active ?: return
    var name by remember { mutableStateOf(tab.name) }
    var folder by remember { mutableStateOf(FAVOURITES) }
    var folders by remember { mutableStateOf(emptyList<String>()) }
    var had by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { b.load({ bookmarks() }) { l -> folders = l.map { it.folder }.distinct(); l.firstOrNull { it.url == tab.url }?.let { had = true; name = it.title; folder = it.folder } } }
    Heading(if (had) "Edit bookmark" else "New bookmark")
    Field(name, "Name") { name = it }
    Row(Modifier.padding(vertical = 12.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
        (listOf(FAVOURITES, "") + folders).distinct().forEach { f -> Chip(f.ifEmpty { "No folder" }, folder == f) { folder = f } }
    }
    Field(folder, "Folder name") { folder = it }
    Row(Modifier.padding(top = 14.dp), Arrangement.spacedBy(10.dp)) {
        if (had) Button("Delete", Modifier.weight(1f), false) { b.io { removeBookmark(tab.url) }; b.sheet = null }
        Button("Save", Modifier.weight(1f)) { val e = Entry(tab.url, name, System.currentTimeMillis(), folder.trim()); b.io { addBookmark(e) }; b.sheet = null; b.say("Saved") }
    }
}

@Composable
private fun ColumnScope.PrivacySheet(b: Browser) {
    val ink = LocalInk.current
    val tab = b.active
    var report by remember { mutableStateOf(emptyList<Triple<String, Int, Int>>()) }
    LaunchedEffect(Unit) { b.load({ report() }) { report = it } }
    if (tab != null && !tab.start) {
        T(Address.host(tab.url), Modifier.padding(6.dp, 4.dp, 6.dp, 12.dp), 20.sp, weight = FontWeight.Bold)
        Card {
            val c = tab.page?.certificate
            if (c == null) Line("Not encrypted", Glyph.OPEN_LOCK, "Others on the network can read this page", danger = true)
            else {
                val f = java.text.DateFormat.getDateInstance()
                Line("Encrypted", Glyph.LOCK, "Certificate for ${c.issuedTo.cName}")
                Line("Vouched for by", detail = listOf(c.issuedBy.cName, c.issuedBy.oName).filter { !it.isNullOrEmpty() }.joinToString(", "))
                Line("Valid", detail = "${f.format(c.validNotBeforeDate)} to ${f.format(c.validNotAfterDate)}")
            }
        }
        Heading("Stopped on this page")
        Card { if (tab.blocked.isEmpty()) Line("Nothing", Glyph.SHIELD) else tab.blocked.entries.sortedByDescending { it.value }.forEach { (h, n) -> Line(h, value = "$n") } }
    }
    Heading("Last 30 days")
    Card {
        if (report.isEmpty()) Line("Nothing stopped yet", Glyph.SHIELD)
        report.take(40).forEach { (h, n, s) -> Line(h, detail = if (s == 1) "On 1 site" else "On $s sites", value = "$n") }
    }
}

@Composable
private fun ColumnScope.DownloadSheet(b: Browser) {
    val m = remember { b.activity.getSystemService(DownloadManager::class.java) }
    class D(val id: Long, val name: String, val done: Long, val size: Long, val state: Int, val mime: String?)
    var list by remember { mutableStateOf(emptyList<D>()) }
    LaunchedEffect(Unit) {
        while (true) {
            list = m.query(DownloadManager.Query()).use { c ->
                buildList {
                    while (c.moveToNext()) {
                        fun s(k: String) = c.getString(c.getColumnIndexOrThrow(k))
                        fun l(k: String) = c.getLong(c.getColumnIndexOrThrow(k))
                        add(D(l(DownloadManager.COLUMN_ID), s(DownloadManager.COLUMN_TITLE).orEmpty(), l(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR), l(DownloadManager.COLUMN_TOTAL_SIZE_BYTES), l(DownloadManager.COLUMN_STATUS).toInt(), s(DownloadManager.COLUMN_MEDIA_TYPE)))
                    }
                }.sortedByDescending { it.id }
            }
            kotlinx.coroutines.delay(700)
        }
    }
    T("Downloads", Modifier.padding(6.dp, 4.dp, 6.dp, 12.dp), 22.sp, weight = FontWeight.Bold)
    Card {
        if (list.isEmpty()) Line("Nothing downloaded", Glyph.DOWNLOAD, "Files go to the phone's Downloads folder")
        list.forEach { d ->
            val size = { n: Long -> android.text.format.Formatter.formatShortFileSize(b.activity, n) }
            val state = when (d.state) {
                DownloadManager.STATUS_SUCCESSFUL -> size(d.size)
                DownloadManager.STATUS_FAILED -> "Didn't finish"
                else -> if (d.size > 0) "${size(d.done)} of ${size(d.size)}" else size(d.done)
            }
            Line(d.name, Glyph.DOWNLOAD, state, trailing = {
                Round(Glyph.TRASH, "Delete ${d.name}", 38.dp) { b.question = Question("Delete this file?", "${d.name} will be removed from the phone.", "Delete") { m.remove(d.id) } }
            }) {
                val uri = m.getUriForDownloadedFile(d.id)
                if (uri != null) runCatching { b.activity.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, d.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }.onFailure { b.say("No app can open this file") }
            }
        }
    }
}

@Composable
private fun ColumnScope.ProfileSheet(b: Browser) {
    var name by remember { mutableStateOf("") }
    var color by remember { mutableStateOf(1) }
    T("Profiles", Modifier.padding(6.dp, 4.dp), 22.sp, weight = FontWeight.Bold)
    T("Each has its own sign-ins, history and tab groups. Bookmarks are shared.", Modifier.padding(6.dp, 2.dp, 6.dp, 12.dp), 14.sp, LocalInk.current.faint, lines = 3)
    Card {
        b.prefs.profiles.forEach { p ->
            Line(p.name, trailing = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (p.id == b.profile) Icon(Glyph.CHECK, 22.dp, LocalInk.current.accent)
                    Box(Modifier.padding(8.dp).size(20.dp).background(profileColors[p.color % profileColors.size], CircleShape))
                    if (p.id != "Default") Round(Glyph.TRASH, "Delete ${p.name}", 38.dp) { b.question = Question("Delete ${p.name}?", "Its tabs, history and sign-ins are removed for good.", "Delete") { b.deleteProfile(p) } }
                }
            }) { b.openProfile(p); b.sheet = null }
        }
    }
    Heading("New profile")
    Field(name, "Name, such as Work") { name = it }
    Row(Modifier.padding(vertical = 14.dp), Arrangement.spacedBy(10.dp)) {
        profileColors.forEachIndexed { i, c -> Box(Modifier.size(38.dp).clip(CircleShape).background(c).press("Colour ${i + 1}") { color = i }, Alignment.Center) { if (i == color) Icon(Glyph.CHECK, 20.dp, Color.White) } }
    }
    Button("Create", Modifier.fillMaxWidth()) { b.addProfile(name, color); b.sheet = null }
}

@Composable
private fun ColumnScope.ScriptSheet(b: Browser) {
    var code by remember { mutableStateOf("") }
    T("Scripts", Modifier.padding(6.dp, 4.dp), 22.sp, weight = FontWeight.Bold)
    T("A script can read and change every page it runs on. Only add ones you trust. They never run in private tabs.", Modifier.padding(6.dp, 2.dp, 6.dp, 12.dp), 14.sp, LocalInk.current.faint, lines = 4)
    val all = b.prefs.scripts
    if (all.isNotEmpty()) Card {
        all.forEachIndexed { i, s ->
            Line(s.name, Glyph.CODE, s.matches.joinToString(), trailing = {
                Row(verticalAlignment = Alignment.CenterVertically) { Knob(s.on); Round(Glyph.TRASH, "Delete ${s.name}", 38.dp) { b.prefs.scripts = all - s } }
            }) { b.prefs.scripts = all.toMutableList().apply { set(i, s.copy(on = !s.on)) } }
        }
    }
    Heading("Add a script")
    Field(code, "Paste a user script here", Modifier.heightIn(min = 110.dp, max = 240.dp), lines = true) { code = it }
    Button("Add", Modifier.fillMaxWidth().padding(top = 12.dp)) { if (code.isNotBlank()) { b.prefs.scripts = all + Script.parse(code); code = "" } }
}

@Composable
private fun ColumnScope.WatchSheet(b: Browser) {
    val tab = b.active ?: return
    var list by remember { mutableStateOf(Watch.list(b.activity)) }
    var word by remember { mutableStateOf("") }
    var hours by remember { mutableStateOf(6) }
    val set = { url: String, w: Watched? -> Watch.set(b.activity, url, w); list = Watch.list(b.activity) }
    T("Tell me when this page changes", Modifier.padding(6.dp, 4.dp, 6.dp, 12.dp), 20.sp, weight = FontWeight.Bold, lines = 2)
    if (tab.private) { T("This isn't available in private tabs.", Modifier.padding(6.dp)); return }
    Field(word, "Only when it mentions… (optional)") { word = it }
    Spacer(Modifier.height(10.dp))
    Card { Choice("Look every", listOf(1 to "Hour", 6 to "6 hours", 24 to "Day"), hours) { hours = it } }
    T("The page is read without your sign-in, so this works for public pages.", Modifier.padding(8.dp, 12.dp), 14.sp, LocalInk.current.faint, lines = 3)
    Button("Follow this page", Modifier.fillMaxWidth()) {
        b.activity.allow(listOf(android.Manifest.permission.POST_NOTIFICATIONS)) { ok -> if (ok) { set(tab.url, Watched(tab.url, tab.name, word.trim(), hours)); b.say("You'll hear when it changes") } else b.say("Notifications are off for this app") }
    }
    if (list.isNotEmpty()) {
        Heading("Following")
        Card { list.forEach { w -> Line(w.title, Glyph.BELL, if (w.word.isEmpty()) "Any change" else "“${w.word}”", trailing = { Round(Glyph.CLOSE, "Stop following", 38.dp) { set(w.url, null) } }) } }
    }
}

@Composable
private fun ColumnScope.ShortcutSheet(b: Browser) {
    val tab = b.active ?: return
    var name by remember { mutableStateOf(tab.name.take(24)) }
    var app by remember { mutableStateOf(true) }
    Heading("Add to the home screen")
    Field(name, "Name") { name = it }
    Spacer(Modifier.height(10.dp))
    Card { Switch("Open like an app", app, detail = "In its own window, without the browser's bar") { app = it } }
    Button("Add", Modifier.fillMaxWidth().padding(top = 14.dp)) { b.sheet = null; b.addToHome(name.ifBlank { tab.name }, app) }
}

@Composable
private fun ColumnScope.StartSheet(b: Browser) {
    val names = mapOf("favourites" to "Favourites", "frequent" to "Visited often", "reading" to "Reading list", "recent" to "Closed tabs", "report" to "Protection")
    val now = b.prefs.sections.split(',').filter { it in names }
    val set = { l: List<String> -> b.prefs.sections = l.joinToString(",") }
    T("Start page", Modifier.padding(6.dp, 4.dp, 6.dp, 12.dp), 22.sp, weight = FontWeight.Bold)
    Card {
        now.forEachIndexed { i, s ->
            Line(names[s]!!, trailing = {
                Row(verticalAlignment = Alignment.CenterVertically) { Round(Glyph.UP, "Move up", 38.dp, i > 0) { set(now.toMutableList().apply { add(i - 1, removeAt(i)) }) }; Knob(true) }
            }) { set(now - s) }
        }
        (names.keys - now.toSet()).forEach { s -> Switch(names[s]!!, false) { set(now + s) } }
    }
    Heading("Background")
    Card {
        Line("Choose a picture", Glyph.PEN) { b.activity.chooseWallpaper() }
        if (b.prefs.wallpaper.isNotEmpty()) Line("Remove the picture", Glyph.TRASH) { java.io.File(b.prefs.wallpaper).delete(); b.prefs.wallpaper = "" }
    }
}

@Composable
private fun ColumnScope.StepsSheet(b: Browser, back: Boolean) {
    val page = b.active?.page ?: return
    val steps = remember { page.steps().filter { (it.first < 0) == back } }
    Heading(if (back) "Earlier in this tab" else "Later in this tab")
    Card {
        if (steps.isEmpty()) Line("Nothing here")
        steps.forEach { (by, url, title) -> Line(title.ifEmpty { url }, Glyph.HISTORY, Address.host(url)) { b.sheet = null; page.step(by) } }
    }
}

@Composable
private fun ColumnScope.LinkSheet(b: Browser, p: Pressed) {
    val ink = LocalInk.current
    val link = p.link
    val done = { b.pressed = null }
    if (link != null) {
        T(p.title?.ifEmpty { null } ?: Address.host(link), Modifier.padding(6.dp, 4.dp, 6.dp, 0.dp), 18.sp, weight = FontWeight.Bold, lines = 2)
        T(link, Modifier.padding(6.dp, 2.dp, 6.dp, 12.dp), 13.sp, ink.faint, lines = 2)
        var peek by remember(link) { mutableStateOf(false) }
        if (peek) Peek(b, link) { done(); b.go(link) }
        Card {
            if (!peek) Line("Take a look", Glyph.READER, "Loads the page here without leaving this one") { peek = true }
            Line("Open", Glyph.FORWARD) { done(); b.go(link) }
            Line("Open in a new tab", Glyph.ADD) { done(); b.newTab(link, from = b.active, front = !b.prefs.background) }
            if (!b.private) {
                Line("Open in a private tab", Glyph.MASK) { done(); b.newTab(link, private = true) }
                Line("Open in a new group", Glyph.TABS) { done(); b.newTab(link, into = b.addGroup(p.title?.take(20)?.ifEmpty { null } ?: Address.host(link))) }
                Line("Read later", Glyph.READING) { done(); b.addReading(link, p.title?.ifEmpty { null } ?: link) }
            }
            Line("Copy link", Glyph.COPY) { b.copy(Address.clean(link)); done() }
            Line("Share link", Glyph.SHARE) { done(); b.share(Address.clean(link), p.title) }
            Line("Download", Glyph.DOWNLOAD) { done(); b.active?.let { t -> b.offerDownload(link, t.page?.agent.orEmpty(), null, null, 0, t) } }
        }
    }
    p.image?.takeIf(Address::isWeb)?.let { image ->
        Heading("Picture")
        Card {
            Line("Save picture", Glyph.DOWNLOAD) { done(); b.active?.let { t -> b.offerDownload(image, t.page?.agent.orEmpty(), null, "image/*", 0, t) } }
            Line("Open picture in a new tab", Glyph.ADD) { done(); b.newTab(image, from = b.active) }
            Line("Copy picture address", Glyph.COPY) { b.copy(image); done() }
        }
    }
    val more = remember(p) { b.extensions.entries(p) }
    if (more.isNotEmpty()) {
        Heading("Extensions")
        Card { more.forEach { (e, name, run) -> Line(name, Glyph.PUZZLE, e.name.takeIf { it != name }) { done(); run() } } }
    }
}

@Composable
private fun Peek(b: Browser, url: String, open: () -> Unit) {
    val tab = remember(url) { Tab(-2, b.active?.profile ?: "Default", true).also { it.url = url; it.color = null } }
    Box(Modifier.fillMaxWidth().padding(bottom = 12.dp).height(330.dp).clip(RoundedCornerShape(24.dp)).background(Color.White)) {
        androidx.compose.ui.viewinterop.AndroidView({ KitPage(b, tab).also { tab.page = it; it.loadUrl(url) } }, Modifier.fillMaxSize(), onRelease = { b.drop(tab) })
        Box(Modifier.fillMaxSize().press("Open", tap = open))
    }
}

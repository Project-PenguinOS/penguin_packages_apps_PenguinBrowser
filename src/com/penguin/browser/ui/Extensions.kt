/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.penguin.browser.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.penguin.browser.core.Browser
import com.penguin.browser.core.Extension
import com.penguin.browser.core.Installer
import com.penguin.browser.core.Look
import com.penguin.browser.core.Popup
import com.penguin.browser.core.Sheet
import com.penguin.browser.core.Tab

@Composable
private fun Face(e: Extension, look: Look, size: Dp) {
    val ink = LocalInk.current
    Box(Modifier.size(size + 12.dp), Alignment.Center) {
        val icon = look.icon
        if (icon != null) Image(icon.asImageBitmap(), null, Modifier.size(size).graphicsLayer { alpha = if (e.on && look.enabled != false) 1f else 0.4f })
        else Icon(Glyph.PUZZLE, size, if (e.on) ink.accent else ink.faint)
        if (e.on && !look.badge.isNullOrEmpty())
            Box(Modifier.align(Alignment.BottomEnd).clip(RoundedCornerShape(5.dp)).background(Color(look.badgeColor ?: 0)).padding(horizontal = 3.dp)) {
                T(look.badge.take(4), size = 10.sp, color = Color(look.badgeText ?: -1), weight = FontWeight.Bold)
            }
    }
}

@Composable
internal fun ColumnScope.ExtensionsSheet(b: Browser) {
    val ink = LocalInk.current
    val x = b.extensions
    val go = { url: String -> b.sheet = null; b.grid = false; b.newTab(url, private = false); Unit }
    T("Extensions", Modifier.padding(6.dp, 4.dp, 6.dp, 12.dp), 22.sp, weight = FontWeight.Bold)
    if (x.all.isEmpty()) T("Extensions add things to the browser, such as blocking ads or making pages dark. Pick one in a store and tap Add to Penguin there.", Modifier.padding(6.dp, 0.dp, 6.dp, 14.dp), 14.sp, ink.faint, lines = 5)
    else Card {
        x.all.sortedBy { it.name.lowercase() }.forEach { e ->
            val look = x.look(e, b.active)
            Row(
                Modifier.fillMaxWidth().press(e.name, enabled = e.on) { x.press(e) }.heightIn(min = 60.dp).padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
                Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
            ) {
                Face(e, look, 26.dp)
                Column(Modifier.weight(1f).padding(start = 2.dp)) {
                    T(e.name, color = if (e.on) ink.text else ink.faint, lines = 2)
                    val detail = if (e.id in x.installer.held) "A new version asks for more access" else if (!e.on) "Off" else if (b.private && !e.private) "Not used in private tabs" else null
                    if (detail != null) T(detail, size = 13.sp, color = ink.faint)
                }
                Round(Glyph.GEAR, "Settings of ${e.name}", 40.dp) { x.shown = e; b.sheet = Sheet.EXTENSION }
                Box(Modifier.press(if (e.on) "Turn off ${e.name}" else "Turn on ${e.name}") { x.turn(e, !e.on) }) { Knob(e.on) }
            }
        }
    }
    Heading("Get more")
    Card {
        Line("Chrome Web Store", Glyph.PUZZLE) { go("https://chromewebstore.google.com/category/extensions") }
        Line("Firefox Add-ons", Glyph.PUZZLE) { go("https://addons.mozilla.org/android/") }
        Line("From a file", Glyph.DOWNLOAD, "A .crx, .xpi or .zip that you trust") { b.activity.chooseExtension() }
        if (x.all.isNotEmpty()) Line(x.installer.busy ?: "Check for updates", Glyph.RELOAD, "Happens by itself once a day") { x.installer.refresh(true) }
    }
}

@Composable
internal fun ColumnScope.ExtensionSheet(b: Browser) {
    val ink = LocalInk.current
    val x = b.extensions
    val e = x.shown ?: return
    Row(Modifier.fillMaxWidth().padding(4.dp, 2.dp, 4.dp, 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Face(e, x.look(e, null), 36.dp)
        Column(Modifier.weight(1f)) {
            T(e.name, size = 20.sp, weight = FontWeight.Bold, lines = 2)
            val store = when (e.state.optString("store")) { Installer.CHROME -> "Chrome Web Store"; Installer.FIREFOX -> "Firefox Add-ons"; else -> "a file" }
            T("Version ${e.version} from $store", size = 13.sp, color = ink.faint)
        }
    }
    if (e.about.isNotEmpty()) T(e.about, Modifier.padding(6.dp, 0.dp, 6.dp, 14.dp), 14.sp, ink.faint, lines = 6)
    Card {
        Switch("Use this extension", e.on, Glyph.PUZZLE) { x.turn(e, it) }
        Switch("Use it in private tabs", e.private, Glyph.MASK, "It can then see what you do there") { x.allowPrivate(e, it) }
        if (e.on && e.options.isNotEmpty()) Line("Its own settings", Glyph.GEAR) { x.openOptions(e) }
        if (e.id in x.installer.held) Line("Look at the new version", Glyph.RELOAD, "It asks for more access") { x.installer.refresh(true) }
    }
    val can = Installer.warnings(e.manifest) + Installer.warnings(e.state.optJSONArray("permissions").let { a -> List(a?.length() ?: 0) { a!!.getString(it) } }.toSet(), e.state.optJSONArray("hosts").let { a -> List(a?.length() ?: 0) { a!!.getString(it) } })
    Heading("What it can do")
    Card { if (can.isEmpty()) Line("Nothing special") else can.distinct().forEach { Line(it) } }
    Box(Modifier.height(12.dp))
    Card {
        Line("Remove", Glyph.TRASH, "Its settings go too", danger = true) {
            b.question = com.penguin.browser.core.Question("Remove ${e.name}?", "What it keeps in this browser is deleted too.", "Remove") { x.remove(e); b.sheet = Sheet.EXTENSIONS }
        }
    }
}

/** The page behind the button of an extension. */
@Composable
internal fun ColumnScope.PopupSheet(b: Browser, p: Popup) {
    val x = b.extensions
    Row(Modifier.fillMaxWidth().padding(start = 2.dp, bottom = 8.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Face(p.ext, x.look(p.ext, b.active).copy(badge = null), 22.dp)
        T(p.ext.name, Modifier.weight(1f), weight = FontWeight.SemiBold)
        Round(Glyph.GEAR, "Settings of ${p.ext.name}", 40.dp) { x.closePopup(); x.shown = p.ext; b.sheet = Sheet.EXTENSION }
        Round(Glyph.CLOSE, "Close", 40.dp) { x.closePopup() }
    }
    val most = minOf(620.dp, (LocalConfiguration.current.screenHeightDp * 0.86f).dp - 110.dp)
    val height by animateDpAsState(if (p.height > 0) p.height.dp.coerceIn(minOf(90.dp, most), most) else minOf(360.dp, most))
    // Popups that are narrower than this stand in the middle, those that fit any width take all of it.
    AndroidView({ p.frame }, Modifier.align(Alignment.CenterHorizontally).widthIn(max = if (p.width in 180..2000) p.width.dp else 2000.dp).fillMaxWidth().height(height).clip(RoundedCornerShape(18.dp)).background(Color.White))
}

/** Offers the extension that a page of a store is about. */
@Composable
internal fun BoxScope.AddPill(b: Browser, bottom: Dp) {
    val ink = LocalInk.current
    val tab = b.active ?: return
    if (tab.private || tab.start) return
    val x = b.extensions
    val offer = remember(tab.url) { x.installer.offered(tab.url) } ?: return
    val busy = x.installer.busy
    val have = x.installer.has(offer)
    val front = if (ink.dark) Color(0xFF0B1C20) else Color.White
    Row(
        Modifier.align(Alignment.BottomCenter).padding(bottom = bottom).shadow(10.dp, CircleShape).background(ink.accent, CircleShape).clip(CircleShape)
            .press { if (busy == null) { if (have == null) x.installer.install(offer) else { x.shown = have; b.sheet = Sheet.EXTENSION } } }.padding(22.dp, 13.dp),
        Arrangement.spacedBy(9.dp), Alignment.CenterVertically,
    ) {
        Icon(if (have != null) Glyph.CHECK else Glyph.PUZZLE, 20.dp, front)
        T(busy ?: if (have != null) "Added to Penguin" else "Add to Penguin", color = front, weight = FontWeight.SemiBold)
    }
}

/** Offers to open the page where its protected video plays. */
@Composable
internal fun BoxScope.GuardPill(b: Browser, tab: Tab, bottom: Dp) {
    val ink = LocalInk.current
    val front = if (ink.dark) Color(0xFF0B1C20) else Color.White
    Row(
        Modifier.align(Alignment.BottomCenter).padding(bottom = bottom).shadow(10.dp, CircleShape).background(ink.accent, CircleShape).clip(CircleShape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.press("Play protected video") { b.askGuard(tab) }.padding(22.dp, 13.dp, 8.dp, 13.dp), Arrangement.spacedBy(9.dp), Alignment.CenterVertically) {
            Icon(Glyph.LOCK, 20.dp, front)
            T("Play protected video", color = front, weight = FontWeight.SemiBold)
        }
        Box(Modifier.press("Not now") { b.passGuard(tab) }.padding(12.dp, 14.dp, 18.dp, 14.dp)) { Icon(Glyph.CLOSE, 18.dp, front) }
    }
}

/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.penguin.browser.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.penguin.browser.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun Editor(b: Browser, backdrop: Backdrop, top: Dp, bottom: Dp) {
    val ink = LocalInk.current
    val tab = b.active ?: return
    val first = remember { if (tab.start) "" else tab.url }
    var value by remember { mutableStateOf(TextFieldValue(first, TextRange(0, first.length))) }
    val focus = remember { FocusRequester() }
    var sites by remember { mutableStateOf(emptyList<Entry>()) }
    var ideas by remember { mutableStateOf(emptyList<String>()) }
    val typed = value.text.trim().takeIf { it != first }.orEmpty()
    val clip = remember { b.activity.getSystemService(android.content.ClipboardManager::class.java).primaryClipDescription?.hasMimeType("text/*") == true }

    var part by remember { mutableStateOf(0) }
    var past by remember { mutableStateOf(0) }
    val keys = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val up = androidx.compose.foundation.layout.WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0
    val side by animateDpAsState(if (up) 12.dp else 26.dp, spring(1f, 270f))
    var favourites by remember { mutableStateOf(emptyList<Entry>()) }
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(b.changes) { b.load({ bookmarks().filter { it.folder == FAVOURITES } }) { favourites = it } }
    LaunchedEffect(typed) {
        if (typed.isEmpty()) { sites = emptyList(); ideas = emptyList(); return@LaunchedEffect }
        val p = b.profile
        b.load({ (bookmarks(typed).take(3) + if (tab.private) emptyList() else suggest(p, typed)).distinctBy { it.url } }) { sites = it }
        if (tab.private || !b.prefs.suggestions || b.prefs.engineFor(false) != Engine.GOOGLE || typed.contains("://")) { ideas = emptyList(); return@LaunchedEffect }
        delay(140)
        ideas = withContext(Dispatchers.IO) { runCatching { b.suggest(typed) }.getOrDefault(emptyList()) }
    }

    val desk = LocalDesk.current
    val finds: @Composable ColumnScope.() -> Unit = finds@{
            if (desk != null) { if (typed.isEmpty() && !tab.private && favourites.isNotEmpty()) { Heading("Favourites"); Tiles(b, favourites) } }
            else if (typed.isEmpty() && !tab.private) {
                Segments(startParts, part) { part = it; keys?.hide() }
                if (part > 0 || past > 0) Crossfade(part, animationSpec = tween(200)) { n ->
                    past = n
                    Column(Modifier.fillMaxWidth()) {
                        if (n > 0) {
                            T(startParts[n].second, Modifier.padding(6.dp, 16.dp), 28.sp, weight = FontWeight.Bold)
                            LibrarySheet(b, n - 1)
                        } else if (favourites.isNotEmpty()) { Heading("Favourites"); Tiles(b, favourites) }
                    }
                }
                if (part > 0) return@finds
                if (past == 0 && favourites.isNotEmpty()) { Heading("Favourites"); Tiles(b, favourites) }
            }
            if (typed.isEmpty()) {
                if (clip) { Spacer(Modifier.height(10.dp)); Card { Line("Go to what you copied", Glyph.COPY) { b.pasted()?.let { b.go(it) } } } }
                if (!tab.private && b.prefs.recentSearches && b.prefs.searches.isNotEmpty()) {
                    Heading("Recent searches", "Clear") { b.prefs.searches = emptyList() }
                    Card { b.prefs.searches.forEach { s -> Line(s, Glyph.HISTORY) { b.go(s) } } }
                }
            } else {
                Spacer(Modifier.height(10.dp))
                Card {
                    Line(typed, if (Address.resolve(typed, Engine.GOOGLE).startsWith(Engine.GOOGLE.query)) Glyph.FIND else Glyph.FORWARD, b.prefs.engineFor(tab.private).label.takeIf { Address.resolve(typed, Engine.GOOGLE).startsWith(Engine.GOOGLE.query) }) { b.go(typed) }
                    ideas.filter { it != typed }.forEach { s -> Line(s, Glyph.FIND) { b.go(s) } }
                }
                val open = b.tabs.filter { it !== tab && it.private == tab.private && it.profile == tab.profile && !it.start && (it.title.contains(typed, true) || it.url.contains(typed, true)) }.take(3)
                if (open.isNotEmpty()) {
                    Heading("Open tabs")
                    Card { open.forEach { t -> Line(t.name, Glyph.TABS, Address.host(t.url)) { b.editing = false; b.select(t) } } }
                }
                if (sites.isNotEmpty()) {
                    Heading("Bookmarks and history")
                    Card { sites.forEach { e -> Line(e.title.ifEmpty { e.url }, Glyph.BOOKMARK, Address.host(e.url)) { b.go(e.url) } } }
                }
                if (!tab.start) { Heading("This page"); Card { Line("Find “$typed”", Glyph.FIND) { b.editing = false; b.finding = true; b.find(typed) } } }
            }
    }
    val input: @Composable (TextUnit, Modifier) -> Unit = { size, modifier ->
        Box(modifier) {
            if (value.text.isEmpty()) T("Search or type an address", color = ink.faint, size = size)
            BasicTextField(
                value, { if ('\n' !in it.text) value = it else if (it.text.isNotBlank()) b.go(it.text.replace('\n', ' ')) }, Modifier.fillMaxWidth().focusRequester(focus),
                textStyle = TextStyle(color = ink.text, fontSize = size), maxLines = if (desk != null) 1 else 4, cursorBrush = SolidColor(ink.accent),
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { if (value.text.isNotBlank()) b.go(value.text) }),
            )
        }
    }
    if (desk != null) {
        DisposableEffect(Unit) { onDispose { b.active?.page?.requestFocus() } }
        DeskEditor(desk, b.prefs.aside, bottom, { b.editing = false }, input, finds)
        return
    }

    Box(Modifier.fillMaxSize().background(ink.ground.copy(alpha = 0.97f)).clickable(null, null) { b.editing = false }) {
        Column(Modifier.fillMaxSize().padding(14.dp, top + 8.dp, 14.dp, bottom + 74.dp).verticalScroll(rememberScrollState(), reverseScrolling = false), content = finds)
        Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(side, 0.dp, side, bottom + 8.dp), Arrangement.spacedBy(9.dp), Alignment.Bottom) {
        Glass(backdrop, Modifier.weight(1f).heightIn(min = 54.dp), 27.dp, tint = ink.card) {
            Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(start = 20.dp, end = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                input(17.sp, Modifier.weight(1f).padding(vertical = 12.dp))
                if (value.text.isNotEmpty()) Box(Modifier.size(44.dp).press("Erase") { value = TextFieldValue(""); focus.requestFocus(); keys?.show() }, Alignment.Center) {
                    Box(Modifier.size(22.dp).background(ink.faint, CircleShape), Alignment.Center) { Icon(Glyph.CLOSE, 13.dp, ink.card) }
                }
            }
        }
        Glass(backdrop, Modifier.size(54.dp), 27.dp, tint = ink.card) { Round(Glyph.CLOSE, "Cancel", 54.dp) { b.editing = false } }
        }
    }
}

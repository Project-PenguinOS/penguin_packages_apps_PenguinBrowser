/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.penguin.browser.ui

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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.penguin.browser.core.*

/** Penguin's ice floe: a resting bird by day, a tipped one when something went wrong. */
@Composable
fun Floe(modifier: Modifier, sad: Boolean = false) {
    val ink = LocalInk.current
    Canvas(modifier) {
        val s = size.width / 200f
        fun x(v: Float) = v * s
        fun path(d: String) = androidx.compose.ui.graphics.vector.PathParser().parsePathString(d).toPath()
        drawContext.transform.scale(s, s, androidx.compose.ui.geometry.Offset.Zero)
        drawPath(path("M18,92 C40,84 58,88 78,84 C110,78 150,82 184,92 L168,106 C120,112 70,112 34,106 Z"), if (ink.dark) Color(0xFF9FD8DA) else Color.White)
        drawPath(path("M34,106 C70,112 120,112 168,106 L150,116 C116,120 84,120 52,116 Z"), ink.accent.copy(alpha = 0.45f))
        val body = Color(0xFF14242B)
        if (sad) {
            drawPath(path("M66,84 C60,74 76,64 96,64 C104,56 122,58 124,68 C125,78 118,86 104,87 C90,89 74,89 66,84 Z"), body)
            drawPath(path("M76,85 C88,80 100,79 112,74 C118,78 112,85 102,87 C92,88 82,88 76,85 Z"), Color.White)
            drawPath(path("M123,66 L133,71 L123,73 Z"), Color(0xFFFF9A3D))
        } else {
            drawPath(path("M84,86 C76,60 84,34 100,34 C116,34 124,60 116,86 Z"), body)
            drawPath(path("M91,86 C86,68 90,54 100,54 C110,54 114,68 109,86 Z"), Color.White)
            drawPath(path("M96,46 L104,46 L100,52 Z"), Color(0xFFFF9A3D))
            drawCircle(Color.White, 2f, androidx.compose.ui.geometry.Offset(94f, 42f))
            drawCircle(Color.White, 2f, androidx.compose.ui.geometry.Offset(106f, 42f))
            drawPath(path("M90,86 h8 v3 h-9 Z M102,86 h8 l1,3 h-9 Z"), Color(0xFFFF9A3D))
        }
    }
}

@Composable
fun StartPage(b: Browser, private: Boolean) {
    val ink = LocalInk.current
    var part by remember { mutableStateOf(0) }
    var favourites by remember { mutableStateOf(emptyList<Entry>()) }
    var frequent by remember { mutableStateOf(emptyList<Entry>()) }
    var reading by remember { mutableStateOf(emptyList<Entry>()) }
    var blocked by remember { mutableStateOf(0) }
    LaunchedEffect(b.changes, b.profile) {
        val p = b.profile
        b.load({ listOf(bookmarks().filter { it.folder == FAVOURITES }, frequent(p), reading().take(4)) to report().sumOf { it.second } }) { (l, n) ->
            favourites = l[0]; frequent = l[1]; reading = l[2]; blocked = n
        }
    }
    Box(Modifier.fillMaxSize().background(ink.ground)) {
        val paper = remember(b.prefs.wallpaper) { b.prefs.wallpaper.takeIf { it.isNotEmpty() }?.let { android.graphics.BitmapFactory.decodeFile(it, android.graphics.BitmapFactory.Options().apply { inSampleSize = 2 }) } }
        if (paper != null && !private) {
            Image(paper.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Box(Modifier.fillMaxSize().background(ink.ground.copy(alpha = 0.45f)))
        }
        val wide = LocalDesk.current != null
        val side = if (wide) ((LocalConfiguration.current.screenWidthDp.dp - 780.dp) / 2).coerceAtLeast(18.dp) else 18.dp
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(side, 26.dp, side, if (wide) 40.dp else 170.dp)) {
            if (!private) {
                Segments(startParts, part, Modifier.align(Alignment.CenterHorizontally).widthIn(max = 460.dp).padding(bottom = 18.dp)) { part = it }
                if (part > 0) {
                    T(startParts[part].second, Modifier.padding(6.dp, 0.dp, 6.dp, 14.dp), 30.sp, weight = FontWeight.Bold)
                    LibrarySheet(b, part - 1)
                    return@Column
                }
            }
            Floe(Modifier.align(Alignment.CenterHorizontally).size(200.dp, 122.dp))
            if (private) {
                T("Private tabs", Modifier.align(Alignment.CenterHorizontally).padding(top = 18.dp), 24.sp, weight = FontWeight.Bold)
                T("Pages you open here stay out of your history. Cookies and sign-ins are thrown away when you close the last private tab. Your network and the sites you visit can still see you.",
                    Modifier.padding(16.dp, 10.dp), 15.sp, ink.faint, lines = 8, align = TextAlign.Center)
                return@Column
            }
            b.prefs.sections.split(',').forEach { s ->
                when (s) {
                    "favourites" -> {
                        Heading("Favourites")
                        if (favourites.isEmpty()) Card { Line("Nothing here yet", Glyph.BOOKMARK, "Save a page to the Favourites folder to see it here") }
                        else Tiles(b, favourites)
                    }
                    "frequent" -> if (frequent.isNotEmpty()) { Heading("Visited often"); Tiles(b, frequent) }
                    "reading" -> if (reading.isNotEmpty()) {
                        Heading("Reading list", "All") { b.sheet = Sheet.LIBRARY }
                        Card { reading.forEach { e -> Line(e.title, Glyph.READING, Address.host(e.url)) { b.openReading(e) } } }
                    }
                    "recent" -> if (b.closed.isNotEmpty()) {
                        Heading("Closed a moment ago")
                        Card { b.closed.take(4).forEach { c -> Line(c.title, Glyph.HISTORY, Address.host(c.url)) { b.reopen(c) } } }
                    }
                    "report" -> {
                        Heading("Protection")
                        Card { Line(if (blocked == 0) "No trackers stopped yet" else "$blocked tracker requests stopped", Glyph.SHIELD, "In the last 30 days") { b.sheet = Sheet.PRIVACY } }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 24.dp), Arrangement.Center) { Chip("Arrange this page", glyph = Glyph.PEN) { b.sheet = Sheet.START } }
        }
    }
}

val startParts = listOf(Glyph.START to "Start", Glyph.BOOKMARK to "Bookmarks", Glyph.READING to "Read later", Glyph.HISTORY to "History")

@Composable
fun Tiles(b: Browser, list: List<Entry>) {
    val ink = LocalInk.current
    val across = if (LocalDesk.current != null) 6 else 4
    list.take(12).chunked(across).forEach { row ->
        Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
            row.forEach { e ->
                Column(Modifier.weight(1f).press(long = { b.pressed = Pressed(e.url, e.title, null) }) { b.go(e.url) }.padding(vertical = 5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    val host = Address.host(e.url)
                    SiteTile(host, b.icons[host], 58.dp)
                    T(e.title.ifEmpty { host }, Modifier.padding(4.dp, 6.dp, 4.dp, 0.dp), 12.sp, ink.text)
                }
            }
            repeat(across - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

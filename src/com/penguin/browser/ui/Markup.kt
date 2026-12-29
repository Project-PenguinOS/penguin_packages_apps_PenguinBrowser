/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.penguin.browser.ui

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Canvas as Paper
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.provider.MediaStore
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.penguin.browser.core.*

private class Mark(val points: List<Offset>, val color: Color, val width: Float) {
    fun path() = Path().apply {
        points.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else { val o = points[i - 1]; quadraticTo(o.x, o.y, (o.x + p.x) / 2, (o.y + p.y) / 2) } }
        points.last().let { lineTo(it.x, it.y) }
    }
}

/** Drawing over a picture of the page. */
@Composable
fun Markup(b: Browser, page: Bitmap, top: Dp, nav: Dp) {
    val ink = LocalInk.current
    val marks = remember { mutableStateListOf<Mark>() }
    var now by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var color by remember { mutableStateOf(Color(0xFFE0533D)) }
    var marker by remember { mutableStateOf(false) }
    val pen = { Mark(now, if (marker) color.copy(alpha = 0.35f) else color, page.width * if (marker) 0.045f else 0.009f) }

    fun save(pdf: Boolean) {
        val out = page.copy(Bitmap.Config.ARGB_8888, true)
        val c = Paper(out)
        marks.forEach { m ->
            c.drawPath(m.path().asAndroidPath(), Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = m.width; this.color = m.color.toArgb(); strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND })
        }
        val name = b.active?.name.orEmpty().replace(Regex("[^\\p{L}\\p{N} ]"), "").take(50).ifBlank { "Page" }
        b.load({
            runCatching {
                val r = b.activity.contentResolver
                val v = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, name + if (pdf) ".pdf" else ".png"); put(MediaStore.MediaColumns.MIME_TYPE, if (pdf) "application/pdf" else "image/png") }
                val uri = r.insert(if (pdf) MediaStore.Downloads.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v)!!
                r.openOutputStream(uri)!!.use { o ->
                    if (pdf) PdfDocument().apply {
                        val p = startPage(PdfDocument.PageInfo.Builder(out.width, out.height, 1).create())
                        p.canvas.drawBitmap(out, 0f, 0f, null)
                        finishPage(p)
                        writeTo(o)
                        close()
                    } else out.compress(Bitmap.CompressFormat.PNG, 100, o)
                }
            }.isSuccess
        }) { ok -> b.say(if (!ok) "It couldn't be saved" else if (pdf) "Saved to Downloads" else "Saved to Pictures"); if (ok) b.markup = null }
    }

    Column(Modifier.fillMaxSize().background(ink.ground).padding(top = top, bottom = nav)) {
        Row(Modifier.fillMaxWidth().padding(10.dp, 6.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Round(Glyph.CLOSE, "Close") { b.markup = null }
            Round(Glyph.BACK, "Undo", enabled = marks.isNotEmpty()) { marks.removeAt(marks.lastIndex) }
            Spacer(Modifier.weight(1f))
            Button("PDF", main = false) { save(true) }
            Button("Picture") { save(false) }
        }
        Canvas(
            Modifier.weight(1f).align(Alignment.CenterHorizontally).aspectRatio(page.width / page.height.toFloat(), true).clip(RoundedCornerShape(18.dp)).pointerInput(page) {
                val k = page.width / size.width.toFloat()
                detectDragGestures(onDragStart = { now = listOf(it * k) }, onDragEnd = { if (now.size > 1) marks.add(pen()); now = emptyList() }, onDragCancel = { now = emptyList() }) { c, _ -> c.consume(); now = now + c.position * k }
            }
        ) {
            scale(size.width / page.width, Offset.Zero) {
                drawImage(page.asImageBitmap())
                (marks + if (now.size > 1) listOf(pen()) else emptyList()).forEach { m -> drawPath(m.path(), m.color, style = Stroke(m.width, cap = StrokeCap.Round, join = StrokeJoin.Round)) }
            }
        }
        Row(Modifier.fillMaxWidth().padding(14.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Chip("Pen", !marker, Glyph.PEN) { marker = false }
            Chip("Marker", marker, Glyph.TEXT) { marker = true }
            listOf(Color(0xFFE0533D), Color(0xFFF2B705), Color(0xFF12808C), Color(0xFF14242B)).forEachIndexed { i, c ->
                Box(Modifier.size(34.dp).clip(CircleShape).background(c).border(if (c == color) 3.dp else 0.dp, ink.faint, CircleShape).press("Colour ${i + 1}") { color = c })
            }
        }
    }
}

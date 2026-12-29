/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.penguin.browser.core

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.pdf.PrintedPdfDocument
import java.io.FileOutputStream

/** Prints a picture of a whole page, cut into sheets. */
class Printer(private val context: android.content.Context, private val name: String, private val take: ((Bitmap?) -> Unit) -> Unit) : PrintDocumentAdapter() {
    private var whole: Bitmap? = null
    private var paper: PrintAttributes? = null

    private fun sheet(a: PrintAttributes, b: Bitmap): Int {
        val m = a.minMargins!!
        val s = a.mediaSize!!
        return (b.width.toLong() * (s.heightMils - m.topMils - m.bottomMils) / (s.widthMils - m.leftMils - m.rightMils)).toInt().coerceAtLeast(1)
    }

    override fun onLayout(old: PrintAttributes?, new: PrintAttributes, cancel: CancellationSignal?, done: LayoutResultCallback, extras: Bundle?) {
        paper = new
        fun ready(b: Bitmap?) {
            if (b == null) { done.onLayoutFailed(null); return }
            whole = b
            val count = (b.height + sheet(new, b) - 1) / sheet(new, b)
            done.onLayoutFinished(PrintDocumentInfo.Builder(name).setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).setPageCount(count).build(), old != new)
        }
        whole?.let(::ready) ?: take(::ready)
    }

    override fun onWrite(pages: Array<out PageRange>, to: ParcelFileDescriptor, cancel: CancellationSignal?, done: WriteResultCallback) {
        val b = whole!!
        val step = sheet(paper!!, b)
        val pdf = PrintedPdfDocument(context, paper!!)
        try {
            for (i in 0 until (b.height + step - 1) / step) {
                if (pages.none { i in it.start..it.end }) continue
                val p = pdf.startPage(i)
                val from = Rect(0, i * step, b.width, minOf(b.height, (i + 1) * step))
                val r = p.info.contentRect
                p.canvas.drawBitmap(b, from, Rect(r.left, r.top, r.right, r.top + r.width() * from.height() / b.width), null)
                pdf.finishPage(p)
            }
            pdf.writeTo(FileOutputStream(to.fileDescriptor))
            done.onWriteFinished(pages)
        } finally {
            pdf.close()
        }
    }

    override fun onFinish() { whole = null }
}

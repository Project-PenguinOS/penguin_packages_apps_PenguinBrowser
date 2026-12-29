/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.penguin.browser.core

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject

/** The handles and the menu of selected text. The engine selects, but draws neither. */
@SuppressLint("ViewConstructor")
class Selection(private val browser: Browser, private val page: KitPage) : View(page.context) {
    var shown by mutableStateOf(false)
        private set
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF2FB4B2.toInt() }
    private val spot = FloatArray(2)
    private var at: JSONObject? = null
        set(value) {
            field = value
            shown = value != null
        }
    private var mode: ActionMode? = null
    private var held = 0
    private var asked = false
    private var wantX = 0f
    private var wantY = 0f
    private var moved = false
    private var gripX = 0f
    private var gripY = 0f


    /** A long press away from links and pictures: selects the word there, or offers to paste in a field. */
    fun press(x: Float, y: Float, editable: Boolean) {
        page.evaluateJavascript("(${Scripts.WORD})(${x / density},${y / density})") { found ->
            if (editable && found != "true") {
                at = JSONObject().put("field", true).put("empty", true).put("ax", x / density).put("ay", y / density).put("ah", 24).put("bx", x / density).put("by", y / density).put("bh", 24)
                open()
            }
        }
    }

    /** What the page says is selected now: nothing, or where it starts and ends. */
    fun changed(told: String) {
        val now = if (told.isEmpty()) null else runCatching { JSONObject(told) }.getOrNull()
        if (now == null && at?.optBoolean("empty") == true) return
        at = now
        invalidate()
        if (now == null) close() else if (held == 0) open()
    }

    fun clear() {
        at = null
        close()
        invalidate()
        page.evaluateJavascript("getSelection().removeAllRanges()", null)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        at = null
        close()
    }

    private fun close() {
        mode?.finish()
        mode = null
    }

    private fun open() {
        if (!isAttachedToWindow || browser.active !== page.tab) return
        val m = mode
        if (m != null) {
            m.invalidateContentRect()
            return
        }
        mode = startActionMode(Actions(), ActionMode.TYPE_FLOATING)
    }

    private fun point(end: Boolean, bottom: Boolean): FloatArray? {
        val a = at ?: return null
        val k = if (end) "b" else "a"
        spot[0] = a.optDouble(k + "x").toFloat() * density
        spot[1] = (a.optDouble(k + "y") + if (bottom) a.optDouble(k + "h") else 0.0).toFloat() * density
        page.place(spot)
        return spot
    }

    override fun onDraw(canvas: Canvas) {
        val a = at ?: return
        if (a.optBoolean("field")) return
        val r = 8 * density
        for (end in listOf(false, true)) {
            val top = point(end, false)?.get(1) ?: return
            val (x, y) = point(end, true)?.let { it[0] to it[1] } ?: return
            canvas.drawRect(x - density, top, x + density, y, paint)
            canvas.drawCircle(x, if (end) y + r else top - r, r, paint)
        }
    }

    private fun grip(e: MotionEvent): Int {
        if (at == null || at!!.optBoolean("field")) return 0
        val r = 8 * density
        var best = 0
        var near = 24 * density
        for (end in listOf(true, false)) {
            val p = point(end, end) ?: return 0
            val d = Math.hypot((e.x - p[0]).toDouble(), (e.y - (p[1] + if (end) r else -r)).toDouble()).toFloat()
            if (d < near) { near = d; best = if (end) 2 else 1 }
        }
        return best
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                held = grip(e)
                if (held == 0) return false
                parent.requestDisallowInterceptTouchEvent(true)
                val top = point(held == 2, false)!![1]
                val p = point(held == 2, true)!!
                gripX = p[0] - e.x
                gripY = (top + p[1]) / 2 - e.y
                close()
            }
            MotionEvent.ACTION_MOVE -> {
                spot[0] = e.x + gripX
                spot[1] = e.y + gripY
                page.unplace(spot)
                wantX = spot[0] / density
                wantY = spot[1] / density
                moved = true
                drag()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                held = 0
                moved = false
                if (at != null) open()
            }
        }
        return true
    }

    private fun drag() {
        if (asked || held == 0 || !moved) return
        asked = true
        moved = false
        page.evaluateJavascript("(${Scripts.STRETCH})(${held == 2},$wantX,$wantY)") { scrolled ->
            asked = false
            if (scrolled == "true") moved = true
            postOnAnimation(::drag)
        }
    }

    private fun text(use: (String) -> Unit) = page.evaluateJavascript("String(getSelection())") { use(Page.unquote(it).trim()) }

    private inner class Actions : ActionMode.Callback2() {
        override fun onCreateActionMode(m: ActionMode, menu: Menu): Boolean {
            val a = at ?: return false
            val field = a.optBoolean("field")
            val some = !a.optBoolean("empty")
            fun add(id: Int, name: String) = menu.add(0, id, id, name).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
            if (field && some) add(CUT, "Cut")
            if (some) add(COPY, "Copy")
            if (field) add(PASTE, "Paste")
            if (some && !field) add(LOOK, "Look up")
            if (some && !field) add(SHARE, "Share")
            add(ALL, "Select all")
            return true
        }

        override fun onPrepareActionMode(m: ActionMode, menu: Menu) = false

        override fun onActionItemClicked(m: ActionMode, item: MenuItem): Boolean {
            when (item.itemId) {
                CUT -> { page.engine.executeEditingCommand("Cut"); clearShown() }
                COPY -> { page.engine.executeEditingCommand("Copy"); postDelayed(::clear, 120) }
                PASTE -> { page.engine.executeEditingCommand("Paste"); clearShown() }
                ALL -> { close(); at = null; page.engine.executeEditingCommand("SelectAll") }
                LOOK -> text { if (it.isNotEmpty()) browser.newTab(browser.prefs.engineFor(page.tab.private).query + Uri.encode(it.take(300)), private = page.tab.private, from = page.tab); clear() }
                SHARE -> text {
                    if (it.isNotEmpty()) browser.activity.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, it.take(100_000)), null))
                    clear()
                }
            }
            return true
        }

        private fun clearShown() {
            at = null
            close()
            invalidate()
        }

        override fun onDestroyActionMode(m: ActionMode) {
            if (mode === m) mode = null
            if (at?.optBoolean("empty") == true) at = null
        }

        override fun onGetContentRect(m: ActionMode, view: View, out: Rect) {
            val a = point(false, false)?.copyOf() ?: return
            val b = point(true, true)!!
            val one = Math.abs(a[1] - b[1]) < 60 * density
            out.set(if (one) a[0].toInt() else 0, (a[1] - 18 * density).toInt().coerceIn(0, height), if (one) b[0].toInt() else width, (b[1] + 18 * density).toInt().coerceIn(0, height))
            if (out.left > out.right) out.sort()
        }
    }

    private companion object {
        const val CUT = 1
        const val COPY = 2
        const val PASTE = 3
        const val LOOK = 4
        const val SHARE = 5
        const val ALL = 6
    }
}

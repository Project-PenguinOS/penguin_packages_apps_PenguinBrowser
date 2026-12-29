/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.penguin.browser.core

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslCertificate
import android.os.SystemClock
import android.print.PrintDocumentAdapter
import android.view.KeyEvent
import android.view.MotionEvent
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.compose.ui.geometry.Offset
import java.io.File
import org.json.JSONObject
import org.wpewebkit.wpeview.CookieManager.CookieAcceptPolicy
import org.wpewebkit.wpeview.WPECallback
import org.wpewebkit.wpeview.WPEDownload
import org.wpewebkit.wpeview.WPEPermissionRequest
import org.wpewebkit.wpeview.WPEResourceError
import org.wpewebkit.wpeview.WPEResourceRequest
import org.wpewebkit.wpeview.WebChromeClient
import org.wpewebkit.wpeview.WebPage
import org.wpewebkit.wpeview.WebPageChromeClient
import org.wpewebkit.wpeview.WebPageClient
import org.wpewebkit.wpeview.WebView

/** What a tab shows: a page of WebKit, or a [GuardedPage]. */
@SuppressLint("ViewConstructor")
abstract class Page(protected val browser: Browser, val tab: Tab) : FrameLayout(browser.activity) {
    @Volatile protected var host = ""
    protected val density = resources.displayMetrics.density
    protected val stopped = HashMap<String, Int>()

    abstract val url: String?
    abstract val agent: String
    abstract val certificate: SslCertificate?
    abstract val frame: Bitmap?
    open val selection: Selection? get() = null

    abstract fun loadUrl(url: String)
    abstract fun reload()
    abstract fun stopLoading()
    abstract fun canGoBack(): Boolean
    abstract fun canGoForward(): Boolean
    abstract fun goBack()
    abstract fun goForward()

    /** Pages that back or forward can reach: how far, address and title. */
    abstract fun steps(): List<Triple<Int, String, String>>
    abstract fun step(by: Int)
    abstract fun saveState(): ByteArray?
    abstract fun resume(state: ByteArray?, url: String)
    abstract fun evaluateJavascript(script: String, done: ((String) -> Unit)?)
    abstract fun applySettings(url: String)
    abstract fun exitFullscreen()
    abstract fun snapshot(): Bitmap?
    abstract fun findAllAsync(text: String)
    abstract fun findNext(forward: Boolean)
    abstract fun clearMatches()
    abstract fun printer(name: String): PrintDocumentAdapter
    abstract fun cookies(url: String, done: (String) -> Unit)
    abstract fun saveTo(path: String, done: (Boolean) -> Unit)
    abstract fun destroy()

    /** The keyboard on the screen would hand these to the page. */
    override fun dispatchKeyEventPreIme(e: KeyEvent) = browser.activity.shortcut(e) || super.dispatchKeyEventPreIme(e)

    fun flushBlocked() {
        val site = host
        val counts = HashMap(stopped)
        stopped.clear()
        if (!tab.private && counts.isNotEmpty()) browser.io { counts.forEach { (h, n) -> blocked(h, site, n) } }
    }

    protected fun external(uri: Uri): Boolean {
        val intent =
            if (uri.scheme == "intent") {
                val i = runCatching { Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME) }.getOrNull() ?: return true
                // A page may ask for an app by its public entry points only.
                i.component = null
                i.selector = null
                i.flags = 0
                i.replaceExtras(null as android.os.Bundle?)
                i
            } else Intent(Intent.ACTION_VIEW, uri)
        if (intent.data?.scheme in setOf("file", "content", "javascript", "data", "about")) return true
        intent.addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        browser.askOpen(host, intent, runCatching { Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME).getStringExtra("browser_fallback_url") }.getOrNull())
        return true
    }

    protected fun signIn(site: String, yes: (String, String) -> Unit, no: () -> Unit) {
        val name = EditText(browser.activity).apply { hint = "Name" }
        val pass =
            EditText(browser.activity).apply {
                hint = "Password"
                inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
        val pad = (20 * density).toInt()
        val form =
            LinearLayout(browser.activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(pad, pad / 2, pad, 0)
                addView(name)
                addView(pass)
            }
        AlertDialog.Builder(browser.activity)
            .setTitle("Sign in to $site")
            .setView(form)
            .setPositiveButton("Sign in") { _, _ -> yes(name.text.toString(), pass.text.toString()) }
            .setNegativeButton("Cancel") { _, _ -> no() }
            .setOnCancelListener { no() }
            .show()
    }

    companion object {
        /** evaluateJavascript hands strings back in JSON form. */
        fun unquote(raw: String?): String = if (raw == null || raw == "null") "{}" else org.json.JSONArray("[$raw]").getString(0)
    }
}

/** A page of WebKit. */
@SuppressLint("ViewConstructor")
class KitPage(browser: Browser, tab: Tab, opened: WebPage? = null) : Page(browser, tab) {
    private val context = Sites.context(browser.activity, tab.profile)
    private val core = opened ?: WebPage(context)
    private val view = WebView.createEmpty(browser.activity)
    private val holder = browser.extensions.hold(core, tab)
    override val selection = Selection(browser, this)

    private var dressed = ""
    private var ended = -20_001L
    private var failed = -1000L
    private var archive: Pair<String, String>? = null
    private var shielded: Boolean? = null
    private var usual = core.settings.userAgentString

    override val url: String? get() = real(core.url).takeIf { it.isNotEmpty() && it != "about:blank" }
    val engine get() = core.engine
    override val agent: String get() = core.settings.userAgentString
    override val certificate: SslCertificate? get() = core.certificate
    override val frame: Bitmap? get() = view.frame

    init {
        core.setClient(Client())
        core.setChromeClient(Chrome())
        core.settings.useWideViewPort = true
        core.settings.personalizedLearningEnabled = !tab.private
        engine.setMessageListener(WORLD, ::heard)
        applySettings(tab.url)
        view.setWebChromeClient(object : WebChromeClient() {
            override fun onEnterFullscreen(v: WebView) = browser.enterFullscreen()
            override fun onExitFullscreen(v: WebView) = browser.leaveFullscreen()
        })
        view.page = core
        addView(view, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(selection, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    /** From the page's pixels to this view's while two fingers have it zoomed, and back. */
    fun place(p: FloatArray) = view.pageToView(p)
    fun unplace(p: FloatArray) = view.viewToPage(p)

    override fun loadUrl(url: String) {
        own = url
        guarded { core.loadUrl(url) }
    }

    /** The address of an extension that we go to ourselves. Pages of the web can't open those. */
    private var own = ""

    /** Runs once the tracker filter is in place, so that the first page has it too. */
    private fun guarded(load: () -> Unit) {
        if (shielded == true) Sites.shield(browser.activity) { if (!core.isDestroyed) load() } else load()
    }

    override fun reload() { own = core.url; core.reload() }

    /** Shows a saved page, which the engine takes from a local address only, under the address it was saved from. */
    fun open(saved: ByteArray, file: File, from: String) {
        archive = Uri.fromFile(file).toString() to from
        engine.loadBytes(saved, "multipart/related", archive!!.first)
    }

    private fun real(url: String) = archive?.takeIf { it.first == url }?.second ?: url
    override fun stopLoading() = core.stopLoading()
    override fun canGoBack() = core.canGoBack()
    override fun canGoForward() = core.canGoForward()
    override fun goBack() { own = Extension.SCHEME; core.goBack() }
    override fun goForward() { own = Extension.SCHEME; core.goForward() }
    override fun saveState(): ByteArray? = if (archive != null && core.url == archive!!.first) null else core.saveState()
    override fun resume(state: ByteArray?, url: String) = guarded { own = Extension.SCHEME; if (state == null || !core.restoreState(state)) core.loadUrl(url) }
    override fun evaluateJavascript(script: String, done: ((String) -> Unit)?) = core.evaluateJavascript(script, done?.let { d -> WebPage.JavascriptCallback { d(it) } })
    override fun exitFullscreen() = view.exitFullscreen()

    override fun destroy() {
        browser.extensions.forget(core)
        view.page = null
        view.destroy()
        core.destroy()
    }

    override fun steps(): List<Triple<Int, String, String>> =
        engine.history.lines().map { it.split('\t') }.filter { it.size > 2 }.map { Triple(it[0].toInt(), it[1], it[2]) }

    override fun step(by: Int) { own = Extension.SCHEME; engine.goTo(by) }

    override fun applySettings(url: String) {
        val prefs = browser.prefs
        host = Address.host(url)
        val site = prefs.site(host)
        val shield = prefs.shield && site.shield
        if (shield != shielded) {
            shielded = shield
            if (shield) Sites.shield(browser.activity) { if (shielded == true && !core.isDestroyed) filter(it) } else filter(0)
        }
        with(context) {
            cookieManager.setCookieAcceptPolicy(if (!prefs.cookies) CookieAcceptPolicy.AcceptNever else if (prefs.crossSite) CookieAcceptPolicy.AcceptNoThirdParty else CookieAcceptPolicy.AcceptAlways)
            if (isTrackingPreventionEnabled != prefs.crossSite) isTrackingPreventionEnabled = prefs.crossSite
        }
        engine.setPopupsAllowed(!prefs.popups)
        with(core.settings) {
            textZoom = if (site.zoom > 0) site.zoom else prefs.zoom
            val agent = if (browser.desktop(tab)) usual.replace(Regex("\\(Linux; Android[^)]*\\)"), "(X11; Linux x86_64)").replace(" Mobile", "") else usual
            if (userAgentString != agent) userAgentString = agent
        }
        dress(site)
        browser.extensions.dress(holder, url)
    }

    private fun filter(own: Long) {
        engine.setContentFilter(own)
        browser.extensions.filter(engine, tab)
    }

    /** Takes the filters of the extensions as they are now. */
    fun refilter() { if (shielded == true) Sites.shield(browser.activity) { if (!core.isDestroyed) filter(it) } else filter(0) }

    /** Gives the engine the scripts for the next page. */
    private fun dress(site: Site) {
        val scripts = if (tab.private) emptyList() else prefsScripts()
        val key = listOf(host, site.hidden, site.dark && browser.prefs.dark, browser.room, scripts.map { it.name + it.code.hashCode() }).toString()
        if (key == dressed) return
        dressed = key
        with(engine) {
            clearUserContent()
            addUserScript(Scripts.WATCH, WORLD, true, true)
            addUserScript(Scripts.GUARD, null, true, true)
            addUserScript(Scripts.room(browser.room), WORLD, false, false)
            if (browser.prefs.dark && site.dark) addUserScript(Scripts.DARK, WORLD, false, false)
            if (site.hidden.isNotEmpty()) addUserScript("if(location.hostname.replace(/^www\\./,'')===${JSONObject.quote(host.removePrefix("www."))})" + Scripts.hide(site.hidden), WORLD, true, false)
            scripts.forEach { addUserScript("(function(){${it.code}\n})()", null, false, false) }
        }
    }

    private fun prefsScripts() = browser.prefs.scripts.filter { it.on && host.isNotEmpty() && it.runsOn(tab.url) }

    /** What the watching script says: y and how far down the page is, t and whether a pull may start, b and a host. */
    private fun heard(message: String) {
        val rest = message.drop(1)
        when (message.firstOrNull()) {
            'y' -> {
                val y = ((rest.toFloatOrNull() ?: return) * density).toInt()
                val was = depth
                depth = y
                if (browser.active === tab) browser.scrolled(y - was, y)
            }
            't' -> pullable = rest == "1" && touching
            's' -> selection.changed(rest)
            'g' -> browser.offerGuard(tab, rest == "1")
            'p' -> view.setPinchAllowed(rest == "1")
            'b' -> if (shielded == true && Shield.blocks(rest, host)) {
                stopped.merge(rest, 1, Int::plus)
                tab.blocked[rest] = (tab.blocked[rest] ?: 0) + 1
            }
        }
    }

    private var depth = 0
    private var touching = false
    private var pullable = false
    private var pulling = false
    private var downX = 0f
    private var downY = 0f

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { touching = true; pullable = false; pulling = false; downX = e.x; downY = e.y }
            MotionEvent.ACTION_POINTER_DOWN -> { pullable = false; pulling = false; browser.pull = 0f }
            MotionEvent.ACTION_MOVE -> {
                if (!pulling && pullable && depth <= 0 && !view.isZoomed && e.y - downY > 12 * density) {
                    if (e.y - downY > 1.5f * Math.abs(e.x - downX)) { pulling = true; downY = e.y }
                    pullable = false
                } else if (!pulling && Math.abs(e.x - downX) > 12 * density || e.y < downY - 12 * density) pullable = false
                if (pulling) browser.pull = (e.y - downY).coerceAtLeast(0f)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (pulling && e.actionMasked == MotionEvent.ACTION_UP && browser.pull > Browser.PULL * density) reload()
                touching = false
                pullable = false
                pulling = false
                browser.pull = 0f
            }
        }
        return super.dispatchTouchEvent(e)
    }

    /** The colour the page has along its top edge, as drawn. */
    private fun shade(): Int? {
        val f = view.frame?.takeIf { !it.isRecycled && depth <= 0 } ?: return null
        val soft = f.copy(Bitmap.Config.ARGB_8888, false) ?: return null
        return soft.getPixel(4, 4).also { soft.recycle() }
    }

    override fun snapshot(): Bitmap? {
        val f = view.frame?.takeIf { !it.isRecycled } ?: return null
        val soft = f.copy(Bitmap.Config.ARGB_8888, false) ?: return null
        return Bitmap.createScaledBitmap(soft, (f.width * 0.45f).toInt().coerceAtLeast(1), (f.height * 0.45f).toInt().coerceAtLeast(1), true).also { if (it !== soft) soft.recycle() }
    }

    override fun findAllAsync(text: String) {
        core.findAllAsync(text, 0) { _, count, _ ->
            val (at, all) = browser.found
            browser.found = if (count == 0) 0 to 0 else if (all == count && at > 0) at to count else 1 to count
        }
    }

    override fun findNext(forward: Boolean) {
        val (at, all) = browser.found
        if (all > 0) browser.found = (at - 1 + if (forward) 1 else all - 1) % all + 1 to all
        core.findNext(forward)
    }

    override fun clearMatches() = core.clearMatches()

    override fun cookies(url: String, done: (String) -> Unit) = engine.getCookies(url, done)
    override fun saveTo(path: String, done: (Boolean) -> Unit) = engine.saveTo(path) { done(it == "1") }

    /** Paper gets the page in its own colours, not the dark ones we gave it. */
    override fun printer(name: String) = Printer(browser.activity, name) { done ->
        fun dark(on: Boolean, then: () -> Unit) =
            evaluateJavascript("(function(){var s=document.getElementById('penguin-dark'); if(s) s.media='${if (on) "all" else "not all"}'; return 1;})()") { then() }
        dark(false) {
            core.captureSnapshot(WebPage.SNAPSHOT_REGION_FULL_DOCUMENT, 1240, 24000) {
                dark(true) {}
                done(it)
            }
        }
    }

    private inner class Client : WebPageClient() {
        override fun shouldOverrideUrlLoading(page: WebPage, r: WPEResourceRequest): Boolean {
            val uri = r.url
            if (uri.toString() == archive?.first) return false
            if (uri.scheme == "about" || uri.scheme == "blob" || uri.scheme == "data" && !r.isForMainFrame) return false
            if (uri.scheme == Extension.SCHEME) {
                val at = page.url
                val ours = own == uri.toString() || own == Extension.SCHEME || Extension.isPage(at) && Extension.idOf(at) == uri.host
                own = ""
                if (r.isForMainFrame && ours) applySettings(uri.toString())
                return r.isForMainFrame && !ours
            }
            if (uri.scheme != "http" && uri.scheme != "https") return if (r.isForMainFrame && (r.hasGesture() || r.isRedirect)) external(uri) else true
            if (!r.isForMainFrame) return false
            if (uri.scheme == "http" && browser.warns(uri.toString())) {
                tab.warning = uri.toString()
                return true
            }
            if (browser.prefs.site(Address.host(uri.toString())).guarded && tab in browser.tabs) {
                post { if (tab in browser.tabs) browser.go(uri.toString(), tab) }
                return true
            }
            applySettings(uri.toString())
            return false
        }

        override fun onPageStarted(page: WebPage, url: String) {
            // The engine opens an error page of its own after a failure. Ours is over it.
            if (tab.error != null && SystemClock.uptimeMillis() - failed < 1000) return
            flushBlocked()
            own = ""
            tab.url = real(url)
            tab.error = null
            tab.warning = null
            tab.icon = null
            tab.loading = true
            tab.reader = null
            tab.readable = false
            tab.blocked.clear()
            tab.guardable = false
            depth = 0
            view.resetZoom()
            selection.changed("")
            applySettings(real(url))
            browser.extensions.started(tab, core)
            browser.stopListening(tab)
            browser.scrolled(-1000, 0)
        }

        override fun onPageFinished(page: WebPage, url: String) {
            tab.loading = false
            if (tab.error != null) return
            flushBlocked()
            browser.offerGuard(tab, false)
            browser.extensions.finished(tab)
            evaluateJavascript(Scripts.INSPECT) { raw ->
                val o = runCatching { JSONObject(unquote(raw)) }.getOrNull() ?: return@evaluateJavascript
                tab.color = shade() ?: android.graphics.Color.rgb(o.optInt("r", 255), o.optInt("g", 255), o.optInt("b", 255))
                postDelayed({ shade()?.let { tab.color = it } }, 700)
                tab.readable = o.optInt("text") > 900
                if (tab.readable && Address.isWeb(url) && Uri.parse(url).path.orEmpty().length > 1 &&
                    (browser.prefs.reader || browser.prefs.site(host).reader)) browser.showReader(tab)
            }
            if (!tab.private) {
                val title = tab.title
                if (Address.isWeb(url)) browser.io { visit(url, title, tab.profile) }
            }
            browser.save()
        }

        override fun doUpdateVisitedHistory(page: WebPage, url: String, isReload: Boolean) {
            val moved = tab.url != real(url) && !tab.loading
            tab.url = real(url)
            if (moved) browser.extensions.moved(tab)
            tab.canBack = canGoBack()
            tab.canForward = canGoForward()
        }

        override fun onReceivedError(page: WebPage, r: WPEResourceRequest, e: WPEResourceError) {
            if (!r.isForMainFrame) return
            failed = SystemClock.uptimeMillis()
            tab.error =
                when (e.errorCode) {
                    WPEResourceError.ERROR_HOST_LOOKUP -> if (browser.online()) "There's no site at this address. Check the spelling." else "You're offline."
                    WPEResourceError.ERROR_CONNECT, WPEResourceError.ERROR_TIMEOUT ->
                        if (browser.online()) "The site isn't answering. Try again in a moment." else "You're offline."
                    WPEResourceError.ERROR_FAILED_SSL_HANDSHAKE -> "Someone may be posing as this site: its certificate can't be trusted."
                    else -> "The page couldn't be loaded (${e.description})."
                }
            tab.loading = false
        }

        override fun onDownloadStart(page: WebPage, d: WPEDownload) {
            val url = d.url.toString()
            if (Address.isWeb(url)) {
                browser.offerDownload(url, agent, null, d.mimeType, d.contentLength, tab, d.suggestedFileName)
                d.cancel()
            } else browser.offerMade(d)
        }

        override fun onReceivedHttpAuthRequest(page: WebPage, h: HttpAuthHandler, site: String, realm: String) {
            signIn(site, h::proceed, h::cancel)
        }

        override fun onWebProcessTerminated(page: WebPage, reason: Int) {
            // Android ends pages that are out of sight when it runs short of memory. They come back when shown.
            val now = SystemClock.uptimeMillis()
            if (browser.active !== tab || browser.grid || !browser.activity.shown) post { browser.rest(tab) }
            else if (now - ended > 20_000) { ended = now; post { if (!core.isDestroyed) reload() } }
            else {
                tab.error = "This page keeps stopping. Reload to try again."
                tab.loading = false
            }
        }
    }

    private inner class Chrome : WebPageChromeClient() {
        override fun onProgressChanged(page: WebPage, p: Int) {
            tab.progress = p / 100f
        }

        override fun onReceivedTitle(page: WebPage, title: String) {
            if (tab.title == title) return
            tab.title = title
            browser.extensions.named(tab)
        }

        override fun onFaviconChanged(page: WebPage) {
            val icon = page.getFavicon((48 * density).toInt())
            tab.icon = icon
            if (icon != null && !tab.private && Address.isWeb(tab.url)) browser.keepIcon(Address.host(tab.url), icon)
        }

        override fun onCreateWindow(opener: WebPage, r: WindowRequest) {
            if (!r.isUserGesture && browser.prefs.popups) return
            val child = browser.newTab(null, private = tab.private, from = tab, front = !browser.prefs.background)
            child.page = KitPage(browser, child, r.createPage())
        }

        override fun onCloseWindow(page: WebPage) {
            if (tab.parent != null) browser.close(tab)
        }

        override fun onShowContextMenu(page: WebPage, p: ContextMenuParams): Boolean {
            val link = p.linkUrl.takeIf(Address::isWeb)
            if (browser.picking) return false
            if (link == null && p.imageUrl == null) {
                if (p.mediaUrl != null) return false
                selection.press(p.x, p.y, p.isEditable)
                return true
            }
            val o = IntArray(2).also(::getLocationInWindow)
            browser.pressed = Pressed(link, (p.linkText ?: p.linkTitle)?.trim(), p.imageUrl, Offset(o[0] + p.x, o[1] + p.y))
            return true
        }

        override fun onShowFileChooser(page: WebPage, params: FileChooserParams, callback: WPECallback<Array<String>>): Boolean =
            browser.activity.chooseFiles(params.acceptTypes, params.mode == FileChooserParams.MODE_OPEN_MULTIPLE, callback)

        override fun onPermissionRequest(page: WebPage, r: WPEPermissionRequest) {
            val asks = r.resources.toSet()
            val wants = buildList {
                if (WPEPermissionRequest.RESOURCE_VIDEO_CAPTURE in asks) add(Need.CAMERA)
                if (WPEPermissionRequest.RESOURCE_AUDIO_CAPTURE in asks) add(Need.MICROPHONE)
                if (WPEPermissionRequest.RESOURCE_LOCATION in asks) add(Need.LOCATION)
            }
            if (wants.size < asks.size) r.deny()
            else browser.ask(Address.host(r.origin.toString()), wants, tab.private) { if (it) r.grant() else r.deny() }
        }

        override fun onPermissionRequestCanceled(page: WebPage, r: WPEPermissionRequest) {
            browser.question = null
        }
    }

    companion object {
        /** Our scripts run apart from the page's own, which can't see them. */
        const val WORLD = "penguin"
    }
}

/** An article on a page of its own. It opens no links. */
@SuppressLint("ViewConstructor")
class Reading(c: android.content.Context, private val browser: Browser) : FrameLayout(c) {
    private val core = WebPage(Sites.context(c, READER))
    private val view = WebView.createEmpty(c)
    private var shown: String? = null
    private var depth = 0

    init {
        core.settings.useWideViewPort = true
        core.engine.addUserScript(Scripts.WATCH, KitPage.WORLD, true, false)
        core.engine.setMessageListener(KitPage.WORLD) { m ->
            val y = m.takeIf { it.startsWith("y") }?.drop(1)?.toFloatOrNull() ?: return@setMessageListener
            val now = (y * resources.displayMetrics.density).toInt()
            browser.scrolled(now - depth, now)
            depth = now
        }
        core.setClient(object : WebPageClient() {
            override fun shouldOverrideUrlLoading(page: WebPage, r: WPEResourceRequest) = r.url.scheme != "about"
        })
        view.page = core
        addView(view, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun show(html: String, zoom: Int) {
        core.settings.textZoom = zoom
        if (shown === html) return
        shown = html
        core.loadHtml(html, null)
    }

    fun destroy() {
        view.page = null
        view.destroy()
        core.destroy()
    }

    private companion object {
        /** Articles leave nothing behind. */
        const val READER = "private-reader"
    }
}

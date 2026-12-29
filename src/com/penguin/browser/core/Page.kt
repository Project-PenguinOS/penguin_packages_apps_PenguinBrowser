/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.penguin.browser.core

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.net.http.SslError
import android.os.Message
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.HttpAuthHandler
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.LinearLayout
import androidx.webkit.ProfileStore
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.io.ByteArrayInputStream
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONObject

/** The web view of one tab. */
@SuppressLint("SetJavaScriptEnabled", "ViewConstructor")
class Page(private val browser: Browser, val tab: Tab) : WebView(browser.activity) {
    @Volatile var saved: Archive.Saved? = null
    @Volatile private var host = ""

    override fun loadUrl(url: String) { saved = null; super.loadUrl(url) }

    @Volatile private var shielded = true
    private val stopped = ConcurrentHashMap<String, Int>()
    private var downY = 0f
    private var pulling = false
    private var userAgent = ""

    init {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) WebViewCompat.setProfile(this, tab.profile)
        overScrollMode = View.OVER_SCROLL_NEVER
        isVerticalScrollBarEnabled = false
        with(settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            mediaPlaybackRequiresUserGesture = true
            setSupportMultipleWindows(true)
            // Drop the marks that tell sites this is a view inside an app; many then refuse sign-in or video.
            userAgent = userAgentString.replace("; wv", "").replace(Regex(" Version/\\S+"), "")
            userAgentString = userAgent
            if (WebViewFeature.isFeatureSupported(WebViewFeature.BACK_FORWARD_CACHE))
                WebSettingsCompat.setBackForwardCacheEnabled(this, true)
            if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_AUTHENTICATION))
                WebSettingsCompat.setWebAuthenticationSupport(this, WebSettingsCompat.WEB_AUTHENTICATION_SUPPORT_FOR_BROWSER)
        }
        webViewClient = Client()
        webChromeClient = Chrome()
        setDownloadListener { url, agent, disposition, mime, length -> browser.offerDownload(url, agent, disposition, mime, length, tab) }
        setFindListener { index, count, _ -> browser.found = if (count == 0) 0 to 0 else index + 1 to count }
        setOnLongClickListener { longPress() }
        applySettings(tab.url)
    }

    private val cookies: CookieManager
        get() =
            if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) WebViewCompat.getProfile(this).cookieManager
            else CookieManager.getInstance()

    fun applySettings(url: String) {
        val prefs = browser.prefs
        host = Address.host(url)
        val site = prefs.site(host)
        shielded = prefs.shield && site.shield
        cookies.setAcceptCookie(prefs.cookies)
        cookies.setAcceptThirdPartyCookies(this, !prefs.crossSite)
        with(settings) {
            safeBrowsingEnabled = prefs.fraud
            javaScriptCanOpenWindowsAutomatically = !prefs.popups
            textZoom = if (site.zoom > 0) site.zoom else prefs.zoom
            val desktop = tab.desktop || site.desktop
            val agent = if (desktop) userAgent.replace(Regex("\\(Linux; Android[^)]*\\)"), "(X11; Linux x86_64)").replace(" Mobile", "") else userAgent
            if (userAgentString != agent) userAgentString = agent
            if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING))
                WebSettingsCompat.setAlgorithmicDarkeningAllowed(this, prefs.dark && site.dark)
        }
    }

    fun snapshot(): Bitmap? {
        if (width == 0 || height == 0) return null
        val scale = 0.45f
        val b = Bitmap.createBitmap((width * scale).toInt(), (height * scale).toInt(), Bitmap.Config.RGB_565)
        val c = Canvas(b)
        c.scale(scale, scale)
        c.translate(-scrollX.toFloat(), -scrollY.toFloat())
        draw(c)
        return b
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        if (browser.active === tab) browser.scrolled(t - oldt, t)
    }

    override fun onOverScrolled(scrollX: Int, scrollY: Int, clampedX: Boolean, clampedY: Boolean) {
        super.onOverScrolled(scrollX, scrollY, clampedX, clampedY)
        if (clampedY && this.scrollY == 0 && !pulling) {
            pulling = true
            downY = lastY
        }
    }

    private var lastY = 0f

    override fun onTouchEvent(e: MotionEvent): Boolean {
        lastY = e.y
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> pulling = false
            MotionEvent.ACTION_POINTER_DOWN -> { pulling = false; browser.pull = 0f }
            MotionEvent.ACTION_MOVE -> if (pulling) browser.pull = (e.y - downY).coerceAtLeast(0f)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (pulling && e.actionMasked == MotionEvent.ACTION_UP && browser.pull > Browser.PULL * resources.displayMetrics.density) reload()
                pulling = false
                browser.pull = 0f
            }
        }
        return super.onTouchEvent(e)
    }

    override fun onCreateInputConnection(info: EditorInfo): InputConnection? =
        super.onCreateInputConnection(info).also {
            if (tab.private) info.imeOptions = info.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        }

    private fun longPress(): Boolean {
        val hit = hitTestResult
        val image = hit.extra.takeIf { hit.type == HitTestResult.IMAGE_TYPE || hit.type == HitTestResult.SRC_IMAGE_ANCHOR_TYPE }
        if (hit.type != HitTestResult.SRC_ANCHOR_TYPE && hit.type != HitTestResult.SRC_IMAGE_ANCHOR_TYPE && image == null) return false
        val message = handler?.obtainMessage() ?: return false
        message.target =
            android.os.Handler(android.os.Looper.getMainLooper()) {
                val link = it.data.getString("url").takeIf(Address::isWeb)
                if (link != null || image != null) browser.pressed = Pressed(link, it.data.getString("title")?.trim(), image)
                true
            }
        requestFocusNodeHref(message)
        return true
    }

    fun flushBlocked() {
        val site = host
        val counts = HashMap(stopped)
        stopped.clear()
        if (!tab.private && counts.isNotEmpty()) browser.io { counts.forEach { (h, n) -> blocked(h, site, n) } }
    }

    private fun external(uri: Uri): Boolean {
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

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, r: WebResourceRequest): Boolean {
            val uri = r.url
            if (uri.scheme != "http" && uri.scheme != "https") return if (r.isForMainFrame && (r.hasGesture() || r.isRedirect)) external(uri) else true
            if (!r.isForMainFrame) return false
            if (uri.scheme == "http" && browser.warns(uri.toString())) {
                tab.warning = uri.toString()
                return true
            }
            return false
        }

        override fun shouldInterceptRequest(view: WebView, r: WebResourceRequest): WebResourceResponse? {
            if (r.isForMainFrame) { if (Address.isWeb(r.url.toString()) && r.url.toString() != saved?.url) saved = null; return null }
            saved?.parts?.get(r.url.toString())?.let { return WebResourceResponse(it.type, "utf-8", ByteArrayInputStream(it.bytes)) }
            if (!shielded) return null
            val h = r.url.host ?: return null
            if (!Shield.blocks(h, host)) return null
            stopped.merge(h, 1, Int::plus)
            view.post { tab.blocked[h] = (tab.blocked[h] ?: 0) + 1 }
            return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
        }

        override fun onPageStarted(view: WebView, url: String, icon: Bitmap?) {
            flushBlocked()
            tab.url = url
            tab.error = null
            tab.warning = null
            tab.icon = null
            tab.loading = true
            tab.reader = null
            tab.readable = false
            tab.blocked.clear()
            applySettings(url)
            browser.stopListening(tab)
            browser.scrolled(-1000, 0)
        }

        override fun onPageCommitVisible(view: WebView, url: String) = dress(url)

        override fun onPageFinished(view: WebView, url: String) {
            tab.loading = false
            if (tab.error != null) return
            dress(url)
            flushBlocked()
            evaluateJavascript(Scripts.INSPECT) { raw ->
                val o = runCatching { JSONObject(unquote(raw)) }.getOrNull() ?: return@evaluateJavascript
                tab.color = android.graphics.Color.rgb(o.optInt("r", 255), o.optInt("g", 255), o.optInt("b", 255))
                tab.readable = o.optInt("text") > 900
                if (tab.readable && Address.isWeb(url) && Uri.parse(url).path.orEmpty().length > 1 &&
                    (browser.prefs.reader || browser.prefs.site(host).reader)) browser.showReader(tab)
            }
            if (!tab.private) {
                val title = tab.title
                if (Address.isWeb(url)) browser.io { visit(url, title, tab.profile) }
                browser.prefs.scripts.filter { it.on && it.runsOn(url) }.forEach { evaluateJavascript("(function(){${it.code}\n})()", null) }
            }
            browser.save()
        }

        private fun dress(url: String) {
            if (!Address.isWeb(url)) return
            evaluateJavascript(Scripts.room(browser.room), null)
            val hidden = browser.prefs.site(host).hidden
            if (hidden.isNotEmpty()) evaluateJavascript(Scripts.hide(hidden), null)
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            tab.url = url
            tab.canBack = canGoBack()
            tab.canForward = canGoForward()
        }

        override fun onReceivedError(view: WebView, r: WebResourceRequest, e: WebResourceError) {
            if (!r.isForMainFrame) return
            tab.error =
                when (e.errorCode) {
                    ERROR_HOST_LOOKUP -> if (browser.online()) "There's no site at this address. Check the spelling." else "You're offline."
                    ERROR_CONNECT, ERROR_TIMEOUT -> "The site isn't answering. Try again in a moment."
                    ERROR_UNSAFE_RESOURCE -> "This site is known for stealing information or installing harmful software."
                    else -> "The page couldn't be loaded (${e.description})."
                }
            tab.loading = false
        }

        override fun onReceivedSslError(view: WebView, h: SslErrorHandler, e: SslError) {
            h.cancel()
            if (Address.host(e.url) == Address.host(tab.url) || tab.error == null && tab.loading) {
                tab.error =
                    when (e.primaryError) {
                        SslError.SSL_EXPIRED -> "This site's certificate has expired, so the connection can't be trusted."
                        SslError.SSL_IDMISMATCH -> "This site's certificate belongs to a different site."
                        SslError.SSL_DATE_INVALID, SslError.SSL_NOTYETVALID -> "This site's certificate isn't valid today. Check the phone's date."
                        else -> "Someone may be posing as this site: its certificate comes from an unknown source."
                    }
                tab.loading = false
            }
        }

        override fun onReceivedHttpAuthRequest(view: WebView, h: HttpAuthHandler, site: String, realm: String) {
            val name = EditText(browser.activity).apply { hint = "Name" }
            val pass =
                EditText(browser.activity).apply {
                    hint = "Password"
                    inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
                }
            val pad = (20 * resources.displayMetrics.density).toInt()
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
                .setPositiveButton("Sign in") { _, _ -> h.proceed(name.text.toString(), pass.text.toString()) }
                .setNegativeButton("Cancel") { _, _ -> h.cancel() }
                .setOnCancelListener { h.cancel() }
                .show()
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            browser.drop(tab)
            tab.error = "This page stopped working. Reload to try again."
            return true
        }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onProgressChanged(view: WebView, p: Int) {
            tab.progress = p / 100f
        }

        override fun onReceivedTitle(view: WebView, title: String?) {
            tab.title = title.orEmpty()
        }

        override fun onReceivedIcon(view: WebView, icon: Bitmap?) {
            tab.icon = icon
            if (icon != null && !tab.private && Address.isWeb(tab.url)) browser.keepIcon(Address.host(tab.url), icon)
        }

        override fun onCreateWindow(view: WebView, dialog: Boolean, gesture: Boolean, result: Message): Boolean {
            if (!gesture && browser.prefs.popups) return false
            val child = browser.newTab(null, private = tab.private, from = tab, front = !browser.prefs.background)
            (result.obj as WebViewTransport).webView = browser.page(child)
            result.sendToTarget()
            return true
        }

        override fun onCloseWindow(view: WebView) {
            if (tab.parent != null) browser.close(tab)
        }

        override fun onShowCustomView(view: View, callback: CustomViewCallback) = browser.enterFullscreen(view, callback)

        override fun onHideCustomView() = browser.leaveFullscreen()

        override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean =
            browser.activity.chooseFiles(callback, params)

        override fun onPermissionRequest(r: PermissionRequest) {
            val asks = r.resources.toSet()
            val host = Address.host(r.origin.toString())
            val wants = buildList {
                if (PermissionRequest.RESOURCE_VIDEO_CAPTURE in asks) add(Need.CAMERA)
                if (PermissionRequest.RESOURCE_AUDIO_CAPTURE in asks) add(Need.MICROPHONE)
            }
            if (wants.isEmpty()) r.deny()
            else browser.ask(host, wants, tab.private) { ok ->
                if (ok) r.grant(asks.filter { it == PermissionRequest.RESOURCE_VIDEO_CAPTURE || it == PermissionRequest.RESOURCE_AUDIO_CAPTURE }.toTypedArray())
                else r.deny()
            }
        }

        override fun onPermissionRequestCanceled(r: PermissionRequest) {
            browser.question = null
        }

        override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) =
            browser.ask(Address.host(origin), listOf(Need.LOCATION), tab.private) { callback.invoke(origin, it, false) }

        override fun onGeolocationPermissionsHidePrompt() {
            browser.question = null
        }
    }

    companion object {
        /** evaluateJavascript hands strings back in JSON form. */
        fun unquote(raw: String?): String = if (raw == null || raw == "null") "{}" else org.json.JSONArray("[$raw]").getString(0)

        fun deleteLeftovers() {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) return
            val store = ProfileStore.getInstance()
            store.allProfileNames.filter { it.startsWith("private-") }.forEach { runCatching { store.deleteProfile(it) } }
        }
    }
}

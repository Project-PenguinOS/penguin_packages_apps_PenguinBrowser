/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.penguin.browser.core

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.net.http.SslCertificate
import android.net.http.SslError
import android.os.Bundle
import android.os.Message
import android.os.Parcel
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.HttpAuthHandler
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.ServiceWorkerClient
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.ProfileStore
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.io.File
import java.io.IOException
import java.io.InputStream
import org.json.JSONObject

/** A page of Android's WebView, which can play protected video with the Widevine of the system. WebKit can't. */
@SuppressLint("SetJavaScriptEnabled", "ViewConstructor")
class GuardedPage(browser: Browser, tab: Tab) : Page(browser, tab) {
    private var web = Web(browser.activity)
    private val profiles = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)
    private val usual: String
    private val brands: UserAgentMetadata?
    @Volatile private var shielded = true
    @Volatile private var address = tab.url
    private val holder = browser.extensions.hold(this, tab)
    private var full: Pair<View, WebChromeClient.CustomViewCallback>? = null

    init {
        with(web.settings) {
            // Drop the marks that tell sites this is a view inside an app; many then refuse sign-in or video.
            usual = userAgentString.replace("; wv", "").replace(Regex(" Version/\\S+"), "")
            brands = if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) WebSettingsCompat.getUserAgentMetadata(this) else null
        }
        if (tab.private) browser.prefs.guardedLeft = true
        prepare(tab.url)
    }

    private fun prepare(url: String) {
        if (profiles) {
            WebViewCompat.setProfile(web, tab.profile)
            WebViewCompat.getProfile(web).serviceWorkerController.setServiceWorkerClient(Workers(browser, tab.private))
        }
        with(web.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setSupportMultipleWindows(true)
        }
        web.webViewClient = Client()
        web.webChromeClient = Chrome()
        web.setDownloadListener { url, agent, disposition, mime, length -> browser.offerDownload(url, agent, disposition, mime, length, tab) }
        web.setFindListener { index, count, _ -> browser.found = if (count == 0) 0 to 0 else index + 1 to count }
        applySettings(url)
        dress()
        addView(web, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    /** Takes the scripts of the extensions as they are now. */
    fun dress() = browser.extensions.dress(holder, web)

    /** Goes on in a new view if extensions came that this one can't take. Returns whether it did. */
    private fun renew(): Boolean {
        if (!holder.late) return false
        val at = url ?: tab.url
        val state = saveState()
        exitFullscreen()
        removeView(web)
        web.destroy()
        browser.extensions.renew(holder)
        web = Web(browser.activity)
        prepare(at)
        resume(state, at)
        return true
    }

    private val jar: CookieManager get() = if (profiles) WebViewCompat.getProfile(web).cookieManager else CookieManager.getInstance()

    override val url: String? get() = web.url?.takeIf { it.isNotEmpty() && it != "about:blank" }
    override val agent: String get() = web.settings.userAgentString
    override val certificate: SslCertificate? get() = web.certificate
    override val frame: Bitmap? get() = drawn(1f)

    override fun loadUrl(url: String) { renew(); web.loadUrl(url) }
    override fun reload() { if (!renew()) web.reload() }
    override fun stopLoading() = web.stopLoading()
    override fun canGoBack() = web.canGoBack()
    override fun canGoForward() = web.canGoForward()
    override fun goBack() = web.goBack()
    override fun goForward() = web.goForward()
    override fun step(by: Int) = web.goBackOrForward(by)
    override fun evaluateJavascript(script: String, done: ((String) -> Unit)?) = web.evaluateJavascript(script, done?.let { d -> ValueCallback { d(it) } })
    override fun findAllAsync(text: String) = web.findAllAsync(text)
    override fun findNext(forward: Boolean) = web.findNext(forward)
    override fun clearMatches() = web.clearMatches()
    override fun printer(name: String) = web.createPrintDocumentAdapter(name)
    override fun cookies(url: String, done: (String) -> Unit) = done(jar.getCookie(url).orEmpty())
    override fun saveTo(path: String, done: (Boolean) -> Unit) = web.saveWebArchive(path, false) { done(it != null) }
    override fun snapshot() = drawn(0.45f)

    override fun steps(): List<Triple<Int, String, String>> =
        web.copyBackForwardList().let { l -> List(l.size) { Triple(it - l.currentIndex, l.getItemAtIndex(it).url, l.getItemAtIndex(it).title.orEmpty()) } }

    override fun saveState(): ByteArray? {
        val b = Bundle()
        web.saveState(b) ?: return null
        val p = Parcel.obtain()
        return try { p.writeBundle(b); p.marshall() } finally { p.recycle() }
    }

    override fun resume(state: ByteArray?, url: String) {
        val p = Parcel.obtain()
        val back = runCatching { p.unmarshall(state!!, 0, state.size); p.setDataPosition(0); web.restoreState(p.readBundle(javaClass.classLoader)!!) }.getOrNull()
        p.recycle()
        if (back == null || back.size == 0) web.loadUrl(url)
    }

    override fun exitFullscreen() {
        val (view, callback) = full ?: return
        full = null
        removeView(view)
        callback.onCustomViewHidden()
    }

    override fun destroy() {
        browser.extensions.forget(this)
        exitFullscreen()
        removeView(web)
        web.destroy()
    }

    private fun drawn(scale: Float): Bitmap? {
        if (width == 0 || height == 0) return null
        val b = Bitmap.createBitmap((width * scale).toInt().coerceAtLeast(1), (height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        web.draw(Canvas(b).apply { scale(scale, scale); translate(-web.scrollX.toFloat(), -web.scrollY.toFloat()) })
        return b
    }

    override fun applySettings(url: String) {
        val prefs = browser.prefs
        host = Address.host(url)
        val site = prefs.site(host)
        shielded = prefs.shield && site.shield
        jar.setAcceptCookie(prefs.cookies)
        jar.setAcceptThirdPartyCookies(web, !prefs.crossSite)
        with(web.settings) {
            javaScriptCanOpenWindowsAutomatically = !prefs.popups
            textZoom = if (site.zoom > 0) site.zoom else prefs.zoom
            val desktop = browser.desktop(tab)
            val agent = if (desktop) usual.replace(Regex("\\(Linux; Android[^)]*\\)"), "(X11; Linux x86_64)").replace(" Mobile", "") else usual
            if (userAgentString != agent) {
                userAgentString = agent
                if (brands != null)
                    WebSettingsCompat.setUserAgentMetadata(this,
                        UserAgentMetadata.Builder(brands).setBrandVersionList(brands.brandVersionList.filter { it.brand != "Android WebView" })
                            .setMobile(!desktop).apply { if (desktop) setPlatform("Linux").setPlatformVersion("").setModel("") }.build())
            }
            if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING))
                WebSettingsCompat.setAlgorithmicDarkeningAllowed(this, prefs.dark && site.dark)
        }
    }

    private inner class Web(c: Context) : WebView(c) {
        private var downY = 0f
        private var lastY = 0f
        private var pulling = false

        init {
            overScrollMode = View.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled = false
            setOnLongClickListener { longPress() }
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

        override fun onTouchEvent(e: MotionEvent): Boolean {
            lastY = e.y
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> pulling = false
                MotionEvent.ACTION_POINTER_DOWN -> { pulling = false; browser.pull = 0f }
                MotionEvent.ACTION_MOVE -> if (pulling) browser.pull = (e.y - downY).coerceAtLeast(0f)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (pulling && e.actionMasked == MotionEvent.ACTION_UP && browser.pull > Browser.PULL * density) reload()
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
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, r: WebResourceRequest): Boolean {
            val uri = r.url
            if (uri.scheme == Extension.SCHEME || r.isForMainFrame && Extension.isId(uri.host.orEmpty())) return true
            if (uri.scheme != "http" && uri.scheme != "https") return if (r.isForMainFrame && (r.hasGesture() || r.isRedirect)) external(uri) else true
            if (!r.isForMainFrame) return false
            if (uri.scheme == "http" && browser.warns(uri.toString())) {
                tab.warning = uri.toString()
                return true
            }
            return false
        }

        override fun shouldInterceptRequest(view: WebView, r: WebResourceRequest): WebResourceResponse? {
            val h = r.url.host ?: return null
            if (Extension.isId(h)) return browser.extensions.serve(r, address, tab.private)
            if (r.isForMainFrame) {
                address = r.url.toString()
                return null
            }
            val answer = (if (shielded && Shield.blocks(h, host)) refused() else browser.extensions.blocks(r, address, tab.private)) ?: return null
            view.post {
                stopped.merge(h, 1, Int::plus)
                tab.blocked[h] = (tab.blocked[h] ?: 0) + 1
            }
            return answer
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
            browser.extensions.started(tab, null)
            browser.stopListening(tab)
            browser.scrolled(-1000, 0)
        }

        override fun onPageCommitVisible(view: WebView, url: String) = dress(url)

        override fun onPageFinished(view: WebView, url: String) {
            tab.loading = false
            if (tab.error != null) return
            dress(url)
            flushBlocked()
            browser.extensions.finished(tab)
            evaluateJavascript(Scripts.INSPECT) { raw ->
                val o = runCatching { JSONObject(unquote(raw)) }.getOrNull() ?: return@evaluateJavascript
                tab.color = android.graphics.Color.rgb(o.optInt("r", 255), o.optInt("g", 255), o.optInt("b", 255))
                tab.readable = o.optInt("text") > 900
            }
            if (!tab.private && Address.isWeb(url)) {
                val title = tab.title
                browser.io { visit(url, title, tab.profile) }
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
            val moved = tab.url != url && !tab.loading
            tab.url = url
            if (moved) browser.extensions.moved(tab)
            tab.canBack = canGoBack()
            tab.canForward = canGoForward()
        }

        override fun onReceivedError(view: WebView, r: WebResourceRequest, e: WebResourceError) {
            if (!r.isForMainFrame) return
            tab.error =
                when (e.errorCode) {
                    ERROR_HOST_LOOKUP -> if (browser.online()) "There's no site at this address. Check the spelling." else "You're offline."
                    ERROR_CONNECT, ERROR_TIMEOUT -> if (browser.online()) "The site isn't answering. Try again in a moment." else "You're offline."
                    ERROR_UNSAFE_RESOURCE -> "This site is known for stealing information or installing harmful software."
                    else -> "The page couldn't be loaded (${e.description})."
                }
            tab.loading = false
        }

        override fun onReceivedSslError(view: WebView, h: SslErrorHandler, e: SslError) {
            h.cancel()
            if (Address.host(e.url) != Address.host(tab.url)) return
            tab.error = "Someone may be posing as this site: its certificate can't be trusted."
            tab.loading = false
        }

        override fun onReceivedHttpAuthRequest(view: WebView, h: HttpAuthHandler, site: String, realm: String) = signIn(site, h::proceed, h::cancel)

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            browser.drop(tab)
            tab.error = "This page stopped working. Reload to try again."
            tab.loading = false
            return true
        }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onProgressChanged(view: WebView, p: Int) { tab.progress = p / 100f }

        override fun onReceivedTitle(view: WebView, title: String?) {
            tab.title = title.orEmpty()
            browser.extensions.named(tab)
        }

        override fun onReceivedIcon(view: WebView, icon: Bitmap?) {
            tab.icon = icon
            if (icon != null && !tab.private && Address.isWeb(tab.url)) browser.keepIcon(Address.host(tab.url), icon)
        }

        override fun onCreateWindow(view: WebView, dialog: Boolean, gesture: Boolean, result: Message): Boolean {
            if (!gesture && browser.prefs.popups) return false
            val child = browser.newTab(null, private = tab.private, from = tab, front = !browser.prefs.background)
            child.guarded = true
            val page = GuardedPage(browser, child)
            child.page = page
            (result.obj as WebView.WebViewTransport).webView = page.web
            result.sendToTarget()
            return true
        }

        override fun onCloseWindow(view: WebView) { if (tab.parent != null) browser.close(tab) }

        override fun onShowCustomView(view: View, callback: CustomViewCallback) {
            exitFullscreen()
            full = view to callback
            view.setBackgroundColor(android.graphics.Color.BLACK)
            addView(view, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            browser.enterFullscreen()
        }

        override fun onHideCustomView() {
            exitFullscreen()
            browser.leaveFullscreen()
        }

        override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean =
            browser.activity.chooseFiles(params.acceptTypes, params.mode == FileChooserParams.MODE_OPEN_MULTIPLE) { callback.onReceiveValue(it.toTypedArray().takeIf { a -> a.isNotEmpty() }) }

        override fun onPermissionRequest(r: PermissionRequest) {
            val asks = r.resources.toSet()
            // The user agreed to protected video when this site was opened here.
            if (asks == setOf(PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID)) return if (browser.prefs.site(host).guarded) r.grant(r.resources) else r.deny()
            val wants = buildList {
                if (PermissionRequest.RESOURCE_VIDEO_CAPTURE in asks) add(Need.CAMERA)
                if (PermissionRequest.RESOURCE_AUDIO_CAPTURE in asks) add(Need.MICROPHONE)
            }
            if (wants.size < asks.size) r.deny()
            else browser.ask(Address.host(r.origin.toString()), wants, tab.private) { if (it) r.grant(r.resources) else r.deny() }
        }

        override fun onPermissionRequestCanceled(r: PermissionRequest) { browser.question = null }

        override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) =
            browser.ask(Address.host(origin), listOf(Need.LOCATION), tab.private) { callback.invoke(origin, it, false) }

        override fun onGeolocationPermissionsHidePrompt() { browser.question = null }
    }

    /** Requests that the workers of sites make for their pages. */
    private class Workers(private val browser: Browser, private val private: Boolean) : ServiceWorkerClient() {
        override fun shouldInterceptRequest(r: WebResourceRequest): WebResourceResponse? {
            val page = r.requestHeaders["Referer"] ?: return null
            val from = Address.host(page)
            if (browser.prefs.shield && browser.prefs.site(from).shield && Shield.blocks(r.url.host ?: return null, from)) return refused()
            return browser.extensions.blocks(r, page, private)
        }
    }

    companion object {
        /** An answer that fails the request. The WebView gives up on what it can't measure; without data it would show a page of 404. */
        fun refused() =
            WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), object : InputStream() {
                override fun available(): Int = throw IOException("Blocked")
                override fun read() = -1
            })

        /** Clears what sites kept here, without starting the WebView if it was never used. */
        fun wipe(c: Context, profile: String) {
            if (!File(c.dataDir, "app_webview").exists() || !WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) return
            val p = ProfileStore.getInstance().getProfile(profile) ?: return
            p.cookieManager.removeAllCookies(null)
            p.cookieManager.flush()
            p.webStorage.deleteAllData()
            p.geolocationPermissions.clearAll()
        }

        /** A private profile can't be deleted while the app that used it runs. */
        fun deleteLeftovers() {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) return
            val store = ProfileStore.getInstance()
            store.allProfileNames.filter { it.startsWith("private-") }.forEach { runCatching { store.deleteProfile(it) } }
        }
    }
}

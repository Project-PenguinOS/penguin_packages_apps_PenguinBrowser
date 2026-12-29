/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.penguin.browser

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityManager
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.WindowInsets
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import com.penguin.browser.core.Address

/** A site kept on the home screen, shown on its own like an app. Other sites open in the browser. */
class WebAppActivity : Activity() {
    private lateinit var web: WebView
    private var files: ValueCallback<Array<Uri>>? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val url = intent.dataString?.takeIf(Address::isWeb) ?: return finish()
        val home = Address.host(url)
        val name = intent.getStringExtra("name")
        web = WebView(this)
        with(web.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            userAgentString = userAgentString.replace("; wv", "").replace(Regex(" Version/\\S+"), "")
        }
        web.webViewClient =
            object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, r: WebResourceRequest): Boolean {
                    if (!r.isForMainFrame) return false
                    val u = r.url.toString()
                    val h = Address.host(u)
                    if (Address.isWeb(u) && (h == home || h.endsWith(".$home"))) return false
                    if (Address.isWeb(u)) startActivity(Intent(Intent.ACTION_VIEW, r.url, this@WebAppActivity, BrowserActivity::class.java))
                    return true
                }
            }
        web.webChromeClient =
            object : WebChromeClient() {
                override fun onReceivedIcon(view: WebView, icon: Bitmap?) {
                    @Suppress("DEPRECATION") setTaskDescription(ActivityManager.TaskDescription(name, icon))
                }

                override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                    files?.onReceiveValue(null)
                    files = callback
                    return runCatching { @Suppress("DEPRECATION") startActivityForResult(params.createIntent(), 1) }.onFailure { files = null }.isSuccess
                }
            }
        val frame = FrameLayout(this)
        frame.addView(web)
        frame.setOnApplyWindowInsetsListener { v, i ->
            val b = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            WindowInsets.CONSUMED
        }
        setContentView(frame)
        onBackInvokedDispatcher.registerOnBackInvokedCallback(0) { if (web.canGoBack()) web.goBack() else finish() }
        if (state == null || web.restoreState(state) == null) web.loadUrl(url)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        files?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result, data))
        files = null
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        web.saveState(out)
    }

    override fun onDestroy() {
        if (::web.isInitialized) web.destroy()
        super.onDestroy()
    }
}

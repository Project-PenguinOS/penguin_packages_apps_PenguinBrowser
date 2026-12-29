/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.penguin.browser

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityManager
import android.content.Intent
import android.os.Bundle
import android.view.WindowInsets
import android.widget.FrameLayout
import com.penguin.browser.core.Address
import com.penguin.browser.core.Prefs
import com.penguin.browser.core.Sites
import org.wpewebkit.wpeview.WPECallback
import org.wpewebkit.wpeview.WPEResourceRequest
import org.wpewebkit.wpeview.WebPage
import org.wpewebkit.wpeview.WebPageChromeClient
import org.wpewebkit.wpeview.WebPageClient
import org.wpewebkit.wpeview.WebView

/** A site kept on the home screen, shown on its own like an app. Other sites open in the browser. */
class WebAppActivity : Activity() {
    private var web: WebPage? = null
    private var files: WPECallback<Array<String>>? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val url = intent.dataString?.takeIf(Address::isWeb) ?: return finish()
        val home = Address.host(url)
        val name = intent.getStringExtra("name")
        val page = WebPage(Sites.context(this, "Default"))
        web = page
        page.settings.useWideViewPort = true
        page.setClient(
            object : WebPageClient() {
                override fun shouldOverrideUrlLoading(p: WebPage, r: WPEResourceRequest): Boolean {
                    if (!r.isForMainFrame) return false
                    val u = r.url.toString()
                    val h = Address.host(u)
                    if (Address.isWeb(u) && (h == home || h.endsWith(".$home"))) return false
                    if (Address.isWeb(u)) startActivity(Intent(Intent.ACTION_VIEW, r.url, this@WebAppActivity, BrowserActivity::class.java))
                    return true
                }
            })
        page.setChromeClient(
            object : WebPageChromeClient() {
                override fun onFaviconChanged(p: WebPage) {
                    p.getFavicon(128)?.let { @Suppress("DEPRECATION") setTaskDescription(ActivityManager.TaskDescription(name, it)) }
                }

                override fun onShowFileChooser(p: WebPage, params: FileChooserParams, callback: WPECallback<Array<String>>): Boolean {
                    files?.onResult(null)
                    files = callback
                    val ask = filePicker(params.acceptTypes, params.mode == FileChooserParams.MODE_OPEN_MULTIPLE)
                    return runCatching { @Suppress("DEPRECATION") startActivityForResult(ask, 1) }.onFailure { files = null }.isSuccess
                }
            })
        val view = WebView.createEmpty(this)
        view.page = page
        val frame = FrameLayout(this)
        frame.addView(view)
        frame.setOnApplyWindowInsetsListener { v, i ->
            val b = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            WindowInsets.CONSUMED
        }
        setContentView(frame)
        onBackInvokedDispatcher.registerOnBackInvokedCallback(0) { if (page.canGoBack()) page.goBack() else finish() }
        val load = { if (state?.getByteArray("page")?.let(page::restoreState) != true) page.loadUrl(url) }
        val prefs = Prefs(this)
        if (prefs.shield && prefs.site(home).shield)
            Sites.shield(this) {
                if (!page.isDestroyed) {
                    page.engine.setContentFilter(it)
                    load()
                }
            }
        else load()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        val picked = data?.let { d -> d.clipData?.let { c -> List(c.itemCount) { c.getItemAt(it).uri } } ?: listOfNotNull(d.data) }.orEmpty()
        files?.onResult(Sites.copies(this, picked).takeIf { it.isNotEmpty() })
        files = null
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putByteArray("page", web?.saveState())
    }

    override fun onDestroy() {
        web?.destroy()
        super.onDestroy()
    }
}

/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.penguin.browser

import android.app.SearchManager
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowInsets
import android.view.WindowInsetsController
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import com.penguin.browser.core.Address
import com.penguin.browser.core.Browser
import com.penguin.browser.core.Extension
import com.penguin.browser.core.Extensions
import com.penguin.browser.core.Sites
import com.penguin.browser.ui.BrowserScreen
import java.io.File
import org.wpewebkit.wpeview.WPECallback

class BrowserActivity : ComponentActivity() {
    private lateinit var browser: Browser
    private var files: ((List<Uri>) -> Unit)? = null
    private var granted: ((Boolean) -> Unit)? = null

    private val pickFiles =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            val to = files
            files = null
            val picked = it.data?.let { d -> d.clipData?.let { c -> List(c.itemCount) { i -> c.getItemAt(i).uri } } ?: listOfNotNull(d.data) }.orEmpty()
            to?.invoke(picked)
        }
    private val permissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
            granted?.invoke(r.values.any { it })
            granted = null
        }
    private val wallpaper =
        registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) {
                val f = File(filesDir, "wallpaper-${System.currentTimeMillis()}")
                contentResolver.openInputStream(uri)!!.use { i -> f.outputStream().use(i::copyTo) }
                File(browser.prefs.wallpaper).takeIf { it.parentFile == filesDir }?.delete()
                browser.prefs.wallpaper = f.path
            }
        }
    private val exportTo = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { it?.let(browser::export) }
    private val extension = registerForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(browser.extensions.installer::install) }
    private val importFrom = registerForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(browser::import) }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        enableEdgeToEdge()
        window.isNavigationBarContrastEnforced = false
        browser = Browser(this)
        browser.fit(resources.configuration)
        browser.restore()
        setContent { BrowserScreen(browser) }
        if (state == null) handle(intent)
    }

    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c)
        browser.fit(c)
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean =
        // Unhandled, Escape would turn into Back and leave the page.
        shortcut(e) || super.dispatchKeyEvent(e) || e.keyCode == KeyEvent.KEYCODE_ESCAPE

    fun shortcut(e: KeyEvent): Boolean {
        if (e.keyCode != KeyEvent.KEYCODE_ESCAPE) return e.action == KeyEvent.ACTION_DOWN && browser.key(e)
        if (!browser.busy) return false
        if (e.action == KeyEvent.ACTION_DOWN) onBackPressedDispatcher.onBackPressed()
        return true
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(i: Intent) {
        if (i.action == Extensions.NOTIFICATION) { i.getStringExtra("tag")?.let(browser.extensions::notified); return }
        val text =
            when (i.action) {
                Intent.ACTION_VIEW -> i.dataString?.takeIf(Address::isWeb)
                Intent.ACTION_WEB_SEARCH -> i.getStringExtra(SearchManager.QUERY)
                Intent.ACTION_SEND -> i.getStringExtra(Intent.EXTRA_TEXT)?.let { t -> Regex("https?://\\S+").find(t)?.value ?: t }
                else -> null
            }?.takeIf { !Extension.isPage(it.trim()) } ?: return
        browser.grid = false
        browser.sheet = null
        val now = browser.active
        if (now != null && now.start && !now.private) browser.go(text, now) else browser.newTab(text, private = false)
    }

    fun chooseFiles(types: Array<String>, many: Boolean, callback: WPECallback<Array<String>>) =
        chooseFiles(types, many) { picked ->
            Thread {
                val paths = Sites.copies(this, picked)
                runOnUiThread { callback.onResult(paths.takeIf { p -> p.isNotEmpty() }) }
            }.start()
        }

    fun chooseFiles(types: Array<String>, many: Boolean, done: (List<Uri>) -> Unit): Boolean {
        files?.invoke(emptyList())
        files = done
        return runCatching { pickFiles.launch(filePicker(types, many)) }
            .onFailure { files = null }
            .isSuccess
    }

    fun allow(names: List<String>, done: (Boolean) -> Unit) {
        if (names.all { checkSelfPermission(it) == android.content.pm.PackageManager.PERMISSION_GRANTED }) {
            done(true)
            return
        }
        granted = done
        permissions.launch(names.toTypedArray())
    }

    fun chooseWallpaper() = wallpaper.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    fun chooseExport() = exportTo.launch("Penguin Browser.zip")
    fun chooseExtension() = extension.launch(arrayOf("*/*"))
    fun chooseImport() = importFrom.launch(arrayOf("text/html", "application/zip", "application/json"))

    fun immersive(on: Boolean) {
        val c = window.insetsController ?: return
        c.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (on) c.hide(WindowInsets.Type.systemBars()) else c.show(WindowInsets.Type.systemBars())
        requestedOrientation =
            if (on) android.content.pm.ActivityInfo.SCREEN_ORIENTATION_FULL_USER else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }

    var shown = false
        private set

    override fun onStart() {
        super.onStart()
        shown = true
    }

    override fun onStop() {
        super.onStop()
        shown = false
        browser.active?.let(browser::capture)
        browser.saveStates()
        browser.lock()
    }

    override fun onDestroy() {
        browser.destroy()
        super.onDestroy()
    }
}

/** Asks for files of the types that a page takes, given as types or as endings such as .png. */
internal fun filePicker(types: Array<String>, many: Boolean): Intent {
    val map = android.webkit.MimeTypeMap.getSingleton()
    val known = types.mapNotNull { if (it.startsWith(".")) map.getMimeTypeFromExtension(it.drop(1).lowercase()) else it.takeIf { "/" in it } }
    return Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType(known.singleOrNull() ?: "*/*")
        .apply { if (known.size > 1) putExtra(Intent.EXTRA_MIME_TYPES, known.toTypedArray()) }
        .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, many)
}

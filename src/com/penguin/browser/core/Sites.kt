/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.penguin.browser.core

import android.content.Context
import android.net.Uri
import java.io.File
import java.util.EnumSet
import org.wpewebkit.wpe.WebKitWebView
import org.wpewebkit.wpeview.WPEResourceResponse
import org.wpewebkit.wpeview.WebContext
import org.wpewebkit.wpeview.WebsiteDataType

/** What the pages of the app share: the site data of each profile, and the compiled tracker list. */
object Sites {
    private val contexts = HashMap<String, WebContext>()
    private var filter = 0L
    private var waiting: ArrayList<(Long) -> Unit>? = null

    /** Answers for the files of extensions. */
    var extensions: Extensions? = null

    fun context(c: Context, profile: String): WebContext =
        contexts.getOrPut(profile) {
            WebContext(c.applicationContext, false, isPrivate(profile), profile).also { x ->
                x.registerUriScheme(Extension.SCHEME) { r -> extensions?.serve(r) ?: r.respond(WPEResourceResponse("text/plain", 404, emptyMap()), ByteArray(0)) }
            }
        }

    private fun isPrivate(profile: String) = profile.startsWith("private-")

    fun wipe(c: Context, profile: String) {
        GuardedPage.wipe(c, profile)
        if (isPrivate(profile)) {
            contexts.remove(profile)?.destroy()
            return
        }
        with(context(c, profile)) {
            clearWebsiteData(EnumSet.allOf(WebsiteDataType::class.java), null)
            clearTrackingPreventionData(null)
            clearFavicons()
        }
    }

    /** Gives the tracker list, ready for a page to use. The first start compiles it. */
    fun shield(c: Context, use: (Long) -> Unit) {
        if (filter != 0L) return use(filter)
        waiting?.let { it += use; return }
        waiting = arrayListOf(use)
        val rules = Shield.rules()
        val folder = File(c.filesDir, "filters").apply { mkdirs() }
        WebKitWebView.makeContentFilter(folder.path, "shield-${rules.hashCode().toUInt()}", rules) {
            filter = it.toLongOrNull() ?: 0L
            waiting?.forEach { f -> f(filter) }
            waiting = null
        }
    }

    /** WebKit reads files by their paths, so what the user picked is copied first. */
    fun copies(c: Context, uris: List<Uri>): Array<String> {
        val folder = File(c.cacheDir, "picked/${System.currentTimeMillis()}").apply { mkdirs() }
        return uris.mapIndexedNotNull { i, u ->
            runCatching {
                val name = c.contentResolver.query(u, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { if (it.moveToFirst()) it.getString(0) else null }?.replace('/', '_')?.ifBlank { null } ?: "file"
                val f = File(folder, "$i").apply { mkdirs() }.resolve(name)
                c.contentResolver.openInputStream(u)!!.use { from -> f.outputStream().use(from::copyTo) }
                f.path
            }.getOrNull()
        }.toTypedArray()
    }
}

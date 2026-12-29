/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.penguin.browser.core

import android.text.Html
import android.text.TextUtils
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONObject

/** Bookmarks and history in the files other browsers read, and pages saved for offline reading. */
object Archive {
    fun export(store: Store, profiles: List<String>, to: OutputStream) {
        ZipOutputStream(to).use { zip ->
            zip.putNextEntry(ZipEntry("Bookmarks.html"))
            val b = StringBuilder("<!DOCTYPE NETSCAPE-Bookmark-file-1>\n<META HTTP-EQUIV=\"Content-Type\" CONTENT=\"text/html; charset=UTF-8\">\n<TITLE>Bookmarks</TITLE>\n<DL><p>\n")
            store.bookmarks().groupBy { it.folder }.forEach { (folder, list) ->
                if (folder.isNotEmpty()) b.append("<DT><H3>${TextUtils.htmlEncode(folder)}</H3>\n<DL><p>\n")
                list.forEach { b.append("<DT><A HREF=\"${TextUtils.htmlEncode(it.url)}\" ADD_DATE=\"${it.time / 1000}\">${TextUtils.htmlEncode(it.title)}</A>\n") }
                if (folder.isNotEmpty()) b.append("</DL><p>\n")
            }
            zip.write(b.append("</DL><p>\n").toString().toByteArray())
            zip.putNextEntry(ZipEntry("History.json"))
            val a = JSONArray()
            profiles.forEach { p -> store.history(p, limit = 100_000).forEach { a.put(JSONObject().put("url", it.url).put("title", it.title).put("time_usec", it.time * 1000)) } }
            zip.write(JSONObject().put("history", a).toString().toByteArray())
        }
    }

    fun import(store: Store, from: InputStream): Int {
        val bytes = from.readNBytes(64 shl 20)
        if (bytes.size < 4) return 0
        if (bytes[0] != 'P'.code.toByte() || bytes[1] != 'K'.code.toByte()) return one(store, String(bytes))
        var n = 0
        ZipInputStream(bytes.inputStream()).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (e.name.endsWith(".html", true) || e.name.endsWith(".json", true)) n += one(store, String(zip.readNBytes(64 shl 20)))
            }
        }
        return n
    }

    private fun one(store: Store, text: String): Int {
        var n = 0
        if (text.trimStart().startsWith("{")) {
            val a = runCatching { JSONObject(text) }.getOrNull()?.let { it.optJSONArray("history") ?: it.optJSONArray("Browser History") } ?: return 0
            repeat(a.length()) {
                val o = a.getJSONObject(it)
                val url = o.optString("url")
                if (Address.isWeb(url)) { store.visit(url, o.optString("title"), "Default", o.optLong("time_usec") / 1000); n++ }
            }
            return n
        }
        val folders = ArrayDeque<String>()
        var next = ""
        val tags = Regex("""<H3[^>]*>(.*?)</H3>|<A\s[^>]*?HREF="([^"]*)"[^>]*>(.*?)</A>|<DL>|</DL>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        for (m in tags.findAll(text)) {
            val v = m.value
            when {
                v.startsWith("<H3", true) -> next = plain(m.groupValues[1])
                v.equals("<DL>", true) -> { folders.addLast(next); next = "" }
                v.equals("</DL>", true) -> folders.removeLastOrNull()
                else -> {
                    val url = plain(m.groupValues[2])
                    if (Address.isWeb(url)) { store.addBookmark(Entry(url, plain(m.groupValues[3]), System.currentTimeMillis() + n, folders.lastOrNull().orEmpty())); n++ }
                }
            }
        }
        return n
    }

    private fun plain(s: String) = Html.fromHtml(s, Html.FROM_HTML_MODE_LEGACY).toString().trim()

    class Part(val type: String, val bytes: ByteArray)

    /** A saved page: its text, and everything it shows by address. */
    class Saved(val url: String, val html: String, val parts: Map<String, Part>)

    fun open(file: File, url: String): Saved? {
        val text = file.readText(Charsets.ISO_8859_1)
        val mark = Regex("boundary=\"([^\"]+)\"").find(text)?.groupValues?.get(1) ?: return null
        val home = Regex("^https?://[^/]+").find(url)?.value ?: return null
        val local = { s: String -> s.replace("cid:", "$home/.saved/") }
        var html: String? = null
        val parts = HashMap<String, Part>()
        text.split("--$mark").drop(1).forEach { p ->
            val head = p.substringBefore("\r\n\r\n")
            val body = p.substringAfter("\r\n\r\n", "")
            val type = field(head, "Content-Type")?.substringBefore(';')?.trim() ?: return@forEach
            var bytes = when (field(head, "Content-Transfer-Encoding")?.lowercase()) {
                "quoted-printable" -> unquote(body)
                "base64" -> java.util.Base64.getMimeDecoder().decode(body)
                else -> body.removeSuffix("\r\n").toByteArray(Charsets.ISO_8859_1)
            }
            if (type == "text/html" || type == "text/css") bytes = local(String(bytes)).toByteArray()
            if (html == null && type == "text/html") { html = String(bytes); return@forEach }
            val part = Part(type, bytes)
            field(head, "Content-Location")?.let { parts[if (it.startsWith("cid:")) local(it) else it] = part }
            field(head, "Content-ID")?.let { parts["$home/.saved/" + it.trim('<', '>')] = part }
        }
        return html?.let { Saved(url, it, parts) }
    }

    private fun field(head: String, name: String) = Regex("(?im)^$name:[ \t]*(.+?)\r?$").find(head)?.groupValues?.get(1)

    private fun unquote(s: String): ByteArray {
        val out = ByteArrayOutputStream(s.length)
        var i = 0
        while (i < s.length) {
            if (s[i] != '=') { out.write(s[i++].code); continue }
            if (s.startsWith("\r\n", i + 1)) { i += 3; continue }
            val v = s.substring(minOf(i + 1, s.length), minOf(i + 3, s.length)).toIntOrNull(16)
            if (v != null) { out.write(v); i += 3 } else out.write(s[i++].code)
        }
        return out.toByteArray()
    }
}

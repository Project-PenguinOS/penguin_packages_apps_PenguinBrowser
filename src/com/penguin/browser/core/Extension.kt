/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.penguin.browser.core

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/** The addresses that a pattern of an extension stands for. */
class Match(val text: String) {
    private val all = text == "<all_urls>"
    private val scheme = text.substringBefore("://", "")
    private val host = text.substringAfter("://", "").substringBefore('/').substringBefore(':').lowercase()
    private val path = "/" + text.substringAfter("://", "").substringAfter('/', "")
    private val paths = if (path == "/*") null else glob(path)

    val everywhere get() = all || host == "*" && scheme in setOf("*", "http", "https")

    /** The site that this is about, for people to read. */
    val site get() = host.removePrefix("*.")

    fun matches(url: String): Boolean {
        val uri = Uri.parse(url)
        val s = uri.scheme?.lowercase() ?: return false
        if (all) return s == "http" || s == "https"
        if (scheme == "*" && s != "http" && s != "https" || scheme != "*" && scheme != s) return false
        if (!holds(uri.host?.lowercase().orEmpty())) return false
        return paths == null || paths.matches((uri.encodedPath.orEmpty().ifEmpty { "/" }) + (uri.encodedQuery?.let { "?$it" } ?: ""))
    }

    fun holds(h: String) = all || host == "*" || (if (host.startsWith("*.")) h == site || h.endsWith(".$site") else h == host)

    /** Whether this has every address of [other]. */
    fun covers(other: Match): Boolean =
        text == other.text || everywhere && (scheme == "*" || all || scheme == other.scheme) ||
            (scheme == other.scheme || scheme == "*" && other.scheme in setOf("http", "https", "*")) && path == "/*" &&
                (host.startsWith("*.") && (other.site == site || other.site.endsWith(".$site")) || host == other.host)

    /** The same as WebKit takes them. */
    fun forWebKit(): List<String> =
        when {
            all -> listOf("http://*/*", "https://*/*")
            scheme == "*" -> listOf("http://$host$path", "https://$host$path")
            scheme == "http" || scheme == "https" -> listOf("$scheme://$host$path")
            else -> emptyList()
        }

    /** The same as an expression of JavaScript, for the address without what follows a #. */
    private fun forScript() =
        if (all) "^https?://"
        else "^" + (if (scheme == "*") "https?" else scheme) + "://" + (if (host == "*") "[^/]*" else if (host.startsWith("*.")) "([^/]+\\.)?" + literal(site) else literal(host)) + "(:\\d+)?" +
            path.split('*').joinToString(".*", transform = ::literal) + "$"

    companion object {
        private fun literal(text: String) = buildString { text.forEach { c -> if (c in ".+*?^$()[]{}|\\/") append('\\'); append(c) } }

        /** A test that a script can make of the page it's on. */
        fun test(patterns: List<String>): String {
            val l = patterns.map(::Match)
            if (l.any { it.all || it.scheme == "*" && it.host == "*" && it.paths == null }) return "/^https?:/.test(location.protocol)"
            val (whole, rest) = l.partition { it.scheme == "*" && it.paths == null }
            val tests = ArrayList<String>()
            if (whole.isNotEmpty())
                tests += "((s,h)=>{if(s.has(h))return true;for(;;h=h.slice(h.indexOf('.')+1)){if(s.has('*.'+h))return true;if(!h.includes('.'))return false}})(new Set(${JSONArray(whole.map { it.host })}),location.hostname)"
            if (rest.isNotEmpty()) tests += "${JSONArray(rest.map { it.forScript() })}.some(r=>new RegExp(r).test(location.href.split('#')[0]))"
            return tests.joinToString("||").ifEmpty { "false" }
        }

        fun glob(text: String) = text.split('*').joinToString(".*") { p -> p.split('?').joinToString(".") { if (it.isEmpty()) "" else Regex.escape(it) } }.toRegex()

        fun isPattern(text: String) = text == "<all_urls>" || "://" in text
    }
}

fun List<String>.anyMatches(url: String) = any { Match(it).matches(url) }

fun JSONArray?.texts(): List<String> = if (this == null) emptyList() else List(length()) { optString(it) }

fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

/** A script or style that an extension puts on pages. */
class ContentScript(private val o: JSONObject, val id: String = "") {
    val matches = o.optJSONArray("matches").texts()
    val excluded = (o.optJSONArray("exclude_matches") ?: o.optJSONArray("excludeMatches")).texts()
    val includeGlobs = (o.optJSONArray("include_globs") ?: o.optJSONArray("includeGlobs")).texts()
    val excludeGlobs = (o.optJSONArray("exclude_globs") ?: o.optJSONArray("excludeGlobs")).texts()
    val js = o.optJSONArray("js").texts()
    val css = o.optJSONArray("css").texts()
    val frames = o.optBoolean("all_frames", o.optBoolean("allFrames"))
    val start = o.optString("run_at", o.optString("runAt")) == "document_start"
    val main = o.optString("world") == "MAIN"
}

/** The background part of an extension. */
sealed interface Background {
    class Pages(val path: String) : Background
    class Scripts(val paths: List<String>, val module: Boolean) : Background
    class Worker(val path: String, val module: Boolean) : Background
}

/** An installed extension: its files in [home]/code, which it can't change, and what the user and it chose. */
@Stable
class Extension(val id: String, val home: File) {
    val code: File
    val manifest: JSONObject
    val words: Map<String, String>
    private val stateFile = File(home, "state.json")
    val state: JSONObject = runCatching { JSONObject(stateFile.readText()) }.getOrDefault(JSONObject())

    init {
        code = File(home, state.optString("code", "code"))
        words = messages(code)
        manifest = localized(readManifest(code), words)
    }

    val version: String = manifest.optString("version")
    val name: String = manifest.optString("name").ifBlank { "Extension" }
    val about: String = manifest.optString("description")
    val modern = manifest.optInt("manifest_version", 2) >= 3
    val action: JSONObject? = manifest.optJSONObject("action") ?: manifest.optJSONObject("browser_action") ?: manifest.optJSONObject("page_action")
    val options: String = manifest.optJSONObject("options_ui")?.optString("page")?.ifEmpty { null } ?: manifest.optString("options_page")
    val scripts = manifest.optJSONArray("content_scripts").objects().map { ContentScript(it) }
    val background: Background?
    /** Stays on for as long as the browser does. */
    val constant: Boolean

    init {
        val b = manifest.optJSONObject("background")
        val module = b?.optString("type") == "module"
        val scripts = b?.optJSONArray("scripts").texts()
        background =
            when {
                b == null -> null
                b.optString("service_worker").isNotEmpty() -> Background.Worker(b.getString("service_worker").trimStart('/'), module)
                b.optString("page").isNotEmpty() -> Background.Pages(b.getString("page").trimStart('/'))
                scripts.isNotEmpty() -> Background.Scripts(scripts, module)
                else -> null
            }
        constant = !modern && b?.optBoolean("persistent", true) == true
    }

    var on by mutableStateOf(state.optBoolean("on", true))
        private set
    var private by mutableStateOf(state.optBoolean("private"))
        private set

    /** Settings of the button: for all tabs, and for one tab by its number. */
    val looks = mutableStateMapOf<Long, Look>()

    val icon: Bitmap? by lazy { largest(action?.optJSONObject("default_icon"), action?.optString("default_icon")) ?: largest(manifest.optJSONObject("icons"), null) }

    private fun largest(icons: JSONObject?, one: String?): Bitmap? {
        val path = icons?.keys()?.asSequence()?.sortedBy { it.toIntOrNull() ?: 0 }?.firstOrNull { (it.toIntOrNull() ?: 0) >= 96 }?.let { icons.getString(it) }
            ?: icons?.keys()?.asSequence()?.maxByOrNull { it.toIntOrNull() ?: 0 }?.let { icons.getString(it) } ?: one
        return path?.let { file(it) }?.let { BitmapFactory.decodeFile(it.path) }
    }

    /** What the extension may do: what its manifest asks for, and what the user agreed to later. */
    val permissions: Set<String> get() = asked.first + state.optJSONArray("permissions").texts()
    val hosts: List<String> get() = asked.second + state.optJSONArray("hosts").texts()

    private val asked = split(manifest.optJSONArray("permissions").texts() + manifest.optJSONArray("host_permissions").texts())
    val optional = split(manifest.optJSONArray("optional_permissions").texts() + manifest.optJSONArray("optional_host_permissions").texts())

    private fun split(all: List<String>) = all.filterNot(Match::isPattern).toSet() to all.filter(Match::isPattern)

    fun reaches(url: String) = hosts.anyMatches(url)

    fun turn(on: Boolean) { this.on = on; save { put("on", on) } }

    fun allowPrivate(on: Boolean) { private = on; save { put("private", on) } }

    fun save(change: JSONObject.() -> Unit) {
        state.change()
        val next = File(home, "state.new")
        next.writeText(state.toString())
        next.renameTo(stateFile)
    }

    /** A file of the extension, or null if there's none of that name. */
    fun file(path: String): File? {
        val f = File(code, path.substringBefore('?').substringBefore('#').trimStart('/')).canonicalFile
        return f.takeIf { it.path.startsWith(code.canonicalPath + "/") && it.isFile }
    }

    fun text(path: String): String = file(path)?.readText()?.removePrefix("\uFEFF").orEmpty()

    fun url(path: String) = "$SCHEME://$id/${path.trimStart('/')}"

    /** Whether pages of the web may load a file of the extension. */
    fun offers(path: String, page: String): Boolean {
        val list = manifest.optJSONArray("web_accessible_resources") ?: return false
        fun List<String>.has() = any { Match.glob(it.trimStart('/')).matches(path.trimStart('/')) }
        if (list.optJSONObject(0) == null) return list.texts().has()
        return list.objects().any { o -> o.optJSONArray("resources").texts().has() && (page.isEmpty() || o.optJSONArray("matches").texts().let { m -> m.isEmpty() || m.anyMatches(page) }) }
    }

    val policy: String get() {
        val own = manifest.opt("content_security_policy")
        return (own as? JSONObject)?.optString("extension_pages")?.ifEmpty { null } ?: own as? String
            ?: if (modern) "script-src 'self' 'wasm-unsafe-eval'; object-src 'self'" else "script-src 'self'; object-src 'self'"
    }

    companion object {
        const val SCHEME = "chrome-extension"

        /** Where Android's WebView finds the files of an extension, as it has no schemes of ours. Some count on the host being the id. */
        fun origin(id: String) = "https://$id"

        fun isId(host: String) = host.length == 32 && host.all { it in 'a'..'p' }

        fun isPage(url: String?) = url?.startsWith("$SCHEME://") == true
        fun idOf(url: String) = url.removePrefix("$SCHEME://").substringBefore('/')

        fun readManifest(code: File) = JSONObject(File(code, "manifest.json").readText().removePrefix("\uFEFF"))

        /** The texts of the extension in the user's language, or else in its own. */
        fun messages(code: File): Map<String, String> {
            val own = runCatching { readManifest(code).optString("default_locale") }.getOrDefault("")
            val mine = Locale.getDefault()
            val out = HashMap<String, String>()
            for (l in listOf(own, mine.language, "${mine.language}_${mine.country}").filter { it.isNotEmpty() }) {
                val f = File(code, "_locales/$l/messages.json").takeIf { it.isFile } ?: continue
                val o = runCatching { JSONObject(f.readText().removePrefix("\uFEFF")) }.getOrNull() ?: continue
                for (k in o.keys()) {
                    val m = o.optJSONObject(k) ?: continue
                    val fill = m.optJSONObject("placeholders")
                    val places = fill?.keys()?.asSequence()?.associate { it.lowercase() to fill.optJSONObject(it)?.optString("content").orEmpty() }.orEmpty()
                    out[k.lowercase()] = Regex("\\$([A-Za-z0-9_@]+)\\$").replace(m.optString("message")) { r -> Regex.escapeReplacement(places[r.groupValues[1].lowercase()] ?: r.value).replace("\\$", "$").replace("\\\\", "\\") }
                }
            }
            return out
        }

        fun localized(o: JSONObject, words: Map<String, String>): JSONObject {
            fun fix(v: Any?): Any? =
                when (v) {
                    is JSONObject -> JSONObject().also { n -> v.keys().forEach { k -> n.put(k, fix(v.get(k))) } }
                    is JSONArray -> JSONArray().also { n -> repeat(v.length()) { i -> n.put(fix(v.get(i))) } }
                    is String -> if ("__MSG_" in v) Regex("__MSG_([A-Za-z0-9_@]+?)__").replace(v) { Regex.escapeReplacement(words[it.groupValues[1].lowercase()] ?: "") } else v
                    else -> v
                }
            return fix(o) as JSONObject
        }
    }
}

/** How the button of an extension looks. Null leaves it as it is for all tabs. */
data class Look(
    val title: String? = null, val popup: String? = null, val badge: String? = null, val badgeColor: Int? = null, val badgeText: Int? = null,
    val icon: Bitmap? = null, val enabled: Boolean? = null,
)

/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.penguin.browser.core

import android.webkit.WebResourceRequest
import java.util.regex.Pattern
import org.json.JSONArray
import org.json.JSONObject

/** A request of a page on Android's WebView, which tells little of what it's for. */
class Load(val url: String, val host: String, val from: String, val method: String, val types: Set<String>) {
    val third = site(host) != site(from)

    companion object {
        private val VAGUE = setOf("script", "xmlhttprequest", "font", "ping", "object", "other")
        private val ENDS =
            listOf("script" to "js mjs", "stylesheet" to "css", "font" to "woff woff2 ttf otf", "image" to "png jpg jpeg gif webp avif svg ico", "xmlhttprequest" to "json m3u8 mpd vtt mp4 webm mp3 m4a m4s aac ogg ts")
                .flatMap { (type, l) -> l.split(' ').map { it to setOf(type) } }.toMap()

        fun of(r: WebResourceRequest, from: String): Load {
            val accept = r.requestHeaders["Accept"].orEmpty()
            val types =
                when {
                    r.isForMainFrame -> setOf("main_frame")
                    // Only what a player element loads by itself. Sites get songs and films as data, often from where the ads are.
                    r.requestHeaders["Accept-Encoding"].orEmpty().startsWith("identity") -> setOf("media")
                    accept.startsWith("text/html") -> setOf("sub_frame")
                    accept.startsWith("text/css") -> setOf("stylesheet")
                    accept.startsWith("image/") -> setOf("image")
                    r.method != "GET" -> setOf("xmlhttprequest", "ping")
                    else -> ENDS[r.url.path.orEmpty().substringAfterLast('.', "").lowercase()] ?: VAGUE
                }
            return Load(r.url.toString().substringBefore('#'), r.url.host.orEmpty().lowercase(), from.lowercase(), r.method.lowercase(), types)
        }

        /** The part of a name that one owner has. Close enough without the list of all public endings. */
        private fun site(host: String): String {
            val p = host.split('.')
            return p.takeLast(if (p.size > 2 && p.last().length == 2 && p[p.size - 2].length <= 3) 3 else 2).joinToString(".")
        }
    }
}

/** The blocking rules of an extension, for pages whose engine asks about each request. */
class Blocker(rules: List<JSONObject>) {
    private val named = HashMap<String, ArrayList<Rule>>()
    private val worded = HashMap<String, ArrayList<Rule>>()
    private val rest = ArrayList<Rule>()

    /** Rules that let a page load all it wants. */
    private val open = ArrayList<Rule>()

    init {
        for (o in rules) {
            val r = runCatching { Rule(o) }.getOrNull()?.takeIf { it.usable } ?: continue
            val hosts = o.optJSONObject("condition")?.optJSONArray("requestDomains")?.texts()
            val word = if (hosts == null) r.word() else null
            when {
                r.action == "allowAllRequests" -> { r.hosts = hosts?.toHashSet(); open += r }
                hosts != null -> hosts.forEach { named.getOrPut(it.lowercase()) { ArrayList(1) } += r }
                word != null -> worded.getOrPut(word) { ArrayList(1) } += r
                else -> rest += r
            }
        }
    }

    /** The rule that stops this, if one does. */
    fun stops(l: Load, page: Load): Rule? {
        var best: Rule? = null
        fun see(r: Rule) {
            val b = best
            if ((b == null || r.priority > b.priority || r.priority == b.priority && r.rank > b.rank) && r.fits(l)) best = r
        }
        ends(l.host) { named[it]?.forEach(::see); false }
        WORD.findAll(l.url.lowercase()).map { it.value }.distinct().forEach { worded[it]?.forEach(::see) }
        rest.forEach(::see)
        val b = best?.takeIf { it.rank == 0 || it.rank == 2 } ?: return null
        return b.takeIf { open.none { it.priority >= b.priority && it.fits(page) } }
    }

    class Rule(o: JSONObject) {
        private val act = o.getJSONObject("action")
        private val on = o.optJSONObject("condition") ?: JSONObject()
        val action: String = act.getString("type")
        val priority = o.optInt("priority", 1)
        val rank = when (action) { "redirect" -> 0; "upgradeScheme" -> 1; "block" -> 2; else -> 3 }

        /** The file of the extension that pages get instead. */
        val instead = act.optJSONObject("redirect")?.optString("extensionPath").orEmpty()
        var hosts: Set<String>? = null
        private val types = on.set("resourceTypes")
        private val notTypes = on.set("excludedResourceTypes")
        private val from = on.set("initiatorDomains") ?: on.set("domains")
        private val notFrom = on.set("excludedInitiatorDomains") ?: on.set("excludedDomains")
        private val except = on.set("excludedRequestDomains")
        private val methods = on.set("requestMethods")
        private val notMethods = on.set("excludedRequestMethods")
        private val third = on.optString("domainType")
        private val filter = on.optString("urlFilter").trim('*')
        private val regex = on.optString("regexFilter")
        private val broad = filter.isEmpty() && regex.isEmpty() && !on.has("requestDomains")
        private val exact = on.optBoolean("isUrlFilterCaseSensitive")

        val usable =
            action in setOf("block", "allow", "allowAllRequests", "upgradeScheme") && NEEDS.none(on::has) || action == "redirect" && NEEDS.none(on::has) && Rules.replaces(act.optJSONObject("redirect"))

        private val pattern by lazy(LazyThreadSafetyMode.PUBLICATION) {
            val text = regex.ifEmpty { Rules.url(filter, "(?:[^a-zA-Z0-9_.%-]|$)") }
            text?.let { runCatching { Pattern.compile(it, if (exact) 0 else Pattern.CASE_INSENSITIVE) }.getOrNull() }
        }

        /** The longest whole word that an address must have for this rule. */
        fun word(): String? {
            if (regex.isNotEmpty()) return null
            val f = filter.lowercase()
            return WORD.findAll(f).filter { w ->
                val before = f.getOrNull(w.range.first - 1)
                val after = f.getOrNull(w.range.last + 1)
                before != null && before != '*' && after != null && after != '*' && w.value !in COMMON
            }.maxByOrNull { it.value.length }?.value
        }

        fun fits(l: Load): Boolean {
            // A rule for a whole kind of requests has to be sure of the kind, or it stops others too.
            if (if (types != null) (if (broad) !types.containsAll(l.types) else l.types.none(types::contains)) else "main_frame" in l.types && action != "allowAllRequests") return false
            if (notTypes != null && notTypes.containsAll(l.types)) return false
            if (third == "thirdParty" && !l.third || third == "firstParty" && l.third) return false
            if (methods != null && l.method !in methods || notMethods != null && l.method in notMethods) return false
            if (hosts != null && !hosts!!.hold(l.host) || except != null && except.hold(l.host)) return false
            if (from != null && !from.hold(l.from) || notFrom != null && notFrom.hold(l.from)) return false
            return regex.isEmpty() && filter.isEmpty() || pattern?.matcher(l.url)?.find() == true
        }
    }

    private companion object {
        val WORD = Regex("[a-z0-9%]{3,}")
        val COMMON = setOf("http", "https", "www", "com", "net", "org")
        val NEEDS = listOf("tabIds", "excludedTabIds", "responseHeaders", "excludedResponseHeaders", "requestHeaders", "topDomains")

        fun JSONObject.set(key: String): Set<String>? = (opt(key) as? JSONArray)?.texts()?.toHashSet()

        /** The name itself and all that it is under. */
        inline fun ends(host: String, found: (String) -> Boolean): Boolean {
            var h = host
            while (true) {
                if (found(h)) return true
                val dot = h.indexOf('.')
                if (dot < 0) return false
                h = h.substring(dot + 1)
            }
        }

        fun Set<String>.hold(host: String) = ends(host) { it in this }
    }
}

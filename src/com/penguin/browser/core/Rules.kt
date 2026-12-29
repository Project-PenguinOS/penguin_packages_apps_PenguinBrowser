/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.penguin.browser.core

import org.json.JSONArray
import org.json.JSONObject

/** Turns the blocking rules of extensions into those of WebKit. */
object Rules {
    /** Goes up when the same rules come out differently. */
    const val FORM = 1
    private const val MOST = 149_000
    private const val START = "^[^:]+://+([^:/]+\\.)?"
    private const val END = "[^a-zA-Z0-9_.%-]"

    private val kinds =
        mapOf(
            "stylesheet" to listOf("style-sheet"), "script" to listOf("script"), "image" to listOf("image"), "font" to listOf("font"), "media" to listOf("media"), "ping" to listOf("ping"),
            "xmlhttprequest" to listOf("fetch"), "websocket" to listOf("websocket"), "csp_report" to listOf("csp-report"), "object" to listOf("other"), "other" to listOf("other"),
        )
    private val all = kinds.keys + "sub_frame"

    private class Rule(val o: JSONObject) {
        val action = o.getJSONObject("action").getString("type")
        val on = o.optJSONObject("condition") ?: JSONObject()
        val priority = o.optInt("priority", 1)
        val rank = when (action) { "block", "redirect" -> 0; "upgradeScheme" -> 1; else -> 2 }
        /** Null takes all but the page itself. */
        val types = on.optJSONArray("resourceTypes")?.texts()?.toSet() ?: on.optJSONArray("excludedResourceTypes")?.texts()?.let { (all + "main_frame") - it.toSet() }
        val from = on.optJSONArray("initiatorDomains") ?: on.optJSONArray("domains")
        val notFrom = on.optJSONArray("excludedInitiatorDomains") ?: on.optJSONArray("excludedDomains")
        val except = on.optJSONArray("excludedRequestDomains").texts()
        val allows get() = rank == 2
    }

    fun convert(rules: List<JSONObject>, regex: Boolean): String {
        val good = rules.map(::Rule).filter { r ->
            r.action in setOf("block", "allow", "allowAllRequests", "upgradeScheme") || r.action == "redirect" && replaces(r.o.getJSONObject("action").optJSONObject("redirect"))
        }.filter { r ->
            val methods = r.on.optJSONArray("requestMethods")?.texts()
            listOf("tabIds", "excludedTabIds", "responseHeaders", "excludedResponseHeaders", "requestHeaders", "topDomains").none(r.on::has) && (methods == null || "get" in methods)
        }.sortedWith(compareBy({ it.priority }, { it.rank }))
        val out = ArrayList<String>()
        // A rule with exceptions comes before all others, which the exceptions then leave alone.
        val (split, plain) = good.partition { !it.allows && (it.except.isNotEmpty() || it.from != null && it.notFrom != null) }
        split.filter { it.except.size <= 40 }.forEach { r ->
            val patterns = patterns(r, regex)
            if (patterns.isEmpty()) return@forEach
            patterns.forEach { add(out, r, it, false) }
            r.except.mapNotNull(::ascii).forEach { d -> out += """{"trigger":{"url-filter":${JSONObject.quote(START + plain(d) + "[:/]")}},"action":{"type":"ignore-previous-rules"}}""" }
            if (r.from != null && r.notFrom != null) out += """{"trigger":{"url-filter":".*","if-domain":${domains(r.notFrom)}},"action":{"type":"ignore-previous-rules"}}"""
        }
        for (r in plain) if (r.types == null || r.types.any { it != "main_frame" } || r.action == "allowAllRequests") patterns(r, regex).forEach { add(out, r, it, false) }
        // Nothing so far is meant for the pages themselves.
        if (out.isNotEmpty()) out += """{"trigger":{"url-filter":".*","resource-type":["document"],"load-context":["top-frame"]},"action":{"type":"ignore-previous-rules"}}"""
        for (r in plain) if (r.types != null && "main_frame" in r.types && r.action != "allowAllRequests" && r.action != "redirect") patterns(r, regex).forEach { add(out, r, it, true) }
        if (out.size > MOST) {
            var over = out.size - MOST
            out.removeAll { over > 0 && it.endsWith(BLOCK) && over-- > 0 }
        }
        return out.joinToString(",", "[", "]")
    }

    /** Pages get nothing in place of what they ask for, rather than what the extension has for them. */
    fun replaces(o: JSONObject?) = o != null && (o.has("extensionPath") || o.optString("url").startsWith("data:"))

    private const val BLOCK = "\"action\":{\"type\":\"block\"}}"

    private fun add(out: ArrayList<String>, r: Rule, pattern: Pair<String, Boolean>, page: Boolean) {
        val s = StringBuilder("{\"trigger\":{\"url-filter\":").append(JSONObject.quote(pattern.first).replace("\\/", "/"))
        if (pattern.second) s.append(",\"url-filter-is-case-sensitive\":true")
        when (r.on.optString("domainType")) { "firstParty" -> s.append(",\"load-type\":[\"first-party\"]"); "thirdParty" -> s.append(",\"load-type\":[\"third-party\"]") }
        if (page) s.append(",\"resource-type\":[\"document\"],\"load-context\":[\"top-frame\"]")
        else if (r.types != null && r.action != "allowAllRequests") {
            val types = r.types.flatMap { kinds[it] ?: if (it == "sub_frame") listOf("document") else emptyList() }.distinct()
            if (types.isEmpty()) return
            s.append(",\"resource-type\":").append(JSONArray(types))
        }
        if (r.from != null) s.append(",\"if-domain\":").append(domains(r.from)) else if (r.notFrom != null) s.append(",\"unless-domain\":").append(domains(r.notFrom))
        s.append(if (r.allows) "},\"action\":{\"type\":\"ignore-previous-rules\"}}" else if (r.action == "upgradeScheme") "},\"action\":{\"type\":\"make-https\"}}" else "},$BLOCK")
        out += s.toString()
    }

    private fun domains(a: JSONArray) = JSONArray(a.texts().mapNotNull(::ascii).map { "*$it" }).toString()

    private fun ascii(d: String) = d.lowercase().takeIf { it.isNotEmpty() && it.all { c -> c in 'a'..'z' || c in '0'..'9' || c in ".-_" } }

    private fun plain(text: String) = buildString { text.forEach { c -> if (c in ".+*?^$()[]{}|\\") append('\\'); append(c) } }

    /** What the addresses of a rule look like, and whether upper and lower case differ. Nothing if WebKit can't tell. */
    private fun patterns(r: Rule, regex: Boolean): List<Pair<String, Boolean>> {
        val exact = r.on.optBoolean("isUrlFilterCaseSensitive")
        val filter = r.on.optString("urlFilter")
        val own =
            if (r.on.has("regexFilter")) (if (regex) regex(r.on.getString("regexFilter")) else null) ?: return emptyList()
            else if (filter.isEmpty() || filter == "*") null else url(filter) ?: return emptyList()
        val hosts = r.on.optJSONArray("requestDomains")?.texts() ?: return listOf((own ?: ".*") to (exact && own != null))
        if (own != null && (own.startsWith("^") || hosts.size > 200)) return if (r.allows || hosts.isEmpty()) listOf(own to exact) else emptyList()
        // WebKit gives hosts in lower case, and knows them sooner if told so.
        return hosts.mapNotNull(::ascii).map { START + plain(it) + "[:/]" + (own?.let { o -> ".*$o" } ?: "") to (exact || own == null) }
    }

    fun url(filter: String, end: String = END): String? {
        if (filter.any { it > '~' || it <= ' ' }) return null
        var f = filter
        val s = StringBuilder()
        if (f.startsWith("||")) { s.append(START); f = f.drop(2) } else if (f.startsWith("|")) { s.append('^'); f = f.drop(1) }
        val last = f.endsWith("|")
        if (last) f = f.dropLast(1)
        f = f.trimEnd('*').let { if (s.isEmpty()) it.trimStart('*') else it }
        if (f.isEmpty()) return if (s.toString() == "^" || s.isEmpty()) ".*" else null
        f.forEach { c -> s.append(when (c) { '*' -> ".*"; '^' -> end; else -> plain("$c") }) }
        if (last) s.append('$')
        return s.toString()
    }

    /** The expression in the few terms that WebKit has for these, or null if it needs more. */
    fun regex(text: String): String? {
        val s = StringBuilder()
        var i = 0
        var inside = false
        var solid = 0
        while (i < text.length) {
            val c = text[i]
            when {
                c > '~' || c < ' ' -> return null
                c == '\\' -> {
                    val n = text.getOrNull(++i) ?: return null
                    val set = when (n) { 'd' -> "0-9"; 'w' -> "a-zA-Z0-9_"; else -> null }
                    if (set != null) s.append(if (inside) set else "[$set]") else if (n.isLetterOrDigit()) return null else s.append('\\').append(n)
                    solid++
                }
                inside -> { if (c == ']') inside = false; s.append(c) }
                c == '[' -> { inside = true; solid++; s.append(c) }
                c == '|' || c == '{' || c == '}' -> return null
                c == '(' -> { if (text.startsWith("(?:", i)) i += 2 else if (text.startsWith("(?", i)) return null; s.append('(') }
                c == '^' && i > 0 || c == '$' && i < text.length - 1 -> return null
                c == '?' && i > 0 && text[i - 1] in "*+?" -> {}
                else -> { if (c !in ".*+?()^$") solid++; s.append(c) }
            }
            i++
        }
        return s.toString().takeIf { !inside && solid > 0 && runCatching { Regex(it) }.isSuccess }
    }
}

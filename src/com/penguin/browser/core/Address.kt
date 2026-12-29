/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.penguin.browser.core

import android.net.Uri
import android.util.Patterns

enum class Engine(val label: String, val query: String) {
    GOOGLE("Google", "https://www.google.com/search?q="),
    DUCK("DuckDuckGo", "https://duckduckgo.com/?q="),
    BRAVE("Brave", "https://search.brave.com/search?q="),
    BING("Bing", "https://www.bing.com/search?q="),
}

object Address {
    private val tracking =
        setOf("fbclid", "gclid", "dclid", "gbraid", "wbraid", "msclkid", "igshid", "yclid", "mc_eid", "twclid", "ttclid")

    /** What typing [text] in the address bar opens. */
    fun resolve(text: String, engine: Engine): String {
        val t = text.trim()
        if (t.startsWith("http://", true) || t.startsWith("https://", true) || Extension.isPage(t)) return t
        val host = t.substringBefore('/').substringBefore('?')
        val address =
            !t.contains(' ') &&
                (host.substringBefore(':') == "localhost" ||
                    Patterns.IP_ADDRESS.matcher(host.substringBefore(':')).matches() ||
                    Patterns.WEB_URL.matcher(t).matches() && host.contains('.'))
        if (!address) return engine.query + Uri.encode(t)
        val local = host.startsWith("localhost") || Patterns.IP_ADDRESS.matcher(host.substringBefore(':')).matches()
        return (if (local) "http://" else "https://") + t
    }

    fun host(url: String): String = Uri.parse(url).host?.removePrefix("www.") ?: url

    /** Whether nobody on the way can read or change the page. */
    fun safe(url: String) = url.startsWith("https") || Extension.isPage(url)

    fun isWeb(url: String?) = url != null && (url.startsWith("https://", true) || url.startsWith("http://", true))

    /** [url] without the parameters that only identify who shared or clicked it. */
    fun clean(url: String): String {
        val uri = Uri.parse(url)
        if (!uri.isHierarchical || uri.encodedQuery == null) return url
        val kept =
            uri.encodedQuery!!.split('&').filter {
                val name = it.substringBefore('=').lowercase()
                !name.startsWith("utm_") && name !in tracking
            }
        return uri.buildUpon().encodedQuery(kept.joinToString("&").ifEmpty { null }).build().toString()
    }
}

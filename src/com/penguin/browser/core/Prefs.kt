/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.penguin.browser.core

import android.content.Context
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty
import org.json.JSONArray
import org.json.JSONObject

/** What one website may do and how it is shown. "" follows the general setting. */
data class Site(
    val reader: Boolean = false,
    val desktop: Boolean = false,
    val shield: Boolean = true,
    val dark: Boolean = true,
    val zoom: Int = 0,
    val camera: String = "",
    val microphone: String = "",
    val location: String = "",
    val hidden: List<String> = emptyList(),
    /** Opens in a [GuardedPage]. */
    val guarded: Boolean = false,
)

data class Script(val name: String, val matches: List<String>, val code: String, val on: Boolean = true) {
    fun runsOn(url: String) =
        matches.any { m ->
            m == "*" ||
                m == "<all_urls>" ||
                m.split("://*.").joinToString("://(?:[^/]*\\.)?") { part ->
                    part.split("*").joinToString(".*") { Regex.escape(it) }
                }.toRegex().matches(url)
        }

    companion object {
        fun parse(code: String): Script {
            fun tag(t: String) = Regex("""//\s*@$t\s+(.+)""").findAll(code).map { it.groupValues[1].trim() }.toList()
            return Script(tag("name").firstOrNull() ?: "Script", (tag("match") + tag("include")).ifEmpty { listOf("*") }, code)
        }
    }
}

data class Profile(val id: String, val name: String, val color: Int)

class Prefs(context: Context) {
    private val p = context.getSharedPreferences("browser", Context.MODE_PRIVATE)
    private val siteFile = context.getSharedPreferences("sites", Context.MODE_PRIVATE)

    var engine by text("engine", Engine.GOOGLE.name)
    var privateEngine by text("private_engine", "")
    var suggestions by flag("suggestions", true)
    var recentSearches by flag("recent_searches", true)
    var layout by text("layout", "compact")
    var desktop by flag("desktop_pages", true)
    var aside by flag("side_tabs", false)
    var side by number("side_width", 264)

    /** What the tabs do to leave the page more room: "" stays, [SHRINK] or [HIDE]. */
    var tuck by text("tabs_tuck", "")
    var background by flag("background_links", false)
    var guardedLeft by flag("guarded_left", false)
    var closeAfter by number("close_after", 0)
    var popups by flag("block_popups", true)
    var shield by flag("shield", true)
    var crossSite by flag("cross_site", true)
    var cookies by flag("cookies", true)
    var httpWarning by flag("http_warning", true)
    var lockPrivate by flag("lock_private", false)
    var lockOffered by flag("lock_offered", false)
    var dark by flag("dark_pages", false)
    var reader by flag("reader_all", false)
    var zoom by number("zoom", 100)
    var offline by flag("offline", true)
    var camera by text("camera", ASK)
    var microphone by text("microphone", ASK)
    var location by text("location", ASK)
    var menu by text("menu", "")
    var sections by text("sections", "favourites,frequent,reading,recent,report")
    var wallpaper by text("wallpaper", "")
    private var searchText by text("searches", "[]")
    private var scriptText by text("scripts", "[]")
    private var profileText by text("profiles", "[]")

    fun engineFor(private: Boolean) =
        Engine.entries.firstOrNull { it.name == if (private && privateEngine.isNotEmpty()) privateEngine else engine }
            ?: Engine.GOOGLE

    var searches: List<String>
        get() = JSONArray(searchText).let { a -> List(a.length()) { a.getString(it) } }
        set(v) { searchText = JSONArray(v.take(8)).toString() }

    var scripts: List<Script>
        get() =
            JSONArray(scriptText).let { a ->
                List(a.length()) { a.getJSONObject(it).let { o -> Script.parse(o.getString("code")).copy(on = o.getBoolean("on")) } }
            }
        set(v) { scriptText = JSONArray(v.map { JSONObject().put("code", it.code).put("on", it.on) }).toString() }

    var profiles: List<Profile>
        get() =
            listOf(Profile("Default", "Personal", 0)) +
                JSONArray(profileText).let { a ->
                    List(a.length()) { a.getJSONObject(it).let { o -> Profile(o.getString("id"), o.getString("name"), o.getInt("color")) } }
                }
        set(v) {
            profileText =
                JSONArray(v.filter { it.id != "Default" }.map { JSONObject().put("id", it.id).put("name", it.name).put("color", it.color) })
                    .toString()
        }

    private val sites = mutableStateMapOf<String, Site>()

    fun site(host: String): Site =
        sites[host]
            ?: siteFile.getString(host, null)?.let {
                val o = JSONObject(it)
                val h = o.optJSONArray("hidden") ?: JSONArray()
                Site(
                    o.optBoolean("reader"), o.optBoolean("desktop"), o.optBoolean("shield", true), o.optBoolean("dark", true),
                    o.optInt("zoom"), o.optString("camera"), o.optString("microphone"), o.optString("location"),
                    List(h.length()) { i -> h.getString(i) }, o.optBoolean("guarded"),
                )
            }
            ?: Site()

    fun setSite(host: String, s: Site, keep: Boolean = true) {
        sites[host] = s
        if (!keep) return
        val o =
            JSONObject().put("reader", s.reader).put("desktop", s.desktop).put("shield", s.shield).put("dark", s.dark)
                .put("zoom", s.zoom).put("camera", s.camera).put("microphone", s.microphone).put("location", s.location)
                .put("hidden", JSONArray(s.hidden)).put("guarded", s.guarded)
        siteFile.edit().putString(host, o.toString()).apply()
    }

    fun clearPermissions() {
        for (host in siteFile.all.keys.toList()) setSite(host, site(host).copy(camera = "", microphone = "", location = ""))
    }

    private fun text(key: String, d: String) = Value(p.getString(key, d)!!) { p.edit().putString(key, it).apply() }
    private fun flag(key: String, d: Boolean) = Value(p.getBoolean(key, d)) { p.edit().putBoolean(key, it).apply() }
    private fun number(key: String, d: Int) = Value(p.getInt(key, d)) { p.edit().putInt(key, it).apply() }

    private class Value<T>(first: T, private val save: (T) -> Unit) : ReadWriteProperty<Any?, T> {
        private val state = mutableStateOf(first)
        override fun getValue(thisRef: Any?, property: KProperty<*>) = state.value
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
            state.value = value
            save(value)
        }
    }

    companion object {
        const val SHRINK = "shrink"
        const val HIDE = "hide"
        const val ASK = "ask"
        const val ALLOW = "allow"
        const val DENY = "deny"
    }
}

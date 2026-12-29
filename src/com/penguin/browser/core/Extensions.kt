/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.penguin.browser.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import android.util.Log
import android.view.MotionEvent
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.widget.FrameLayout
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.webkit.JavaScriptExecutionException
import androidx.webkit.JavaScriptExecutionWorld
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import androidx.webkit.WebViewOutcomeReceiver
import com.penguin.browser.BrowserActivity
import com.penguin.browser.R
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.IdentityHashMap
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Future
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject
import org.wpewebkit.wpe.WebKitWebView
import org.wpewebkit.wpeview.WPEResourceRequest
import org.wpewebkit.wpeview.WPEResourceResponse
import org.wpewebkit.wpeview.WPEUriSchemeRequest
import org.wpewebkit.wpeview.WebPage
import org.wpewebkit.wpeview.WebPageChromeClient
import org.wpewebkit.wpeview.WebPageClient
import org.wpewebkit.wpeview.WebView

private class Refusal(text: String) : Exception(text)

private fun refuse(text: String): Nothing = throw Refusal(text)

private fun json(vararg p: Pair<String, Any?>) = JSONObject().apply { p.forEach { (k, v) -> if (v != null) put(k, v) } }

private fun list(vararg v: Any?) = JSONArray().apply { v.forEach { put(it ?: JSONObject.NULL) } }

private fun JSONObject.text(key: String) = if (has(key) && !isNull(key)) getString(key) else null

/** What an extension keeps for one profile. */
class Kept(val ext: Extension, val profile: String) {
    private val folder = File(ext.home, "data-$profile")
    private val areas = HashMap<String, HashMap<String, String>>()
    private val changed = HashSet<String>()

    /** Values as the text of their JSON, which only the extension reads. */
    fun area(name: String) =
        areas.getOrPut(name) {
            val out = HashMap<String, String>()
            if (name in LASTING) runCatching { JSONObject(File(folder, "$name.json").readText()) }.getOrNull()?.let { o -> o.keys().forEach { out[it] = o.getString(it) } }
            out
        }

    fun touch(name: String) = if (name in LASTING) changed.add(name) else false

    /** The text of each file that has to be written. */
    fun due(): List<Pair<File, String>> = changed.map { File(folder, "$it.json") to JSONObject(area(it) as Map<*, *>).toString() }.also { changed.clear() }

    val alarms = HashMap<String, Runnable>()
    val menus = LinkedHashMap<String, JSONObject>()
    var session = JSONArray()

    private companion object {
        val LASTING = setOf("local", "sync", "alarms", "menus")
    }
}

/** What a script asks of the app. */
class Request(val text: String, val answer: (String?) -> Unit)

/** A page that scripts of extensions run in: a [WebPage] or a [GuardedPage]. [only] is the extension whose own page it is, outside of tabs. */
class Holder(val page: Any, val tab: Tab?, val profile: String, val kind: String, val only: Extension? = null) {
    val core get() = page as WebPage
    val heard = HashSet<String>()

    /** The ways into the frames of a [GuardedPage], by extension and number, and the scripts that it has. */
    val doors = HashMap<String, HashMap<Long, JavaScriptReplyProxy>>()
    val worn = ArrayList<ScriptHandler>()

    /** Extensions with a page of their own inside this one. */
    val framed = HashSet<String>()
    var dressed = ""

    /** Whether extensions came that only a new view of the [GuardedPage] can take. */
    var late = false
}

/** One place where the scripts of an extension run: a frame of a page, a page of its own, or its background. */
class Spot(val id: String, val ext: Extension, val kept: Kept, val holder: Holder, val content: Boolean, val url: String, val frame: Long) {
    var events = emptySet<String>()
    private var news = JSONArray()
    private var waiting: Request? = null

    fun tell(n: JSONObject) { news.put(n); flush() }

    fun wait(r: Request) { waiting?.answer("""{"v":[]}"""); waiting = r; flush() }

    fun end() { waiting?.answer(null); waiting = null }

    private fun flush() {
        if (news.length() == 0) return
        val w = waiting ?: return
        waiting = null
        w.answer(JSONObject().put("v", news).toString())
        news = JSONArray()
    }
}

/** The background of an extension while it runs. */
class Runner(val holder: Holder, val ext: Extension, val kept: Kept) {
    var ready = false
    val queue = ArrayList<() -> Unit>()
    var used = SystemClock.uptimeMillis()
}

/** The page behind the button of an extension. */
@Stable
class Popup(val ext: Extension, val holder: Holder, val view: WebView, val frame: FrameLayout) {
    var width by mutableIntStateOf(0)
    var height by mutableIntStateOf(0)
}

/** The installed extensions, and what they can ask of the browser. */
@Stable
class Extensions(private val b: Browser) {
    private val activity = b.activity
    private val main = Handler(Looper.getMainLooper())
    // Work that comes up while the browser closes is dropped.
    private val disk = ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, LinkedBlockingQueue(), ThreadPoolExecutor.DiscardPolicy())
    val folder = File(activity.filesDir, "extensions").apply { mkdirs() }
    val all = mutableStateListOf<Extension>()
    var popup by mutableStateOf<Popup?>(null)
        private set

    /** The extension whose settings are open. */
    var shown by mutableStateOf<Extension?>(null)
    val installer = Installer(b, this)

    /** Grows when pages have to get other scripts. */
    private var turn = 0
    private val api by lazy { activity.assets.open("extension.js").bufferedReader().readText().trim() }
    private val holders = IdentityHashMap<Any, Holder>()
    private val spots = LinkedHashMap<String, Spot>()
    private val runners = HashMap<Kept, Runner>()
    private val stores = HashMap<String, Kept>()
    private val grants = HashMap<String, Pair<Long, String>>()
    private val filters = HashMap<String, Long>()

    /** The rules of the extensions for [GuardedPage]s, while there are any. */
    private val blockers = ConcurrentHashMap<String, Future<Blocker>>()

    private class Asked(var left: Int, val done: (JSONObject?) -> Unit)
    private class Line(val from: Spot, val to: ArrayList<Spot>)

    private val asked = HashMap<Long, Asked>()
    private val lines = HashMap<String, Line>()
    private val runs = HashMap<Long, (Any?, String?) -> Unit>()
    private var count = 0L

    val on get() = all.filter { it.on }

    fun find(id: String?) = all.firstOrNull { it.id == id }

    // Starting and stopping

    fun load() {
        folder.listFiles()?.filter { File(it, "state.json").isFile }?.sortedBy { it.lastModified() }?.forEach { f ->
            runCatching { Extension(f.name, f) }.onSuccess { all += it }.onFailure { Log.w(TAG, "Can't read ${f.name}", it) }
        }
    }

    fun start() {
        installer.clean()
        on.forEach { begin(it, "runtime.onStartup") }
        main.postDelayed(::tick, TICK)
        main.postDelayed({ installer.refresh(false) }, 30_000)
    }

    /** Sets an extension going, and tells it why. */
    private fun begin(e: Extension, event: String, vararg args: Any?) {
        filter(e)
        for (p in b.prefs.profiles.map { it.id }) {
            val k = kept(e, p)
            restoreAlarms(k)
            runCatching { k.area("menus")["all"]?.let { JSONArray(it).objects().forEach { m -> k.menus[m.getString("id")] = m } } }
            val now = p == b.profile || p == "Default" && b.private
            // One that never got to say what it listens to would never be woken for it.
            if (e.constant && (now || b.tabs.any { it.profile == p }) || now && !e.state.has("wakes")) wake(k) {}
            if (event == "runtime.onInstalled" && now) wake(k) { tellRunner(k, event, list(*args)) } else fire(k, event, *args)
        }
    }

    fun added(e: Extension, before: String?) {
        all.removeAll { it.id == e.id }
        all += e
        redress()
        b.tabs.filter { Extension.isPage(it.url) && Extension.idOf(it.url) == e.id }.forEach { it.page?.reload() }
        begin(e, "runtime.onInstalled", json("reason" to if (before == null) "install" else "update", "previousVersion" to before))
    }

    /** Ends all that runs of an extension. */
    fun quit(e: Extension) {
        if (popup?.ext === e) closePopup()
        runners.values.filter { it.ext === e }.toList().forEach(::stop)
        holders.values.filter { it.only === e }.toList().forEach { forget(it.core); it.core.destroy() }
        spots.values.filter { it.ext === e }.toList().forEach(::gone)
        stores.values.filter { it.ext === e }.forEach { k -> k.alarms.values.forEach(main::removeCallbacks) }
        write()
        stores.entries.removeAll { it.value.ext === e }
        filters.remove(e.id)
        blockers.remove(e.id)
        redress()
    }

    fun turn(e: Extension, on: Boolean) {
        e.turn(on)
        if (on) { redress(); begin(e, "runtime.onStartup") } else { quit(e); closePages(e) }
    }

    fun allowPrivate(e: Extension, on: Boolean) { e.allowPrivate(on); redress() }

    fun remove(e: Extension) {
        all.remove(e)
        quit(e)
        closePages(e)
        shown = null
        disk.execute { e.home.deleteRecursively() }
    }

    private fun closePages(e: Extension) = b.tabs.filter { Extension.isPage(it.url) && Extension.idOf(it.url) == e.id }.forEach(b::close)

    fun forgetProfile(profile: String) {
        stores.values.filter { it.profile == profile }.toList().forEach { k ->
            runners[k]?.let(::stop)
            k.alarms.values.forEach(main::removeCallbacks)
            stores.remove(key(k.ext, profile))
        }
        val homes = all.map { it.home }
        disk.execute { homes.forEach { File(it, "data-$profile").deleteRecursively() } }
    }

    fun destroy() {
        write()
        closePopup()
        runners.values.toList().forEach(::stop)
        main.removeCallbacksAndMessages(null)
        installer.destroy()
        disk.shutdown()
    }

    private fun tick() {
        val now = SystemClock.uptimeMillis()
        runners.values.filter { r -> r.ext.modern && r.ready && now - r.used > IDLE && lines.values.none { l -> l.from.holder === r.holder || l.to.any { it.holder === r.holder } } }.forEach(::stop)
        write()
        main.postDelayed(::tick, TICK)
    }

    private fun key(e: Extension, profile: String) = "${e.id}/$profile"

    fun kept(e: Extension, profile: String) = stores.getOrPut(key(e, profile)) { Kept(e, profile) }

    /** Private tabs share what the extension keeps with the first profile, if it may see them at all. */
    private fun home(t: Tab) = if (t.private) "Default" else t.profile

    fun write() {
        val due = stores.values.flatMap { it.due() }
        if (due.isEmpty()) return
        disk.execute {
            due.forEach { (f, text) ->
                f.parentFile!!.mkdirs()
                val next = File("${f.path}.new")
                next.writeText(text)
                next.renameTo(f)
            }
        }
    }

    // The background

    private fun wake(k: Kept, then: () -> Unit) {
        val back = k.ext.background ?: return
        val now = runners[k]
        if (now != null) { now.used = SystemClock.uptimeMillis(); if (now.ready) then() else now.queue += then; return }
        val h = own(k, "BACKGROUND")
        val r = Runner(h, k.ext, k)
        r.queue += then
        runners[k] = r
        h.core.loadUrl(k.ext.url(when (back) { is Background.Pages -> back.path; is Background.Scripts -> SCRIPTS; is Background.Worker -> WORKER_PAGE }))
        main.postDelayed({ ready(r) }, 12_000)
    }

    private fun ready(r: Runner) {
        if (r.ready || runners[r.kept] !== r) return
        r.ready = true
        val q = r.queue.toList()
        r.queue.clear()
        q.forEach { it() }
    }

    private fun stop(r: Runner) {
        runners.remove(r.kept)
        forget(r.holder.core)
        r.holder.core.destroy()
    }

    /** A page of an extension that is in no tab. */
    private fun own(k: Kept, kind: String): Holder {
        val core = WebPage(Sites.context(activity, k.profile))
        val h = Holder(core, null, k.profile, kind, k.ext)
        holders[core] = h
        core.setClient(object : WebPageClient() {
            override fun shouldOverrideUrlLoading(page: WebPage, r: WPEResourceRequest): Boolean {
                val url = r.url.toString()
                if (!r.isForMainFrame || Extension.isPage(url) && Extension.idOf(url) == k.ext.id || url.startsWith("about:") || url.startsWith("blob:")) return false
                if (kind == "POPUP" && Address.isWeb(url)) { closePopup(); b.newTab(url, private = b.private) }
                return true
            }

            override fun onWebProcessTerminated(page: WebPage, reason: Int) {
                main.post { if (popup?.holder === h) closePopup() else runners[k]?.takeIf { it.holder === h }?.let(::stop) }
            }
        })
        core.setChromeClient(object : WebPageChromeClient() {
            override fun onCreateWindow(opener: WebPage, r: WindowRequest) {
                val t = b.newTab(null, private = false, into = b.defaultGroup(k.profile))
                t.page = KitPage(b, t, r.createPage())
                closePopup()
            }
        })
        dress(h, "")
        return h
    }

    // Scripts on pages

    private fun allowed(h: Holder) = if (h.only != null) listOf(h.only) else on.filter { h.tab?.private != true || it.private }

    private fun setup(e: Extension, content: Boolean, background: Boolean, private: Boolean, base: String) =
        json(
            "id" to e.id, "base" to base, "content" to content, "background" to background, "private" to private, "handler" to handler(e), "manifest" to e.manifest,
            "words" to JSONObject(e.words), "locale" to Locale.getDefault().toLanguageTag(), "rtl" to (activity.resources.configuration.layoutDirection == 1),
        )

    private fun handler(e: Extension) = "x${e.id}"

    private fun world(e: Extension) = "ext-${e.id}"

    private fun script(e: Extension, content: Boolean, background: Boolean = false, private: Boolean = false, base: String = "${Extension.SCHEME}://${e.id}") =
        "$api(${setup(e, content, background, private, base)});\n"

    private fun files(e: Extension, paths: List<String>) = paths.joinToString("\n;\n") { e.text(it) }

    private fun redress() {
        turn++
        holders.values.filter { it.tab != null }.forEach { (it.page as? GuardedPage)?.dress() ?: dress(it, it.tab!!.url) }
        b.tabs.forEach { (it.page as? KitPage)?.refilter() }
    }

    /** Takes a page of a tab in. */
    fun hold(page: Any, tab: Tab): Holder =
        holders.getOrPut(page) { Holder(page, tab, home(tab), "TAB") }.also { if (page is GuardedPage) on.forEach { e -> if (!blockers.containsKey(e.id)) block(e) } }

    /** Gives a page the scripts of the extensions, before it goes to [url]. */
    fun dress(h: Holder, url: String) {
        val mine = allowed(h)
        val page = if (Extension.isPage(url)) Extension.idOf(url) else ""
        val key = "$turn ${h.tab?.private} $page"
        if (h.dressed == key) return
        h.dressed = key
        val engine = h.core.engine
        engine.clearExtensionContent()
        engine.setCorsAllowlist((h.only ?: mine.firstOrNull { it.id == page })?.hosts.orEmpty().flatMap { Match(it).forWebKit() }.toTypedArray())
        for (e in mine) {
            if (h.heard.add(e.id)) engine.setRequestListener(handler(e), world(e)) { heard(h, e.id, Request(it.text, it::answer)) }
            val own = arrayOf("${Extension.SCHEME}://${e.id}/*")
            engine.addExtensionScript(bridge(e), world(e), true, true, own, NONE)
            engine.addExtensionScript("if(location.pathname!=='/$WORKER_PAGE'){${script(e, false, h.kind == "BACKGROUND", h.tab?.private == true)}}", null, true, true, own, NONE)
            if (h.kind == "POPUP") engine.addExtensionScript(measure(e), world(e), false, false, own, NONE)
            if (h.only == null) wear(engine, e, h.tab?.private == true)
        }
    }

    private fun wear(engine: WebKitWebView, e: Extension, private: Boolean) {
        val scripts = contents(e).map { it to it.matches.flatMap { m -> Match(m).forWebKit() } }.filter { it.second.isNotEmpty() }
        val apart = scripts.filter { it.first.js.isNotEmpty() && !it.first.main }
        if (apart.isNotEmpty())
            engine.addExtensionScript(script(e, true, private = private), world(e), true, apart.any { it.first.frames }, apart.flatMap { it.second }.distinct().toTypedArray(), CLOSED)
        for ((s, allow) in scripts) {
            val block = CLOSED + s.excluded.flatMap { Match(it).forWebKit() }
            if (s.css.isNotEmpty()) engine.addExtensionStyle(own(e, files(e, s.css)), s.frames, allow.toTypedArray(), block)
            if (s.js.isEmpty()) continue
            var code = files(e, s.js)
            val tests = globs(s)
            if (tests.isNotEmpty()) code = "if($tests){$code\n}"
            engine.addExtensionScript(code, if (s.main) null else world(e), s.start, s.frames, allow.toTypedArray(), block)
        }
    }

    private fun globs(s: ContentScript) =
        listOf(s.includeGlobs to "", s.excludeGlobs to "!").filter { it.first.isNotEmpty() }
            .joinToString("&&") { (globs, not) -> "$not[${globs.joinToString { JSONObject.quote("^" + plain(it) + "$") }}].some(r=>new RegExp(r).test(location.href))" }

    /** The same for a [GuardedPage]. It knows no more than origins, so the scripts look for themselves where they are. */
    fun dress(h: Holder, web: android.webkit.WebView) {
        val private = h.tab?.private == true
        val key = "$turn $private"
        if (h.dressed == key || !apart) return
        // The WebView crashes on the next load if a listener is added while it shows a page.
        val (mine, new) = allowed(h).partition { h.dressed.isEmpty() || it.id in h.heard }
        h.late = new.isNotEmpty()
        h.dressed = key
        h.worn.forEach { it.remove() }
        h.worn.clear()
        for (e in mine) runCatching {
            val world = WebViewCompat.getExecutionWorld(web, world(e))
            val open = WebViewCompat.getExecutionWorld(web, JavaScriptExecutionWorld.PAGE_WORLD_NAME)
            val base = Extension.origin(e.id)
            fun put(code: String, main: Boolean = false, start: Boolean = true, where: Set<String> = ANYWHERE) {
                h.worn += WebViewCompat.addJavaScriptOnEvent(web, code, if (start) WebViewCompat.INJECTION_EVENT_DOCUMENT_START else WebViewCompat.INJECTION_EVENT_DOCUMENT_END, where, if (main) open else world)
            }
            if (h.heard.add(e.id)) WebViewCompat.addWebMessageListener(web, handler(e), ANYWHERE, world) { _, m, origin, _, door -> heard(h, e.id, m.data.orEmpty(), origin, door) }
            put("if($OUTSIDE)(()=>{const f=globalThis.__frame=top===self?0:1+Math.floor(Math.random()*1e9),x=${handler(e)},t=()=>x.postMessage('f'+f);t();addEventListener('pagehide',()=>x.postMessage('g'+f));addEventListener('pageshow',e=>e.persisted&&t())})()")
            put("""addEventListener('penguin-ask',e=>{e.stopImmediatePropagation();${handler(e)}.postMessage('p'+e.detail)});${handler(e)}.addEventListener('message',e=>dispatchEvent(new CustomEvent('penguin-answer',{detail:e.data})))""", where = setOf(base))
            put(script(e, false, private = private, base = base), main = true, where = setOf(base))
            val scripts = contents(e)
            fun here(s: ContentScript) = "(${Match.test(s.matches)})&&!(${Match.test(s.excluded)})" + if (s.frames) "" else "&&top===self"
            val apart = scripts.filter { it.js.isNotEmpty() && !it.main }
            if (apart.isNotEmpty()) put("if($OUTSIDE&&(${apart.joinToString("||", transform = ::here)})){${script(e, true, private = private, base = base)}}")
            for (s in scripts) {
                val test = listOf(OUTSIDE, here(s), globs(s)).filter { it.isNotEmpty() }.joinToString("&&")
                if (s.css.isNotEmpty()) put("if($test)" + sheet(own(e, files(e, s.css), base), true))
                if (s.js.isNotEmpty()) put("if($test){${files(e, s.js)}\n}", s.main, s.start)
            }
        }.onFailure { Log.w(TAG, "${e.name} can't run on the WebView", it) }
    }

    /** Whether the WebView can keep the scripts of extensions apart from those of the page. */
    private val apart by lazy { WebViewFeature.isFeatureSupported(WebViewFeature.JS_INJECTION_IN_FRAME_AND_WORLD) }

    private fun contents(e: Extension) = e.scripts + e.state.optJSONArray("registered").objects().map { ContentScript(it) }

    /** Puts a style on the page and on what the extension hides in it, or takes it off. */
    private fun sheet(css: String, add: Boolean): String {
        val key = JSONObject.quote(css.hashCode().toString())
        val each = "for(const r of [document,...globalThis.__roots??[]])r.adoptedStyleSheets="
        return if (add) "(()=>{const s=new CSSStyleSheet();s.replaceSync(${JSONObject.quote(css)});(globalThis.__styles??=new Map()).set($key,s);$each[...r.adoptedStyleSheets,s]})()"
        else "(()=>{const s=globalThis.__styles?.get($key);if(s){__styles.delete($key);$each[...r.adoptedStyleSheets].filter(x=>x!==s)}})()"
    }

    private fun plain(glob: String) = buildString { glob.forEach { c -> append(when (c) { '*' -> ".*"; '?' -> "."; in ".+^$()[]{}|\\" -> "\\$c"; else -> c }) } }

    /** Styles name their own extension this way. */
    private fun own(e: Extension, css: String, base: String = "${Extension.SCHEME}://${e.id}") =
        css.replace("__MSG_@@extension_id__", e.id).replace("${Extension.SCHEME}://${e.id}", base)

    /** Carries what a page of an extension asks to the app, and the answers back. */
    private fun bridge(e: Extension) =
        """addEventListener('penguin-ask',e=>{e.stopImmediatePropagation();const t=e.detail,i=t.indexOf('\n'),n=t.slice(0,i);
webkit.messageHandlers.${handler(e)}.postMessage('p'+t.slice(i+1)).then(r=>r,()=>'').then(r=>dispatchEvent(new CustomEvent('penguin-answer',{detail:n+'\n'+r})))});"""

    private fun measure(e: Extension) =
        """(()=>{const tell=()=>{const b=document.body;if(!b)return;const r=b.getBoundingClientRect(),d=document.documentElement,m=getComputedStyle(b);
const right=r.right+parseFloat(m.marginRight||0);const w=right<innerWidth-2?right:d.scrollWidth,h=Math.max(r.bottom+parseFloat(m.marginBottom||0),b.scrollHeight);
webkit.messageHandlers.${handler(e)}.postMessage('z'+Math.ceil(w)+' '+Math.ceil(h))};const o=new ResizeObserver(tell);o.observe(document.documentElement);if(document.body)o.observe(document.body);tell();setTimeout(tell,300);setTimeout(tell,1200)})()"""

    /** Blocks what the extensions want blocked, after the filter of the browser itself is set. */
    fun filter(engine: WebKitWebView, tab: Tab) = on.filter { !tab.private || it.private }.forEach { e -> filters[e.id]?.let(engine::addContentFilter) }

    /** The page starts over in a new view. */
    fun renew(h: Holder) {
        spots.values.filter { it.holder === h }.toList().forEach(::gone)
        h.heard.clear()
        h.doors.clear()
        h.worn.clear()
        h.dressed = ""
        h.late = false
    }

    fun forget(page: Any) {
        val h = holders.remove(page) ?: return
        spots.values.filter { it.holder === h }.toList().forEach(::gone)
        if (page is GuardedPage && holders.keys.none { it is GuardedPage }) blockers.clear()
    }

    private fun gone(s: Spot) {
        if (spots.remove(s.id) == null) return
        lines.entries.filter { (_, l) -> l.from === s || s in l.to }.toList().forEach { (id, _) -> unplug(id, s) }
        s.end()
    }

    // Files of extensions

    fun serve(r: WPEUriSchemeRequest) {
        val send = { s: WPEResourceResponse, bytes: ByteArray -> main.post { r.respond(s, bytes) }; Unit }
        val none = { send(WPEResourceResponse("text/plain", 404, emptyMap()), ByteArray(0)) }
        val e = find(r.url.host)?.takeIf { it.on } ?: return none()
        val h = r.page?.let { holders[it] } ?: return none()
        if (h.tab?.private == true && !e.private) return none()
        val path = r.url.path.orEmpty().trimStart('/')
        val at = h.tab?.url.orEmpty()
        val mine = h.only === e || Extension.isPage(at) && Extension.idOf(at) == e.id
        val html = path.endsWith(".html") || path.endsWith(".htm")
        if (!mine && e.id !in h.framed) {
            if (!e.offers(path, at)) return none()
            if (html) h.framed += e.id
        }
        val type = type(path)
        val headers = HashMap<String, String>()
        headers["Access-Control-Allow-Origin"] = "*"
        // A policy may forbid workers to pages, but not the background, which this page starts.
        if ((html || type == "text/javascript") && path != WORKER_PAGE) headers["Content-Security-Policy"] = e.policy
        val made = if (h.only === e) generated(e, path) else null
        val answer = { bytes: ByteArray -> send(WPEResourceResponse(if (type.startsWith("text/")) "$type; charset=utf-8" else type, 200, headers), bytes) }
        if (made != null) return answer(made.toByteArray())
        val f = e.file(path) ?: return none()
        disk.execute {
            val bytes = runCatching { if (path.endsWith(".css")) own(e, f.readText()).toByteArray() else f.readBytes() }.getOrNull()
            if (bytes == null) none() else answer(bytes)
        }
    }

    private fun type(path: String): String {
        val end = path.substringAfterLast('.').lowercase()
        return TYPES[end] ?: android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(end) ?: "application/octet-stream"
    }

    // Requests of a [GuardedPage], which come in away from the main thread

    /** A file of an extension. */
    fun serve(r: WebResourceRequest, page: String, private: Boolean): WebResourceResponse {
        val e = find(r.url.host)?.takeIf { it.on && (!private || it.private) }
        val path = r.url.path.orEmpty().trimStart('/')
        val mine = e != null && r.requestHeaders["Referer"].orEmpty().startsWith(Extension.origin(e.id) + "/")
        return (if (e != null && (mine || e.offers(path, page))) give(e, path) else null)
            ?: WebResourceResponse("text/plain", "utf-8", 404, "Not Found", OPEN, ByteArrayInputStream(ByteArray(0)))
    }

    private fun give(e: Extension, path: String): WebResourceResponse? {
        val f = e.file(path) ?: return null
        val type = type(path)
        val headers = if (type == "text/html" || type == "text/javascript") OPEN + ("Content-Security-Policy" to e.policy) else OPEN
        val data = if (type == "text/css") ByteArrayInputStream(own(e, f.readText(), Extension.origin(e.id)).toByteArray()) else f.inputStream()
        return WebResourceResponse(type, if (type.startsWith("text/")) "utf-8" else null, 200, "OK", headers, data)
    }

    /** What the page gets where an extension blocks a request, or null if none does. */
    fun blocks(r: WebResourceRequest, page: String, private: Boolean): WebResourceResponse? {
        if (blockers.isEmpty()) return null
        val top = Address.host(page)
        val load = Load.of(r, r.requestHeaders["Referer"]?.let { Uri.parse(it).host } ?: top)
        val whole = Load(page, top.lowercase(), top.lowercase(), "get", setOf("main_frame"))
        for (e in on) {
            if (private && !e.private) continue
            // The first page after a start waits for the rules.
            val b = runCatching { blockers[e.id]?.get(4, TimeUnit.SECONDS) }.getOrNull() ?: continue
            val rule = b.stops(load, whole) ?: continue
            return rule.instead.ifEmpty { null }?.let { give(e, it.trimStart('/')) } ?: GuardedPage.refused()
        }
        return null
    }

    /** Reads the rules of an extension for them. */
    private fun block(e: Extension) { blockers[e.id] = disk.submit<Blocker> { Blocker(source(e)()) } }

    private fun generated(e: Extension, path: String): String? {
        val back = e.background
        if (path == API) return script(e, false, true)
        if (path == SCRIPTS && back is Background.Scripts)
            return "<!DOCTYPE html><meta charset=utf-8>" + back.paths.joinToString("") { "<script${if (back.module) " type=module" else ""} src=\"/${it.trimStart('/').replace("\"", "%22")}\"></script>" }
        if (back !is Background.Worker) return null
        val folder = back.path.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
        val file = JSONObject.quote("/" + back.path)
        return when (path) {
            WORKER_PAGE -> "<!DOCTYPE html><meta charset=utf-8><script src=\"/$WORKER_START\"></script>"
            WORKER_START ->
                """const w=new Worker(${JSONObject.quote("/$folder$WORKER")},{type:'${if (back.module) "module" else "classic"}'}),c=new MessageChannel();
c.port1.onmessage=e=>dispatchEvent(new CustomEvent('penguin-ask',{detail:e.data}));addEventListener('penguin-answer',e=>c.port1.postMessage(e.detail));
w.onerror=e=>console.error(e.message,e.filename,e.lineno);w.postMessage(0,[c.port2]);"""
            folder + WORKER -> if (back.module) "import \"/$API\";import $file;self.__started();" else "importScripts(\"/$API\",$file);self.__started();"
            else -> null
        }
    }

    // What scripts ask

    /** The same from a [GuardedPage], where frames also tell when they start and end, and answers go by number. */
    private fun heard(h: Holder, id: String, text: String, origin: Uri, door: JavaScriptReplyProxy) {
        val rest = text.drop(1)
        when (text.firstOrNull()) {
            'f' -> {
                val n = rest.toLongOrNull() ?: return
                if (n == 0L) { h.doors.remove(id); spots.values.filter { it.holder === h && it.ext.id == id }.toList().forEach(::gone) }
                h.doors.getOrPut(id) { HashMap() }[n] = door
            }
            'g' -> h.doors[id]?.remove(rest.toLongOrNull() ?: return, door)
            'c', 'p' -> {
                if (text[0] == 'p' && origin.toString() != Extension.origin(id)) return
                val end = text.indexOf('\n')
                heard(h, id, Request(text[0] + text.substring(end + 1)) { a -> runCatching { door.postMessage(text.substring(1, end + 1) + a.orEmpty()) } })
            }
        }
    }

    private fun heard(h: Holder, id: String, r: Request) {
        val e = find(id)?.takeIf { it.on && holders[h.page] === h } ?: return r.answer(null)
        if (r.text.startsWith("z")) {
            val (w, t) = r.text.drop(1).split(' ').map { it.toIntOrNull() ?: 0 }
            popup?.takeIf { it.holder === h }?.let { it.width = w; it.height = t }
            return r.answer("{}")
        }
        var name = ""
        try {
            val o = JSONObject(r.text.substring(1))
            name = o.getString("m")
            val a = o.optJSONArray("a") ?: JSONArray()
            if (name == "ran") {
                runs.remove(a.getLong(0))?.invoke(if (a.isNull(1)) null else a.get(1), a.optString(2).ifEmpty { null })
                return r.answer("{}")
            }
            val c = o.getString("c")
            if (name == "hi") {
                spots.remove(c)
                spots[c] = Spot(c, e, kept(e, h.profile), h, r.text[0] == 'c', a.getString(0).replace(Extension.origin(e.id), "${Extension.SCHEME}://${e.id}"), a.optLong(1))
                return r.answer("{}")
            }
            val s = spots[c]?.takeIf { it.ext === e } ?: return r.answer(null)
            if (name == "wait") return s.wait(r)
            if (h.kind == "BACKGROUND") runners[s.kept]?.used = SystemClock.uptimeMillis()
            if (s.content && !name.startsWith("storage.") && name !in FOR_CONTENT) refuse("$name isn't available here")
            answer(s, name, a) { v -> r.answer(if (v === Unit) "{}" else if (v is Failure) json("e" to v.text).toString() else JSONObject().put("v", v ?: JSONObject.NULL).toString()) }
        } catch (x: Exception) {
            if (x !is Refusal) Log.w(TAG, "$name of ${e.name}", x)
            r.answer(json("e" to (if (x is Refusal) x.message else "$name failed: ${x.message}")).toString())
        }
    }

    private fun answer(s: Spot, m: String, a: JSONArray, done: (Any?) -> Unit) {
        val e = s.ext
        val k = s.kept
        when (m) {
            "bye" -> { gone(s); done(Unit) }
            "on" -> {
                s.events = a.getJSONArray(0).texts().toSet()
                if (s.holder.kind == "BACKGROUND") {
                    val before = e.state.optJSONArray("wakes").texts().toSet()
                    if (!before.containsAll(s.events)) e.save { put("wakes", JSONArray(before + s.events)) }
                }
                done(Unit)
            }
            // Its first listeners are told of a moment later.
            "ready" -> { runners[k]?.takeIf { it.holder === s.holder }?.let { r -> main.postDelayed({ ready(r) }, 120) }; done(Unit) }
            "close" -> {
                if (popup?.holder === s.holder) closePopup() else if (s.holder.tab != null) b.close(s.holder.tab) else if (s.holder.kind == "OFFSCREEN") closeOffscreen(k)
                done(Unit)
            }
            "framed" -> { if (s.holder.tab === b.active) b.say("This site doesn't let ${e.name} show its panel"); done(Unit) }
            "answer" -> { reply(a.getLong(0), a.optJSONObject(1)); done(Unit) }
            "runtime.sendMessage" -> {
                if (a.optString(0) != e.id) refuse(NOBODY)
                val sender = sender(s)
                reach(k, "runtime.onMessage", s) { to -> send(to, a.opt(1), sender, done) }
            }
            "tabs.sendMessage" -> {
                val t = tab(s, a.getLong(0))
                val frame = a.optJSONObject(2)?.takeIf { it.has("frameId") }?.getLong("frameId")
                send(inTab(e, t, "runtime.onMessage", frame), a.opt(1), sender(s), done)
            }
            "runtime.connect" -> {
                val id = a.getString(0)
                if (a.opt(2) is String && a.getString(2) != e.id) refuse(NOBODY)
                reach(k, "runtime.onConnect", s) { to -> plug(id, a.optString(1), s, to); done(Unit) }
            }
            "tabs.connect" -> {
                val frame = a.optJSONObject(3)?.takeIf { it.has("frameId") }?.getLong("frameId")
                plug(a.getString(0), a.optString(1), s, inTab(e, tab(s, a.getLong(2)), "runtime.onConnect", frame))
                done(Unit)
            }
            "runtime.connectNative" -> refuse("Specified native messaging host not found.")
            "port" -> {
                lines[a.getString(0)]?.let { l -> (if (s === l.from) l.to else listOf(l.from)).forEach { it.tell(json("p" to a.getString(0), "m" to (a.opt(1) ?: JSONObject.NULL))) } }
                done(Unit)
            }
            "unport" -> { unplug(a.getString(0), s); done(Unit) }
            "runtime.openOptionsPage" -> { openOptions(e); done(Unit) }
            "runtime.reload" -> { done(Unit); main.post { turn(e, false); turn(e, true) } }
            "runtime.getContexts" -> {
                val want = a.optJSONObject(0)?.optJSONArray("contextTypes")?.texts()
                done(JSONArray(spots.values.filter { it.ext === e && it.kept === k && !it.content && (want == null || it.holder.kind in want) }.map {
                    json("contextId" to it.id, "contextType" to it.holder.kind, "documentUrl" to it.url, "documentOrigin" to e.url("").trimEnd('/'), "tabId" to (it.holder.tab?.id ?: -1), "windowId" to (it.holder.tab?.let(::window) ?: -1), "frameId" to it.frame, "incognito" to false)
                }))
            }
            "extension.isAllowedIncognitoAccess" -> done(e.private)
            "management.getSelf" -> done(json("id" to e.id, "name" to e.name, "shortName" to e.name, "description" to e.about, "version" to e.version, "enabled" to true, "type" to "extension", "installType" to "normal", "mayDisable" to true, "optionsUrl" to if (e.options.isEmpty()) "" else e.url(e.options), "permissions" to JSONArray(e.permissions), "hostPermissions" to JSONArray(e.hosts)))
            "management.uninstallSelf" -> { b.question = Question("Remove ${e.name}?", "The extension asks to be removed.", "Remove") { remove(e) }; done(Unit) }
            "commands.getAll" -> done(JSONArray(e.manifest.optJSONObject("commands")?.let { o -> o.keys().asSequence().map { n -> json("name" to n, "description" to o.getJSONObject(n).optString("description"), "shortcut" to "") }.toList() }.orEmpty()))
            else -> when (m.substringBefore('.')) {
                "storage" -> storage(s, m.substringAfter('.'), a, done)
                "tabs" -> tabs(s, m.substringAfter('.'), a, done)
                "windows" -> windows(s, m.substringAfter('.'), a, done)
                "action" -> action(s, m.substringAfter('.'), a, done)
                "scripting" -> { need(e, "scripting"); scripting(s, m.substringAfter('.'), a, done) }
                "permissions" -> permissions(e, m.substringAfter('.'), a, done)
                "alarms" -> alarms(k, m.substringAfter('.'), a, done)
                "contextMenus" -> { menus(k, m.substringAfter('.'), a); done(Unit) }
                "cookies" -> { need(e, "cookies"); cookies(s, m.substringAfter('.'), a, done) }
                "notifications" -> { need(e, "notifications"); notifications(k, m.substringAfter('.'), a, done) }
                "downloads" -> { need(e, "downloads"); downloads(m.substringAfter('.'), a, done) }
                "webNavigation" -> {
                    val t = tab(s, a.getJSONObject(0).getLong("tabId"))
                    val f = json("frameId" to 0, "parentFrameId" to -1, "url" to t.url, "errorOccurred" to (t.error != null), "processId" to 1, "documentId" to "${t.id}", "documentLifecycle" to "active", "frameType" to "outermost_frame")
                    done(if (m.endsWith("getAllFrames")) JSONArray().put(f.put("tabId", t.id)) else f)
                }
                "declarativeNetRequest" -> rules(k, m.substringAfter('.'), a, done)
                "offscreen" -> offscreen(k, m.substringAfter('.'), a, done)
                "sidePanel" -> panel(e, m.substringAfter('.'), a, done)
                else -> refuse("$m isn't supported")
            }
        }
    }

    private fun need(e: Extension, permission: String) { if (permission !in e.permissions) refuse("This needs the $permission permission") }

    // Events and messages

    /** Tells the pages of an extension, and its background if it listens, that something happened. */
    private fun fire(k: Kept, event: String, vararg args: Any?) {
        val a = list(*args)
        val r = runners[k]
        spots.values.filter { it.kept === k && !it.content && event in it.events && it.holder !== r?.holder }.forEach { it.tell(json("e" to event, "a" to a)) }
        if (event in k.ext.state.optJSONArray("wakes").texts()) wake(k) { tellRunner(k, event, a) }
    }

    private fun tellRunner(k: Kept, event: String, a: JSONArray) {
        val h = runners[k]?.holder ?: return
        spots.values.filter { it.holder === h && event in it.events }.forEach { it.tell(json("e" to event, "a" to a)) }
    }

    /** Tells all extensions that may know of the tab. */
    private fun fireOf(t: Tab, event: String, vararg args: (Extension) -> Any?) =
        on.filter { !t.private || it.private }.forEach { e -> fire(kept(e, home(t)), event, *args.map { it(e) }.toTypedArray()) }

    /** Finds who listens in the extension, once its background is awake. */
    private fun reach(k: Kept, event: String, from: Spot, then: (List<Spot>) -> Unit) {
        val go = { then(spots.values.filter { it.kept === k && !it.content && it !== from && it.holder !== from.holder && event in it.events }) }
        if (from.holder.kind != "BACKGROUND" && event in k.ext.state.optJSONArray("wakes").texts()) wake(k, go) else go()
    }

    private fun inTab(e: Extension, t: Tab, event: String, frame: Long?) =
        spots.values.filter { it.ext === e && it.holder.tab === t && event in it.events && (frame == null || it.frame == frame) }

    private fun sender(s: Spot) =
        json("id" to s.ext.id, "url" to s.url, "origin" to Uri.parse(s.url).let { "${it.scheme}://${it.authority}" }, "documentId" to s.id, "documentLifecycle" to "active",
            "frameId" to if (s.holder.tab != null) s.frame else null, "tab" to s.holder.tab?.let { describe(it, s.ext) })

    private fun send(to: List<Spot>, message: Any?, sender: JSONObject, done: (Any?) -> Unit) {
        if (to.isEmpty()) done(Failure(NOBODY))
        else {
            val n = ++count
            asked[n] = Asked(to.size) { r -> if (r == null) done(Unit) else if (r.has("e")) done(Failure(r.getString("e"))) else done(if (r.has("v")) r.get("v") else Unit) }
            to.forEach { it.tell(json("e" to "runtime.onMessage", "a" to list(message, sender), "r" to n)) }
        }
    }

    private class Failure(val text: String)

    private fun reply(n: Long, r: JSONObject?) {
        val q = asked[n] ?: return
        if (r == null && --q.left > 0) return
        asked.remove(n)
        q.done(r)
    }

    private fun plug(id: String, name: String, from: Spot, to: List<Spot>) {
        if (to.isEmpty()) { from.tell(json("p" to id, "x" to 1)); return }
        lines[id] = Line(from, ArrayList(to))
        val sender = sender(from)
        to.forEach { it.tell(json("e" to "runtime.onConnect", "a" to list(id, name, sender))) }
    }

    private fun unplug(id: String, by: Spot) {
        val l = lines[id] ?: return
        val end = json("p" to id, "x" to 1)
        if (by === l.from) { l.to.forEach { it.tell(end) }; lines.remove(id) }
        else { l.to.remove(by); if (l.to.isEmpty()) { lines.remove(id); l.from.tell(end) } }
    }

    // Storage

    private fun storage(s: Spot, m: String, a: JSONArray, done: (Any?) -> Unit) {
        val name = a.getString(0)
        val k = s.kept
        if (m == "access") { s.ext.save { put("session_open", a.optString(1) == "TRUSTED_AND_UNTRUSTED_CONTEXTS") }; return done(Unit) }
        if (name == "session" && s.content && !s.ext.state.optBoolean("session_open")) refuse("Access to storage is not allowed from this context.")
        val area = k.area(name)
        val changes = JSONObject()
        when (m) {
            "get" -> return done(JSONObject().also { o -> (a.optJSONArray(1)?.texts() ?: area.keys).forEach { n -> area[n]?.let { o.put(n, it) } } })
            "keys" -> return done(JSONArray(area.keys))
            "size" -> return done((a.optJSONArray(1)?.texts() ?: area.keys).sumOf { n -> area[n]?.let { it.length + n.length } ?: 0 })
        }
        if (name == "managed") refuse("This is a read-only store.")
        when (m) {
            "set" -> a.getJSONObject(1).let { o ->
                for (n in o.keys()) {
                    val v = o.getString(n)
                    val old = area.put(n, v)
                    if (old != v) changes.put(n, json("o" to old, "n" to v))
                }
            }
            "remove" -> a.getJSONArray(1).texts().forEach { n -> area.remove(n)?.let { changes.put(n, json("o" to it)) } }
            "clear" -> { area.forEach { (n, v) -> changes.put(n, json("o" to v)) }; area.clear() }
        }
        if (changes.length() > 0) {
            if (k.touch(name)) main.postDelayed(::write, 400)
            fire(k, "storage.onChanged", changes, name)
            if (name != "session" || s.ext.state.optBoolean("session_open"))
                spots.values.filter { it.kept === k && it.content && "storage.onChanged" in it.events }.forEach { it.tell(json("e" to "storage.onChanged", "a" to list(changes, name))) }
        }
        done(Unit)
    }

    // Tabs and windows

    private fun window(t: Tab) = if (t.private) 2 else 1

    private fun mine(s: Spot) = b.tabs.filter { home(it) == s.kept.profile && (!it.private || s.ext.private) }

    private fun tab(s: Spot, id: Long) = mine(s).firstOrNull { it.id == id } ?: refuse("No tab with id: $id.")

    private fun front(t: Tab): Boolean {
        val a = b.active
        if (a != null && window(a) == window(t) && home(a) == home(t)) return a === t
        return b.tabs.filter { window(it) == window(t) && home(it) == home(t) }.maxByOrNull { it.used } === t
    }

    private fun granted(e: Extension, t: Tab) = grants[e.id].let { it?.first == t.id && it.second == Address.host(t.url) }

    /** Whether the extension may know which page the tab has. */
    private fun sees(e: Extension, t: Tab) = "tabs" in e.permissions || e.reaches(t.url) || granted(e, t) || Extension.isPage(t.url) && Extension.idOf(t.url) == e.id

    private fun mayRun(e: Extension, t: Tab) = Address.isWeb(t.url) && CLOSED.none { Match(it).matches(t.url) } && (e.reaches(t.url) || granted(e, t))

    private fun describe(t: Tab, e: Extension) =
        json(
            "id" to t.id, "index" to b.tabs.filter { window(it) == window(t) && home(it) == home(t) }.indexOf(t), "windowId" to window(t), "active" to front(t), "highlighted" to front(t),
            "selected" to front(t), "pinned" to t.pinned, "incognito" to t.private, "discarded" to (t.page == null && !t.start), "autoDiscardable" to true, "audible" to false, "groupId" to -1,
            "mutedInfo" to json("muted" to false), "status" to if (t.loading) "loading" else "complete", "openerTabId" to t.parent?.takeIf { it in b.tabs }?.id, "lastAccessed" to t.used,
            "width" to activity.resources.configuration.screenWidthDp, "height" to activity.resources.configuration.screenHeightDp, "frozen" to false,
        ).apply { if (sees(e, t)) { put("url", t.url.ifEmpty { "chrome://newtab/" }); put("title", t.name) } }

    private fun current(s: Spot) = mine(s).filter { window(it) == if (b.private && s.ext.private) 2 else 1 }.firstOrNull(::front) ?: refuse("No current tab")

    private fun picked(s: Spot, a: JSONArray) = if (a.isNull(0)) current(s) else tab(s, a.getLong(0))

    private fun tabs(s: Spot, m: String, a: JSONArray, done: (Any?) -> Unit) {
        val e = s.ext
        when (m) {
            "get" -> done(describe(tab(s, a.getLong(0)), e))
            "getCurrent" -> done(s.holder.tab?.let { describe(it, e) } ?: Unit)
            "query" -> {
                val q = a.optJSONObject(0) ?: JSONObject()
                val here = if (b.private && e.private) 2 else 1
                val urls = q.optJSONArray("url")?.texts() ?: q.text("url")?.let { listOf(it) }
                done(JSONArray(mine(s).filter { t ->
                    (!q.has("active") || q.getBoolean("active") == front(t)) && (!q.has("highlighted") || q.getBoolean("highlighted") == front(t)) &&
                        (!q.has("pinned") || q.getBoolean("pinned") == t.pinned) && (q.text("status")?.let { it == if (t.loading) "loading" else "complete" } ?: true) &&
                        (!q.has("currentWindow") || q.getBoolean("currentWindow") == (window(t) == here)) && (!q.has("lastFocusedWindow") || q.getBoolean("lastFocusedWindow") == (window(t) == here)) &&
                        (!q.has("windowId") || q.getInt("windowId").let { it == -2 && window(t) == here || it == window(t) }) && !q.optBoolean("audible") && !q.optBoolean("muted") &&
                        (urls == null || sees(e, t) && urls.anyMatches(t.url)) && (q.text("title")?.let { sees(e, t) && Match.glob(it).matches(t.name) } ?: true)
                }.map { describe(it, e) }))
            }
            "create" -> done(describe(open(s, a.optJSONObject(0) ?: JSONObject()), e))
            "update" -> {
                val t = picked(s, a)
                val o = a.optJSONObject(1) ?: JSONObject()
                o.text("url")?.let { u -> if (visitable(e, u)) b.go(u, t) else refuse("Can't open $u") }
                if (o.has("pinned")) { t.pinned = o.getBoolean("pinned"); b.save() }
                if (o.optBoolean("active") || o.optBoolean("highlighted")) b.select(t)
                done(describe(t, e))
            }
            "remove" -> { (a.optJSONArray(0)?.let { l -> List(l.length()) { l.getLong(it) } } ?: listOf(a.getLong(0))).map { tab(s, it) }.forEach(b::close); done(Unit) }
            "reload" -> { picked(s, a).let { t -> if (t === b.active) b.reload() else t.page?.reload() }; done(Unit) }
            "duplicate" -> { val t = tab(s, a.getLong(0)); done(describe(b.newTab(t.url, private = t.private, from = t), e)) }
            "move" -> done(describe(tab(s, a.optJSONArray(0)?.getLong(0) ?: a.getLong(0)), e))
            "discard" -> { val t = picked(s, a); if (t !== b.active) b.rest(t); done(describe(t, e)) }
            "goBack" -> { picked(s, a).page?.goBack(); done(Unit) }
            "goForward" -> { picked(s, a).page?.goForward(); done(Unit) }
            "getZoom" -> done(1)
            "highlight" -> done(describe(current(s), e))
            "captureVisibleTab" -> {
                val t = current(s)
                if (!granted(e, t) && e.hosts.none { Match(it).everywhere }) refuse("Either the '<all_urls>' or 'activeTab' permission is required.")
                val o = a.optJSONObject(1) ?: JSONObject()
                val shot = t.page?.takeIf { t === b.active }?.frame?.copy(Bitmap.Config.ARGB_8888, false) ?: refuse("The page can't be captured")
                val png = o.optString("format") == "png"
                disk.execute {
                    val out = ByteArrayOutputStream()
                    shot.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, o.optInt("quality", 90).coerceIn(1, 100), out)
                    val text = "data:image/${if (png) "png" else "jpeg"};base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                    main.post { done(text) }
                }
            }
            "executeScript" -> {
                val t = picked(s, a)
                val o = a.getJSONObject(1)
                inject(e, t, o.text("code") ?: e.text(o.getString("file")), false, o.optBoolean("allFrames")) { v, why -> done(if (why != null) Failure(why) else list(v)) }
            }
            "insertCSS", "removeCSS" -> { val o = a.getJSONObject(1); style(e, picked(s, a), o.text("code") ?: e.text(o.getString("file")), m == "insertCSS"); done(Unit) }
            else -> refuse("tabs.$m isn't supported")
        }
    }

    private fun visitable(e: Extension, url: String) = Address.isWeb(url) || Extension.isPage(url) && Extension.idOf(url) == e.id || url == "about:blank"

    private fun open(s: Spot, o: JSONObject): Tab {
        val url = (o.optJSONArray("url")?.optString(0) ?: o.text("url"))?.takeIf { it != "about:blank" && !it.startsWith("chrome://newtab") }
        if (url != null && !visitable(s.ext, url)) refuse("Can't open $url")
        val private = s.ext.private && (o.optInt("windowId") == 2 || o.optBoolean("incognito"))
        val from = if (o.has("openerTabId")) mine(s).firstOrNull { it.id == o.getLong("openerTabId") && it.private == private } else null
        val into = if (private || from != null) null else b.group.takeIf { g -> !b.private && b.groups.any { it.id == g && it.profile == s.kept.profile } } ?: b.defaultGroup(s.kept.profile)
        val front = o.optBoolean("active", o.optBoolean("focused", true))
        val t = b.newTab(url, private, from, front, into, quiet = true)
        if (front) { closePopup(); b.grid = false; b.sheet = null }
        t.pinned = o.optBoolean("pinned")
        return t
    }

    private fun windows(s: Spot, m: String, a: JSONArray, done: (Any?) -> Unit) {
        val here = if (b.private && s.ext.private) 2 else 1
        fun describe(id: Int, full: Boolean) =
            json("id" to id, "focused" to (id == here), "type" to "normal", "state" to "maximized", "incognito" to (id == 2), "alwaysOnTop" to false, "top" to 0, "left" to 0,
                "width" to activity.resources.configuration.screenWidthDp, "height" to activity.resources.configuration.screenHeightDp,
                "tabs" to if (full) JSONArray(mine(s).filter { window(it) == id }.map { describe(it, s.ext) }) else null)
        val full = (a.optJSONObject(0) ?: a.optJSONObject(1))?.optBoolean("populate") == true
        when (m) {
            "getCurrent", "getLastFocused" -> done(describe(here, full))
            "getAll" -> done(JSONArray(listOf(1, 2).filter { id -> id == 1 || mine(s).any { it.private } }.map { describe(it, full) }))
            "get", "update" -> done(describe(a.optInt(0).takeIf { it > 0 } ?: here, full))
            "create" -> { val t = open(s, a.optJSONObject(0) ?: JSONObject()); done(describe(window(t), false).put("tabs", JSONArray().put(describe(t, s.ext)))) }
            else -> refuse("windows.$m isn't supported")
        }
    }

    // What the browser tells

    fun created(t: Tab) = fireOf(t, "tabs.onCreated", { describe(t, it) })

    fun closed(t: Tab) = fireOf(t, "tabs.onRemoved", { t.id }, { json("windowId" to window(t), "isWindowClosing" to false) })

    fun selected(t: Tab) = fireOf(t, "tabs.onActivated", { json("tabId" to t.id, "windowId" to window(t)) })

    private fun updated(t: Tab, vararg change: Pair<String, Any?>) =
        if (t !in b.tabs) Unit else fireOf(t, "tabs.onUpdated", { t.id }, { e -> json(*change.filter { it.first == "status" || sees(e, t) }.toTypedArray()) }, { describe(t, it) })

    private fun steer(t: Tab, event: String) {
        if (!Address.isWeb(t.url) || t !in b.tabs) return
        fireOf(t, "webNavigation.$event", {
            json("tabId" to t.id, "url" to t.url, "frameId" to 0, "parentFrameId" to -1, "processId" to 1, "timeStamp" to System.currentTimeMillis(), "transitionType" to "link",
                "transitionQualifiers" to JSONArray(), "documentId" to "${t.id}", "documentLifecycle" to "active", "frameType" to "outermost_frame")
        })
    }

    fun started(t: Tab, core: WebPage?) {
        core?.let { holders[it]?.framed?.clear() }
        all.forEach { it.looks.remove(t.id) }
        if (on.isEmpty()) return
        updated(t, "status" to "loading", "url" to t.url)
        steer(t, "onBeforeNavigate")
        steer(t, "onCommitted")
    }

    fun finished(t: Tab) {
        if (on.isEmpty()) return
        updated(t, "status" to "complete")
        steer(t, "onDOMContentLoaded")
        steer(t, "onCompleted")
    }

    /** The page put another address in its place without loading one. */
    fun moved(t: Tab) {
        if (on.isEmpty()) return
        updated(t, "url" to t.url)
        steer(t, "onHistoryStateUpdated")
    }

    fun named(t: Tab) { if (on.isNotEmpty()) updated(t, "title" to t.title) }

    // Scripts that an extension runs when it likes

    private fun inject(e: Extension, t: Tab, code: String, main: Boolean, frames: Boolean, done: (Any?, String?) -> Unit) {
        val page = reachable(e, t)
        val back = { raw: String?, why: String? -> done(runCatching { JSONArray("[$raw]").get(0).takeIf { it != JSONObject.NULL } }.getOrNull(), why) }
        if (main) page.evaluateJavascript(code) { back(it, null) }
        else {
            val base = if (page is GuardedPage) Extension.origin(e.id) else "${Extension.SCHEME}://${e.id}"
            run(e, t, script(e, true, private = t.private, base = base) + "0", FIRST, frames)
            run(e, t, code, FIRST, frames, back)
        }
    }

    /** Runs a script in the world of an extension, in some frames of a page or in all, and gives what came of it in the first. */
    private fun run(e: Extension, t: Tab, code: String, frames: Set<Long>, all: Boolean, done: ((String?, String?) -> Unit)? = null) {
        when (val page = reachable(e, t)) {
            is KitPage -> {
                if (all || 0L in frames) page.engine.evaluateInWorld(code, world(e)) { done?.invoke(it, null) }
                spots.values.filter { it.ext === e && it.holder.tab === t && it.content && it.frame != 0L && (all || it.frame in frames) }.forEach { it.tell(json("run" to code, "r" to 0)) }
            }
            else -> {
                val doors = holders[page]?.doors?.get(e.id).orEmpty()
                if (done != null && 0L !in doors) refuse("The page has to be loaded again before extensions can use it")
                // The WebView crashes without someone to give the result to.
                fun end(first: Boolean) = object : WebViewOutcomeReceiver<String, JavaScriptExecutionException> {
                    override fun onResult(result: String?) { if (first) done?.invoke(result, null) }
                    override fun onError(error: JavaScriptExecutionException) { if (first) done?.invoke(null, error.message ?: "The script failed") }
                }
                doors.filterKeys { all || it in frames }.forEach { (n, d) -> d.executeJavaScript(code, end(n == 0L)) }
            }
        }
    }

    private fun reachable(e: Extension, t: Tab): Page {
        if (!mayRun(e, t)) refuse("Cannot access contents of the page. Extension manifest must request permission to access the respective host.")
        return t.page ?: refuse("The page isn't loaded")
    }

    private fun style(e: Extension, t: Tab, css: String, add: Boolean, frames: Set<Long> = FIRST, all: Boolean = false) =
        run(e, t, sheet(if (t.guarded) own(e, css, Extension.origin(e.id)) else own(e, css), add), frames, all)

    private fun scripting(s: Spot, m: String, a: JSONArray, done: (Any?) -> Unit) {
        val e = s.ext
        val o = a.optJSONObject(0)
        when (m) {
            "executeScript" -> {
                val target = o!!.getJSONObject("target")
                val t = tab(s, target.getLong("tabId"))
                val main = o.optString("world") == "MAIN"
                // A script that fails has no result, which isn't a failure of the call.
                val end = { v: Any?, why: String? -> done(JSONArray().put(json("frameId" to 0, "documentId" to "${t.id}", "result" to (v ?: JSONObject.NULL), "error" to why?.let { json("message" to it) }))) }
                val func = o.text("func")
                val frames = target.optBoolean("allFrames") || target.has("frameIds")
                if (func == null) return inject(e, t, files(e, o.optJSONArray("files").texts()), main, frames, end)
                val run = "($func).apply(null,${o.optJSONArray("args") ?: JSONArray()})"
                if (main) return inject(e, t, "(()=>{const v=$run;return v&&typeof v.then==='function'?null:v})()", true, false, end)
                val n = ++count
                runs[n] = end
                inject(e, t, "(async()=>{try{__tell($n,await $run)}catch(e){__tell($n,null,String(e))}})();0", false, false) { _, _ -> }
                this.main.postDelayed({ runs.remove(n)?.invoke(null, "The page went away") }, 60_000)
            }
            "insertCSS", "removeCSS" -> {
                val t = tab(s, o!!.getJSONObject("target").getLong("tabId"))
                val target = o.getJSONObject("target")
                style(e, t, o.text("css") ?: files(e, o.optJSONArray("files").texts()), m == "insertCSS",
                    target.optJSONArray("frameIds")?.let { l -> List(l.length()) { l.getLong(it) }.toSet() } ?: FIRST, target.optBoolean("allFrames"))
                done(Unit)
            }
            "getRegisteredContentScripts" -> {
                val ids = o?.optJSONArray("ids")?.texts()
                done(JSONArray(e.state.optJSONArray("registered").objects().filter { ids == null || it.optString("id") in ids }))
            }
            else -> {
                val now = LinkedHashMap<String, JSONObject>()
                e.state.optJSONArray("registered").objects().forEach { now[it.getString("id")] = it }
                when (m) {
                    "registerContentScripts" -> a.getJSONArray(0).objects().forEach { if (it.getString("id") in now) refuse("Duplicate script ID '${it.getString("id")}'"); now[it.getString("id")] = it }
                    "updateContentScripts" -> a.getJSONArray(0).objects().forEach { n -> val old = now[n.getString("id")] ?: refuse("Nonexistent script ID '${n.getString("id")}'"); n.keys().forEach { old.put(it, n.get(it)) } }
                    "unregisterContentScripts" -> o?.optJSONArray("ids")?.texts()?.forEach(now::remove) ?: now.clear()
                    else -> refuse("scripting.$m isn't supported")
                }
                // Only where the extension may go.
                now.values.forEach { r -> r.put("matches", JSONArray(r.optJSONArray("matches").texts().filter { p -> e.hosts.any { Match(it).covers(Match(p)) } })) }
                e.save { put("registered", JSONArray(now.values)) }
                redress()
                done(Unit)
            }
        }
    }

    // The button

    fun look(e: Extension, t: Tab?): Look {
        val any = e.looks[0L] ?: Look()
        val own = e.looks[t?.id ?: -1L] ?: Look()
        return Look(own.title ?: any.title ?: e.action?.text("default_title") ?: e.name, own.popup ?: any.popup ?: e.action?.text("default_popup").orEmpty(), own.badge ?: any.badge.orEmpty(),
            own.badgeColor ?: any.badgeColor ?: 0xFF12808C.toInt(), own.badgeText ?: any.badgeText ?: -1, own.icon ?: any.icon ?: e.icon, own.enabled ?: any.enabled ?: true)
    }

    /** The user presses the button of an extension. */
    fun press(e: Extension) {
        val t = b.active ?: return
        if ("activeTab" in e.permissions) grants[e.id] = t.id to Address.host(t.url)
        val look = look(e, t)
        val k = kept(e, home(t))
        if (e.state.optBoolean("panel_first") && panelPath(e) != null) openPopup(k, panelPath(e)!!)
        else if (!look.popup.isNullOrEmpty()) openPopup(k, look.popup)
        else if ("action.onClicked" in e.state.optJSONArray("wakes").texts()) { b.sheet = null; fire(k, "action.onClicked", describe(t, e)) }
        else if (panelPath(e) != null) openPopup(k, panelPath(e)!!)
        else if (e.options.isNotEmpty()) openOptions(e)
        else b.say("${e.name} works by itself")
    }

    private fun openPopup(k: Kept, path: String) {
        closePopup()
        b.sheet = null
        val h = own(k, "POPUP")
        val view = WebView.createEmpty(activity)
        view.page = h.core
        // A list that could scroll is around it, but the page gets all touches.
        val frame = object : FrameLayout(activity) {
            override fun dispatchTouchEvent(e: MotionEvent): Boolean { parent?.requestDisallowInterceptTouchEvent(true); return super.dispatchTouchEvent(e) }
        }
        frame.addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        popup = Popup(k.ext, h, view, frame)
        h.core.loadUrl(if (Extension.isPage(path)) path else k.ext.url(path))
    }

    fun closePopup() {
        val p = popup ?: return
        popup = null
        (p.frame.parent as? android.view.ViewGroup)?.removeView(p.frame)
        forget(p.holder.core)
        p.view.page = null
        p.view.destroy()
        p.holder.core.destroy()
    }

    fun openOptions(e: Extension) {
        if (e.options.isEmpty()) return
        closePopup()
        b.sheet = null
        b.grid = false
        val url = e.url(e.options)
        b.tabs.firstOrNull { it.url == url && !it.private }?.let(b::select) ?: b.newTab(url, private = false)
    }

    private fun action(s: Spot, m: String, a: JSONArray, done: (Any?) -> Unit) {
        val e = s.ext
        val o = a.optJSONObject(0) ?: JSONObject()
        val id = if (m == "enable" || m == "disable" || m == "isEnabled") (if (a.isNull(0)) 0L else a.optLong(0)) else o.optLong("tabId")
        fun put(change: (Look) -> Look) { e.looks[id] = change(e.looks[id] ?: Look()); done(Unit) }
        fun color(v: Any?) = when (v) { is JSONArray -> Color.argb(v.optInt(3, 255), v.optInt(0), v.optInt(1), v.optInt(2)); is String -> runCatching { Color.parseColor(if (v.length == 4) "#" + v.drop(1).map { "$it$it" }.joinToString("") else v) }.getOrNull(); else -> null }
        fun parts(c: Int?) = JSONArray(listOf(Color.red(c ?: 0), Color.green(c ?: 0), Color.blue(c ?: 0), 255))
        val now = look(e, b.tabs.firstOrNull { it.id == id })
        when (m) {
            "setTitle" -> put { it.copy(title = o.optString("title")) }
            "getTitle" -> done(now.title)
            "setPopup" -> put { it.copy(popup = o.optString("popup")) }
            "getPopup" -> done(now.popup?.let { if (it.isEmpty() || Extension.isPage(it)) it else e.url(it) })
            "setBadgeText" -> put { it.copy(badge = o.text("text").orEmpty()) }
            "getBadgeText" -> done(now.badge)
            "setBadgeBackgroundColor" -> put { it.copy(badgeColor = color(o.opt("color"))) }
            "getBadgeBackgroundColor" -> done(parts(now.badgeColor))
            "setBadgeTextColor" -> put { it.copy(badgeText = color(o.opt("color"))) }
            "getBadgeTextColor" -> done(parts(now.badgeText))
            "setIcon" -> {
                val path = o.optString("path")
                val icon = if (path.startsWith("data:")) runCatching { Base64.decode(path.substringAfter(','), Base64.DEFAULT).let { BitmapFactory.decodeByteArray(it, 0, it.size) } }.getOrNull()
                else e.file(Uri.parse(path).path.orEmpty())?.let { BitmapFactory.decodeFile(it.path) }
                put { it.copy(icon = icon) }
            }
            "enable" -> put { it.copy(enabled = true) }
            "disable" -> put { it.copy(enabled = false) }
            "isEnabled" -> done(now.enabled)
            "openPopup" -> { if (now.popup.isNullOrEmpty()) refuse("There's no popup") else openPopup(s.kept, now.popup); done(Unit) }
            "getUserSettings" -> done(json("isOnToolbar" to false))
            else -> refuse("action.$m isn't supported")
        }
    }

    private fun panelPath(e: Extension) = (e.state.text("panel") ?: e.manifest.optJSONObject("side_panel")?.text("default_path") ?: e.manifest.optJSONObject("sidebar_action")?.text("default_panel"))?.ifEmpty { null }

    private fun panel(e: Extension, m: String, a: JSONArray, done: (Any?) -> Unit) {
        val o = a.optJSONObject(0) ?: JSONObject()
        when (m) {
            "open" -> { panelPath(e)?.let { openPopup(kept(e, b.active?.let(::home) ?: "Default"), it) }; done(Unit) }
            "setOptions" -> { if (o.has("path")) e.save { put("panel", o.getString("path")) }; done(Unit) }
            "getOptions" -> done(json("path" to panelPath(e), "enabled" to true))
            "setPanelBehavior" -> { e.save { put("panel_first", o.optBoolean("openPanelOnActionClick")) }; done(Unit) }
            "getPanelBehavior" -> done(json("openPanelOnActionClick" to e.state.optBoolean("panel_first")))
        }
    }

    // Permissions

    private fun permissions(e: Extension, m: String, a: JSONArray, done: (Any?) -> Unit) {
        val o = a.optJSONObject(0) ?: JSONObject()
        val names = o.optJSONArray("permissions").texts()
        val hosts = o.optJSONArray("origins").texts()
        fun covered(h: String) = e.hosts.any { Match(it).covers(Match(h)) }
        when (m) {
            "getAll" -> done(json("permissions" to JSONArray(e.permissions), "origins" to JSONArray(e.hosts)))
            "contains" -> done(names.all { it in e.permissions } && hosts.all(::covered))
            "request" -> {
                val newNames = names.filter { it !in e.permissions }
                val newHosts = hosts.filter { !covered(it) }
                if (newNames.any { it !in e.optional.first } || newHosts.any { h -> e.optional.second.none { Match(it).covers(Match(h)) } }) refuse("Only permissions specified in the manifest may be requested.")
                val give = {
                    e.save {
                        put("permissions", JSONArray(optJSONArray("permissions").texts() + newNames))
                        put("hosts", JSONArray(optJSONArray("hosts").texts() + newHosts))
                    }
                    redress()
                    stores.values.filter { it.ext === e }.toList().forEach { fire(it, "permissions.onAdded", json("permissions" to JSONArray(newNames), "origins" to JSONArray(newHosts))) }
                    done(true)
                }
                val warnings = Installer.warnings(newNames.toSet(), newHosts)
                if (warnings.isEmpty()) give()
                else b.question = Question("${e.name} wants more access", warnings.joinToString("\n") { "• $it" }, "Allow", "Don't allow", { done(false) }) { give() }
            }
            "remove" -> {
                e.save {
                    put("permissions", JSONArray(optJSONArray("permissions").texts() - names.toSet()))
                    put("hosts", JSONArray(optJSONArray("hosts").texts() - hosts.toSet()))
                }
                redress()
                stores.values.filter { it.ext === e }.toList().forEach { fire(it, "permissions.onRemoved", json("permissions" to JSONArray(names), "origins" to JSONArray(hosts))) }
                done(true)
            }
        }
    }

    // Alarms

    private fun alarm(k: Kept, name: String): JSONObject? = k.area("alarms")[name]?.let(::JSONObject)

    private fun set(k: Kept, o: JSONObject) {
        val name = o.getString("name")
        k.alarms.remove(name)?.let(main::removeCallbacks)
        k.area("alarms")[name] = o.toString()
        k.touch("alarms")
        val ring = Runnable {
            k.alarms.remove(name)
            val period = o.optDouble("periodInMinutes", 0.0)
            if (period > 0) set(k, json("name" to name, "scheduledTime" to System.currentTimeMillis() + (period * 60_000).toLong(), "periodInMinutes" to period))
            else { k.area("alarms").remove(name); k.touch("alarms") }
            fire(k, "alarms.onAlarm", o)
        }
        k.alarms[name] = ring
        main.postDelayed(ring, (o.getLong("scheduledTime") - System.currentTimeMillis()).coerceAtLeast(1000))
    }

    private fun restoreAlarms(k: Kept) = k.area("alarms").values.toList().forEach { set(k, JSONObject(it)) }

    private fun alarms(k: Kept, m: String, a: JSONArray, done: (Any?) -> Unit) {
        val drop = { n: String -> k.alarms.remove(n)?.let(main::removeCallbacks); (k.area("alarms").remove(n) != null).also { k.touch("alarms") } }
        when (m) {
            "create" -> {
                val o = a.getJSONObject(1)
                val period = o.optDouble("periodInMinutes", 0.0).let { if (it > 0) it.coerceAtLeast(0.5) else 0.0 }
                val at = if (o.has("when")) o.getDouble("when").toLong() else System.currentTimeMillis() + (o.optDouble("delayInMinutes", period).coerceAtLeast(0.5) * 60_000).toLong()
                set(k, json("name" to a.getString(0), "scheduledTime" to at, "periodInMinutes" to period.takeIf { it > 0 }))
                done(Unit)
            }
            "get" -> done(alarm(k, if (a.isNull(0)) "" else a.getString(0)) ?: Unit)
            "getAll" -> done(JSONArray(k.area("alarms").values.map(::JSONObject)))
            "clear" -> done(drop(if (a.isNull(0)) "" else a.getString(0)))
            "clearAll" -> done(k.area("alarms").keys.toList().map(drop).any { it })
        }
    }

    // Entries in menus

    private fun menus(k: Kept, m: String, a: JSONArray) {
        when (m) {
            "create" -> a.getJSONObject(0).let { k.menus[it.get("id").toString()] = it }
            "update" -> { val old = k.menus[a.get(0).toString()] ?: refuse("Cannot find menu item with id ${a.get(0)}"); a.getJSONObject(1).let { n -> n.keys().forEach { old.put(it, n.get(it)) } } }
            "remove" -> { val id = a.get(0).toString(); k.menus.remove(id); k.menus.values.removeAll { it.opt("parentId")?.toString() == id } }
            "removeAll" -> k.menus.clear()
        }
        k.area("menus")["all"] = JSONArray(k.menus.values).toString()
        k.touch("menus")
    }

    /** What the extensions add to the menu of a link or an image, or of the whole page for null: name and what it does. */
    fun entries(p: Pressed?): List<Triple<Extension, String, () -> Unit>> {
        val t = b.active ?: return emptyList()
        val kinds = if (p == null) setOf("page", "all") else setOfNotNull("all", if (p.link != null) "link" else null, if (p.image != null) "image" else null)
        return on.filter { !t.private || it.private }.flatMap { e ->
            val k = kept(e, home(t))
            k.menus.values.filter { o ->
                o.optString("type", "normal") != "separator" && o.optBoolean("visible", true) && o.optBoolean("enabled", true) && k.menus.values.none { it.opt("parentId")?.toString() == o.getString("id") } &&
                    (o.optJSONArray("contexts")?.texts() ?: listOf("page")).any { it in kinds } && (o.optJSONArray("documentUrlPatterns")?.texts()?.anyMatches(t.url) ?: true) &&
                    (p == null || o.optJSONArray("targetUrlPatterns")?.texts()?.anyMatches(p.link ?: p.image.orEmpty()) ?: true)
            }.map { o ->
                Triple(e, o.optString("title").replace("%s", "").replace("&", "").trim()) {
                    if ("activeTab" in e.permissions) grants[e.id] = t.id to Address.host(t.url)
                    val info = json("menuItemId" to o.get("id"), "parentMenuItemId" to o.opt("parentId"), "pageUrl" to t.url, "linkUrl" to p?.link, "srcUrl" to p?.image, "mediaType" to if (p?.image != null) "image" else null, "editable" to false, "frameId" to 0)
                    fire(k, "contextMenus.onClicked", info, describe(t, e))
                }
            }
        }
    }

    // Cookies

    private fun cookies(s: Spot, m: String, a: JSONArray, done: (Any?) -> Unit) {
        val e = s.ext
        val engine = s.holder.core.engine
        val o = a.optJSONObject(0) ?: JSONObject()
        fun allowed(url: String) { if (!e.reaches(url)) refuse("No host permissions for cookies at url: \"$url\".") }
        fun read(text: String) = text.lines().map { it.split('\t') }.filter { it.size >= 8 }.map { c ->
            json("name" to c[0], "value" to c[1], "domain" to c[2], "hostOnly" to !c[2].startsWith("."), "path" to c[3], "session" to (c[4] == "0"), "expirationDate" to c[4].toLong().takeIf { it > 0 },
                "secure" to (c[5] == "1"), "httpOnly" to (c[6] == "1"), "sameSite" to when (c[7]) { "1" -> "lax"; "2" -> "strict"; else -> "no_restriction" }, "storeId" to "0")
        }
        when (m) {
            "getAllCookieStores" -> done(JSONArray().put(json("id" to "0", "tabIds" to JSONArray(mine(s).map { it.id }))))
            "get" -> { allowed(o.getString("url")); engine.listCookies(o.getString("url")) { r -> done(read(r).firstOrNull { it.getString("name") == o.getString("name") }) } }
            "getAll" -> {
                val url = o.text("url")
                engine.listCookies(url) { r ->
                    done(JSONArray(read(r).filter { c ->
                        val d = c.getString("domain").trimStart('.')
                        e.reaches("https://$d/") && (o.text("name")?.let { it == c.getString("name") } ?: true) && (o.text("domain")?.trimStart('.')?.let { d == it || d.endsWith(".$it") } ?: true) &&
                            (o.text("path")?.let { it == c.getString("path") } ?: true) && (!o.has("secure") || o.getBoolean("secure") == c.getBoolean("secure")) && (!o.has("session") || o.getBoolean("session") == c.getBoolean("session"))
                    }))
                }
            }
            "set" -> {
                val url = o.getString("url")
                allowed(url)
                if (listOf("name", "value", "domain", "path").any { n -> o.optString(n).any { it == ';' || it < ' ' } }) refuse("Failed to parse or set cookie")
                val header = buildString {
                    append("${o.optString("name")}=${o.optString("value")}; Path=${o.optString("path", "/")}")
                    o.text("domain")?.let { append("; Domain=$it") }
                    if (o.has("expirationDate")) append("; Max-Age=${(o.getDouble("expirationDate") - System.currentTimeMillis() / 1000.0).toLong()}")
                    if (o.optBoolean("secure")) append("; Secure")
                    if (o.optBoolean("httpOnly")) append("; HttpOnly")
                    when (o.optString("sameSite")) { "lax" -> append("; SameSite=Lax"); "strict" -> append("; SameSite=Strict"); "no_restriction" -> append("; SameSite=None") }
                }
                engine.setCookie(url, header) { ok -> if (ok.isEmpty()) done(null) else engine.listCookies(url) { r -> done(read(r).firstOrNull { it.getString("name") == o.optString("name") }) } }
            }
            "remove" -> { allowed(o.getString("url")); engine.deleteCookie(o.getString("url"), o.getString("name")) { ok -> done(if (ok.isEmpty()) null else json("url" to o.getString("url"), "name" to o.getString("name"), "storeId" to "0")) } }
        }
    }

    // Notifications and downloads

    private val told = HashMap<String, String>()

    private fun notifications(k: Kept, m: String, a: JSONArray, done: (Any?) -> Unit) {
        val manager = activity.getSystemService(NotificationManager::class.java)
        when (m) {
            "create" -> {
                val o = a.getJSONObject(1)
                val id = if (a.isNull(0)) "n${++count}" else a.getString(0)
                val tag = "${k.ext.id}/${k.profile}/$id"
                manager.createNotificationChannel(NotificationChannel("extensions", "Extensions", NotificationManager.IMPORTANCE_DEFAULT))
                val open = Intent(activity, BrowserActivity::class.java).setAction(NOTIFICATION).putExtra("tag", tag)
                val icon = o.text("iconUrl")?.let { u -> if (u.startsWith("data:")) null else k.ext.file(Uri.parse(u).path.orEmpty()) }?.let { BitmapFactory.decodeFile(it.path) } ?: k.ext.icon
                activity.allow(listOf(android.Manifest.permission.POST_NOTIFICATIONS)) { ok ->
                    if (ok) {
                        told[tag] = id
                        manager.notify(tag, 7, Notification.Builder(activity, "extensions").setSmallIcon(R.drawable.ic_notify).setLargeIcon(icon).setContentTitle(o.optString("title")).setSubText(k.ext.name)
                            .setContentText(o.optString("message")).setStyle(Notification.BigTextStyle().bigText(o.optString("message"))).setAutoCancel(true)
                            .setContentIntent(PendingIntent.getActivity(activity, tag.hashCode(), open, PendingIntent.FLAG_IMMUTABLE)).build())
                    }
                    done(id)
                }
            }
            "clear" -> { val tag = "${k.ext.id}/${k.profile}/${a.getString(0)}"; manager.cancel(tag, 7); done(told.remove(tag) != null) }
            "getAll" -> done(JSONObject().also { o -> told.filterKeys { it.startsWith("${k.ext.id}/${k.profile}/") }.values.forEach { o.put(it, true) } })
        }
    }

    fun notified(tag: String) {
        val id = told.remove(tag) ?: return
        val (ext, profile) = tag.split('/')
        find(ext)?.takeIf { it.on }?.let { fire(kept(it, profile), "notifications.onClicked", id) }
    }

    private fun downloads(m: String, a: JSONArray, done: (Any?) -> Unit) {
        if (m == "search") return done(JSONArray())
        if (m != "download") return done(Unit)
        val o = a.getJSONObject(0)
        val url = o.getString("url")
        val name = (o.text("filename")?.substringAfterLast('/')?.ifEmpty { null } ?: android.webkit.URLUtil.guessFileName(url.take(2000), null, null)).replace(Regex("[\\\\:*?\"<>|\\x00-\\x1f]"), "_")
        val t = b.active ?: refuse("There's no tab")
        if (Address.isWeb(url)) b.download(url, t.page?.agent.orEmpty(), name, null, t)
        else if (url.startsWith("data:")) disk.execute {
            val saved = runCatching {
                val head = url.substringBefore(',')
                val body = url.substringAfter(',')
                val bytes = if (head.endsWith(";base64")) Base64.decode(body, Base64.DEFAULT) else Uri.decode(body).toByteArray()
                val folder = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                generateSequence(0) { it + 1 }.map { File(folder, if (it == 0) name else "${name.substringBeforeLast('.')} ($it).${name.substringAfterLast('.')}") }.first { !it.exists() }.writeBytes(bytes)
            }
            main.post { b.say(if (saved.isSuccess) "Saved $name" else "$name couldn't be saved") }
        } else refuse("Invalid URL")
        done(++count)
    }

    // Hidden pages

    private fun closeOffscreen(k: Kept) = holders.values.filter { it.kind == "OFFSCREEN" && it.only === k.ext && it.profile == k.profile }.toList().forEach { forget(it.core); it.core.destroy() }

    private fun offscreen(k: Kept, m: String, a: JSONArray, done: (Any?) -> Unit) {
        val has = holders.values.any { it.kind == "OFFSCREEN" && it.only === k.ext && it.profile == k.profile }
        when (m) {
            "hasDocument" -> done(has)
            "closeDocument" -> { if (!has) refuse("No current offscreen document."); closeOffscreen(k); done(Unit) }
            "createDocument" -> {
                if (has) refuse("Only a single offscreen document may be created.")
                val h = own(k, "OFFSCREEN")
                val url = a.getJSONObject(0).getString("url")
                h.core.loadUrl(if (Extension.isPage(url)) url else k.ext.url(url))
                // Its scripts have to listen before anyone writes to it.
                var tries = 0
                fun look() { if (++tries > 60 || spots.values.any { it.holder === h && it.events.isNotEmpty() }) done(Unit) else main.postDelayed(::look, 50) }
                look()
            }
        }
    }

    // Rules for what pages load

    private val compiling = HashMap<String, Runnable>()

    private fun sets(e: Extension) = e.manifest.optJSONObject("declarative_net_request")?.optJSONArray("rule_resources").objects()

    private fun enabled(e: Extension): List<String> = e.state.optJSONArray("rulesets")?.texts() ?: sets(e).filter { it.optBoolean("enabled") }.map { it.getString("id") }

    private fun dynamic(e: Extension) = File(e.home, "rules.json")

    private fun refilter(e: Extension) {
        compiling.remove(e.id)?.let(main::removeCallbacks)
        val r = Runnable { compiling.remove(e.id); filter(e); if (holders.keys.any { it is GuardedPage }) block(e) }
        compiling[e.id] = r
        main.postDelayed(r, 500)
    }

    /** Reads the rules that an extension has now, once it's called away from the main thread. */
    private fun source(e: Extension): () -> List<JSONObject> {
        val on = enabled(e)
        val session = stores.values.filter { it.ext === e }.flatMap { it.session.objects() }
        val off = e.state.optJSONObject("rules_off")?.toString()
        return {
            val gone = off?.let(::JSONObject)
            sets(e).filter { it.getString("id") in on }.flatMap { r ->
                val less = gone?.optJSONArray(r.getString("id"))?.let { a -> List(a.length()) { a.getInt(it) } }.orEmpty().toSet()
                runCatching { JSONArray(e.text(r.getString("path"))).objects().filter { it.optInt("id") !in less } }.getOrDefault(emptyList())
            } + runCatching { JSONArray(dynamic(e).readText()).objects() }.getOrDefault(emptyList()) + session
        }
    }

    /** Makes a filter of the rules that an extension has now. */
    private fun filter(e: Extension) {
        val on = enabled(e)
        val texts = sets(e).filter { it.getString("id") in on }.map { it.getString("path") }
        val session = stores.values.filter { it.ext === e }.flatMap { it.session.objects() }
        val off = e.state.optJSONObject("rules_off")
        val source = source(e)
        disk.execute {
            val own = runCatching { dynamic(e).readText() }.getOrDefault("[]")
            val use = { f: Long -> main.post { if (e.on && find(e.id) === e) { if (f == 0L) filters.remove(e.id) else filters[e.id] = f; b.tabs.forEach { (it.page as? KitPage)?.refilter() } } } }
            if (texts.isEmpty() && own.length < 3 && session.isEmpty()) { if (filters.containsKey(e.id)) use(0L); return@execute }
            val name = "dnr-${e.id}-" + listOf(e.version, e.state.optString("code"), texts, own, session.map { it.toString() }, off?.toString(), Rules.FORM).hashCode().toUInt()
            val folder = File(activity.filesDir, "filters").apply { mkdirs() }
            fun make(rules: String, failed: () -> Unit): Boolean = main.post {
                WebKitWebView.makeContentFilter(folder.path, name, rules) { made ->
                    val f = made.toLongOrNull() ?: 0L
                    if (f == 0L) return@makeContentFilter failed()
                    use(f)
                    folder.listFiles()?.filter { "dnr-${e.id}-" in it.name && name !in it.name }?.forEach { it.delete() }
                }
            }
            fun all(regex: Boolean): Unit = disk.execute {
                val rules = Rules.convert(source(), regex)
                if (rules == "[]") use(0L) else make(rules) { if (regex) all(false) else { Log.w(TAG, "The rules of ${e.name} can't be used"); use(0L) } }
            }
            // An earlier start left it made, which an empty text finds.
            if (e.state.optString("filter") == name) make("[]!") { all(true) } else { main.post { e.save { put("filter", name) } }; all(true) }
        }
    }

    private fun rules(k: Kept, m: String, a: JSONArray, done: (Any?) -> Unit) {
        val e = k.ext
        val o = a.optJSONObject(0) ?: JSONObject()
        fun change(now: JSONArray): JSONArray {
            val drop = o.optJSONArray("removeRuleIds")?.let { l -> List(l.length()) { l.getInt(it) } }.orEmpty().toSet()
            val rest = now.objects().filter { it.getInt("id") !in drop }
            val ids = rest.map { it.getInt("id") }.toHashSet()
            val add = o.optJSONArray("addRules").objects()
            add.forEach { if (!ids.add(it.getInt("id"))) refuse("Rule with id ${it.getInt("id")} does not have a unique ID.") }
            return JSONArray(rest + add)
        }
        fun some(l: JSONArray) = o.optJSONArray("ruleIds")?.let { w -> val ids = List(w.length()) { w.getInt(it) }; JSONArray(l.objects().filter { it.getInt("id") in ids }) } ?: l
        fun kept() = runCatching { JSONArray(dynamic(e).readText()) }.getOrDefault(JSONArray())
        when (m) {
            "getEnabledRulesets" -> done(JSONArray(enabled(e)))
            "updateEnabledRulesets" -> {
                val next = (enabled(e) - o.optJSONArray("disableRulesetIds").texts().toSet() + o.optJSONArray("enableRulesetIds").texts()).distinct()
                if (next.any { n -> sets(e).none { it.getString("id") == n } }) refuse("Invalid ruleset id.")
                e.save { put("rulesets", JSONArray(next)) }
                refilter(e)
                done(Unit)
            }
            "getDynamicRules" -> done(some(kept()))
            "updateDynamicRules" -> { dynamic(e).writeText(change(kept()).toString()); refilter(e); done(Unit) }
            "getSessionRules" -> done(some(k.session))
            "updateSessionRules" -> { k.session = change(k.session); refilter(e); done(Unit) }
            "getAvailableStaticRuleCount" -> done(150_000)
            "isRegexSupported" -> done(if (Rules.regex(o.optString("regex")) != null) json("isSupported" to true) else json("isSupported" to false, "reason" to "syntaxError"))
            "updateStaticRules" -> {
                val id = o.getString("rulesetId")
                val off = e.state.optJSONObject("rules_off") ?: JSONObject()
                fun ints(n: String) = o.optJSONArray(n)?.let { l -> List(l.length()) { l.getInt(it) } }.orEmpty().toSet()
                off.put(id, JSONArray(off.optJSONArray(id)?.let { l -> List(l.length()) { l.getInt(it) } }.orEmpty().toSet() + ints("disableRuleIds") - ints("enableRuleIds")))
                e.save { put("rules_off", off) }
                refilter(e)
                done(Unit)
            }
            "getDisabledRuleIds" -> done(e.state.optJSONObject("rules_off")?.optJSONArray(o.getString("rulesetId")) ?: JSONArray())
        }
    }

    companion object {
        private const val TAG = "PenguinExtensions"
        const val NOTIFICATION = "com.penguin.browser.EXTENSION_NOTIFICATION"
        private const val TICK = 15_000L
        private const val IDLE = 60_000L
        private const val NOBODY = "Could not establish connection. Receiving end does not exist."
        private const val API = "_penguin_api.js"
        private const val WORKER = "_penguin_worker.js"
        private const val WORKER_PAGE = "_penguin_background.html"
        private const val WORKER_START = "_penguin_background.js"
        private const val SCRIPTS = "_generated_background_page.html"
        private val NONE = emptyArray<String>()
        private val ANYWHERE = setOf("*")
        private val FIRST = setOf(0L)
        private val OPEN = mapOf("Access-Control-Allow-Origin" to "*")

        /** Where extensions come from is out of their reach. */
        private val CLOSED = arrayOf("https://chromewebstore.google.com/*", "https://chrome.google.com/webstore/*", "https://addons.mozilla.org/*")

        /** Whether a script is on a page of the web that extensions may change. */
        private val OUTSIDE = "/^https?:/.test(location.protocol)&&!/^[a-p]{32}$/.test(location.hostname)&&!(${Match.test(CLOSED.toList())})"
        private val FOR_CONTENT = setOf("bye", "on", "answer", "framed", "port", "unport", "runtime.sendMessage", "runtime.connect", "extension.isAllowedIncognitoAccess")
        private val TYPES =
            mapOf("html" to "text/html", "htm" to "text/html", "js" to "text/javascript", "mjs" to "text/javascript", "css" to "text/css", "json" to "application/json", "map" to "application/json", "wasm" to "application/wasm",
                "svg" to "image/svg+xml", "png" to "image/png", "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "gif" to "image/gif", "webp" to "image/webp", "ico" to "image/x-icon", "txt" to "text/plain",
                "woff" to "font/woff", "woff2" to "font/woff2", "ttf" to "font/ttf", "otf" to "font/otf", "ftl" to "text/plain", "md" to "text/plain")
    }
}

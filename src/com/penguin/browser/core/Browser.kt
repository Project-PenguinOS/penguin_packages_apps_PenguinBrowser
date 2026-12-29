/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.penguin.browser.core

import android.Manifest
import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Icon
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.net.ConnectivityManager
import android.net.Uri
import android.os.CancellationSignal
import android.os.Environment
import android.os.SystemClock
import android.print.PrintAttributes
import android.print.PrintManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.KeyEvent
import android.webkit.URLUtil
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import com.penguin.browser.BrowserActivity
import com.penguin.browser.WebAppActivity
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONObject

@Stable
class Tab(val id: Long, val profile: String, val private: Boolean) {
    var group by mutableLongStateOf(0L)
    var url by mutableStateOf("")
    var title by mutableStateOf("")
    var progress by mutableFloatStateOf(0f)
    var loading by mutableStateOf(false)
    var canBack by mutableStateOf(false)
    var canForward by mutableStateOf(false)
    var icon by mutableStateOf<Bitmap?>(null)
    var thumb by mutableStateOf<Bitmap?>(null)
    var color by mutableStateOf<Int?>(null)
    var error by mutableStateOf<String?>(null)
    var warning by mutableStateOf<String?>(null)
    var readable by mutableStateOf(false)
    var reader by mutableStateOf<String?>(null)
    var pinned by mutableStateOf(false)
    /** Asks for the other kind of page than usual: see [Browser.desktop]. */
    var flipped by mutableStateOf(false)
    val blocked = mutableStateMapOf<String, Int>()
    /** Whether its pages are [GuardedPage]s. */
    var guarded by mutableStateOf(false)
    /** Whether the page asked for protected video that it could play as one. */
    var guardable by mutableStateOf(false)
    var page by mutableStateOf<Page?>(null)
    var used = System.currentTimeMillis()
    var parent: Tab? = null
    var kept: ByteArray? = null

    val start get() = url.isEmpty()
    val name get() = title.ifEmpty { if (start) "New tab" else Address.host(url) }
}

data class Group(val id: Long, val name: String, val profile: String)
data class Pressed(val link: String?, val title: String?, val image: String?, val at: Offset? = null)
data class Closed(val url: String, val title: String, val group: Long, val state: ByteArray?, val guarded: Boolean)

enum class Need(val text: String, val permission: String) {
    CAMERA("camera", Manifest.permission.CAMERA),
    MICROPHONE("microphone", Manifest.permission.RECORD_AUDIO),
    LOCATION("location", Manifest.permission.ACCESS_FINE_LOCATION),
}

/** Something the user has to answer: [yes] runs on agreement, [no] otherwise. */
class Question(val title: String, val text: String, val yesText: String, val noText: String = "Cancel", val no: () -> Unit = {}, val yes: () -> Unit)

enum class Sheet { MENU, SITE, SETTINGS, LIBRARY, PRIVACY, DOWNLOADS, PROFILES, SCRIPTS, WATCH, SHORTCUT, CUSTOMISE, START, HISTORY_BACK, HISTORY_FORWARD, BOOKMARK, CLEAR, EXTENSIONS, EXTENSION }

@Stable
class Browser(val activity: BrowserActivity) {
    val prefs = Prefs(activity)
    val store = Store(activity)
    val tabs = mutableStateListOf<Tab>()
    val groups = mutableStateListOf<Group>()
    val closed = mutableStateListOf<Closed>()
    val extensions = Extensions(this).also { Sites.extensions = it }
    var active by mutableStateOf<Tab?>(null)
    var group by mutableLongStateOf(0L)
    var unlocked by mutableStateOf(false)

    var grid by mutableStateOf(false)
    var editing by mutableStateOf(false)
    var sheet by mutableStateOf<Sheet?>(null)
    var pressed by mutableStateOf<Pressed?>(null)

    /** The tab of the strip whose menu is open, and where. */
    var menu by mutableStateOf<Pair<Tab, Offset>?>(null)

    /** Where the menu of the group is open. */
    var place by mutableStateOf<Offset?>(null)

    /** Whether the panel with groups and saved pages is out. */
    var shelf by mutableStateOf(false)
    var question by mutableStateOf<Question?>(null)
    var toast by mutableStateOf<String?>(null)
    var finding by mutableStateOf(false)
    var picking by mutableStateOf(false)
    var markup by mutableStateOf<Bitmap?>(null)
    var found by mutableStateOf(0 to 0)
    var compact by mutableStateOf(false)
    var hidden by mutableStateOf(false)
    var pull by mutableFloatStateOf(0f)
    var fullscreen by mutableStateOf(false)
    var listening by mutableStateOf<Tab?>(null)
    var speaking by mutableStateOf(false)
    var changes by mutableIntStateOf(0)

    /** Icons of sites seen before, by host. */
    val icons = mutableStateMapOf<String, Bitmap>()
    private val iconDir = File(activity.filesDir, "icons").apply { mkdirs() }

    fun keepIcon(host: String, icon: Bitmap) {
        if (icon.width < (icons[host]?.width ?: 1)) return
        icons[host] = icon
        disk.execute { File(iconDir, host).outputStream().use { icon.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }

    fun loadIcons() = disk.execute {
        iconDir.listFiles()?.sortedByDescending { it.lastModified() }?.forEachIndexed { i, f ->
            if (i >= 300) f.delete() else BitmapFactory.decodeFile(f.path)?.let { b -> activity.runOnUiThread { icons.putIfAbsent(f.name, b) } }
        }
    }

    /** Space a page leaves free under its end, in CSS pixels. */
    val room get() = if (wide) 0 else 84

    /** Whether the window has room for tabs and a toolbar along its top. */
    var wide by mutableStateOf(false)
        private set

    fun fit(c: Configuration) {
        val now = c.screenWidthDp >= 600 && c.screenHeightDp >= 480
        if (now == wide) return
        wide = now
        compact = false
        tabs.forEach { t -> t.page?.applySettings(t.url) }
    }

    /** What to call the site of an address. */
    fun site(url: String) = if (Extension.isPage(url)) extensions.find(Extension.idOf(url))?.name ?: "Extension" else Address.host(url)

    fun iconOf(t: Tab) = t.icon ?: if (Extension.isPage(t.url)) extensions.find(Extension.idOf(t.url))?.icon else icons[Address.host(t.url)]

    fun desktop(t: Tab) = prefs.site(Address.host(t.url)).desktop || (wide && prefs.desktop) != t.flipped

    /** Whether something is open that Escape puts away. */
    val busy get() = grid || sheet != null || editing || finding || picking || pressed != null || menu != null || place != null || shelf || question != null || extensions.popup != null || markup != null || fullscreen || active?.reader != null

    private val disk = Executors.newSingleThreadExecutor()
    private val dir = File(activity.filesDir, "tabs").apply { mkdirs() }
    private var nextId = System.currentTimeMillis()
    private var speech: TextToSpeech? = null
    private var lines = emptyList<String>()
    private var line = 0
    private var privateProfile = ""
    private val allowedHttp = HashSet<String>()

    val private get() = group == PRIVATE
    val profile get() = groups.firstOrNull { it.id == group }?.profile ?: "Default"
    val shown get() = tabs.filter { it.group == group }.sortedByDescending { it.pinned }

    fun io(work: Store.() -> Unit) = disk.execute { store.work(); activity.runOnUiThread { changes++ } }

    fun <T> load(work: Store.() -> T, done: (T) -> Unit) = disk.execute { val r = store.work(); activity.runOnUiThread { done(r) } }

    // Tabs

    fun newTab(url: String?, private: Boolean = this.private, from: Tab? = null, front: Boolean = true, into: Long? = null, quiet: Boolean = false): Tab {
        val g = into ?: if (private) PRIVATE else if (from != null && !from.private) from.group else if (this.private) defaultGroup("Default") else group
        if (private && privateProfile.isEmpty()) privateProfile = "private-${System.currentTimeMillis()}"
        val t = Tab(nextId++, if (private) privateProfile else groups.first { it.id == g }.profile, private)
        t.group = g
        t.parent = from
        val at = from?.let { tabs.indexOf(it) + 1 } ?: tabs.size
        tabs.add(at, t)
        extensions.created(t)
        if (front) select(t) else if (!quiet) say("Opened in the background")
        if (url != null) go(url, t)
        return t
    }

    fun select(t: Tab) {
        val fresh = active !== t
        active?.let { if (it !== t) capture(it) }
        if (finding) endFind()
        if (t.private) unlocked = true
        group = t.group
        active = t
        t.used = System.currentTimeMillis()
        compact = false
        if (!t.start) page(t)
        tabs.filter { it.page != null && it !== t && it !== listening }.sortedByDescending { it.used }.drop(LIVE).forEach(::sleep)
        if (fresh) extensions.selected(t)
    }

    fun close(t: Tab) {
        val list = shown
        val i = list.indexOf(t)
        if (!t.private && !t.start) {
            closed.add(0, Closed(t.url, t.name, t.group, state(t), t.guarded))
            while (closed.size > 20) closed.removeAt(closed.lastIndex)
        }
        if (listening === t) stopListening(t)
        t.page?.flushBlocked()
        val wasActive = active === t
        tabs.remove(t)
        drop(t)
        extensions.closed(t)
        File(dir, "${t.id}").delete()
        File(dir, "${t.id}.jpg").delete()
        if (t.private && tabs.none { it.private }) forgetPrivate()
        if (wasActive) {
            active = null
            val next = t.parent?.takeIf { it in tabs } ?: list.getOrNull(i + 1) ?: list.getOrNull(i - 1)
            if (next != null) select(next) else if (!t.private) newTab(null) else openGroup(defaultGroup("Default"))
        }
        save()
    }

    fun closeAll() = shown.filter { !it.pinned }.forEach(::close)

    fun reopen(c: Closed) {
        closed.remove(c)
        val t = newTab(null, private = false, into = groups.firstOrNull { it.id == c.group }?.id ?: defaultGroup("Default"))
        t.url = c.url
        t.title = c.title
        t.guarded = c.guarded
        val p = page(t)
        p.resume(c.state, c.url)
        grid = false
    }

    private fun make(t: Tab): Page = (if (t.guarded) GuardedPage(this, t) else KitPage(this, t)).also { t.page = it }

    fun page(t: Tab): Page {
        t.page?.let { return it }
        val p = make(t)
        val saved = File(dir, "${t.id}")
        if (!t.start && t.error == null) {
            val b = t.kept ?: if (saved.exists()) runCatching { saved.readBytes() }.getOrNull() else null
            t.kept = null
            p.resume(b, t.url)
        }
        return p
    }

    /** Lets go of a page whose process ended; [page] brings it back. */
    fun rest(t: Tab) {
        t.kept = state(t) ?: return
        drop(t)
    }

    private fun sleep(t: Tab) {
        if (t.private) return
        state(t)?.let { write(File(dir, "${t.id}"), it) }
        drop(t)
    }

    fun drop(t: Tab) {
        val p = t.page ?: return
        t.page = null
        (p.parent as? android.view.ViewGroup)?.removeView(p)
        p.destroy()
    }

    fun capture(t: Tab) {
        if (t.start) { t.thumb = null; return }
        val b = t.page?.takeIf { it.isAttachedToWindow }?.snapshot() ?: return
        t.thumb = b
        if (!t.private) disk.execute { File(dir, "${t.id}.jpg").outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 80, it) } }
    }

    fun openGrid() {
        active?.let(::capture)
        grid = true
    }

    fun step(by: Int): Tab? = shown.let { it.getOrNull(it.indexOf(active) + by) }

    fun move(t: Tab, to: Tab) {
        if (t === to || t.pinned != to.pinned) return
        val i = tabs.indexOf(to)
        tabs.remove(t)
        tabs.add(i, t)
    }

    fun arrange(bySite: Boolean) {
        val mine = shown
        tabs.removeAll(mine)
        tabs.addAll(mine.sortedBy { if (bySite) Address.host(it.url) else it.name.lowercase() })
        save()
    }

    // Groups and profiles

    fun defaultGroup(profile: String): Long =
        (groups.firstOrNull { it.profile == profile } ?: Group(nextId++, "Tabs", profile).also { groups.add(it) }).id

    fun addGroup(name: String): Long {
        val g = Group(nextId++, name.ifBlank { "Group" }, if (private) "Default" else profile)
        groups.add(g)
        return g.id
    }

    fun renameGroup(id: Long, name: String) {
        val i = groups.indexOfFirst { it.id == id }
        if (i >= 0 && name.isNotBlank()) groups[i] = groups[i].copy(name = name)
        save()
    }

    fun deleteGroup(id: Long) {
        val g = groups.first { it.id == id }
        tabs.filter { it.group == id }.forEach { t -> tabs.remove(t); drop(t) }
        groups.remove(g)
        active = null
        openGroup(defaultGroup(g.profile))
    }

    /** Moves to a group; the private one asks for the owner first. */
    fun openGroup(id: Long) {
        if (id == PRIVATE && !unlocked && prefs.lockPrivate && tabs.any { it.private }) {
            unlock { openGroup(id) }
            return
        }
        active?.let(::capture)
        group = id
        val t = shown.maxByOrNull { it.used }
        if (t != null) select(t) else { active = null; newTab(null, private = id == PRIVATE, into = id) }
    }

    /** The groups to go to from here, private tabs last. */
    val places get() = groups.filter { it.profile == if (private) "Default" else profile } + Group(PRIVATE, "Private", "")

    fun openProfile(p: Profile) = openGroup(defaultGroup(p.id))

    fun addProfile(name: String, color: Int) {
        val p = Profile("profile-${System.currentTimeMillis()}", name.ifBlank { "Profile" }, color)
        prefs.profiles += p
        openProfile(p)
    }

    fun deleteProfile(p: Profile) {
        tabs.filter { it.profile == p.id }.forEach { t -> tabs.remove(t); drop(t) }
        groups.removeAll { it.profile == p.id }
        prefs.profiles = prefs.profiles.filter { it.id != p.id }
        extensions.forgetProfile(p.id)
        wipe(p.id)
        io { clearHistory(0, p.id) }
        if (active !in tabs) { active = null; openGroup(defaultGroup("Default")) }
    }

    private fun wipe(name: String) {
        if (name.isNotEmpty()) Sites.wipe(activity, name)
    }

    private fun forgetPrivate() {
        wipe(privateProfile)
        privateProfile = ""
        unlocked = false
    }

    private fun unlock(then: () -> Unit) {
        val kinds = Authenticators.BIOMETRIC_WEAK or Authenticators.DEVICE_CREDENTIAL
        if (!activity.getSystemService(android.app.KeyguardManager::class.java).isDeviceSecure) {
            unlocked = true
            then()
            return
        }
        BiometricPrompt.Builder(activity).setTitle("Unlock private tabs").setAllowedAuthenticators(kinds).build()
            .authenticate(CancellationSignal(), activity.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult) {
                    unlocked = true
                    then()
                }
            })
    }

    /** Called when the app leaves the screen. */
    fun lock() {
        if (!prefs.lockPrivate || tabs.none { it.private }) return
        unlocked = false
        if (private) grid = true
    }

    fun unlockHere() = unlock { grid = false }

    // Going places

    fun warns(url: String) = prefs.httpWarning && Address.host(url) !in allowedHttp

    fun allowHttp(t: Tab) {
        val url = t.warning ?: return
        allowedHttp += Address.host(url)
        go(url, t)
    }

    fun go(text: String, t: Tab = active ?: newTab(null)) {
        val engine = prefs.engineFor(t.private)
        val url = Address.resolve(text, engine)
        if (url.startsWith(engine.query) && !text.startsWith("http") && !t.private && prefs.recentSearches)
            prefs.searches = listOf(text.trim()) + prefs.searches.filter { it != text.trim() }
        editing = false
        t.error = null
        if (url.startsWith("http://", true) && warns(url)) {
            t.warning = url
            return
        }
        t.warning = null
        val guarded = prefs.site(Address.host(url)).guarded
        if (guarded != t.guarded) { drop(t); t.guarded = guarded }
        t.guardable = false
        val fresh = t.page == null
        t.url = url
        val p = t.page ?: make(t)
        p.applySettings(url)
        p.loadUrl(url)
        if (fresh) File(dir, "${t.id}").delete()
    }

    private val passed = HashSet<String>()

    /** A page asked for protected video, [seen] with a player in it, or may ask later. Many ask only to tell browsers apart. */
    fun offerGuard(t: Tab, seen: Boolean) {
        val host = Address.host(t.url)
        fun List<String>.has() = any { host == it || host.endsWith(".$it") }
        if (host !in passed && !listOf("youtube.com").has() && (seen || PLAYERS.has())) t.guardable = true
    }

    fun passGuard(t: Tab) {
        passed += Address.host(t.url)
        t.guardable = false
    }

    fun askGuard(t: Tab) {
        val host = Address.host(t.url)
        question = Question("Play protected video?", "$host will open with Android's WebView, which can unlock it. You may have to sign in there again.", "Open") { guard(t, true) }
    }

    fun guard(t: Tab, on: Boolean) {
        val host = Address.host(t.url)
        prefs.setSite(host, prefs.site(host).copy(guarded = on), !t.private)
        go(t.url, t)
    }

    fun reload() {
        val t = active ?: return
        t.error = null
        val p = page(t)
        p.applySettings(t.url)
        if (p.url.isNullOrEmpty()) p.loadUrl(t.url) else p.reload()
    }

    fun back(): Boolean {
        val t = active ?: return false
        if (t.reader != null) { t.reader = null; return true }
        if (t.warning != null) { t.warning = null; return true }
        val p = t.page
        if (p != null && p.canGoBack()) { t.error = null; p.goBack(); return true }
        if (t.parent != null && t.parent in tabs) { close(t); return true }
        return false
    }

    fun forward() = active?.page?.goForward()

    fun scrolled(dy: Int, y: Int) {
        val tucks = if (wide) !prefs.aside && prefs.tuck.isNotEmpty() else prefs.layout == "compact" || hidden || prefs.tuck == Prefs.HIDE
        if (editing || finding || !tucks) { compact = false; return }
        // The page gets taller or shorter as the bar goes or comes, which moves it too.
        val now = SystemClock.uptimeMillis()
        if (wide && now - turned < 450) return
        val was = compact
        val d = activity.resources.displayMetrics.density
        if (y < 40 * d || dy < -6 * d) compact = false else if (dy > 3 * d && (!wide || y > 160 * d)) compact = true
        if (compact != was) turned = now
    }

    private var turned = 0L

    /** Whether the tabs are away, or go away by themselves. */
    val away get() = hidden || prefs.tuck.isNotEmpty()

    fun hideBar() {
        hidden = true
        compact = true
        hint()
    }

    fun tuck(how: String) {
        prefs.tuck = how
        hidden = false
        compact = false
        if (wide && prefs.aside && how == Prefs.HIDE) hint()
    }

    private fun hint() =
        say(if (!wide) "Scroll up to bring the bar back" else if (prefs.aside) "Tap the arrow at the left edge to see the tabs" else "Tap the arrow at the top to bring the bar back")

    /** Shortcuts of a keyboard. */
    fun key(e: KeyEvent): Boolean {
        val t = active ?: return false
        if (private && !unlocked && prefs.lockPrivate) return false
        val code = e.keyCode
        if (e.isAltPressed && !e.isCtrlPressed) {
            when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT -> back()
                KeyEvent.KEYCODE_DPAD_RIGHT -> forward()
                KeyEvent.KEYCODE_D -> { grid = false; editing = true }
                else -> return false
            }
            return true
        }
        if (code == KeyEvent.KEYCODE_F5) { reload(); return true }
        if (!e.isCtrlPressed || e.isAltPressed) return false
        when (code) {
            KeyEvent.KEYCODE_T -> if (e.isShiftPressed) closed.firstOrNull()?.takeIf { !private }?.let(::reopen) else { newTab(null); grid = false; editing = true }
            KeyEvent.KEYCODE_N -> { newTab(null, private = e.isShiftPressed || private); grid = false; editing = true }
            KeyEvent.KEYCODE_W -> close(t)
            KeyEvent.KEYCODE_L -> { grid = false; editing = true }
            KeyEvent.KEYCODE_R -> reload()
            KeyEvent.KEYCODE_F -> { if (t.start) return false; grid = false; finding = true }
            KeyEvent.KEYCODE_D -> { if (t.start) return false; sheet = Sheet.BOOKMARK }
            KeyEvent.KEYCODE_H -> sheet = Sheet.LIBRARY
            KeyEvent.KEYCODE_J -> sheet = Sheet.DOWNLOADS
            KeyEvent.KEYCODE_B ->
                when {
                    !wide -> return false
                    hidden -> { hidden = false; compact = false }
                    prefs.tuck == Prefs.HIDE && prefs.aside -> prefs.tuck = ""
                    prefs.tuck == Prefs.HIDE && compact -> compact = false
                    else -> hideBar()
                }
            KeyEvent.KEYCODE_P -> { if (t.start) return false; print() }
            KeyEvent.KEYCODE_TAB -> {
                val list = shown
                select(list[Math.floorMod(list.indexOf(t) + if (e.isShiftPressed) -1 else 1, list.size)])
                grid = false
            }
            in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_9 -> {
                (if (code == KeyEvent.KEYCODE_9) shown.lastOrNull() else shown.getOrNull(code - KeyEvent.KEYCODE_1))?.let(::select)
                grid = false
            }
            else -> return false
        }
        return true
    }

    fun toTop() {
        val p = active?.page ?: return
        p.evaluateJavascript("scrollTo({top:0,behavior:'smooth'})", null)
        compact = false
    }

    fun suggest(text: String): List<String> {
        val c = URL("https://suggestqueries.google.com/complete/search?client=firefox&q=" + Uri.encode(text)).openConnection() as HttpURLConnection
        c.connectTimeout = 2000
        c.readTimeout = 2000
        return try {
            JSONArray(c.inputStream.bufferedReader().readText()).getJSONArray(1).let { a -> List(minOf(a.length(), 5)) { a.getString(it) } }
        } finally {
            c.disconnect()
        }
    }

    // Reading and listening

    fun showReader(t: Tab) {
        val url = t.url
        t.page?.evaluateJavascript(Scripts.article) { raw ->
            val html = runCatching { Scripts.readerPage(Page.unquote(raw), Address.host(url)) }.getOrNull()
            if (t.url != url) return@evaluateJavascript
            if (html == null) say("There's no article on this page") else t.reader = html
        }
    }

    fun listen() {
        val t = active ?: return
        if (listening === t) {
            if (speaking) { speech?.stop(); speaking = false } else speak()
            return
        }
        t.page?.evaluateJavascript(Scripts.article) { raw ->
            lines = runCatching { Scripts.paragraphs(Page.unquote(raw)) }.getOrDefault(emptyList())
                .flatMap { it.chunked(TextToSpeech.getMaxSpeechInputLength() - 1) }
            line = 0
            if (lines.isEmpty()) { say("There's nothing to read out here"); return@evaluateJavascript }
            listening = t
            if (speech != null) speak()
            else speech = TextToSpeech(activity) { ok -> if (ok == TextToSpeech.SUCCESS) speak() else { listening = null; say("No voice is installed") } }
        }
    }

    private fun speak() {
        val s = speech ?: return
        speaking = true
        s.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String) { line = id.toInt() }
            override fun onDone(id: String) { if (id.toInt() == lines.lastIndex) activity.runOnUiThread { listening?.let(::stopListening) } }
            @Deprecated("Deprecated in Java") override fun onError(id: String) = activity.runOnUiThread { speaking = false }
        })
        for (i in line..lines.lastIndex) s.speak(lines[i], if (i == line) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, "$i")
    }

    fun stopListening(t: Tab) {
        if (listening !== t) return
        speech?.stop()
        speaking = false
        listening = null
    }

    // Tools

    fun find(text: String) { if (text.isEmpty()) { active?.page?.clearMatches(); found = 0 to 0 } else active?.page?.findAllAsync(text) }

    fun endFind() { active?.page?.clearMatches(); finding = false; found = 0 to 0 }

    fun startPicking() { active?.page?.evaluateJavascript(Scripts.PICK, null); picking = true }

    fun endPicking(keep: Boolean) {
        val t = active ?: return
        picking = false
        t.page?.evaluateJavascript(Scripts.PICK_DONE) { raw ->
            val a = runCatching { JSONArray(Page.unquote(raw)) }.getOrDefault(JSONArray())
            if (!keep) { if (a.length() > 0) t.page?.reload(); return@evaluateJavascript }
            val host = Address.host(t.url)
            val s = prefs.site(host)
            prefs.setSite(host, s.copy(hidden = (s.hidden + List(a.length()) { a.getString(it) }).distinct()), !t.private)
        }
    }

    fun showHidden() {
        val host = Address.host(active?.url ?: return)
        prefs.setSite(host, prefs.site(host).copy(hidden = emptyList()))
        reload()
    }

    fun translate() {
        val t = active ?: return
        val language = java.util.Locale.getDefault().language
        go("https://translate.google.com/translate?sl=auto&tl=$language&u=" + Uri.encode(t.url), t)
    }

    fun share(url: String = Address.clean(active?.url.orEmpty()), title: String? = active?.title) {
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url).putExtra(Intent.EXTRA_SUBJECT, title)
        activity.startActivity(Intent.createChooser(i, null))
    }

    fun copy(text: String) {
        val clip = ClipData.newPlainText("Link", text)
        if (private) clip.description.extras = android.os.PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        activity.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
    }

    fun pasted(): String? = activity.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString()?.trim()?.ifEmpty { null }

    fun print() {
        val p = active?.page ?: return
        val name = active!!.name.take(60)
        activity.getSystemService(PrintManager::class.java).print(name, p.printer(name), PrintAttributes.Builder().build())
    }

    fun draw() {
        val p = active?.page ?: return
        markup = p.frame?.copy(Bitmap.Config.ARGB_8888, true)
    }

    fun addReading(url: String, title: String) {
        val t = active
        say("Saved to the reading list")
        val file = File(activity.filesDir, "offline").apply { mkdirs() }.resolve("${url.hashCode().toUInt()}.mht")
        if (prefs.offline && t?.page != null && t.url == url)
            t.page!!.saveTo(file.path) { ok -> io { addReading(Entry(url, title, System.currentTimeMillis(), offline = file.path.takeIf { ok })) } }
        else io { addReading(Entry(url, title, System.currentTimeMillis())) }
    }

    fun openReading(e: Entry) {
        val file = e.offline?.let(::File)
        if (online() || file == null || !file.exists()) { go(e.url); return }
        val t = active ?: return
        t.url = e.url
        t.title = e.title
        t.error = null
        if (t.guarded) { drop(t); t.guarded = false }
        val p = (t.page ?: make(t)) as KitPage
        disk.execute {
            val saved = runCatching { file.readBytes() }.getOrNull()
            activity.runOnUiThread { if (saved != null) p.open(saved, file, e.url) }
        }
    }

    fun online() = activity.getSystemService(ConnectivityManager::class.java).activeNetwork != null

    fun addToHome(name: String, app: Boolean) {
        val t = active ?: return
        val open =
            if (app && !t.guarded) Intent(activity, WebAppActivity::class.java).setAction(Intent.ACTION_VIEW).setData(Uri.parse(t.url)).putExtra("name", name)
            else Intent(activity, BrowserActivity::class.java).setAction(Intent.ACTION_VIEW).setData(Uri.parse(t.url))
        val m = activity.getSystemService(ShortcutManager::class.java)
        if (!m.isRequestPinShortcutSupported) { say("This home screen doesn't take shortcuts"); return }
        m.requestPinShortcut(ShortcutInfo.Builder(activity, "${if (app) "app" else "link"}-${t.url.hashCode()}").setShortLabel(name).setIcon(Icon.createWithAdaptiveBitmap(tile(t, name))).setIntent(open).build(), null)
    }

    private fun tile(t: Tab, name: String): Bitmap {
        val b = Bitmap.createBitmap(324, 324, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val icon = t.icon
        c.drawColor(if (icon != null) -1 else 0xFF1C8C97.toInt())
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        if (icon != null) c.drawBitmap(icon, null, android.graphics.Rect(98, 98, 226, 226), paint)
        else {
            paint.color = -1
            paint.textSize = 130f
            paint.textAlign = Paint.Align.CENTER
            c.drawText(name.take(1).uppercase(), 162f, 208f, paint)
        }
        return b
    }

    // Downloads

    fun offerDownload(url: String, agent: String, disposition: String?, mime: String?, length: Long, t: Tab, called: String? = null) {
        if (!Address.isWeb(url)) { say("This kind of download isn't supported"); return }
        val name = called?.ifBlank { null } ?: URLUtil.guessFileName(url, disposition, mime)
        val size = if (length > 0) " (${android.text.format.Formatter.formatShortFileSize(activity, length)})" else ""
        question = Question("Download this file?", "$name$size from ${Address.host(url)}", "Download") { download(url, agent, name, mime, t) }
        if (t.page?.url.isNullOrEmpty() && t.parent != null) close(t)
    }

    /** A file that the page made itself, which only the engine can save. */
    fun offerMade(d: org.wpewebkit.wpeview.WPEDownload) {
        val name = d.suggestedFileName.replace('/', '_').ifBlank { "file" }
        question = Question("Download this file?", name, "Download", no = { d.cancel() }) {
            val folder = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val to = generateSequence(0) { it + 1 }.map { File(folder, if (it == 0) name else "${name.substringBeforeLast('.')} ($it).${name.substringAfterLast('.', "")}".trimEnd('.')) }.first { !it.exists() }
            d.start(to, object : org.wpewebkit.wpeview.WPEDownload.Listener {
                override fun onProgress(d: org.wpewebkit.wpeview.WPEDownload, received: Long, total: Long) {}
                override fun onFinished(d: org.wpewebkit.wpeview.WPEDownload) {
                    val type = d.mimeType.ifEmpty { "application/octet-stream" }
                    @Suppress("DEPRECATION")
                    activity.getSystemService(DownloadManager::class.java).addCompletedDownload(to.name, to.name, true, type, to.path, to.length(), true)
                }
                override fun onFailed(d: org.wpewebkit.wpeview.WPEDownload, code: Int, why: String) = say("The download didn't finish")
            })
            say("Downloading ${to.name}")
        }
    }

    fun download(url: String, agent: String, name: String, mime: String?, t: Tab) {
        val r =
            DownloadManager.Request(Uri.parse(url)).setTitle(name).setMimeType(mime).addRequestHeader("User-Agent", agent)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
        fun start(cookies: String) {
            if (cookies.isNotEmpty()) r.addRequestHeader("Cookie", cookies)
            activity.getSystemService(DownloadManager::class.java).enqueue(r)
            say("Downloading $name")
        }
        val p = t.page
        if (p != null) p.cookies(url, ::start) else start("")
    }

    // Questions

    fun ask(host: String, needs: List<Need>, private: Boolean, done: (Boolean) -> Unit) {
        fun setting(n: Need): String {
            val s = prefs.site(host)
            val own = when (n) { Need.CAMERA -> s.camera; Need.MICROPHONE -> s.microphone; Need.LOCATION -> s.location }
            val all = when (n) { Need.CAMERA -> prefs.camera; Need.MICROPHONE -> prefs.microphone; Need.LOCATION -> prefs.location }
            return own.ifEmpty { all }
        }
        fun remember(v: String) {
            var s = prefs.site(host)
            needs.forEach { s = when (it) { Need.CAMERA -> s.copy(camera = v); Need.MICROPHONE -> s.copy(microphone = v); Need.LOCATION -> s.copy(location = v) } }
            prefs.setSite(host, s, !private)
        }
        val now = needs.map(::setting)
        if (Prefs.DENY in now) { done(false); return }
        if (now.all { it == Prefs.ALLOW }) { activity.allow(needs.map { it.permission }, done); return }
        val what = needs.joinToString(" and ") { it.text }
        question = Question("Share your $what?", "$host wants to use your $what.", "Allow", "Don't allow", { remember(Prefs.DENY); done(false) }) {
            remember(Prefs.ALLOW)
            activity.allow(needs.map { it.permission }, done)
        }
    }

    fun askOpen(host: String, i: Intent, fallback: String?) {
        val app = activity.packageManager.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY)
        if (app == null || app.activityInfo.packageName == activity.packageName) {
            if (Address.isWeb(fallback)) go(fallback!!) else if (i.`package` == null) say("No app can open this link")
            return
        }
        question = Question("Open another app?", "$host wants to open ${app.loadLabel(activity.packageManager)}.", "Open") {
            runCatching { activity.startActivity(i) }.onFailure { say("The app couldn't be opened") }
        }
    }

    fun say(text: String) { toast = text }

    fun enterFullscreen() { fullscreen = true; activity.immersive(true) }

    fun leaveFullscreen() {
        if (!fullscreen) return
        fullscreen = false
        active?.page?.exitFullscreen()
        activity.immersive(false)
    }

    // Clearing, import and export

    fun clear(since: Long, everyone: Boolean) {
        io { clearHistory(since, if (everyone) null else profile) }
        prefs.searches = emptyList()
        prefs.clearPermissions()
        closed.clear()
        if (since == 0L) {
            icons.clear()
            disk.execute { iconDir.listFiles()?.forEach { it.delete() } }
        }
        (if (everyone) prefs.profiles.map { it.id } else listOf(profile)).forEach(::wipe)
        say("Cleared")
    }

    fun export(to: Uri) = load({ activity.contentResolver.openOutputStream(to)!!.use { Archive.export(this, prefs.profiles.map { p -> p.id }, it) } }) { say("Exported") }

    fun import(from: Uri) = disk.execute {
        val n = runCatching { activity.contentResolver.openInputStream(from)!!.use { Archive.import(store, it) } }.getOrDefault(0)
        activity.runOnUiThread { changes++; say(if (n > 0) "Imported $n items" else "Nothing to import in that file") }
    }

    // Keeping the session

    fun save() {
        val o =
            JSONObject().put("group", if (private) defaultGroup("Default") else group).put("active", active?.takeIf { !it.private }?.id ?: 0L)
                .put("groups", JSONArray(groups.map { JSONObject().put("id", it.id).put("name", it.name).put("profile", it.profile) }))
                .put("tabs", JSONArray(tabs.filter { !it.private }.map {
                    JSONObject().put("id", it.id).put("url", it.url).put("title", it.title).put("group", it.group)
                        .put("profile", it.profile).put("pinned", it.pinned).put("used", it.used).put("guarded", it.guarded)
                }))
        disk.execute {
            val f = File(activity.filesDir, "session.new")
            f.writeText(o.toString())
            f.renameTo(File(activity.filesDir, "session.json"))
        }
    }

    fun saveStates() {
        extensions.write()
        tabs.filter { !it.private && it.page != null }.forEach { t -> state(t)?.let { write(File(dir, "${t.id}"), it) } }
        save()
    }

    fun restore() {
        extensions.load()
        loadIcons()
        val o = runCatching { JSONObject(File(activity.filesDir, "session.json").readText()) }.getOrDefault(JSONObject())
        o.optJSONArray("groups")?.let { a -> repeat(a.length()) { a.getJSONObject(it).let { g -> groups.add(Group(g.getLong("id"), g.getString("name"), g.getString("profile"))) } } }
        val oldest = if (prefs.closeAfter > 0) System.currentTimeMillis() - prefs.closeAfter * 86_400_000L else 0L
        o.optJSONArray("tabs")?.let { a ->
            repeat(a.length()) {
                val j = a.getJSONObject(it)
                if (j.getBoolean("pinned") || j.getLong("used") >= oldest)
                    tabs.add(Tab(j.getLong("id"), j.getString("profile"), false).apply {
                        url = j.getString("url"); title = j.getString("title"); group = j.getLong("group"); pinned = j.getBoolean("pinned"); used = j.getLong("used"); guarded = j.optBoolean("guarded")
                    })
            }
        }
        group = groups.firstOrNull { it.id == o.optLong("group") }?.id ?: defaultGroup("Default")
        val t = tabs.firstOrNull { it.id == o.optLong("active") } ?: shown.maxByOrNull { it.used }
        if (t != null) select(t) else newTab(null, private = false)
        extensions.start()
        if (prefs.guardedLeft) { prefs.guardedLeft = false; GuardedPage.deleteLeftovers() }
        val all = tabs.toList()
        disk.execute {
            val keep = all.flatMap { listOf("${it.id}", "${it.id}.jpg") }.toSet()
            dir.listFiles()?.filter { it.name !in keep }?.forEach { it.delete() }
            all.forEach { x -> BitmapFactory.decodeFile(File(dir, "${x.id}.jpg").path)?.let { b -> activity.runOnUiThread { if (x.thumb == null) x.thumb = b } } }
        }
    }

    fun destroy() {
        speech?.shutdown()
        tabs.forEach(::drop)
        extensions.destroy()
        if (privateProfile.isNotEmpty()) wipe(privateProfile)
    }

    private fun state(t: Tab): ByteArray? = t.page?.saveState()

    private fun write(f: File, b: ByteArray) = disk.execute { f.writeBytes(b) }

    companion object {
        const val PRIVATE = -1L
        const val PULL = 96
        /** Services that play nothing without protection, and ask before they show a player. */
        private val PLAYERS = listOf("netflix.com", "primevideo.com", "disneyplus.com", "hotstar.com", "spotify.com", "tidal.com", "max.com", "hulu.com", "tv.apple.com", "music.apple.com")
        /** Each open page has a process of its own. */
        private const val LIVE = 3
    }
}

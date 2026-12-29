/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.penguin.browser.core

import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.concurrent.Executors
import java.util.zip.ZipInputStream
import org.json.JSONObject

/** Where an extension comes from. */
class Offer(val store: String, val key: String)

/** Fetches extensions from the stores or from a file, and keeps them up to date. */
@Stable
class Installer(private val b: Browser, private val x: Extensions) {
    private val work = Executors.newSingleThreadExecutor()

    /** What goes on now, in words, or null. */
    var busy by mutableStateOf<String?>(null)
        private set

    /** Extensions whose next version wants to do more, which only the user can allow. */
    val held = mutableStateListOf<String>()

    private class Trouble(text: String) : Exception(text)

    private class Fresh(val id: String, val folder: File, val manifest: JSONObject, val name: String, val from: Offer?)

    fun offered(url: String): Offer? {
        val uri = Uri.parse(url)
        val parts = uri.pathSegments
        return when (uri.host) {
            "chromewebstore.google.com", "chrome.google.com" -> parts.takeIf { "detail" in it }?.lastOrNull { ID.matches(it) }?.let { Offer(CHROME, it) }
            "addons.mozilla.org" -> parts.getOrNull(parts.indexOf("addon").takeIf { it >= 0 }?.plus(1) ?: 99)?.let { Offer(FIREFOX, it) }
            else -> null
        }
    }

    fun has(o: Offer) = x.all.firstOrNull { it.state.optString("store") == o.store && (it.state.optString("key") == o.key || it.state.optString("guid") == o.key) }

    fun install(o: Offer) = run("Getting the extension…") { unpack(fetch(o), o) }

    fun install(file: Uri) = run("Reading the file…") {
        val bytes = b.activity.contentResolver.openInputStream(file)!!.use { it.readNBytes(LARGEST + 1) }
        val name = b.activity.contentResolver.query(file, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        unpack(bytes, null, name.orEmpty())
    }

    private fun run(what: String, get: () -> Fresh) {
        if (busy != null) return
        busy = what
        work.execute {
            val r = runCatching(get)
            ui {
                busy = null
                r.onSuccess(::ask).onFailure { b.say(if (it is Trouble) it.message!! else if (it is IOException && !b.online()) "You're offline" else "This extension can't be read") ; android.util.Log.w("PenguinExtensions", "Install", it) }
            }
        }
    }

    private fun ui(what: () -> Unit) = b.activity.runOnUiThread { if (!b.activity.isDestroyed) what() }

    private fun ask(f: Fresh) {
        val old = x.find(f.id)
        val list = warnings(f.manifest)
        val names = f.manifest.optJSONArray("permissions").texts()
        val text = buildString {
            append(if (list.isEmpty()) "It asks for no special access." else "It can:\n" + list.joinToString("\n") { "• $it" })
            if ("webRequestBlocking" in names) append("\n\nIt filters what pages load in a way that this browser doesn't have, so that part of it won't work.")
            if (f.from == null) append("\n\nIt comes from a file, so no store has checked it.")
        }
        b.question = Question(if (old == null) "Add ${f.name}?" else "Update ${f.name}?", text, if (old == null) "Add" else "Update", no = { drop(f) }) {
            settle(f)
            b.say(if (old == null) "${f.name} was added" else "${f.name} is up to date")
        }
    }

    private fun drop(f: Fresh) = work.execute { f.folder.deleteRecursively() }

    /** Puts a fetched version in place of the one before. */
    private fun settle(f: Fresh) {
        val home = File(x.folder, f.id).apply { mkdirs() }
        val code = "code-${System.currentTimeMillis()}"
        val old = x.find(f.id)
        old?.let(x::quit)
        if (!f.folder.renameTo(File(home, code))) { b.say("${f.name} couldn't be saved"); old?.let { x.turn(it, it.on) }; return }
        val state = old?.state ?: JSONObject()
        state.put("code", code).put("agreed", org.json.JSONArray(warnings(f.manifest)))
        f.from?.let { state.put("store", it.store).put("key", it.key) }
        f.manifest.optString("penguin_guid").ifEmpty { null }?.let { state.put("guid", it) }
        File(home, "state.json").writeText(state.toString())
        held.remove(f.id)
        x.added(Extension(f.id, home), old?.version)
        work.execute { home.listFiles()?.filter { it.name.startsWith("code") && it.name != code }?.forEach { it.deleteRecursively() } }
    }

    // Updates

    /** Looks for new versions, once a day or when [asked]. */
    fun refresh(asked: Boolean) {
        val mark = File(x.folder, "looked")
        if (!asked && (System.currentTimeMillis() - mark.lastModified() < 86_400_000L || !b.online())) return
        val all = x.all.filter { it.state.has("store") }.map { Triple(it.id, it.version, Offer(it.state.getString("store"), it.state.getString("key"))) }
        if (all.isEmpty()) { if (asked) b.say("Nothing here comes from a store"); return }
        if (busy != null) return
        if (asked) busy = "Looking for updates…"
        work.execute {
            mark.writeText("")
            var n = 0
            var failed = false
            for ((id, version, from) in all) runCatching {
                if (!newer(latest(from), version)) return@runCatching
                val f = unpack(fetch(from), from)
                n++
                ui {
                    val e = x.find(f.id)
                    if (f.id != id || e == null || !newer(f.manifest.optString("version"), e.version)) drop(f)
                    else if ((warnings(f.manifest) - e.state.optJSONArray("agreed").texts().toSet()).isEmpty()) settle(f)
                    else if (asked) ask(f) else { drop(f); if (id !in held) held += id }
                }
            }.onFailure { failed = true; android.util.Log.w("PenguinExtensions", "Update of $id", it) }
            ui { if (asked) { busy = null; b.say(if (n > 0) "Found $n new ${if (n == 1) "version" else "versions"}" else if (failed) "Couldn't check for updates" else "All are up to date") } }
        }
    }

    private fun latest(o: Offer): String =
        if (o.store == FIREFOX) details(o.key).getJSONObject("current_version").getString("version")
        else Regex("<updatecheck[^>]*\\sversion=\"([0-9.]+)\"").find(String(get("$CHROME_UPDATES?response=updatecheck&prodversion=$CHROME_VERSION&acceptformat=crx3&x=id%3D${o.key}%26v%3D0%26uc")))?.groupValues?.get(1).orEmpty()

    private fun newer(a: String, than: String): Boolean {
        val x = a.split('.').map { it.toLongOrNull() ?: 0 }
        val y = than.split('.').map { it.toLongOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) { val d = (x.getOrElse(i) { 0 }).compareTo(y.getOrElse(i) { 0 }); if (d != 0) return d > 0 }
        return false
    }

    // Fetching

    private fun details(slug: String) = JSONObject(String(get("https://addons.mozilla.org/api/v5/addons/addon/${Uri.encode(slug)}/?app=android")))

    private fun fetch(o: Offer): ByteArray {
        if (o.store == CHROME) {
            val got = get("$CHROME_UPDATES?response=redirect&os=android&arch=arm64&prod=chromiumcrx&prodchannel=unknown&prodversion=$CHROME_VERSION&acceptformat=crx3&x=id%3D${o.key}%26installsource%3Dondemand%26uc")
            if (got.isEmpty()) throw Trouble("The store doesn't give this one out")
            return got
        }
        val d = details(o.key)
        if (d.optString("type") != "extension") throw Trouble("Only extensions can be added, not themes")
        val f = d.getJSONObject("current_version").getJSONObject("file")
        val bytes = get(f.getString("url"))
        if (f.getString("hash") != "sha256:" + sha(bytes).joinToString("") { "%02x".format(it) }) throw Trouble("The download is damaged. Try again.")
        return bytes
    }

    private fun get(from: String): ByteArray {
        var url = URL(from)
        repeat(6) {
            if (url.protocol != "https") throw Trouble("The store sent us to an unsafe address")
            val c = url.openConnection() as HttpURLConnection
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.instanceFollowRedirects = false
            try {
                val code = c.responseCode
                if (code in 300..399) { url = URL(url, c.getHeaderField("Location")); return@repeat }
                if (code == 204) return ByteArray(0)
                if (code != 200) throw Trouble(if (code == 404) "The store doesn't have this one" else "The store isn't answering ($code)")
                return c.inputStream.use { it.readNBytes(LARGEST + 1) }
            } finally {
                c.disconnect()
            }
        }
        throw Trouble("The store isn't answering")
    }

    // Reading packages

    private fun unpack(bytes: ByteArray, from: Offer?, name: String = ""): Fresh {
        if (bytes.size > LARGEST) throw Trouble("This extension is too large")
        val signed = if (String(bytes, 0, minOf(4, bytes.size), Charsets.ISO_8859_1) == "Cr24") signer(bytes) else null
        if (from?.store == CHROME && signed?.first != from.key) throw Trouble("The download isn't what the store promised")
        val folder = File(x.folder, ".new-${System.nanoTime()}").apply { mkdirs() }
        try {
            val root = folder.canonicalPath + "/"
            var files = 0
            var left = 400L * 1024 * 1024
            ZipInputStream(ByteArrayInputStream(bytes, signed?.second ?: 0, bytes.size - (signed?.second ?: 0))).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    val f = File(folder, e.name).canonicalFile
                    if (!f.path.startsWith(root)) { if (f.path + "/" == root) continue; throw Trouble("This extension isn't safe to open") }
                    if (e.isDirectory) { f.mkdirs(); continue }
                    if (++files > 30_000) throw Trouble("This extension is too large")
                    f.parentFile!!.mkdirs()
                    f.outputStream().use { out ->
                        val part = ByteArray(65536)
                        while (true) {
                            val n = zip.read(part)
                            if (n < 0) break
                            left -= n
                            if (left < 0) throw Trouble("This extension is too large")
                            out.write(part, 0, n)
                        }
                    }
                }
            }
            if (!File(folder, "manifest.json").isFile) throw Trouble("This isn't an extension")
            val m = Extension.localized(Extension.readManifest(folder), Extension.messages(folder))
            if (m.has("theme") || m.has("app")) throw Trouble("Only extensions can be added, not themes or apps")
            if (m.optInt("manifest_version") !in 2..3) throw Trouble("This extension is made for older browsers")
            val guid = (m.optJSONObject("browser_specific_settings") ?: m.optJSONObject("applications"))?.optJSONObject("gecko")?.optString("id").orEmpty()
            // Files name their own identity, so theirs is kept apart from that of the stores.
            val id =
                if (signed != null) signed.first
                else if (from != null) letters(sha("gecko:$guid:${from.key}".toByteArray()))
                else letters(sha(("file:" + guid.ifEmpty { m.optString("key").ifEmpty { m.optString("name") + name.replace(Regex("[-_ ]?[0-9.]+.*"), "") } }).toByteArray()))
            return Fresh(id, folder, m, m.optString("name").ifBlank { "Extension" }.take(60), from)
        } catch (e: Throwable) {
            folder.deleteRecursively()
            throw e
        }
    }

    private fun sha(b: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(b)

    private fun letters(hash: ByteArray) = hash.take(16).joinToString("") { val v = it.toInt() and 255; "${'a' + (v shr 4)}${'a' + (v and 15)}" }

    /** Checks the signature of a Chrome package. Gives the extension that it is for, and where its files start. */
    private fun signer(b: ByteArray): Pair<String, Int> {
        fun int(at: Int) = (0..3).sumOf { (b[at + it].toInt() and 255) shl (8 * it) }
        if (b.size < 16 || int(4) != 3) throw Trouble("This package is made for older browsers")
        val size = int(8)
        if (size < 0 || size > b.size - 12) throw Trouble("The download is damaged. Try again.")
        val head = fields(b.copyOfRange(12, 12 + size))
        val signed = head.firstOrNull { it.first == 10000 }?.second ?: throw Trouble("This package isn't signed")
        val id = fields(signed).firstOrNull { it.first == 1 }?.second ?: throw Trouble("This package isn't signed")
        val length = ByteArray(4) { (signed.size shr (8 * it)).toByte() }
        for ((n, proof) in head) {
            if (n != 2 && n != 3) continue
            val p = fields(proof)
            val key = p.firstOrNull { it.first == 1 }?.second ?: continue
            if (!sha(key).copyOf(16).contentEquals(id)) continue
            val (kind, how) = if (n == 2) "RSA" to "SHA256withRSA" else "EC" to "SHA256withECDSA"
            val s = Signature.getInstance(how)
            s.initVerify(KeyFactory.getInstance(kind).generatePublic(X509EncodedKeySpec(key)))
            s.update("CRX3 SignedData\u0000".toByteArray())
            s.update(length)
            s.update(signed)
            s.update(b, 12 + size, b.size - 12 - size)
            if (s.verify(p.first { it.first == 2 }.second)) return letters(id) to 12 + size
        }
        throw Trouble("The signature of this package is wrong")
    }

    /** The parts of a protocol buffer that hold bytes, by their numbers. */
    private fun fields(b: ByteArray): List<Pair<Int, ByteArray>> {
        var at = 0
        fun number(): Int {
            var v = 0L
            var shift = 0
            while (true) {
                val n = b[at++].toInt()
                v = v or ((n and 127).toLong() shl shift)
                if (n >= 0) return Math.toIntExact(v)
                shift += 7
                if (shift > 35) throw Trouble("The download is damaged. Try again.")
            }
        }
        val out = ArrayList<Pair<Int, ByteArray>>()
        while (at < b.size) {
            val tag = number()
            if (tag and 7 != 2) throw Trouble("The download is damaged. Try again.")
            val size = number()
            if (size < 0 || size > b.size - at) throw Trouble("The download is damaged. Try again.")
            out += tag ushr 3 to b.copyOfRange(at, at + size)
            at += size
        }
        return out
    }

    fun clean() = work.execute { x.folder.listFiles()?.filter { it.name.startsWith(".new-") || it.isDirectory && !File(it, "state.json").isFile }?.forEach { it.deleteRecursively() } }

    fun destroy() = work.shutdown()

    companion object {
        const val CHROME = "chrome"
        const val FIREFOX = "firefox"
        private const val CHROME_UPDATES = "https://clients2.google.com/service/update2/crx"
        private const val CHROME_VERSION = "150.0.0.0"
        private const val LARGEST = 120 * 1024 * 1024
        private val ID = Regex("[a-p]{32}")

        fun warnings(m: JSONObject): List<String> {
            val all = m.optJSONArray("permissions").texts() + m.optJSONArray("host_permissions").texts() + m.optJSONArray("content_scripts").objects().flatMap { it.optJSONArray("matches").texts() }
            return warnings(all.filterNot(Match::isPattern).toSet(), all.filter(Match::isPattern))
        }

        /** What it means for the user when an extension has these. */
        fun warnings(names: Set<String>, hosts: List<String>): List<String> = buildList {
            val sites = hosts.map(::Match).filter { it.forWebKit().isNotEmpty() }
            if (sites.any { it.everywhere }) add("Read and change everything on every site")
            else if (sites.isNotEmpty()) sites.map { it.site }.distinct().let { s -> add("Read and change everything on " + s.take(4).joinToString() + if (s.size > 4) " and ${s.size - 4} more" else "") }
            if (sites.none { it.everywhere } && names.any { it == "tabs" || it == "webNavigation" }) add("See which sites you visit")
            if ("cookies" in names) add("Read and change the cookies of those sites")
            if ("declarativeNetRequest" in names || "declarativeNetRequestWithHostAccess" in names) add("Block what pages load")
            if ("downloads" in names) add("Save files to your downloads")
            if ("notifications" in names) add("Show notifications")
        }
    }
}

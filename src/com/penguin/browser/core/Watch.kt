/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.penguin.browser.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.Html
import com.penguin.browser.BrowserActivity
import com.penguin.browser.R
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread
import org.json.JSONArray
import org.json.JSONObject

data class Watched(val url: String, val title: String, val word: String, val hours: Int, val seen: String = "", val at: Long = 0)

/** Looks at chosen pages now and then and tells when they change or start to mention a word. */
class Watch : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        thread {
            val now = System.currentTimeMillis()
            for (w in list(this)) {
                if (now - w.at < w.hours * 3_600_000L - 600_000L) continue
                val text = runCatching { read(w.url) }.getOrNull() ?: continue
                val state = if (w.word.isEmpty()) "${text.hashCode()}" else if (text.contains(w.word, true)) "yes" else "no"
                val tell = if (w.word.isEmpty()) w.seen.isNotEmpty() && w.seen != state else state == "yes" && w.seen != "yes"
                if (tell) notify(w)
                synchronized(LOCK) { save(this, list(this).map { if (it.url == w.url) it.copy(seen = state, at = now) else it }) }
            }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters) = true

    private fun notify(w: Watched) {
        val m = getSystemService(NotificationManager::class.java)
        m.createNotificationChannel(NotificationChannel("watch", "Pages you follow", NotificationManager.IMPORTANCE_DEFAULT))
        val open = Intent(this, BrowserActivity::class.java).setAction(Intent.ACTION_VIEW).setData(Uri.parse(w.url))
        m.notify(
            w.url.hashCode(),
            Notification.Builder(this, "watch").setSmallIcon(R.drawable.ic_notify).setContentTitle(w.title)
                .setContentText(if (w.word.isEmpty()) "This page has changed" else "This page now mentions “${w.word}”")
                .setContentIntent(PendingIntent.getActivity(this, w.url.hashCode(), open, PendingIntent.FLAG_IMMUTABLE)).setAutoCancel(true).build(),
        )
    }

    private fun read(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 15_000
        return try {
            val raw = String(c.inputStream.readNBytes(3 shl 20))
            val body = raw.replace(Regex("(?is)<(script|style|noscript|svg|head)\\b.*?</\\1>"), " ")
            Html.fromHtml(body, Html.FROM_HTML_MODE_LEGACY).toString().replace(Regex("\\s+"), " ")
        } finally {
            c.disconnect()
        }
    }

    companion object {
        private val LOCK = Any()

        fun list(context: Context): List<Watched> {
            val a = JSONArray(context.getSharedPreferences("watch", MODE_PRIVATE).getString("pages", "[]"))
            return List(a.length()) {
                a.getJSONObject(it).let { o -> Watched(o.getString("url"), o.getString("title"), o.getString("word"), o.getInt("hours"), o.getString("seen"), o.getLong("at")) }
            }
        }

        private fun save(context: Context, l: List<Watched>) {
            val a = JSONArray(l.map { JSONObject().put("url", it.url).put("title", it.title).put("word", it.word).put("hours", it.hours).put("seen", it.seen).put("at", it.at) })
            context.getSharedPreferences("watch", MODE_PRIVATE).edit().putString("pages", a.toString()).commit()
        }

        fun set(context: Context, url: String, w: Watched?) {
            val l = synchronized(LOCK) { (list(context).filter { it.url != url } + listOfNotNull(w)).also { save(context, it) } }
            val jobs = context.getSystemService(JobScheduler::class.java)
            if (l.isEmpty()) { jobs.cancel(1); return }
            jobs.schedule(
                JobInfo.Builder(1, ComponentName(context, Watch::class.java)).setPeriodic(l.minOf { it.hours } * 3_600_000L)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build()
            )
        }
    }
}

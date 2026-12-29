/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.penguin.browser.core

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

data class Entry(
    val url: String,
    val title: String,
    val time: Long,
    val folder: String = "",
    val offline: String? = null,
)

const val FAVOURITES = "Favourites"

/** Bookmarks, reading list, history and what was blocked. Call from a background thread. */
class Store(context: Context) : SQLiteOpenHelper(context, "browser.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE history(url TEXT NOT NULL, title TEXT NOT NULL, time INTEGER NOT NULL, " +
                "visits INTEGER NOT NULL, profile TEXT NOT NULL, PRIMARY KEY(url, profile))"
        )
        db.execSQL("CREATE INDEX history_time ON history(time)")
        db.execSQL("CREATE TABLE bookmarks(url TEXT PRIMARY KEY, title TEXT NOT NULL, time INTEGER NOT NULL, folder TEXT NOT NULL)")
        db.execSQL("CREATE TABLE reading(url TEXT PRIMARY KEY, title TEXT NOT NULL, time INTEGER NOT NULL, offline TEXT)")
        db.execSQL("CREATE TABLE trackers(host TEXT NOT NULL, site TEXT NOT NULL, day INTEGER NOT NULL, n INTEGER NOT NULL, PRIMARY KEY(host, site, day))")
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) = Unit

    fun visit(url: String, title: String, profile: String, time: Long = System.currentTimeMillis()) {
        writableDatabase.execSQL(
            "INSERT INTO history VALUES(?,?,?,1,?) ON CONFLICT(url, profile) DO UPDATE SET " +
                "title=excluded.title, time=max(time, excluded.time), visits=visits+1",
            arrayOf<Any>(url, title, time, profile),
        )
    }

    fun history(profile: String, like: String = "", limit: Int = 500) =
        query("SELECT url,title,time,'',NULL FROM history WHERE profile=? AND $MATCH ORDER BY time DESC LIMIT $limit", profile, any(like), any(like))

    fun suggest(profile: String, like: String) =
        query("SELECT url,title,time,'',NULL FROM history WHERE profile=? AND $MATCH ORDER BY visits DESC, time DESC LIMIT 4", profile, any(like), any(like))

    fun frequent(profile: String) =
        query("SELECT url,title,time,'',NULL FROM history WHERE profile=? AND visits>2 ORDER BY visits DESC LIMIT 8", profile)

    fun forget(url: String) = writableDatabase.delete("history", "url=?", arrayOf(url))

    fun clearHistory(since: Long, profile: String?) {
        if (profile == null) writableDatabase.delete("history", "time>=?", arrayOf("$since"))
        else writableDatabase.delete("history", "time>=? AND profile=?", arrayOf("$since", profile))
    }

    fun bookmarks(like: String = "") =
        query("SELECT url,title,time,folder,NULL FROM bookmarks WHERE $MATCH ORDER BY folder, time", any(like), any(like))

    fun addBookmark(e: Entry) {
        val v = ContentValues()
        v.put("url", e.url)
        v.put("title", e.title)
        v.put("time", e.time)
        v.put("folder", e.folder)
        writableDatabase.insertWithOnConflict("bookmarks", null, v, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun removeBookmark(url: String) = writableDatabase.delete("bookmarks", "url=?", arrayOf(url))

    fun reading() = query("SELECT url,title,time,'',offline FROM reading ORDER BY time DESC")

    fun addReading(e: Entry) {
        val v = ContentValues()
        v.put("url", e.url)
        v.put("title", e.title)
        v.put("time", e.time)
        v.put("offline", e.offline)
        writableDatabase.insertWithOnConflict("reading", null, v, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun removeReading(url: String) = writableDatabase.delete("reading", "url=?", arrayOf(url))

    fun blocked(host: String, site: String, n: Int) {
        writableDatabase.execSQL(
            "INSERT INTO trackers VALUES(?,?,?,?) ON CONFLICT(host, site, day) DO UPDATE SET n=n+excluded.n",
            arrayOf<Any>(host, site, System.currentTimeMillis() / DAY, n),
        )
    }

    /** Each tracker of the last 30 days with how often it was stopped and on how many sites. */
    fun report(): List<Triple<String, Int, Int>> {
        val day = System.currentTimeMillis() / DAY - 30
        writableDatabase.delete("trackers", "day<?", arrayOf("$day"))
        return readableDatabase
            .rawQuery("SELECT host, sum(n), count(DISTINCT site) FROM trackers GROUP BY host ORDER BY 2 DESC", null)
            .use { c -> c.map { Triple(getString(0), getInt(1), getInt(2)) } }
    }

    private fun any(like: String) = "%" + like.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"

    private fun query(sql: String, vararg args: String) =
        readableDatabase.rawQuery(sql, args).use { c ->
            c.map { Entry(getString(0), getString(1), getLong(2), getString(3), getString(4)) }
        }

    private inline fun <T> Cursor.map(row: Cursor.() -> T): List<T> = buildList { while (moveToNext()) add(row()) }

    private companion object {
        const val DAY = 86_400_000L
        const val MATCH = "(url LIKE ? ESCAPE '\\' OR title LIKE ? ESCAPE '\\')"
    }
}

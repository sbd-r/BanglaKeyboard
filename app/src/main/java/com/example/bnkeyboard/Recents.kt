package com.example.bnkeyboard

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Remembers the files the app scanned, signed or opened, for the dashboard list.
// Kinds: "scanned", "signed", "pdf"
object Recents {
    private const val PREFS = "recents"
    private const val KEY = "items"
    private const val MAX = 30

    data class Item(val name: String, val kind: String, val time: Long)

    fun add(c: Context, name: String, kind: String) {
        val prefs = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val old = JSONArray(prefs.getString(KEY, "[]"))
        val out = JSONArray()
        out.put(JSONObject().put("name", name).put("kind", kind).put("time", System.currentTimeMillis()))
        for (i in 0 until minOf(old.length(), MAX - 1)) out.put(old.getJSONObject(i))
        prefs.edit().putString(KEY, out.toString()).apply()
    }

    fun list(c: Context, kind: String?): List<Item> {
        val arr = JSONArray(c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "[]"))
        val items = (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Item(o.getString("name"), o.getString("kind"), o.getLong("time"))
        }
        return items.filter { kind == null || it.kind == kind }
    }

    fun formatTime(t: Long): String = SimpleDateFormat("dd MMM, HH:mm", Locale.ENGLISH).format(Date(t))
}

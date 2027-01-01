package com.example.bnkeyboard

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore

// PDFs and images found on the phone through MediaStore, newest first.
// On Android 13 and newer, PDFs from other apps are hidden from this list;
// the file picker can still open them.
object Recents {
    private const val PDF = "application/pdf"
    private val IMAGES = listOf("image/jpeg", "image/png")

    data class Item(val id: Long, val name: String, val mime: String, val size: Long, val time: Long) {
        val isPdf: Boolean get() = mime == PDF
        val isSigned: Boolean get() = name.startsWith("signdoc_")
        val isScanned: Boolean get() = name.startsWith("scan", ignoreCase = true)
        val uri: Uri get() = ContentUris.withAppendedId(MediaStore.Files.getContentUri("external"), id)
    }

    // filter: null = all, "pdf", "signed", "scanned", "recent" (newest 10)
    fun list(c: Context, filter: String?, query: String = ""): List<Item> {
        val mimes: List<String> = when (filter) {
            "pdf", "signed", "scanned" -> listOf(PDF)
            else -> listOf(PDF) + IMAGES
        }
        val selection = "${MediaStore.Files.FileColumns.MIME_TYPE} IN (" + mimes.joinToString(",") { "?" } + ")"
        val items = mutableListOf<Item>()
        try {
            c.contentResolver.query(
                MediaStore.Files.getContentUri("external"),
                arrayOf(
                    MediaStore.Files.FileColumns._ID,
                    MediaStore.Files.FileColumns.DISPLAY_NAME,
                    MediaStore.Files.FileColumns.MIME_TYPE,
                    MediaStore.Files.FileColumns.SIZE,
                    MediaStore.Files.FileColumns.DATE_MODIFIED
                ),
                selection,
                mimes.toTypedArray(),
                "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC"
            )?.use { cur ->
                while (cur.moveToNext() && items.size < 200) {
                    items += Item(
                        cur.getLong(0),
                        cur.getString(1) ?: "document",
                        cur.getString(2) ?: "",
                        cur.getLong(3),
                        cur.getLong(4) * 1000L
                    )
                }
            }
        } catch (e: SecurityException) {
            // No storage permission yet: the list stays empty until it is granted
        }
        val q = query.trim()
        val matched = items.filter { item ->
            val kindOk = when (filter) {
                "signed" -> item.isSigned
                "scanned" -> item.isScanned
                "pdf" -> item.isPdf
                else -> true
            }
            kindOk && (q.isEmpty() || item.name.contains(q, ignoreCase = true))
        }
        return if (filter == "recent") matched.take(10) else matched
    }
}

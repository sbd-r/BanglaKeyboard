package com.example.bnkeyboard

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// PDFs and images found on the phone through MediaStore, newest first.
// On Android 13 and newer, PDFs from other apps are hidden from this list;
// the file picker (📂) can still open them.
object Recents {
    private const val PDF = "application/pdf"
    private val IMAGES = listOf("image/jpeg", "image/png")

    data class Item(val id: Long, val name: String, val mime: String, val time: Long) {
        val isPdf: Boolean get() = mime == PDF
        val isSigned: Boolean get() = name.startsWith("signdoc_")
        val uri: Uri get() = ContentUris.withAppendedId(MediaStore.Files.getContentUri("external"), id)
    }

    // filter: null = all, "pdf", "image", "signed" (signed PDFs saved by this app)
    fun list(c: Context, filter: String?): List<Item> {
        val mimes: List<String> = when (filter) {
            "pdf", "signed" -> listOf(PDF)
            "image" -> IMAGES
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
                    MediaStore.Files.FileColumns.DATE_MODIFIED
                ),
                selection,
                mimes.toTypedArray(),
                "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC"
            )?.use { cur ->
                while (cur.moveToNext() && items.size < 80) {
                    items += Item(
                        cur.getLong(0),
                        cur.getString(1) ?: "নথি",
                        cur.getString(2) ?: "",
                        cur.getLong(3) * 1000L
                    )
                }
            }
        } catch (e: SecurityException) {
            // No storage permission yet: the list stays empty until it is granted
        }
        return items.filter { filter != "signed" || it.isSigned }
    }

    fun formatTime(t: Long): String = SimpleDateFormat("dd MMM, HH:mm", Locale.ENGLISH).format(Date(t))
}

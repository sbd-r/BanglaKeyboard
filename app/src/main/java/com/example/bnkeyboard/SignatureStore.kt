package com.example.bnkeyboard

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

// Saved signatures: one transparent PNG per signature, in the app's private folder.
object SignatureStore {

    private fun dir(c: Context): File = File(c.filesDir, "signature").apply { mkdirs() }

    // All saved signatures, newest first
    fun list(c: Context): List<File> =
        dir(c).listFiles { f -> f.name.endsWith(".png") }?.sortedByDescending { it.lastModified() } ?: emptyList()

    // The newest saved signature (used by the keyboard-free clipboard copy)
    fun file(c: Context): File = list(c).firstOrNull() ?: File(dir(c), "none.png")

    fun exists(c: Context): Boolean = list(c).isNotEmpty()

    fun save(c: Context, bmp: Bitmap): File {
        val f = File(dir(c), "sig_${System.currentTimeMillis()}.png")
        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return f
    }

    fun load(f: File): Bitmap? = BitmapFactory.decodeFile(f.absolutePath)

    fun delete(f: File) {
        f.delete()
    }

    fun uri(c: Context): Uri = FileProvider.getUriForFile(c, "${c.packageName}.fileprovider", file(c))
}

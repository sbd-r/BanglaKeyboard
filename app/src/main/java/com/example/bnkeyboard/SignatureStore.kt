package com.example.bnkeyboard

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

// Keeps one reusable transparent signature image, so the keyboard can insert it in one tap.
object SignatureStore {

    private fun dir(c: Context): File = File(c.filesDir, "signature").apply { mkdirs() }

    fun file(c: Context): File = File(dir(c), "saved.png")

    fun exists(c: Context): Boolean = file(c).exists()

    fun save(c: Context, bmp: Bitmap) {
        file(c).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    fun uri(c: Context): Uri =
        FileProvider.getUriForFile(c, "${c.packageName}.fileprovider", file(c))
}

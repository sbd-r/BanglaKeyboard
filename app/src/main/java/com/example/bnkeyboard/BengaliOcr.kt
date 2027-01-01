package com.example.bnkeyboard

import android.content.Context
import android.graphics.Bitmap
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

// Bengali OCR with Tesseract. The Bengali language file is downloaded once to the phone
// the first time it is needed, so the APK stays small. Call everything here off the main thread.
object BengaliOcr {

    private const val MODEL_URL = "https://github.com/tesseract-ocr/tessdata/raw/main/ben.traineddata"
    private const val MIN_MODEL_BYTES = 100_000L

    private fun modelFile(c: Context) = File(File(c.filesDir, "tessdata"), "ben.traineddata")

    fun isReady(c: Context): Boolean = modelFile(c).let { it.exists() && it.length() > MIN_MODEL_BYTES }

    // Downloads the Bengali file if it is missing. Blocking: run on a background thread.
    fun ensureModel(c: Context) {
        if (isReady(c)) return
        val dir = File(c.filesDir, "tessdata").apply { mkdirs() }
        val tmp = File(dir, "ben.part")
        val conn = URL(MODEL_URL).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 60_000
        conn.instanceFollowRedirects = true
        try {
            conn.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it) } }
        } finally {
            conn.disconnect()
        }
        if (tmp.length() < MIN_MODEL_BYTES) {
            tmp.delete()
            throw IllegalStateException("Bengali data file is incomplete")
        }
        if (!tmp.renameTo(modelFile(c))) throw IllegalStateException("could not save Bengali data file")
    }

    // Reads Bengali text from an image. Blocking: run on a background thread after ensureModel.
    fun recognize(c: Context, bmp: Bitmap): String {
        val api = TessBaseAPI()
        try {
            if (!api.init(c.filesDir.absolutePath, "ben")) throw IllegalStateException("Tesseract init failed")
            api.setImage(bmp)
            return api.utF8Text.orEmpty()
        } finally {
            api.end()
        }
    }
}

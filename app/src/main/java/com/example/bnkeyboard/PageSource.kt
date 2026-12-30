package com.example.bnkeyboard

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer

// Gives the editor pages to sign: a single image, or each page of a PDF.
interface PageSource {
    val count: Int
    fun render(index: Int, targetWidth: Int): Bitmap
    fun close() {}
}

class ImageSource(private val bitmap: Bitmap) : PageSource {
    override val count: Int = 1
    override fun render(index: Int, targetWidth: Int): Bitmap = bitmap
}

class PdfSource(private val renderer: PdfRenderer) : PageSource {
    override val count: Int get() = renderer.pageCount

    override fun render(index: Int, targetWidth: Int): Bitmap {
        val page = renderer.openPage(index)
        try {
            val h = (targetWidth.toFloat() * page.height / page.width).toInt().coerceAtLeast(1)
            val bmp = Bitmap.createBitmap(targetWidth, h, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.WHITE)
            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            return bmp
        } finally {
            page.close()
        }
    }

    override fun close() {
        renderer.close()
    }
}

package com.securedoc.scanner.pdf

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import com.securedoc.scanner.data.model.ScanProfile
import java.io.OutputStream
import kotlin.math.min
import kotlin.math.roundToInt

/** Génération PDF multipage locale avec android.graphics.pdf.PdfDocument. */
object PdfBuilder {

    private const val PT_PER_MM = 72f / 25.4f

    /**
     * Taille de page en points selon le profil.
     * L'orientation suit celle de l'image (une carte scannée verticalement reste verticale).
     */
    fun pageSize(profile: ScanProfile, imageWidth: Int, imageHeight: Int): Pair<Int, Int> {
        val ratio = imageHeight.toFloat() / imageWidth.coerceAtLeast(1)
        var w = profile.widthMm * PT_PER_MM
        var h = profile.heightMm * PT_PER_MM
        when {
            w <= 0f -> { w = 210f * PT_PER_MM; h = w * ratio } // livre : largeur A4, ratio de l'image
            h <= 0f -> h = w * ratio                           // reçu : largeur fixe, hauteur libre
            (w > h) != (imageWidth > imageHeight) -> { val t = w; w = h; h = t }
        }
        return w.roundToInt() to h.roundToInt().coerceAtLeast(1)
    }

    suspend fun write(
        profile: ScanProfile,
        pageCount: Int,
        render: suspend (index: Int) -> Bitmap,
        out: OutputStream,
    ) {
        val pdf = PdfDocument()
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        try {
            for (i in 0 until pageCount) {
                val bitmap = render(i)
                val (pw, ph) = pageSize(profile, bitmap.width, bitmap.height)
                val page = pdf.startPage(PdfDocument.PageInfo.Builder(pw, ph, i + 1).create())
                // Recadrage au ratio du profil : l'image est centrée et ajustée, fond blanc
                val scale = min(pw.toFloat() / bitmap.width, ph.toFloat() / bitmap.height)
                val dw = bitmap.width * scale
                val dh = bitmap.height * scale
                val left = (pw - dw) / 2f
                val top = (ph - dh) / 2f
                page.canvas.drawColor(Color.WHITE)
                page.canvas.drawBitmap(bitmap, null, RectF(left, top, left + dw, top + dh), paint)
                pdf.finishPage(page)
            }
            pdf.writeTo(out)
        } finally {
            pdf.close()
        }
    }

    private const val A4_W = 595   // 210 mm
    private const val A4_H = 842   // 297 mm
    private const val MARGIN_TOP_MM = 25f
    private const val GAP_MM = 15f

    /**
     * Recto et verso d'une carte sur une même feuille A4, l'un sous l'autre,
     * à la taille réelle du document (ex. 85,6 × 54 mm pour une CIN), comme une photocopie.
     * Avec plus de deux pages : deux pages par feuille.
     * Un fin contour gris aide au découpage.
     */
    suspend fun writeCardSheets(
        profile: ScanProfile,
        pageCount: Int,
        render: suspend (index: Int) -> Bitmap,
        out: OutputStream,
    ) {
        val pdf = PdfDocument()
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 0.5f
            color = Color.rgb(190, 190, 190)
        }
        try {
            var index = 0
            var sheet = 1
            while (index < pageCount) {
                val page = pdf.startPage(PdfDocument.PageInfo.Builder(A4_W, A4_H, sheet++).create())
                page.canvas.drawColor(Color.WHITE)
                var top = MARGIN_TOP_MM * PT_PER_MM
                repeat(2) {
                    if (index >= pageCount) return@repeat
                    val bitmap = render(index++)
                    val (w, h) = cardSize(profile, bitmap.width, bitmap.height)
                    val left = (A4_W - w) / 2f
                    val rect = RectF(left, top, left + w, top + h)
                    page.canvas.drawBitmap(bitmap, null, rect, paint)
                    page.canvas.drawRect(rect, border)
                    top += h + GAP_MM * PT_PER_MM
                }
                pdf.finishPage(page)
            }
            pdf.writeTo(out)
        } finally {
            pdf.close()
        }
    }

    /** Taille réelle (points) si le profil la connaît, sinon au plus la moitié de la feuille. */
    private fun cardSize(profile: ScanProfile, imageWidth: Int, imageHeight: Int): Pair<Float, Float> {
        val ratio = imageHeight.toFloat() / imageWidth.coerceAtLeast(1)
        val maxW = A4_W - 2 * 20 * PT_PER_MM
        val maxH = (A4_H - (MARGIN_TOP_MM * 2 + GAP_MM) * PT_PER_MM) / 2f
        if (profile.widthMm > 0f && profile.heightMm > 0f) {
            var w = profile.widthMm * PT_PER_MM
            var h = profile.heightMm * PT_PER_MM
            if ((w > h) != (imageWidth > imageHeight)) { val t = w; w = h; h = t }
            if (w <= maxW && h <= maxH) return w to h
        }
        val scale = min(maxW / imageWidth, maxH / imageHeight)
        val w = min(maxW, imageWidth * scale)
        return w to w * ratio
    }
}


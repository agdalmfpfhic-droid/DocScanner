package com.securedoc.scanner.imaging

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Redressement d'un document photographié de biais : le quadrilatère choisi
 * (4 coins) est projeté sur un rectangle (transformation perspective de Matrix).
 */
object Perspective {

    /**
     * @param corners 8 valeurs x,y dans l'image source, dans n'importe quel ordre.
     * @param ratio côté long / côté court du document (ex. 85,6 / 53,98 pour une carte),
     *              ou null pour garder les proportions du quadrilatère.
     */
    fun warp(src: Bitmap, corners: FloatArray, ratio: Float?, maxSide: Int = 3000): Bitmap {
        val q = order(corners) // haut-gauche, haut-droite, bas-droite, bas-gauche
        val top = dist(q, 0, 1)
        val right = dist(q, 1, 2)
        val bottom = dist(q, 2, 3)
        val left = dist(q, 3, 0)
        var w = max(top, bottom)
        var h = max(left, right)
        if (ratio != null && ratio > 0f) {
            if (w >= h) h = w / ratio else w = h / ratio
        }
        val scale = minOf(1f, maxSide / max(w, h))
        val outW = (w * scale).roundToInt().coerceAtLeast(1)
        val outH = (h * scale).roundToInt().coerceAtLeast(1)

        val dst = floatArrayOf(0f, 0f, outW.toFloat(), 0f, outW.toFloat(), outH.toFloat(), 0f, outH.toFloat())
        val matrix = Matrix()
        check(matrix.setPolyToPoly(q, 0, dst, 0, 4)) { "Coins invalides" }

        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        canvas.drawBitmap(src, matrix, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        return out
    }

    /** Remet les coins dans l'ordre haut-gauche, haut-droite, bas-droite, bas-gauche. */
    fun order(c: FloatArray): FloatArray {
        val cx = (c[0] + c[2] + c[4] + c[6]) / 4f
        val cy = (c[1] + c[3] + c[5] + c[7]) / 4f
        // Tri par angle autour du centre (sens horaire à l'écran, y vers le bas)
        val idx = (0 until 4).sortedBy { atan2(c[it * 2 + 1] - cy, c[it * 2] - cx) }
        val sorted = idx.flatMap { listOf(c[it * 2], c[it * 2 + 1]) }.toFloatArray()
        // Premier = le plus proche du coin haut-gauche (x + y minimal)
        val start = (0 until 4).minBy { sorted[it * 2] + sorted[it * 2 + 1] }
        return FloatArray(8) { sorted[((start + it / 2) % 4) * 2 + it % 2] }
    }

    private fun dist(q: FloatArray, a: Int, b: Int) =
        hypot(q[a * 2] - q[b * 2], q[a * 2 + 1] - q[b * 2 + 1])
}

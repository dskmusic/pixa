package com.dskmusic.pixa.core.pixel

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Rectangulo flotante en coordenadas de lienzo (pixeles de dibujo), para la imagen importada. */
data class ImportRect(val x: Float, val y: Float, val w: Float, val h: Float)

/**
 * Coloca una imagen en el lienzo: la escala al rectangulo [r] y devuelve un arreglo del tamano
 * del lienzo con el resultado (transparente fuera de la imagen).
 *
 * Al reducir se promedia el area cubierta (alfa premultiplicado) para que no salgan dientes de
 * sierra; al ampliar se toma el pixel mas cercano, para conservar bloques nitidos.
 */
object PixelImport {

    /** Ajuste "contain": la imagen entera, en proporcion, centrada en el lienzo. */
    fun fit(sw: Int, sh: Int, w: Int, h: Int): ImportRect {
        val k = min(w.toFloat() / sw, h.toFloat() / sh)
        val rw = sw * k
        val rh = sh * k
        return ImportRect((w - rw) / 2f, (h - rh) / 2f, rw, rh)
    }

    fun render(src: IntArray, sw: Int, sh: Int, r: ImportRect, w: Int, h: Int): IntArray {
        val out = IntArray(w * h)
        if (r.w <= 0f || r.h <= 0f || sw <= 0 || sh <= 0) return out
        val x0 = max(0, floor(r.x).toInt())
        val x1 = min(w - 1, ceil(r.x + r.w).toInt() - 1)
        val y0 = max(0, floor(r.y).toInt())
        val y1 = min(h - 1, ceil(r.y + r.h).toInt() - 1)
        val sx = sw / r.w // pixeles de origen por pixel de destino
        val sy = sh / r.h
        val down = sx > 1f || sy > 1f
        for (y in y0..y1) {
            // Centro del pixel de destino debe caer dentro de la imagen.
            val cy = y + 0.5f
            if (cy < r.y || cy >= r.y + r.h) continue
            for (x in x0..x1) {
                val cx = x + 0.5f
                if (cx < r.x || cx >= r.x + r.w) continue
                val u = (cx - r.x) * sx
                val v = (cy - r.y) * sy
                out[y * w + x] = if (!down) {
                    src[min(sh - 1, v.toInt()) * sw + min(sw - 1, u.toInt())]
                } else {
                    area(src, sw, sh, u - sx / 2f, v - sy / 2f, u + sx / 2f, v + sy / 2f)
                }
            }
        }
        return out
    }

    private fun area(src: IntArray, sw: Int, sh: Int, u0: Float, v0: Float, u1: Float, v1: Float): Int {
        val a0 = max(0f, u0); val a1 = min(sw.toFloat(), u1)
        val b0 = max(0f, v0); val b1 = min(sh.toFloat(), v1)
        var sa = 0f; var sr = 0f; var sg = 0f; var sb = 0f; var total = 0f
        var yy = floor(b0).toInt()
        while (yy < b1 && yy < sh) {
            val wy = min(yy + 1f, b1) - max(yy.toFloat(), b0)
            var xx = floor(a0).toInt()
            while (xx < a1 && xx < sw) {
                val wx = min(xx + 1f, a1) - max(xx.toFloat(), a0)
                val wgt = wx * wy
                if (wgt > 0f) {
                    val c = src[yy * sw + xx]
                    val al = (c ushr 24) / 255f
                    sa += al * wgt
                    sr += ((c shr 16) and 0xFF) * al * wgt
                    sg += ((c shr 8) and 0xFF) * al * wgt
                    sb += (c and 0xFF) * al * wgt
                    total += wgt
                }
                xx++
            }
            yy++
        }
        if (total <= 0f || sa <= 0f) return 0
        val a = (sa / total * 255f).roundToInt().coerceIn(0, 255)
        val r = (sr / sa).roundToInt().coerceIn(0, 255)
        val g = (sg / sa).roundToInt().coerceIn(0, 255)
        val b = (sb / sa).roundToInt().coerceIn(0, 255)
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }
}

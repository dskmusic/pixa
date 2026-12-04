package com.dskmusic.pixa.core.pixel

/**
 * Composicion de capas y utilidades de salida. Una sola implementacion sirve para la pantalla,
 * el PNG, el GIF, la hoja de sprites y las miniaturas, asi todo se ve igual.
 */
object PixelCompose {

    /** [src] (con opacidad de capa 0..100) sobre [dst], ARGB sin premultiplicar. */
    fun over(dst: Int, src: Int, opacity: Int = 100): Int {
        var sa = src ushr 24
        if (sa == 0) return dst
        if (opacity < 100) sa = sa * opacity / 100
        if (sa == 0) return dst
        val da = dst ushr 24
        if (sa == 255 || da == 0) return (sa shl 24) or (src and 0xFFFFFF)
        val inv = 255 - sa
        val outA = sa + da * inv / 255
        if (outA == 0) return 0
        val dw = da * inv / 255
        val r = (((src shr 16) and 0xFF) * sa + ((dst shr 16) and 0xFF) * dw) / outA
        val g = (((src shr 8) and 0xFF) * sa + ((dst shr 8) and 0xFF) * dw) / outA
        val b = ((src and 0xFF) * sa + (dst and 0xFF) * dw) / outA
        return (outA shl 24) or (r shl 16) or (g shl 8) or b
    }

    /** Compone el fotograma [f] en [out] (w*h). */
    fun frame(doc: PxDoc, f: Int, out: IntArray) {
        java.util.Arrays.fill(out, 0)
        val fr = doc.frames[f]
        for (l in 0 until doc.layerCount) {
            val layer = doc.layers[l]
            if (!layer.visible || layer.opacity <= 0) continue
            val cel = fr[l]
            if (layer.opacity >= 100) {
                for (i in out.indices) {
                    val s = cel[i]
                    if (s ushr 24 == 255) out[i] = s else if (s != 0) out[i] = over(out[i], s)
                }
            } else {
                for (i in out.indices) if (cel[i] != 0) out[i] = over(out[i], cel[i], layer.opacity)
            }
        }
    }

    /** Como [frame] pero con el fotograma anterior desvanecido por debajo (papel cebolla). */
    fun frameWithOnion(doc: PxDoc, f: Int, out: IntArray, alpha: Int = 90) {
        if (f <= 0) { frame(doc, f, out); return }
        val prev = IntArray(out.size)
        frame(doc, f - 1, prev)
        for (i in prev.indices) {
            val p = prev[i]
            val a = (p ushr 24) * alpha / 255
            prev[i] = if (a == 0) 0 else (a shl 24) or (p and 0xFFFFFF)
        }
        val cur = IntArray(out.size)
        frame(doc, f, cur)
        for (i in out.indices) out[i] = over(prev[i], cur[i])
    }

    /** Ampliacion por un entero con vecino mas cercano: cada pixel pasa a ser un bloque k x k. */
    fun upscale(px: IntArray, w: Int, h: Int, k: Int): IntArray {
        if (k <= 1) return px
        val nw = w * k
        val out = IntArray(nw * h * k)
        for (y in 0 until h) {
            val row = y * k * nw
            for (x in 0 until w) {
                val c = px[y * w + x]
                val base = row + x * k
                for (i in 0 until k) out[base + i] = c
            }
            for (j in 1 until k) System.arraycopy(out, row, out, row + j * nw, nw)
        }
        return out
    }

    /** Hoja de sprites: los fotogramas en rejilla, [columns] por fila. Devuelve (pixeles, ancho, alto). */
    fun sheet(frames: List<IntArray>, w: Int, h: Int, columns: Int): Triple<IntArray, Int, Int> {
        val cols = columns.coerceIn(1, frames.size)
        val rows = (frames.size + cols - 1) / cols
        val sw = w * cols
        val sh = h * rows
        val out = IntArray(sw * sh)
        for ((i, fr) in frames.withIndex()) {
            val ox = (i % cols) * w
            val oy = (i / cols) * h
            for (y in 0 until h) System.arraycopy(fr, y * w, out, (oy + y) * sw + ox, w)
        }
        return Triple(out, sw, sh)
    }

    /** Miniatura por vecino mas cercano de lado mayor [target]: amplia o reduce en enteros exactos si puede. */
    fun thumb(px: IntArray, w: Int, h: Int, target: Int): Triple<IntArray, Int, Int> {
        val longest = maxOf(w, h)
        if (longest <= target) {
            val k = (target / longest).coerceAtLeast(1)
            return Triple(upscale(px, w, h, k), w * k, h * k)
        }
        val tw = (w * target / longest).coerceAtLeast(1)
        val th = (h * target / longest).coerceAtLeast(1)
        val out = IntArray(tw * th)
        for (y in 0 until th) {
            val sy = y * h / th
            for (x in 0 until tw) out[y * tw + x] = px[sy * w + x * w / tw]
        }
        return Triple(out, tw, th)
    }
}

package com.dskmusic.pixa.core.pixel

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Operaciones de dibujo sobre una celda ([px], w*h) que se modifica en el sitio.
 * Todas escriben el color tal cual (sin mezclar): en pixel art el pixel reemplaza al anterior.
 */
class Painter(val px: IntArray, val w: Int, val h: Int) {
    var mirrorX = false
    var mirrorY = false

    /** Con tramado, solo se pinta en las casillas "pares" del tablero (x + y par). */
    var checker = false

    private fun put(x: Int, y: Int, c: Int) {
        if (x in 0 until w && y in 0 until h) px[y * w + x] = c
    }

    /** Un pixel, con simetrias. */
    fun plot(x: Int, y: Int, c: Int) {
        if (checker && (x + y) and 1 != 0) return
        put(x, y, c)
        val mx = w - 1 - x
        val my = h - 1 - y
        if (mirrorX) put(mx, y, c)
        if (mirrorY) put(x, my, c)
        if (mirrorX && mirrorY) put(mx, my, c)
    }

    /** Pincel cuadrado o redondo de lado [size] centrado en (x, y). */
    fun stamp(x: Int, y: Int, size: Int, round: Boolean, c: Int) {
        if (size <= 1) { plot(x, y, c); return }
        val ox = x - (size - 1) / 2
        val oy = y - (size - 1) / 2
        val centre = (size - 1) / 2f
        val r = size / 2f - 0.25f
        val r2 = r * r
        for (j in 0 until size) for (i in 0 until size) {
            if (round) {
                val dx = i - centre
                val dy = j - centre
                if (dx * dx + dy * dy > r2) continue
            }
            plot(ox + i, oy + j, c)
        }
    }

    /** Linea de Bresenham con el pincel en cada punto. */
    fun line(x0: Int, y0: Int, x1: Int, y1: Int, size: Int, round: Boolean, c: Int) {
        var x = x0
        var y = y0
        val dx = abs(x1 - x0)
        val dy = -abs(y1 - y0)
        val sx = if (x0 < x1) 1 else -1
        val sy = if (y0 < y1) 1 else -1
        var err = dx + dy
        while (true) {
            stamp(x, y, size, round, c)
            if (x == x1 && y == y1) break
            val e2 = 2 * err
            if (e2 >= dy) { err += dy; x += sx }
            if (e2 <= dx) { err += dx; y += sy }
        }
    }

    fun rect(x0: Int, y0: Int, x1: Int, y1: Int, filled: Boolean, size: Int, round: Boolean, c: Int) {
        val l = minOf(x0, x1); val r = maxOf(x0, x1)
        val t = minOf(y0, y1); val b = maxOf(y0, y1)
        if (filled) {
            for (y in t.coerceAtLeast(0)..b.coerceAtMost(h - 1)) {
                for (x in l.coerceAtLeast(0)..r.coerceAtMost(w - 1)) plot(x, y, c)
            }
        } else {
            line(l, t, r, t, size, round, c)
            line(l, b, r, b, size, round, c)
            line(l, t, l, b, size, round, c)
            line(r, t, r, b, size, round, c)
        }
    }

    /** Elipse inscrita en el rectangulo; el contorno tiene [size] pixeles de grosor. */
    fun oval(x0: Int, y0: Int, x1: Int, y1: Int, filled: Boolean, size: Int, c: Int) {
        val l = minOf(x0, x1); val r = maxOf(x0, x1)
        val t = minOf(y0, y1); val b = maxOf(y0, y1)
        val cx = (l + r) / 2f
        val cy = (t + b) / 2f
        val rx = (r - l) / 2f + 0.5f
        val ry = (b - t) / 2f + 0.5f
        val th = size.coerceAtLeast(1).toFloat()
        fun inside(x: Int, y: Int, ax: Float, ay: Float): Boolean {
            if (ax <= 0f || ay <= 0f) return false
            val nx = (x - cx) / ax
            val ny = (y - cy) / ay
            return nx * nx + ny * ny <= 1f
        }
        for (y in t.coerceAtLeast(0)..b.coerceAtMost(h - 1)) {
            for (x in l.coerceAtLeast(0)..r.coerceAtMost(w - 1)) {
                if (!inside(x, y, rx, ry)) continue
                if (filled || !inside(x, y, rx - th, ry - th)) plot(x, y, c)
            }
        }
    }

    /** Cubo de relleno: cambia la region contigua del mismo color. Iterativo (por lineas). */
    fun fill(sx: Int, sy: Int, c: Int) {
        if (sx !in 0 until w || sy !in 0 until h) return
        val target = px[sy * w + sx]
        if (target == c) return
        val stack = IntArray(w * h + 8)
        var sp = 0
        stack[sp++] = sy * w + sx
        while (sp > 0) {
            val p = stack[--sp]
            val y = p / w
            if (px[p] != target) continue
            var l = p % w
            var r = l
            while (l > 0 && px[y * w + l - 1] == target) l--
            while (r < w - 1 && px[y * w + r + 1] == target) r++
            for (x in l..r) px[y * w + x] = c
            for (ny in intArrayOf(y - 1, y + 1)) {
                if (ny !in 0 until h) continue
                var inSpan = false
                for (x in l..r) {
                    val match = px[ny * w + x] == target
                    if (match && !inSpan) {
                        if (sp < stack.size) stack[sp++] = ny * w + x
                        inSpan = true
                    } else if (!match) inSpan = false
                }
            }
        }
    }

    /**
     * Degradado con tramado ordenado (matriz de Bayer 4x4) de [c0] a [c1] a lo largo de la
     * linea (x0,y0)-(x1,y1), dentro de [area] o de toda la celda.
     */
    fun gradient(x0: Int, y0: Int, x1: Int, y1: Int, c0: Int, c1: Int, area: PxRect?) {
        val dx = (x1 - x0).toFloat()
        val dy = (y1 - y0).toFloat()
        val len2 = dx * dx + dy * dy
        if (len2 == 0f) return
        val l = area?.l ?: 0; val r = area?.r ?: (w - 1)
        val t = area?.t ?: 0; val b = area?.b ?: (h - 1)
        for (y in t..b) for (x in l..r) {
            val u = (((x - x0) * dx + (y - y0) * dy) / len2).coerceIn(0f, 1f)
            val threshold = (BAYER[(y and 3) * 4 + (x and 3)] + 0.5f) / 16f
            px[y * w + x] = if (u > threshold) c1 else c0
        }
    }

    companion object {
        private val BAYER = intArrayOf(0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5)

        /** Copia la region de [src] (w*h) a un arreglo propio. */
        fun copyRegion(src: IntArray, w: Int, rect: PxRect): IntArray {
            val out = IntArray(rect.width * rect.height)
            for (y in 0 until rect.height) {
                System.arraycopy(src, (rect.t + y) * w + rect.l, out, y * rect.width, rect.width)
            }
            return out
        }

        fun clearRegion(dst: IntArray, w: Int, rect: PxRect) {
            for (y in rect.t..rect.b) java.util.Arrays.fill(dst, y * w + rect.l, y * w + rect.r + 1, 0)
        }

        /** Pega [region] (rw x rh) en (ox, oy); solo los pixeles no transparentes. */
        fun pasteRegion(dst: IntArray, w: Int, h: Int, region: IntArray, rw: Int, rh: Int, ox: Int, oy: Int) {
            for (y in 0 until rh) {
                val ty = oy + y
                if (ty !in 0 until h) continue
                for (x in 0 until rw) {
                    val tx = ox + x
                    if (tx !in 0 until w) continue
                    val c = region[y * rw + x]
                    if (c != 0) dst[ty * w + tx] = c
                }
            }
        }

        fun flipRegion(region: IntArray, rw: Int, rh: Int, horizontal: Boolean): IntArray {
            val out = IntArray(region.size)
            for (y in 0 until rh) for (x in 0 until rw) {
                val sx = if (horizontal) rw - 1 - x else x
                val sy = if (horizontal) y else rh - 1 - y
                out[y * rw + x] = region[sy * rw + sx]
            }
            return out
        }

        /** Distancia de color simple, para elegir el mas parecido de una paleta. */
        fun nearest(c: Int, palette: List<Int>): Int {
            if (palette.isEmpty()) return c
            var best = palette[0]
            var bd = Int.MAX_VALUE
            for (p in palette) {
                val dr = ((c shr 16) and 0xFF) - ((p shr 16) and 0xFF)
                val dg = ((c shr 8) and 0xFF) - ((p shr 8) and 0xFF)
                val db = (c and 0xFF) - (p and 0xFF)
                val d = dr * dr + dg * dg + db * db
                if (d < bd) { bd = d; best = p }
            }
            return best
        }

        fun lerp(a: Int, b: Int, t: Float): Int {
            fun ch(s: Int) = (((a shr s) and 0xFF) + ((((b shr s) and 0xFF) - ((a shr s) and 0xFF)) * t)).roundToInt()
            return (ch(24) shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
        }
    }
}

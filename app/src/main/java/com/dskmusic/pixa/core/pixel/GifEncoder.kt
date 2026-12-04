package com.dskmusic.pixa.core.pixel

import java.io.ByteArrayOutputStream

/**
 * Codificador de GIF animado en Kotlin puro (Android no trae uno).
 *
 * Paleta global comun a todos los fotogramas, con un indice transparente si hace falta
 * (alfa < 128 = transparente; el GIF no tiene transparencia parcial). Si hay mas de 255
 * colores se reducen agrupando los bits bajos de cada canal. Bucle infinito.
 */
object GifEncoder {

    /** [frames]: pixeles ARGB (w*h) de cada fotograma; [fps] 1..60. */
    fun encode(frames: List<IntArray>, w: Int, h: Int, fps: Int): ByteArray {
        require(frames.isNotEmpty() && w in 1..65535 && h in 1..65535)

        // 1. Paleta global.
        var hasTransparent = false
        val exact = LinkedHashMap<Int, Int>()
        for (fr in frames) for (c in fr) {
            if (c ushr 24 < 128) hasTransparent = true else exact.putIfAbsent(c and 0xFFFFFF, 0)
        }
        val maxColors = if (hasTransparent) 255 else 256
        val colorOf: (Int) -> Int // RGB -> indice
        val palette: IntArray
        if (exact.size <= maxColors) {
            palette = exact.keys.toIntArray()
            val idx = HashMap<Int, Int>()
            palette.forEachIndexed { i, c -> idx[c] = i }
            colorOf = { rgb -> idx[rgb] ?: 0 }
        } else {
            val q = quantize(exact.keys, maxColors)
            palette = q.first
            colorOf = q.second
        }
        val transparentIndex = if (hasTransparent) palette.size else -1
        val entries = palette.size + (if (hasTransparent) 1 else 0)
        var bits = 1
        while ((1 shl bits) < entries) bits++
        val tableSize = 1 shl bits

        val out = ByteArrayOutputStream()
        fun u8(v: Int) = out.write(v and 0xFF)
        fun u16(v: Int) { u8(v); u8(v shr 8) }
        fun ascii(s: String) = s.forEach { u8(it.code) }

        // 2. Cabecera, tabla de colores y extension de bucle.
        ascii("GIF89a")
        u16(w); u16(h)
        u8(0x80 or 0x70 or (bits - 1))
        u8(0); u8(0)
        for (i in 0 until tableSize) {
            val c = if (i < palette.size) palette[i] else 0
            u8(c shr 16); u8(c shr 8); u8(c)
        }
        u8(0x21); u8(0xFF); u8(11); ascii("NETSCAPE2.0"); u8(3); u8(1); u16(0); u8(0)

        // 3. Fotogramas.
        val delay = Math.round(100f / fps.coerceIn(1, 60)).coerceAtLeast(2)
        val minCode = maxOf(2, bits)
        val idx = ByteArray(w * h)
        for (fr in frames) {
            u8(0x21); u8(0xF9); u8(4)
            // Eliminacion 2 (restaurar fondo) si hay transparencia; 1 (dejar) si no.
            u8(((if (hasTransparent) 2 else 1) shl 2) or (if (hasTransparent) 1 else 0))
            u16(delay)
            u8(if (hasTransparent) transparentIndex else 0)
            u8(0)
            u8(0x2C); u16(0); u16(0); u16(w); u16(h); u8(0)
            for (i in idx.indices) {
                val c = fr[i]
                idx[i] = (if (c ushr 24 < 128) transparentIndex else colorOf(c and 0xFFFFFF)).toByte()
            }
            u8(minCode)
            lzw(idx, minCode, out)
            u8(0)
        }
        u8(0x3B)
        return out.toByteArray()
    }

    /** Reduce los colores agrupando por los [bits] altos de cada canal hasta que quepan en [max]. */
    private fun quantize(colors: Set<Int>, max: Int): Pair<IntArray, (Int) -> Int> {
        for (bits in 8 downTo 1) {
            val shift = 8 - bits
            fun key(c: Int) = (((c shr 16) and 0xFF) shr shift shl (2 * bits)) or
                (((c shr 8) and 0xFF) shr shift shl bits) or ((c and 0xFF) shr shift)
            val sums = HashMap<Int, IntArray>()
            for (c in colors) {
                val s = sums.getOrPut(key(c)) { IntArray(4) }
                s[0] += (c shr 16) and 0xFF; s[1] += (c shr 8) and 0xFF; s[2] += c and 0xFF; s[3]++
            }
            if (sums.size > max && bits > 1) continue
            val keys = sums.keys.toList()
            val index = HashMap<Int, Int>()
            val pal = IntArray(keys.size)
            keys.forEachIndexed { i, k ->
                val s = sums[k]!!
                pal[i] = ((s[0] / s[3]) shl 16) or ((s[1] / s[3]) shl 8) or (s[2] / s[3])
                index[k] = i
            }
            return pal to { rgb: Int -> index[key(rgb)] ?: 0 }
        }
        throw IllegalStateException()
    }

    /** Compresion LZW de GIF: codigos de hasta 12 bits, vaciado de la tabla al llenarse. */
    private fun lzw(data: ByteArray, minCode: Int, out: ByteArrayOutputStream) {
        val clear = 1 shl minCode
        val eof = clear + 1
        val initBits = minCode + 1
        var nBits = initBits
        var maxCode = (1 shl nBits) - 1
        var free = clear + 2
        var clearFlg = false

        // Tabla hash abierta: clave = (prefijo << 8) | simbolo.
        val size = 1 shl 14
        val keys = IntArray(size)
        val vals = IntArray(size)
        fun resetTable() { java.util.Arrays.fill(keys, -1) }
        resetTable()

        var acc = 0
        var accBits = 0
        val block = ByteArray(255)
        var blockLen = 0
        fun flushBlock() {
            if (blockLen > 0) {
                out.write(blockLen); out.write(block, 0, blockLen); blockLen = 0
            }
        }
        fun byteOut(b: Int) {
            block[blockLen++] = b.toByte()
            if (blockLen == 255) flushBlock()
        }
        fun emit(code: Int) {
            acc = acc or (code shl accBits)
            accBits += nBits
            while (accBits >= 8) { byteOut(acc and 0xFF); acc = acc ushr 8; accBits -= 8 }
            if (free > maxCode || clearFlg) {
                if (clearFlg) {
                    nBits = initBits; maxCode = (1 shl nBits) - 1; clearFlg = false
                } else {
                    nBits++
                    maxCode = if (nBits == 12) 4096 else (1 shl nBits) - 1
                }
            }
            if (code == eof) {
                while (accBits > 0) { byteOut(acc and 0xFF); acc = acc ushr 8; accBits -= 8 }
                flushBlock()
            }
        }

        clearFlg = true
        emit(clear)
        var prefix = data[0].toInt() and 0xFF
        for (i in 1 until data.size) {
            val k = data[i].toInt() and 0xFF
            val key = (prefix shl 8) or k
            var h = (key * 40503) and (size - 1)
            var found = -1
            while (keys[h] != -1) {
                if (keys[h] == key) { found = vals[h]; break }
                h = (h + 1) and (size - 1)
            }
            if (found >= 0) {
                prefix = found
            } else {
                emit(prefix)
                prefix = k
                if (free < 4096) {
                    keys[h] = key
                    vals[h] = free++
                } else {
                    resetTable()
                    free = clear + 2
                    clearFlg = true
                    emit(clear)
                }
            }
        }
        emit(prefix)
        emit(eof)
    }
}

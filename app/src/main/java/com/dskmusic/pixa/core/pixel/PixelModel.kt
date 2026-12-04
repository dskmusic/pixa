package com.dskmusic.pixa.core.pixel

/**
 * Modelo del editor de Pixel Art. Kotlin puro (sin Android) para poder probarlo en JVM.
 *
 * Un pixel es un Int ARGB sin premultiplicar; 0 = transparente. El documento es inmutable
 * por convencion: cada cambio crea un [PxDoc] nuevo que comparte con el anterior todas las
 * celdas (IntArray) que no han cambiado, asi el historial de deshacer solo cuesta lo editado.
 */
data class PxLayer(
    val id: Int,
    val name: String,
    val visible: Boolean = true,
    /** 0..100 */
    val opacity: Int = 100,
)

data class PxDoc(
    val w: Int,
    val h: Int,
    val layers: List<PxLayer>,
    /** frames[f][l]: celda de la capa l en el fotograma f (w*h pixeles). */
    val frames: List<List<IntArray>>,
    val fps: Int = 8,
) {
    val frameCount: Int get() = frames.size
    val layerCount: Int get() = layers.size

    /** Pixeles totales retenidos: el presupuesto de memoria se mide con esto. */
    val totalPixels: Long get() = w.toLong() * h * frameCount * layerCount

    fun cel(f: Int, l: Int): IntArray = frames[f][l]

    fun withCel(f: Int, l: Int, px: IntArray): PxDoc = copy(
        frames = frames.mapIndexed { fi, fr ->
            if (fi != f) fr else fr.mapIndexed { li, c -> if (li == l) px else c }
        },
    )

    fun withLayerMeta(l: Int, block: (PxLayer) -> PxLayer): PxDoc =
        copy(layers = layers.mapIndexed { i, x -> if (i == l) block(x) else x })

    // ---------------------------------------------------------------- capas

    fun canAddLayer(): Boolean = layerCount < MAX_LAYERS && budgetOk(frameCount, layerCount + 1)

    /** Capa vacia encima de [at] (indice de la capa tras la que se inserta). */
    fun addLayer(at: Int, name: String): PxDoc {
        val pos = (at + 1).coerceIn(0, layerCount)
        val id = (layers.maxOfOrNull { it.id } ?: 0) + 1
        return copy(
            layers = layers.toMutableList().apply { add(pos, PxLayer(id, name)) },
            frames = frames.map { fr -> fr.toMutableList().apply { add(pos, IntArray(w * h)) } },
        )
    }

    fun duplicateLayer(l: Int, name: String): PxDoc {
        val id = (layers.maxOfOrNull { it.id } ?: 0) + 1
        return copy(
            layers = layers.toMutableList().apply { add(l + 1, layers[l].copy(id = id, name = name)) },
            frames = frames.map { fr -> fr.toMutableList().apply { add(l + 1, fr[l].copyOf()) } },
        )
    }

    fun deleteLayer(l: Int): PxDoc {
        if (layerCount <= 1) return this
        return copy(
            layers = layers.filterIndexed { i, _ -> i != l },
            frames = frames.map { fr -> fr.filterIndexed { i, _ -> i != l } },
        )
    }

    fun moveLayer(from: Int, to: Int): PxDoc {
        if (from !in 0 until layerCount || to !in 0 until layerCount || from == to) return this
        return copy(
            layers = layers.toMutableList().apply { add(to, removeAt(from)) },
            frames = frames.map { fr -> fr.toMutableList().apply { add(to, removeAt(from)) } },
        )
    }

    /** Fusiona la capa [l] sobre la de debajo en todos los fotogramas. */
    fun mergeDown(l: Int): PxDoc {
        if (l <= 0 || l >= layerCount) return this
        val top = layers[l]
        val newFrames = frames.map { fr ->
            val dst = fr[l - 1].copyOf()
            if (top.visible) {
                val src = fr[l]
                for (i in dst.indices) dst[i] = PixelCompose.over(dst[i], src[i], top.opacity)
            }
            fr.toMutableList().apply { set(l - 1, dst); removeAt(l) }
        }
        return copy(layers = layers.filterIndexed { i, _ -> i != l }, frames = newFrames)
    }

    // ----------------------------------------------------------- fotogramas

    fun canAddFrame(): Boolean = frameCount < MAX_FRAMES && budgetOk(frameCount + 1, layerCount)

    /** Fotograma nuevo tras [at]: copia del actual o vacio. */
    fun addFrame(at: Int, duplicate: Boolean): PxDoc {
        val pos = (at + 1).coerceIn(0, frameCount)
        val fresh = if (duplicate) frames[at].map { it.copyOf() } else layers.map { IntArray(w * h) }
        return copy(frames = frames.toMutableList().apply { add(pos, fresh) })
    }

    fun deleteFrame(f: Int): PxDoc {
        if (frameCount <= 1) return this
        return copy(frames = frames.filterIndexed { i, _ -> i != f })
    }

    fun moveFrame(from: Int, to: Int): PxDoc {
        if (from !in 0 until frameCount || to !in 0 until frameCount || from == to) return this
        return copy(frames = frames.toMutableList().apply { add(to, removeAt(from)) })
    }

    private fun budgetOk(f: Int, l: Int): Boolean = w.toLong() * h * f * l <= MAX_PIXELS

    companion object {
        const val MIN_SIDE = 1
        const val MAX_SIDE = 512
        const val MAX_LAYERS = 16
        const val MAX_FRAMES = 64

        /** Presupuesto de memoria (~96 MB) para todas las celdas. */
        const val MAX_PIXELS = 24_000_000L

        /** Documento nuevo de una capa y un fotograma; [bg] 0 = transparente. */
        fun blank(w: Int, h: Int, bg: Int, layerName: String): PxDoc {
            val cel = IntArray(w * h)
            if (bg != 0) cel.fill(bg)
            return PxDoc(w, h, listOf(PxLayer(1, layerName)), listOf(listOf(cel)))
        }
    }
}

/** Rectangulo de pixeles con limites inclusivos. */
data class PxRect(val l: Int, val t: Int, val r: Int, val b: Int) {
    val width: Int get() = r - l + 1
    val height: Int get() = b - t + 1
    fun contains(x: Int, y: Int) = x in l..r && y in t..b
    fun shifted(dx: Int, dy: Int) = PxRect(l + dx, t + dy, r + dx, b + dy)

    companion object {
        /** Rectangulo normalizado entre dos esquinas, recortado al lienzo. */
        fun of(x0: Int, y0: Int, x1: Int, y1: Int, w: Int, h: Int): PxRect? {
            val l = minOf(x0, x1).coerceAtLeast(0)
            val t = minOf(y0, y1).coerceAtLeast(0)
            val r = maxOf(x0, x1).coerceAtMost(w - 1)
            val b = maxOf(y0, y1).coerceAtMost(h - 1)
            return if (l > r || t > b) null else PxRect(l, t, r, b)
        }
    }
}

/** Paletas incluidas. Los colores van como 0xRRGGBB y se convierten a ARGB opaco. */
object PixelPalettes {
    class Named(val name: String, val colors: List<Int>)

    private fun opaque(vararg rgb: Int): List<Int> = rgb.map { 0xFF000000.toInt() or it }

    val builtIn: List<Named> = listOf(
        Named("Pixa", opaque(
            0x000000, 0x1D2B53, 0x7E2553, 0x008751, 0xAB5236, 0x5F574F, 0xC2C3C7, 0xFFF1E8,
            0xFF004D, 0xFFA300, 0xFFEC27, 0x00E436, 0x29ADFF, 0x83769C, 0xFF77A8, 0xFFCCAA,
            0x291814, 0x111D35, 0x422136, 0x125359, 0x742F29, 0x49333B, 0xA28879, 0xF3EF7D,
            0xBE1250, 0xFF6C24, 0xA8E72E, 0x00B543, 0x065AB5, 0x754665, 0xFF6E59, 0xFF9D81,
        )),
        Named("PICO-8", opaque(
            0x000000, 0x1D2B53, 0x7E2553, 0x008751, 0xAB5236, 0x5F574F, 0xC2C3C7, 0xFFF1E8,
            0xFF004D, 0xFFA300, 0xFFEC27, 0x00E436, 0x29ADFF, 0x83769C, 0xFF77A8, 0xFFCCAA,
        )),
        Named("Game Boy", opaque(0x0F380F, 0x306230, 0x8BAC0F, 0x9BBC0F)),
        Named("Sweetie 16", opaque(
            0x1A1C2C, 0x5D275D, 0xB13E53, 0xEF7D57, 0xFFCD75, 0xA7F070, 0x38B764, 0x257179,
            0x29366F, 0x3B5DC9, 0x41A6F6, 0x73EFF7, 0xF4F4F4, 0x94B0C2, 0x566C86, 0x333C57,
        )),
        Named("Endesga 32", opaque(
            0xBE4A2F, 0xD77643, 0xEAD4AA, 0xE4A672, 0xB86F50, 0x733E39, 0x3E2731, 0xA22633,
            0xE43B44, 0xF77622, 0xFEAE34, 0xFEE761, 0x63C74D, 0x3E8948, 0x265C42, 0x193C3E,
            0x124E89, 0x0099DB, 0x2CE8F5, 0xFFFFFF, 0xC0CBDC, 0x8B9BB4, 0x5A6988, 0x3A4466,
            0x262B44, 0x181425, 0xFF0044, 0x68386C, 0xB55088, 0xF6757A, 0xE8B796, 0xC28569,
        )),
        Named("CGA", opaque(
            0x000000, 0x0000AA, 0x00AA00, 0x00AAAA, 0xAA0000, 0xAA00AA, 0xAA5500, 0xAAAAAA,
            0x555555, 0x5555FF, 0x55FF55, 0x55FFFF, 0xFF5555, 0xFF55FF, 0xFFFF55, 0xFFFFFF,
        )),
        Named("Grises", (0 until 16).map { 0xFF000000.toInt() or ((it * 17) * 0x010101) }),
        Named("Arne 16", opaque(
            0x000000, 0x493C2B, 0xBE2633, 0xE06F8B, 0x9D9D9D, 0xA46422, 0xEB8931, 0xF7E26B,
            0xFFFFFF, 0x1B2632, 0x2F484E, 0x44891A, 0xA3CE27, 0x005784, 0x31A2F2, 0xB2DCEF,
        )),
        Named("Resurrect 64", opaque(
            0x2E222F, 0x3E3546, 0x625565, 0x966C6C, 0xAB947A, 0x694F62, 0x7F708A, 0x9BABB2,
            0xC7DCD0, 0xFFFFFF, 0x6E2727, 0xB33831, 0xEA4F36, 0xF57D4A, 0xAE2334, 0xE83B3B,
            0xFB6B1D, 0xF79617, 0xF9C22B, 0x7A3045, 0x9E4539, 0xCD683D, 0xE6904E, 0xFBB954,
            0x4C3E24, 0x676633, 0xA2A947, 0xD5E04B, 0xFBFF86, 0x165A4C, 0x239063, 0x1EBC73,
            0x91DB69, 0xCDDF6C, 0x313638, 0x374E4A, 0x547E64, 0x92A984, 0xB2BA90, 0x0B5E65,
            0x0B8A8F, 0x0EAF9B, 0x30E1B9, 0x8FF8E2, 0x323353, 0x484A77, 0x4D65B4, 0x4D9BE6,
            0x8FD3FF, 0x45293F, 0x6B3E75, 0x905EA9, 0xA884F3, 0xEAADED, 0x753C54, 0xA24B6F,
            0xCF657F, 0xED8099, 0x831C5D, 0xC32454, 0xF04F78, 0xF68181, 0xFCA790, 0xFDCBB0,
        )),
        Named("Apollo", opaque(
            0x172038, 0x253A5E, 0x3C5E8B, 0x4F8FBA, 0x73BED3, 0xA4DDDB, 0x19332D, 0x25562E,
            0x468232, 0x75A743, 0xA8CA58, 0xD0DA91, 0x4D2B32, 0x7A4841, 0xAD7757, 0xC09473,
            0xD7B594, 0xE7D5B3, 0x341C27, 0x602C2C, 0x884B2B, 0xBE772B, 0xDE9E41, 0xE8C170,
            0x241527, 0x411D31, 0x752438, 0xA53030, 0xCF573C, 0xDA863E, 0x1E1D39, 0x402751,
            0x7A367B, 0xA23E8C, 0xC65197, 0xDF84A5, 0x090A14, 0x10141F, 0x151D28, 0x202E37,
            0x394A50, 0x577277, 0x819796, 0xA8B5B2, 0xC7CFCC, 0xEBEDE9,
        )),
        Named("Lospec 8", opaque(
            0x0D2B45, 0x203C56, 0x544E68, 0x8D697A, 0xD08159, 0xFFAA5E, 0xFFD4A3, 0xFFECD6,
        )),
        Named("Retro NES", opaque(
            0x7C7C7C, 0x0000FC, 0x0000BC, 0x4428BC, 0x940084, 0xA80020, 0xA81000, 0x881400,
            0x503000, 0x007800, 0x006800, 0x005800, 0x004058, 0x000000, 0xBCBCBC, 0x0078F8,
            0x0058F8, 0x6844FC, 0xD800CC, 0xE40058, 0xF83800, 0xE45C10, 0xAC7C00, 0x00B800,
            0x00A800, 0x00A844, 0x008888, 0xF8F8F8, 0x3CBCFC, 0x6888FC, 0x9878F8, 0xF878F8,
            0xF85898, 0xF87858, 0xFCA044, 0xF8B800, 0xB8F818, 0x58D854, 0x58F898, 0x00E8D8,
        )),
        Named("Tierra", opaque(
            0x2B1B17, 0x4B2E24, 0x6F4A36, 0x956B4A, 0xB88F62, 0xD9B68A, 0xF0D9B5, 0x5E6B3A,
            0x8A9A4F, 0xB5C26F, 0x3F5A5A, 0x5F8A8B, 0x9FC5C6, 0xC4533B, 0xE08A4C, 0xF2C265,
        )),
        Named("Neón", opaque(
            0x0A0A1E, 0x2B0F54, 0x6A0DAD, 0xB026FF, 0xFF2ECB, 0xFF3860, 0xFF9F1C, 0xFFF01F,
            0x39FF14, 0x00F5D4, 0x00BBF9, 0x3A86FF, 0xFFFFFF, 0x8D99AE, 0x2B2D42, 0xEF233C,
        )),
        Named("Pastel", opaque(
            0xFFB3BA, 0xFFDFBA, 0xFFFFBA, 0xBAFFC9, 0xBAE1FF, 0xD7BAFF, 0xFFBAF2, 0xE8E8E8,
            0xF4A6A6, 0xF4CBA6, 0xF4F0A6, 0xB4F4A6, 0xA6F4E3, 0xA6C8F4, 0xC3A6F4, 0xF4A6DD,
        )),
    )

    /** Colores distintos (opacos o no) usados en el documento, en orden de aparicion. */
    fun fromDoc(doc: PxDoc, limit: Int = 64): List<Int> {
        val seen = LinkedHashSet<Int>()
        loop@ for (fr in doc.frames) for (cel in fr) for (c in cel) {
            if (c ushr 24 != 0 && seen.add(c) && seen.size >= limit) break@loop
        }
        return seen.toList()
    }
}

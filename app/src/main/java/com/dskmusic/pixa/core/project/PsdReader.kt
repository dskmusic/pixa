package com.dskmusic.pixa.core.project

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.dskmusic.pixa.core.bitmap.BitmapStore
import com.dskmusic.pixa.core.model.CanvasBackground
import com.dskmusic.pixa.core.model.LayerContent
import com.dskmusic.pixa.core.model.LayerGroup
import com.dskmusic.pixa.core.model.MaskRef
import com.dskmusic.pixa.core.model.PixaBlend
import com.dskmusic.pixa.core.model.PixaDocument
import com.dskmusic.pixa.core.model.PixaLayer
import com.dskmusic.pixa.core.model.FontRef
import com.dskmusic.pixa.core.model.TextAlign
import com.dskmusic.pixa.core.model.TextSpec
import com.dskmusic.pixa.core.model.Xf
import java.nio.ByteBuffer
import java.util.UUID
import java.util.zip.Inflater
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Lector de Photoshop (.psd), solo lectura.
 *
 * Soporta RGB de 8 y 16 bits (16 se reduce a 8), compresion RAW, RLE y ZIP sin prediccion.
 * El texto se recrea como capa de texto editable (fuente, tamano, color, alineacion).
 * Cada capa pasa a una capa raster con su posicion, opacidad, modo de fusion, visibilidad,
 * mascara y recorte; las carpetas pasan a [LayerGroup]. Texto, formas y estilos llegan
 * rasterizados (Photoshop guarda siempre los pixeles de cada capa). Si el archivo no trae
 * capas se usa la imagen aplanada.
 *
 * No soporta: PSB, CMYK/Lab/escala de grises, 32 bits, capas de ajuste, opacidad de carpeta.
 */
object PsdReader {

    class PsdException(message: String) : Exception(message)

    /** Los PSD empiezan por "8BPS". */
    fun isPsd(context: Context, uri: Uri): Boolean = runCatching {
        context.contentResolver.openInputStream(uri)?.use { s ->
            val h = ByteArray(4)
            s.read(h) == 4 && String(h, Charsets.ISO_8859_1) == "8BPS"
        } ?: false
    }.getOrDefault(false)

    // ponytail: el archivo entero en memoria; para PSD de cientos de MB habria que leer en streaming.
    fun load(context: Context, uri: Uri, store: BitmapStore, maxDim: Int): PixaDocument {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw PsdException("No se puede abrir el archivo")
        return parse(bytes, store, maxDim)
    }

    // ----------------------------------------------------------------------------------

    private class Rec(
        val top: Int, val left: Int, val bottom: Int, val right: Int,
        val chanIds: IntArray, val chanLens: LongArray,
        val blendKey: String, val opacity: Int, val clipping: Boolean, val visible: Boolean,
        var name: String,
        var divider: Int, // 0 capa normal, 1/2 carpeta (cierre), 3 inicio de carpeta
        val mTop: Int, val mLeft: Int, val mBottom: Int, val mRight: Int,
        val mDefault: Int, val mDisabled: Boolean, val mInvert: Boolean,
    ) {
        val w get() = right - left
        val h get() = bottom - top

        /** Posicion y longitud del bloque TySh (capa de texto), o -1 si no es de texto. */
        var tyOff = -1
        var tyLen = 0
    }

    private fun parse(bytes: ByteArray, store: BitmapStore, maxDim: Int): PixaDocument {
        val b = ByteBuffer.wrap(bytes) // big endian por defecto, como PSD
        if (bytes.size < 26 || b.getInt(0) != 0x38425053) throw PsdException("No es un PSD")
        if (b.getShort(4).toInt() != 1) throw PsdException("PSB no soportado")
        val channels = b.getShort(12).toInt()
        val height = b.getInt(14)
        val width = b.getInt(18)
        val depth = b.getShort(22).toInt()
        val mode = b.getShort(24).toInt()
        if (mode != 3) throw PsdException("Solo RGB")
        if (depth != 8 && depth != 16) throw PsdException("Profundidad $depth no soportada")
        if (width <= 0 || height <= 0) throw PsdException("Tamano invalido")
        val bps = depth / 8

        // Cabecera -> datos de color -> recursos de imagen -> capas e imagen aplanada.
        var p = 26
        p += 4 + b.getInt(p)
        p += 4 + b.getInt(p)
        val layerSectionLen = b.getInt(p); p += 4
        val layerSectionEnd = p + layerSectionLen

        val scale = minOf(1f, maxDim.toFloat() / max(width, height))
        val docW = max(1, (width * scale).roundToInt())
        val docH = max(1, (height * scale).roundToInt())

        val layers = mutableListOf<PixaLayer>()
        val groups = mutableListOf<LayerGroup>()

        if (layerSectionLen > 0) {
            val infoLen = b.getInt(p); p += 4
            val infoEnd = p + infoLen
            val count = Math.abs(b.getShort(p).toInt()); p += 2
            val recs = ArrayList<Rec>(count)
            repeat(count) {
                val r = readRecord(b, p)
                p = r.second
                recs += r.first
            }
            // Datos de canales, en el mismo orden que los registros.
            val groupStack = ArrayList<LayerGroup>()
            for (r in recs) {
                val planes = HashMap<Int, ByteArray>()
                for (i in r.chanIds.indices) {
                    val len = r.chanLens[i].toInt()
                    val isMask = r.chanIds[i] <= -2
                    val cw = if (isMask) r.mRight - r.mLeft else r.w
                    val ch = if (isMask) r.mBottom - r.mTop else r.h
                    if (len >= 2 && cw > 0 && ch > 0) {
                        runCatching { decodeChannel(b, p, len, cw, ch, bps) }
                            .getOrNull()?.let { planes[r.chanIds[i]] = it }
                    }
                    p += len
                }
                when (r.divider) {
                    3 -> { // inicio de carpeta (aparece antes de sus hijas)
                        val g = LayerGroup(UUID.randomUUID().toString(), "", visible = true)
                        groupStack += g
                    }
                    1, 2 -> { // fin de carpeta: lleva el nombre y la visibilidad
                        if (groupStack.isNotEmpty()) {
                            val g = groupStack.removeAt(groupStack.lastIndex)
                            groups += g.copy(name = r.name, visible = r.visible, collapsed = r.divider == 2)
                        }
                    }
                    else -> {
                        val gid = groupStack.lastOrNull()?.id
                        // Texto de Photoshop: se intenta recrear como capa de texto editable;
                        // si no se entiende el bloque, cae a los pixeles como cualquier capa.
                        val textLayer = if (r.tyOff >= 0) {
                            runCatching { toTextLayer(b, r, scale, gid) }
                                .onFailure { android.util.Log.w("PixaPsd", "texto", it) }.getOrNull()
                        } else null
                        if (textLayer != null) {
                            layers += textLayer
                        } else {
                            val bmp = buildBitmap(r, planes) ?: continue
                            layers += toLayer(r, bmp, planes, store, scale, gid)
                        }
                    }
                }
            }
            p = infoEnd
        }

        // Sin capas (PSD aplanado): imagen fusionada del final del archivo.
        if (layers.isEmpty()) {
            val merged = readMerged(b, layerSectionEnd, width, height, channels, bps)
                ?: throw PsdException("PSD sin datos")
            val bmp = scaled(merged, docW, docH)
            val layer = PixaLayer(name = "PSD", content = LayerContent.Raster(store.put(bmp)))
            return PixaDocument(docW, docH, CanvasBackground(transparent = true), listOf(layer), emptyList(), layer.id)
        }

        // Las carpetas se anaden en orden de cierre (internas primero): da igual para el modelo.
        return PixaDocument(
            width = docW,
            height = docH,
            background = CanvasBackground(transparent = true),
            layers = layers,
            groups = groups,
            selectedLayerId = layers.last().id,
        )
    }

    // ----------------------------------------------------------------------------------
    // Registros de capa
    // ----------------------------------------------------------------------------------

    private fun readRecord(b: ByteBuffer, start: Int): Pair<Rec, Int> {
        var p = start
        val top = b.getInt(p); val left = b.getInt(p + 4)
        val bottom = b.getInt(p + 8); val right = b.getInt(p + 12)
        p += 16
        val n = b.getShort(p).toInt(); p += 2
        val ids = IntArray(n); val lens = LongArray(n)
        for (i in 0 until n) {
            ids[i] = b.getShort(p).toInt()
            lens[i] = b.getInt(p + 2).toLong() and 0xFFFFFFFFL
            p += 6
        }
        p += 4 // firma 8BIM
        val key = ascii(b, p, 4); p += 4
        val opacity = b.get(p).toInt() and 0xFF
        val clipping = b.get(p + 1).toInt() != 0
        val flags = b.get(p + 2).toInt()
        p += 4 // opacidad, recorte, flags, relleno
        val extraLen = b.getInt(p); p += 4
        val extraEnd = p + extraLen

        // Datos de la mascara de capa.
        var mT = 0; var mL = 0; var mB = 0; var mR = 0
        var mDef = 0; var mDisabled = false; var mInvert = false
        val maskLen = b.getInt(p); p += 4
        if (maskLen >= 18) {
            mT = b.getInt(p); mL = b.getInt(p + 4); mB = b.getInt(p + 8); mR = b.getInt(p + 12)
            mDef = b.get(p + 16).toInt() and 0xFF
            val mFlags = b.get(p + 17).toInt()
            mDisabled = mFlags and 2 != 0
            mInvert = mFlags and 4 != 0
        }
        p += maskLen
        p += 4 + b.getInt(p) // rangos de fusion
        // Nombre Pascal rellenado a multiplos de 4.
        val nameLen = b.get(p).toInt() and 0xFF
        var name = String(b.array(), p + 1, nameLen, Charsets.ISO_8859_1)
        p += (1 + nameLen + 3) and 3.inv()

        // Bloques adicionales: nombre unicode (luni) y tipo de carpeta (lsct).
        var divider = 0
        var tyOff = -1
        var tyLen = 0
        while (p + 12 <= extraEnd) {
            val k = ascii(b, p + 4, 4)
            val len = b.getInt(p + 8)
            val data = p + 12
            if (len < 0 || data + len > extraEnd) break
            when (k) {
                "luni" -> {
                    val chars = b.getInt(data)
                    if (chars in 1..(len / 2)) {
                        name = String(b.array(), data + 4, chars * 2, Charsets.UTF_16BE)
                    }
                }
                "lsct", "lsdk" -> if (len >= 4) divider = b.getInt(data)
                "TySh" -> { tyOff = data; tyLen = len }
            }
            p = data + ((len + 1) and 1.inv())
        }
        val rec = Rec(
            top, left, bottom, right, ids, lens, key, opacity, clipping,
            visible = flags and 2 == 0, name = name, divider = divider,
            mTop = mT, mLeft = mL, mBottom = mB, mRight = mR,
            mDefault = mDef, mDisabled = mDisabled, mInvert = mInvert,
        )
        rec.tyOff = tyOff
        rec.tyLen = tyLen
        return rec to extraEnd
    }

    private fun ascii(b: ByteBuffer, at: Int, n: Int) = String(b.array(), at, n, Charsets.ISO_8859_1)

    // ----------------------------------------------------------------------------------
    // Pixeles
    // ----------------------------------------------------------------------------------

    /** Plano de 8 bits (w*h) de un canal; len incluye los 2 bytes de compresion. */
    private fun decodeChannel(b: ByteBuffer, at: Int, len: Int, w: Int, h: Int, bps: Int): ByteArray {
        val comp = b.getShort(at).toInt()
        val rowBytes = w * bps
        val raw = ByteArray(rowBytes * h)
        val src = b.array()
        val s = at + 2
        when (comp) {
            0 -> System.arraycopy(src, s, raw, 0, minOf(raw.size, len - 2))
            1 -> rle(b, s, s + 2 * h, h, rowBytes, raw, 0)
            2 -> {
                val inf = Inflater()
                inf.setInput(src, s, len - 2)
                var o = 0
                while (o < raw.size && !inf.finished()) {
                    val n = inf.inflate(raw, o, raw.size - o)
                    if (n == 0 && (inf.needsInput() || inf.needsDictionary())) break
                    o += n
                }
                inf.end()
            }
            else -> throw PsdException("Compresion $comp no soportada")
        }
        return to8(raw, bps)
    }

    /** PackBits por filas; [counts] apunta a la tabla de longitudes y [data] al primer dato. */
    private fun rle(b: ByteBuffer, counts: Int, data: Int, rows: Int, rowBytes: Int, out: ByteArray, outOff: Int): Int {
        val src = b.array()
        var p = data
        for (r in 0 until rows) {
            val end = p + (b.getShort(counts + 2 * r).toInt() and 0xFFFF)
            var o = outOff + r * rowBytes
            val rowEnd = o + rowBytes
            while (p < end && o < rowEnd) {
                val n = src[p++].toInt()
                if (n >= 0) {
                    val c = minOf(n + 1, rowEnd - o)
                    System.arraycopy(src, p, out, o, c)
                    p += n + 1; o += c
                } else if (n != -128) {
                    val c = minOf(1 - n, rowEnd - o)
                    java.util.Arrays.fill(out, o, o + c, src[p++])
                    o += c
                }
            }
            p = end
        }
        return p
    }

    private fun to8(raw: ByteArray, bps: Int): ByteArray {
        if (bps == 1) return raw
        return ByteArray(raw.size / 2) { raw[it * 2] } // byte alto de cada muestra de 16 bits
    }

    /** Bitmap ARGB de la capa a partir de sus planos R, G, B y alfa (-1). */
    private fun buildBitmap(r: Rec, planes: Map<Int, ByteArray>): Bitmap? {
        val w = r.w; val h = r.h
        if (w <= 0 || h <= 0 || planes[0] == null) return null
        val red = planes[0]!!
        val green = planes[1] ?: red
        val blue = planes[2] ?: red
        val alpha = planes[-1]
        val px = IntArray(w * h)
        for (i in px.indices) {
            val a = if (alpha != null) alpha[i].toInt() and 0xFF else 255
            px[i] = (a shl 24) or ((red[i].toInt() and 0xFF) shl 16) or
                ((green[i].toInt() and 0xFF) shl 8) or (blue[i].toInt() and 0xFF)
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun toLayer(
        r: Rec, bmp0: Bitmap, planes: Map<Int, ByteArray>, store: BitmapStore,
        scale: Float, groupId: String?,
    ): PixaLayer {
        val lw = max(1, (bmp0.width * scale).roundToInt())
        val lh = max(1, (bmp0.height * scale).roundToInt())
        val bmp = scaled(bmp0, lw, lh)
        val mask = buildMask(r, planes[-2], lw, lh, scale)?.let {
            MaskRef(store.put(it), enabled = !r.mDisabled, inverted = r.mInvert)
        }
        return PixaLayer(
            name = r.name.ifBlank { "Layer" },
            content = LayerContent.Raster(store.put(bmp)),
            // El contenido se coloca por su esquina superior izquierda: tx,ty = esquina.
            transform = Xf(tx = r.left * scale, ty = r.top * scale),
            visible = r.visible,
            opacity = r.opacity / 255f,
            blend = blendOf(r.blendKey),
            mask = mask,
            clipToBelow = r.clipping,
            groupId = groupId,
        )
    }

    /** Mascara con el tamano de la capa; el alfa es el valor de la mascara. */
    private fun buildMask(r: Rec, plane: ByteArray?, lw: Int, lh: Int, scale: Float): Bitmap? {
        val mw = r.mRight - r.mLeft; val mh = r.mBottom - r.mTop
        if (plane == null || mw <= 0 || mh <= 0) return null
        val w = r.w; val h = r.h
        val px = IntArray(w * h)
        java.util.Arrays.fill(px, r.mDefault shl 24)
        for (y in 0 until mh) {
            val ly = r.mTop + y - r.top
            if (ly !in 0 until h) continue
            for (x in 0 until mw) {
                val lx = r.mLeft + x - r.left
                if (lx !in 0 until w) continue
                px[ly * w + lx] = (plane[y * mw + x].toInt() and 0xFF) shl 24
            }
        }
        return scaled(Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888), lw, lh)
    }

    private fun scaled(src: Bitmap, w: Int, h: Int): Bitmap {
        if (src.width == w && src.height == h) return src
        return Bitmap.createScaledBitmap(src, w, h, true).also { if (it != src) src.recycle() }
    }

    /** Imagen fusionada: [compresion][planos RGB(A)] tras la seccion de capas. */
    private fun readMerged(b: ByteBuffer, at: Int, w: Int, h: Int, channels: Int, bps: Int): Bitmap? {
        if (at + 2 > b.capacity()) return null
        val comp = b.getShort(at).toInt()
        val n = minOf(channels, 4)
        val rowBytes = w * bps
        val raw = ByteArray(rowBytes * h * channels)
        when (comp) {
            0 -> System.arraycopy(b.array(), at + 2, raw, 0, minOf(raw.size, b.capacity() - at - 2))
            1 -> rle(b, at + 2, at + 2 + 2 * h * channels, h * channels, rowBytes, raw, 0)
            else -> return null
        }
        val plane = rowBytes * h
        val planes = (0 until n).map { to8(raw.copyOfRange(it * plane, (it + 1) * plane), bps) }
        val px = IntArray(w * h)
        for (i in px.indices) {
            val a = if (n >= 4) planes[3][i].toInt() and 0xFF else 255
            px[i] = (a shl 24) or ((planes[0][i].toInt() and 0xFF) shl 16) or
                ((planes[1][i].toInt() and 0xFF) shl 8) or (planes[2][i].toInt() and 0xFF)
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    // ----------------------------------------------------------------------------------
    // Texto (bloque TySh + EngineData)
    // ----------------------------------------------------------------------------------

    private fun indexOf(a: ByteArray, pat: String, from: Int, to: Int): Int {
        val p = pat.toByteArray(Charsets.ISO_8859_1)
        var i = from
        while (i + p.size <= to) {
            var j = 0
            while (j < p.size && a[i + j] == p[j]) j++
            if (j == p.size) return i
            i++
        }
        return -1
    }

    /** Cadena PostScript "(...)" que empieza en [start]; UTF-16BE con BOM o latin1. */
    private fun psString(s: String, start: Int): Pair<String, Int> {
        val bytes = java.io.ByteArrayOutputStream()
        var i = start + 1
        while (i < s.length && s[i] != ')') {
            var c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                i++
                c = s[i]
                when (c) {
                    'n' -> bytes.write(10)
                    'r' -> bytes.write(13)
                    't' -> bytes.write(9)
                    'b' -> bytes.write(8)
                    'f' -> bytes.write(12)
                    in '0'..'7' -> {
                        var v = 0
                        var n = 0
                        while (n < 3 && i < s.length && s[i] in '0'..'7') { v = v * 8 + (s[i] - '0'); i++; n++ }
                        i-- // el for externo avanza
                        bytes.write(v)
                    }
                    else -> bytes.write(c.code)
                }
            } else {
                bytes.write(c.code)
            }
            i++
        }
        val raw = bytes.toByteArray()
        val str = if (raw.size >= 2 && raw[0] == 0xFE.toByte() && raw[1] == 0xFF.toByte()) {
            String(raw, 2, raw.size - 2, Charsets.UTF_16BE)
        } else String(raw, Charsets.ISO_8859_1)
        return str to i + 1
    }

    /** Nombre PostScript ("OpenSans-BoldItalic") a familia Google ("Open Sans"). */
    private fun familyOf(ps: String): String {
        val base = ps.substringBefore('-').removeSuffix("PSMT").removeSuffix("MT").removeSuffix("PS")
        return base.replace(Regex("(?<=[a-z])(?=[A-Z])"), " ").trim().ifEmpty { "Roboto" }
    }

    private fun toTextLayer(b: ByteBuffer, r: Rec, scale: Float, groupId: String?): PixaLayer? {
        val a = b.array()
        val end = r.tyOff + r.tyLen
        // Escala = longitud de la columna (xx, xy) de la matriz; con rotacion yy sola no vale.
        val yyScale = Math.hypot(b.getDouble(r.tyOff + 2), b.getDouble(r.tyOff + 10)).toFloat().takeIf { it > 0f } ?: 1f

        val t = indexOf(a, "Txt TEXT", r.tyOff, end)
        if (t < 0) return null
        val chars = b.getInt(t + 8)
        if (chars <= 0 || t + 12 + chars * 2 > end) return null
        val text = String(a, t + 12, chars * 2, Charsets.UTF_16BE)
            .replace('\r', '\n').trimEnd('\n')
        if (text.isBlank()) return null

        val e = indexOf(a, "EngineDatatdta", r.tyOff, end)
        if (e < 0) return null
        val elen = b.getInt(e + 14)
        if (elen <= 0 || e + 18 + elen > end) return null
        val eng = String(a, e + 18, elen, Charsets.ISO_8859_1)

        val styleAt = eng.indexOf("/StyleRun")
        val st = eng.substring(eng.indexOf("/RunArray", styleAt.coerceAtLeast(0)).coerceAtLeast(0))
        fun num(key: String) = Regex("/$key\\s+(-?[\\d.]+)").find(st)?.groupValues?.get(1)?.toFloatOrNull()
        fun flag(key: String) = Regex("/$key\\s+(true|false)").find(st)?.groupValues?.get(1) == "true"

        val fontSize = num("FontSize") ?: return null
        val values = Regex("/FillColor\\s*<<\\s*/Type\\s+\\d+\\s*/Values\\s*\\[([^\\]]*)\\]").find(st)
            ?.groupValues?.get(1)?.trim()?.split(Regex("\\s+"))?.mapNotNull { it.toFloatOrNull() }
        val color = if (values != null && values.size >= 4) {
            android.graphics.Color.argb(
                (values[0] * 255).roundToInt().coerceIn(0, 255),
                (values[1] * 255).roundToInt().coerceIn(0, 255),
                (values[2] * 255).roundToInt().coerceIn(0, 255),
                (values[3] * 255).roundToInt().coerceIn(0, 255),
            )
        } else android.graphics.Color.BLACK

        // Fuente: indice dentro de /FontSet.
        val fontIdx = num("Font")?.toInt() ?: 0
        val names = ArrayList<String>()
        var from = eng.indexOf("/FontSet")
        if (from >= 0) {
            while (true) {
                val at = eng.indexOf("/Name", from)
                if (at < 0 || (names.isNotEmpty() && eng.substring(from, at).contains(']'))) break
                val par = eng.indexOf('(', at)
                if (par < 0) break
                val (name, next) = psString(eng, par)
                names += name
                from = next
            }
        }
        val psName = names.getOrNull(fontIdx) ?: names.firstOrNull().orEmpty()

        val paraAt = eng.indexOf("/ParagraphRun")
        val just = if (paraAt >= 0) {
            Regex("/Justification\\s+(\\d)").find(eng, eng.indexOf("/RunArray", paraAt).coerceAtLeast(paraAt))
                ?.groupValues?.get(1)?.toInt() ?: 0
        } else 0
        val align = when (just) { 1 -> TextAlign.RIGHT; 2 -> TextAlign.CENTER; else -> TextAlign.LEFT }

        val sizePx = (fontSize * yyScale * scale).coerceAtLeast(4f)
        val autoLead = flag("AutoLeading")
        val leadFactor = if (autoLead) {
            Regex("/AutoLeading\\s+(\\d*\\.\\d+)").find(eng)?.groupValues?.get(1)?.toFloatOrNull() ?: 1.2f
        } else (num("Leading") ?: 0f) / fontSize
        val spec = TextSpec(
            text = text,
            font = FontRef(familyOf(psName), FontRef.Source.GOOGLE),
            sizePx = sizePx,
            color = color,
            align = align,
            bold = flag("FauxBold") || psName.contains("Bold", true),
            italic = flag("FauxItalic") || psName.contains("Italic", true) || psName.contains("Oblique", true),
            underline = flag("Underline"),
            strikethrough = flag("Strikethrough"),
            allCaps = (num("FontCaps")?.toInt() ?: 0) == 2,
            // El interlineado de Pixa se multiplica sobre la altura natural de la fuente (~1,17 em).
            lineHeightMul = (leadFactor / 1.17f).takeIf { it > 0f }?.coerceIn(0.5f, 3f) ?: 1f,
            letterSpacingEm = (num("Tracking") ?: 0f) / 1000f,
            // Cada fuente mide distinto: holgura para que no cambie el salto de linea.
            boxWidth = r.w * scale * 1.12f + 6f,
        )
        val left = r.left * scale
        val right = r.right * scale
        val tx = when (align) {
            TextAlign.LEFT -> left
            TextAlign.CENTER -> (left + right) / 2f - spec.boxWidth / 2f
            TextAlign.RIGHT -> right - spec.boxWidth
        }
        return PixaLayer(
            name = r.name.ifBlank { "Text" },
            content = LayerContent.Text(spec),
            transform = Xf(tx = tx, ty = r.top * scale),
            visible = r.visible,
            opacity = r.opacity / 255f,
            blend = blendOf(r.blendKey),
            clipToBelow = r.clipping,
            groupId = groupId,
        )
    }

    private fun blendOf(key: String): PixaBlend = when (key) {
        "mul " -> PixaBlend.MULTIPLY
        "scrn", "lddg" -> PixaBlend.SCREEN
        "over" -> PixaBlend.OVERLAY
        "sLit" -> PixaBlend.SOFT_LIGHT
        "hLit", "vLit", "lLit", "pLit" -> PixaBlend.HARD_LIGHT
        "lite", "lgCl" -> PixaBlend.LIGHTEN
        "dark", "dkCl" -> PixaBlend.DARKEN
        "diff" -> PixaBlend.DIFFERENCE
        "smud" -> PixaBlend.EXCLUSION
        "idiv", "lbrn" -> PixaBlend.COLOR_BURN
        "div " -> PixaBlend.COLOR_DODGE
        "hue " -> PixaBlend.HUE
        "sat " -> PixaBlend.SATURATION
        "colr" -> PixaBlend.COLOR
        "lum " -> PixaBlend.LUMINOSITY
        else -> PixaBlend.NORMAL // norm, pass, diss...
    }
}

package com.dskmusic.pixa.core.project

import android.graphics.Bitmap
import com.dskmusic.pixa.core.model.LayerContent
import com.dskmusic.pixa.core.model.PixaBlend
import com.dskmusic.pixa.core.model.TextAlign
import com.dskmusic.pixa.core.model.TextShape
import com.dskmusic.pixa.core.model.PixaDocument
import com.dskmusic.pixa.core.model.PixaLayer
import com.dskmusic.pixa.core.render.DocumentRenderer
import com.dskmusic.pixa.core.render.LayerRasterizer
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import kotlin.math.roundToInt

/**
 * Escritor de Photoshop (.psd): RGB 8 bits, canales RAW, con capas, carpetas, opacidad,
 * modo de fusion, visibilidad y recorte. Cada capa se escribe rasterizada (con su
 * transformacion, estilo y mascara ya aplicados), recortada a su contenido.
 *
 * ponytail: el texto, las formas y el QR salen como pixeles (no hay TySh de salida), y sin
 * compresion RLE: los archivos pesan mas pero el codigo es minimo. Anadir RLE si importa el peso.
 */
object PsdWriter {

    /** [tempDir] sirve para volcar los pixeles de las capas sin tenerlos todos en memoria. */
    fun write(
        doc: PixaDocument, renderer: DocumentRenderer, rasterizer: LayerRasterizer,
        textTemplate: ByteArray?, out: OutputStream, tempDir: File,
    ) {
        val recBuf = ByteArrayOutputStream()
        val rec = DataOutputStream(recBuf)
        val tmp = File.createTempFile("psd", ".tmp", tempDir)
        try {
            var count = 0
            DataOutputStream(BufferedOutputStream(FileOutputStream(tmp))).use { data ->
                fun emit(name: String, bmp: Bitmap?, opacity: Float, blend: PixaBlend, clip: Boolean,
                         visible: Boolean, divider: Int, ty: ByteArray? = null) {
                    writeLayer(rec, data, name, bmp, opacity, blend, clip, visible, divider, ty)
                    count++
                }

                // El fondo del lienzo no es una capa en Pixa; en PSD se anade como capa inferior.
                if (!doc.background.transparent) {
                    val bg = Bitmap.createBitmap(doc.width, doc.height, Bitmap.Config.ARGB_8888)
                    bg.eraseColor(doc.background.color)
                    emit("Background", bg, 1f, PixaBlend.NORMAL, false, true, 0)
                    bg.recycle()
                }

                var openGroup: String? = null
                fun closeGroup() {
                    val g = doc.groups.firstOrNull { it.id == openGroup } ?: return
                    emit(g.name.ifBlank { "Group" }, null, 1f, PixaBlend.NORMAL, false, g.visible,
                        if (g.collapsed) 2 else 1)
                }
                for (layer in doc.layers) {
                    val gid = layer.groupId?.takeIf { id -> doc.groups.any { it.id == id } }
                    if (gid != openGroup) {
                        if (openGroup != null) closeGroup()
                        openGroup = gid
                        if (gid != null) emit("</Layer group>", null, 1f, PixaBlend.NORMAL, false, true, 3)
                    }
                    val bmp = renderLayer(doc, renderer, layer)
                    val ty = textTemplate?.let { textBlock(layer, rasterizer, it) }
                    emit(layer.name, bmp, layer.opacity, layer.blend, layer.clipToBelow, layer.visible, 0, ty)
                    bmp.recycle()
                }
                if (openGroup != null) closeGroup()
            }

            val layerInfoLen = 2 + recBuf.size() + tmp.length().toInt()
            val padded = (layerInfoLen + 3) and 3.inv()
            val o = DataOutputStream(BufferedOutputStream(out, 1 shl 16))
            // Cabecera: 4 canales (RGB + alfa de transparencia de la imagen fusionada).
            o.writeBytes("8BPS"); o.writeShort(1); o.write(ByteArray(6))
            o.writeShort(4); o.writeInt(doc.height); o.writeInt(doc.width)
            o.writeShort(8); o.writeShort(3)
            o.writeInt(0) // datos de modo de color
            o.writeInt(0) // recursos de imagen
            o.writeInt(4 + padded + 4) // seccion de capas y mascaras
            o.writeInt(padded)
            o.writeShort(-count) // negativo: el primer alfa es la transparencia de la fusion
            recBuf.writeTo(o)
            FileInputStream(tmp).use { it.copyTo(o) }
            repeat(padded - layerInfoLen) { o.writeByte(0) }
            o.writeInt(0) // mascara global

            // Imagen fusionada, plana: compresion RAW y planos R, G, B, A.
            val merged = renderer.render(doc)
            val px = IntArray(merged.width * merged.height)
            merged.getPixels(px, 0, merged.width, 0, 0, merged.width, merged.height)
            merged.recycle()
            o.writeShort(0)
            for (shift in intArrayOf(16, 8, 0, 24)) {
                o.write(ByteArray(px.size) { (px[it] ushr shift).toByte() })
            }
            o.flush()
        } finally {
            tmp.delete()
        }
    }

    /**
     * Bloque de texto editable de Photoshop para una capa de texto sencilla. Con mascara,
     * arco, trayecto o forma el texto sale solo como pixeles (Photoshop no lo reproduciria igual).
     */
    private fun textBlock(layer: PixaLayer, rasterizer: LayerRasterizer, template: ByteArray): ByteArray? {
        val spec = (layer.content as? LayerContent.Text)?.spec ?: return null
        if (layer.mask != null || spec.path != null || spec.shape != TextShape.NONE ||
            spec.arc != 0f || spec.text.isBlank()
        ) return null
        val bmp = rasterizer.rasterize(layer) ?: return null
        val m = layer.transform.toMatrix(bmp.width, bmp.height)
        val v = FloatArray(9)
        m.getValues(v)
        // Origen del texto: linea base (aprox. 93 % del cuerpo bajo el borde superior) en el
        // extremo izquierdo, centro o derecho segun la alineacion.
        val ox = when (spec.align) {
            TextAlign.LEFT -> 0f
            TextAlign.CENTER -> bmp.width / 2f
            TextAlign.RIGHT -> bmp.width.toFloat()
        }
        val pt = floatArrayOf(ox, spec.sizePx * 0.93f)
        m.mapPoints(pt)
        return PsdTextBlock.build(
            template, spec,
            xx = v[android.graphics.Matrix.MSCALE_X].toDouble(), xy = v[android.graphics.Matrix.MSKEW_Y].toDouble(),
            yx = v[android.graphics.Matrix.MSKEW_X].toDouble(), yy = v[android.graphics.Matrix.MSCALE_Y].toDouble(),
            tx = pt[0].toDouble(), ty = pt[1].toDouble(),
        )
    }

    /** La capa sola, con su transformacion, mascara y estilo; opacidad y fusion van aparte. */
    private fun renderLayer(doc: PixaDocument, renderer: DocumentRenderer, layer: PixaLayer): Bitmap {
        val solo = doc.copy(
            layers = listOf(
                layer.copy(opacity = 1f, blend = PixaBlend.NORMAL, visible = true, clipToBelow = false, groupId = null),
            ),
            groups = emptyList(),
        )
        return renderer.render(solo, includeBackground = false)
    }

    /**
     * Escribe el registro de capa en [rec] y sus canales en [data]. [bmp] null = marcador de
     * carpeta ([divider] 1/2 cierre, 3 inicio) sin pixeles.
     */
    private fun writeLayer(
        rec: DataOutputStream, data: DataOutputStream, name: String, bmp: Bitmap?,
        opacity: Float, blend: PixaBlend, clip: Boolean, visible: Boolean, divider: Int,
        ty: ByteArray?,
    ) {
        var left = 0; var top = 0; var right = 0; var bottom = 0
        var planes: Array<ByteArray>? = null
        if (bmp != null) {
            val w = bmp.width; val h = bmp.height
            val px = IntArray(w * h)
            bmp.getPixels(px, 0, w, 0, 0, w, h)
            var minX = w; var minY = h; var maxX = -1; var maxY = -1
            for (y in 0 until h) for (x in 0 until w) {
                if (px[y * w + x] ushr 24 != 0) {
                    if (x < minX) minX = x; if (x > maxX) maxX = x
                    if (y < minY) minY = y; if (y > maxY) maxY = y
                }
            }
            if (maxX >= 0) {
                left = minX; top = minY; right = maxX + 1; bottom = maxY + 1
                val lw = right - left; val lh = bottom - top
                planes = Array(4) { ByteArray(lw * lh) }
                for (y in 0 until lh) for (x in 0 until lw) {
                    val p = px[(y + top) * w + x + left]
                    val i = y * lw + x
                    planes[0][i] = (p ushr 16).toByte()
                    planes[1][i] = (p ushr 8).toByte()
                    planes[2][i] = p.toByte()
                    planes[3][i] = (p ushr 24).toByte()
                }
            }
        }
        val chanLen = 2 + (planes?.get(0)?.size ?: 0)

        rec.writeInt(top); rec.writeInt(left); rec.writeInt(bottom); rec.writeInt(right)
        rec.writeShort(4)
        for (id in intArrayOf(0, 1, 2, -1)) { rec.writeShort(id); rec.writeInt(chanLen) }
        rec.writeBytes("8BIM"); rec.writeBytes(blendKey(blend))
        rec.writeByte((opacity * 255f).roundToInt().coerceIn(0, 255))
        rec.writeByte(if (clip) 1 else 0)
        rec.writeByte(if (visible) 8 else 10) // bit 1 = oculta
        rec.writeByte(0)

        val extra = ByteArrayOutputStream()
        val e = DataOutputStream(extra)
        e.writeInt(0) // mascara de capa: ninguna (ya va aplicada en los pixeles)
        e.writeInt(0) // rangos de fusion
        val ascii = name.map { if (it.code in 32..126) it else '_' }.joinToString("").take(31)
        e.writeByte(ascii.length); e.writeBytes(ascii)
        repeat(((1 + ascii.length + 3) and 3.inv()) - (1 + ascii.length)) { e.writeByte(0) }
        // Nombre unicode completo, relleno a multiplos de 4.
        val uni = name.toByteArray(Charsets.UTF_16BE)
        val luni = 4 + uni.size
        val luniPad = (luni + 3) and 3.inv()
        e.writeBytes("8BIM"); e.writeBytes("luni"); e.writeInt(luniPad)
        e.writeInt(name.length); e.write(uni)
        repeat(luniPad - luni) { e.writeByte(0) }
        if (divider != 0) {
            e.writeBytes("8BIM"); e.writeBytes("lsct"); e.writeInt(4); e.writeInt(divider)
        }
        if (ty != null) {
            val padTy = (ty.size + 3) and 3.inv()
            e.writeBytes("8BIM"); e.writeBytes("TySh"); e.writeInt(padTy)
            e.write(ty)
            repeat(padTy - ty.size) { e.writeByte(0) }
        }
        rec.writeInt(extra.size())
        extra.writeTo(rec)

        // Datos de canales, en el mismo orden que el registro: R, G, B, alfa.
        for (c in 0 until 4) {
            data.writeShort(0)
            planes?.get(c)?.let { data.write(it) }
        }
    }

    private fun blendKey(b: PixaBlend): String = when (b) {
        PixaBlend.NORMAL -> "norm"
        PixaBlend.MULTIPLY -> "mul "
        PixaBlend.SCREEN -> "scrn"
        PixaBlend.OVERLAY -> "over"
        PixaBlend.SOFT_LIGHT -> "sLit"
        PixaBlend.HARD_LIGHT -> "hLit"
        PixaBlend.LIGHTEN -> "lite"
        PixaBlend.DARKEN -> "dark"
        PixaBlend.DIFFERENCE -> "diff"
        PixaBlend.EXCLUSION -> "smud"
        PixaBlend.COLOR_BURN -> "idiv"
        PixaBlend.COLOR_DODGE -> "div "
        PixaBlend.HUE -> "hue "
        PixaBlend.SATURATION -> "sat "
        PixaBlend.COLOR -> "colr"
        PixaBlend.LUMINOSITY -> "lum "
    }
}

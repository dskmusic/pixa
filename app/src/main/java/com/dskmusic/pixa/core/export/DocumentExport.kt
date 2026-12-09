package com.dskmusic.pixa.core.export

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.provider.MediaStore
import com.dskmusic.pixa.core.bitmap.BitmapUtils
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Tamanos de papel en puntos (1 pt = 1/72 pulgada), en vertical. */
enum class PaperSize(val widthPt: Int, val heightPt: Int) {
    A3(842, 1191),
    A4(595, 842),
    A5(420, 595),
    B5(499, 709),
    LETTER(612, 792),
    LEGAL(612, 1008),
}

/** Como es cada pagina del documento. Una foto por pagina. */
data class PageSpec(
    val paper: PaperSize = PaperSize.A4,
    val landscape: Boolean = false,
    /** 0 = a sangre. */
    val marginPt: Float = 0f,
    val centerH: Boolean = true,
    val centerV: Boolean = true,
    val background: Int = 0xFFFFFFFF.toInt(),
) {
    val widthPt: Float get() = (if (landscape) paper.heightPt else paper.widthPt).toFloat()
    val heightPt: Float get() = (if (landscape) paper.widthPt else paper.heightPt).toFloat()
}

/** Donde cae la foto en la pagina, en puntos. [reduced] = no cabia a tamano natural. */
class Placement(val x: Float, val y: Float, val w: Float, val h: Float, val reduced: Boolean)

enum class HAlign { LEFT, CENTER, RIGHT }

enum class VAlign { TOP, MIDDLE, BOTTOM }

/**
 * Lo que se anade a cada pagina ademas de la foto.
 *
 * [titles] son los textos ya dibujados (fondo transparente y recortados al contenido). El
 * primero es el titulo: sale grande en la primera pagina (o en la portada) y, con
 * [titleAsHeader], pequeno como encabezado en las demas. Los siguientes solo van en la portada.
 */
class PageDecor(
    val titles: List<Bitmap> = emptyList(),
    val titleAsHeader: Boolean = false,
    val numbering: Boolean = false,
    /** Los textos van en una pagina de portada antes de las fotos, en vez de sobre la primera. */
    val cover: Boolean = false,
    val numberAlign: HAlign = HAlign.CENTER,
    val headerAlign: HAlign = HAlign.CENTER,
    /** Alineacion del titulo grande (portada o primera pagina) y de los textos de la portada. */
    val coverH: HAlign = HAlign.CENTER,
    val coverV: VAlign = VAlign.MIDDLE,
) {
    val title: Bitmap? get() = titles.firstOrNull()
    val hasCover: Boolean get() = cover && title != null
}

/** Un texto ya dibujado y el rectangulo (pt) donde va. */
class Overlay(val bitmap: Bitmap, val rect: RectF)

/**
 * Una pagina: la foto (null en la portada), los textos, y la linea base y la x del numero
 * (null si no hay numero).
 */
class PageLayout(
    val photo: Placement?,
    val overlays: List<Overlay>,
    val numberBaseline: Float?,
    val numberX: Float,
    val numberAlign: HAlign,
)

object DocumentExport {

    /** Una foto a tamano completo ocupa sus pixeles a esta densidad. */
    const val NATURAL_DPI = 200f

    /** Las paginas exportadas como imagen se dibujan a esta densidad (1 px de foto = 1 px de pagina). */
    const val IMAGE_DPI = 200f

    /** Tope de resolucion con la que se incrusta una foto en el PDF. */
    private const val PDF_MAX_DPI = 300f

    private const val JPEG_QUALITY = 90

    /** Separacion al borde (o al margen) del titulo y del numero, y tamano del numero, en pt. */
    private const val EDGE = 10f
    private const val GAP = 8f
    private const val NUMBER_PT = 10f
    private const val COVER_PAD = 30f

    /** Textos que caben en la portada (titulo + extras). */
    const val MAX_TEXTS = 5

    /** Color legible sobre [background]: oscuro en fondos claros y claro en oscuros. */
    fun contrast(background: Int): Int {
        val r = (background shr 16) and 0xFF
        val g = (background shr 8) and 0xFF
        val b = background and 0xFF
        return if (0.299f * r + 0.587f * g + 0.114f * b > 140f) 0xFF202020.toInt() else 0xFFF0F0F0.toInt()
    }

    fun mmToPt(mm: Int): Float = mm * 72f / 25.4f

    /**
     * Recorta los bordes transparentes: el texto se dibuja en una caja ancha y sin recortar no
     * se podria alinear a la izquierda o a la derecha.
     */
    fun trimTransparent(src: Bitmap): Bitmap {
        val w = src.width
        val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        var minX = w
        var minY = h
        var maxX = -1
        var maxY = -1
        for (y in 0 until h) {
            for (x in 0 until w) {
                if ((px[y * w + x] ushr 24) > 8) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX < 0) return src
        val out = Bitmap.createBitmap(src, minX, minY, maxX - minX + 1, maxY - minY + 1)
        if (out !== src) src.recycle()
        return out
    }

    /**
     * Tamano completo y centrado; solo se reduce (nunca se amplia ni se recorta) si no cabe
     * dentro de los margenes.
     */
    fun place(photoW: Int, photoH: Int, spec: PageSpec, top: Float = 0f, bottom: Float = 0f): Placement {
        val margin = margin(spec)
        val availW = spec.widthPt - 2 * margin
        val availH = (spec.heightPt - 2 * margin - top - bottom).coerceAtLeast(1f)
        val natural = 72f / NATURAL_DPI
        val scale = min(natural, min(availW / photoW, availH / photoH))
        val w = photoW * scale
        val h = photoH * scale
        val x = if (spec.centerH) margin + (availW - w) / 2f else margin
        val y = margin + top + if (spec.centerV) (availH - h) / 2f else 0f
        return Placement(x, y, w, h, reduced = scale < natural * 0.999f)
    }

    private fun margin(spec: PageSpec) = spec.marginPt.coerceIn(0f, min(spec.widthPt, spec.heightPt) / 2f - 1f)

    /** x de una caja de ancho [w] alineada dentro de la pagina, respetando margen y [pad]. */
    private fun alignedX(align: HAlign, w: Float, spec: PageSpec, pad: Float): Float {
        val m = margin(spec) + pad
        return when (align) {
            HAlign.LEFT -> m
            HAlign.CENTER -> (spec.widthPt - w) / 2f
            HAlign.RIGHT -> spec.widthPt - m - w
        }
    }

    /** Tamano (pt) del texto: cabe en la caja y no pasa de [maxK] pt por pixel (tope de cuerpo). */
    private fun fitted(b: Bitmap, boxW: Float, boxH: Float, maxK: Float): Pair<Float, Float> {
        val k = min(min(boxW / b.width, boxH / b.height), maxK)
        return b.width * k to b.height * k
    }

    /**
     * Pagina de foto [index]: el titulo (grande en la primera, o encabezado) y el numero
     * reservan una franja arriba y abajo, y la foto se coloca en lo que queda.
     */
    fun layout(index: Int, photoW: Int, photoH: Int, spec: PageSpec, decor: PageDecor): PageLayout {
        val margin = margin(spec)
        val u = spec.widthPt / 595f
        var top = 0f
        val overlays = ArrayList<Overlay>()
        val t = decor.title
        // Con portada el titulo grande ya esta en ella: las fotos solo llevan el encabezado.
        val first = index == 0 && !decor.hasCover
        if (t != null && (first || decor.titleAsHeader)) {
            val boxW = (spec.widthPt - 2 * margin) * if (first) 0.9f else 0.5f
            val boxH = spec.heightPt * if (first) 0.14f else 0.05f
            val (w, h) = fitted(t, boxW, boxH, (if (first) 0.25f else 0.1f) * u)
            val x = alignedX(if (first) decor.coverH else decor.headerAlign, w, spec, EDGE)
            val y = margin + EDGE
            overlays += Overlay(t, RectF(x, y, x + w, y + h))
            top = EDGE + h + GAP
        }
        val bottom = if (decor.numbering) EDGE + NUMBER_PT + GAP else 0f
        return PageLayout(
            photo = place(photoW, photoH, spec, top, bottom),
            overlays = overlays,
            numberBaseline = if (decor.numbering) spec.heightPt - margin - EDGE else null,
            numberX = alignedX(decor.numberAlign, 0f, spec, EDGE),
            numberAlign = decor.numberAlign,
        )
    }

    /** Portada: los textos apilados, alineados en horizontal y en vertical. */
    fun coverLayout(spec: PageSpec, decor: PageDecor): PageLayout {
        val u = spec.widthPt / 595f
        val sizes = decor.titles.mapIndexed { i, b ->
            if (i == 0) fitted(b, spec.widthPt * 0.8f, spec.heightPt * 0.2f, 0.45f * u)
            else fitted(b, spec.widthPt * 0.7f, spec.heightPt * 0.07f, 0.3f * u)
        }
        val gap = 14f * u
        val totalH = sizes.map { it.second }.sum() + gap * (sizes.size - 1).coerceAtLeast(0)
        val margin = margin(spec)
        var y = when (decor.coverV) {
            VAlign.TOP -> margin + COVER_PAD
            VAlign.MIDDLE -> (spec.heightPt - totalH) / 2f
            VAlign.BOTTOM -> spec.heightPt - margin - COVER_PAD - totalH
        }
        val overlays = ArrayList<Overlay>()
        decor.titles.forEachIndexed { i, b ->
            val (w, h) = sizes[i]
            val x = alignedX(decor.coverH, w, spec, COVER_PAD)
            overlays += Overlay(b, RectF(x, y, x + w, y + h))
            y += h + gap
        }
        return PageLayout(null, overlays, null, 0f, HAlign.CENTER)
    }

    /** Foto ya reescalada al tamano en pixeles que va a ocupar, sobre el fondo de la pagina. */
    private fun flattened(photo: Bitmap, pxW: Int, pxH: Int, background: Int): Bitmap {
        val out = BitmapUtils.create(pxW, pxH)
        val canvas = Canvas(out)
        canvas.drawColor(background)
        // BitmapUtils.scale filtra al reducir; dibujar directo una foto enorme daria aliasing.
        val scaled = if (pxW < photo.width || pxH < photo.height) BitmapUtils.scale(photo, pxW, pxH) else photo
        canvas.drawBitmap(scaled, null, RectF(0f, 0f, pxW.toFloat(), pxH.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
        if (scaled !== photo) scaled.recycle()
        return out
    }

    private fun drawOverlays(canvas: Canvas, l: PageLayout, pxPerPt: Float) {
        for (o in l.overlays) {
            val r = o.rect
            canvas.drawBitmap(
                o.bitmap,
                null,
                RectF(r.left * pxPerPt, r.top * pxPerPt, r.right * pxPerPt, r.bottom * pxPerPt),
                Paint(Paint.FILTER_BITMAP_FLAG),
            )
        }
    }

    /** Pagina de foto [index] como bitmap, [pxPerPt] pixeles por punto. */
    fun renderPage(
        photo: Bitmap,
        spec: PageSpec,
        pxPerPt: Float,
        index: Int = 0,
        decor: PageDecor = PageDecor(),
    ): Bitmap {
        val page = BitmapUtils.create((spec.widthPt * pxPerPt).roundToInt(), (spec.heightPt * pxPerPt).roundToInt())
        val canvas = Canvas(page)
        canvas.drawColor(spec.background)
        val l = layout(index, photo.width, photo.height, spec, decor)
        val p = l.photo!!
        val w = (p.w * pxPerPt).roundToInt().coerceAtLeast(1)
        val h = (p.h * pxPerPt).roundToInt().coerceAtLeast(1)
        val scaled = if (w < photo.width || h < photo.height) BitmapUtils.scale(photo, w, h) else photo
        canvas.drawBitmap(
            scaled,
            null,
            RectF(p.x * pxPerPt, p.y * pxPerPt, p.x * pxPerPt + w, p.y * pxPerPt + h),
            Paint(Paint.FILTER_BITMAP_FLAG),
        )
        if (scaled !== photo) scaled.recycle()
        drawOverlays(canvas, l, pxPerPt)
        l.numberBaseline?.let { baseline ->
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = contrast(spec.background)
                textSize = NUMBER_PT * pxPerPt
                textAlign = when (l.numberAlign) {
                    HAlign.LEFT -> Paint.Align.LEFT
                    HAlign.CENTER -> Paint.Align.CENTER
                    HAlign.RIGHT -> Paint.Align.RIGHT
                }
            }
            canvas.drawText((index + 1).toString(), l.numberX * pxPerPt, baseline * pxPerPt, paint)
        }
        return page
    }

    /** Pagina de portada: solo los textos sobre el fondo. */
    fun renderCover(spec: PageSpec, pxPerPt: Float, decor: PageDecor): Bitmap {
        val page = BitmapUtils.create((spec.widthPt * pxPerPt).roundToInt(), (spec.heightPt * pxPerPt).roundToInt())
        val canvas = Canvas(page)
        canvas.drawColor(spec.background)
        drawOverlays(canvas, coverLayout(spec, decor), pxPerPt)
        return page
    }

    /** Pixeles por punto para una vista previa de unos [budgetPx] pixeles en total. */
    fun previewScale(spec: PageSpec, budgetPx: Int = 1_000_000): Float =
        sqrt(budgetPx / (spec.widthPt * spec.heightPt))

    /**
     * Guarda el documento. PDF va a Descargas/Pixa; las imagenes sueltas, a Imagenes/Pixa con
     * el nombre numerado. Devuelve la primera uri, para el aviso "Ver".
     *
     * [photoAt] entrega cada foto de una en una: asi no hace falta tenerlas todas a la vez
     * mas alla de lo que ya tiene la pantalla.
     */
    fun save(
        context: Context,
        count: Int,
        photoAt: (Int) -> Bitmap,
        spec: PageSpec,
        format: ExportFormat,
        quality: Int,
        baseName: String,
        decor: PageDecor = PageDecor(),
        onProgress: (Int) -> Unit = {},
    ): Uri {
        if (format == ExportFormat.PDF) {
            val options = ExportOptions(format = ExportFormat.PDF, baseName = baseName)
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, Exporter.fileName(options))
                put(MediaStore.MediaColumns.MIME_TYPE, ExportFormat.PDF.mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/Pixa")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw ExportException("La galeria rechazo el archivo")
            try {
                val out = resolver.openOutputStream(uri) ?: throw ExportException("No se pudo abrir el archivo de salida")
                out.use { writePdf(it, spec, count, photoAt, decor, onProgress) }
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw if (e is ExportException) e else ExportException("No se pudo guardar el documento", e)
            }
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            return uri
        }

        var first: Uri? = null
        val shift = if (decor.hasCover) 1 else 0
        val total = count + shift
        val digits = total.toString().length.coerceAtLeast(2)
        for (p in 0 until total) {
            onProgress(p)
            val page = if (p < shift) {
                renderCover(spec, IMAGE_DPI / 72f, decor)
            } else {
                renderPage(photoAt(p - shift), spec, IMAGE_DPI / 72f, p - shift, decor)
            }
            try {
                val name = "${baseName}_${(p + 1).toString().padStart(digits, '0')}"
                val uri = Exporter.saveToGallery(
                    context,
                    page,
                    ExportOptions(format = format, quality = quality, baseName = name),
                )
                if (first == null) first = uri
            } finally {
                page.recycle()
            }
        }
        return first ?: throw ExportException("Documento vacio")
    }

    // ----------------------------------------------------------------------------------
    // PDF propio
    //
    // PdfDocument de Android incrusta los bitmaps sin comprimir con perdida (un PDF de
    // 20 fotos pesaria cientos de MB). Aqui cada foto y cada texto se incrustan como JPEG
    // (DCTDecode), que es una estructura PDF minima: catalogo, arbol de paginas y, por pagina,
    // la pagina, su contenido y las imagenes. Los textos van aplanados sobre el fondo
    // (sin transparencia): ocupan su propia franja y no pisan la foto.
    // ----------------------------------------------------------------------------------

    private class CountingOut(private val out: OutputStream) {
        var pos = 0L
            private set

        fun write(bytes: ByteArray) {
            out.write(bytes)
            pos += bytes.size
        }

        fun write(text: String) = write(text.toByteArray(Charsets.ISO_8859_1))
    }

    private fun n(v: Float) = String.format(Locale.US, "%.3f", v)

    private fun jpegOf(bitmap: Bitmap): ByteArray = try {
        ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }.toByteArray()
    } finally {
        bitmap.recycle()
    }

    /** Un JPEG ya codificado y su tamano en pixeles. */
    private class PdfImage(val jpeg: ByteArray, val pxW: Int, val pxH: Int)

    private fun writeImageObject(out: CountingOut, obj: Int, img: PdfImage) {
        out.write(
            "$obj 0 obj\n<< /Type /XObject /Subtype /Image /Width ${img.pxW} /Height ${img.pxH} " +
                "/ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length ${img.jpeg.size} >>\nstream\n",
        )
        out.write(img.jpeg)
        out.write("\nendstream\nendobj\n")
    }

    // Objetos: 1 catalogo, 2 arbol de paginas, 3 fuente (Helvetica, para el numero) y, por
    // pagina, STRIDE: pagina, contenido, foto y hasta MAX_TEXTS textos (los que sobran son "null").
    private const val STRIDE = 3 + MAX_TEXTS

    private fun writePdf(
        stream: OutputStream,
        spec: PageSpec,
        count: Int,
        photoAt: (Int) -> Bitmap,
        decor: PageDecor,
        onProgress: (Int) -> Unit,
    ) {
        val out = CountingOut(stream)
        val shift = if (decor.hasCover) 1 else 0
        val total = count + shift
        val offsets = LongArray(4 + STRIDE * total)
        val pageW = spec.widthPt
        val pageH = spec.heightPt
        fun rgb(c: Int) = "${n(((c shr 16) and 0xFF) / 255f)} ${n(((c shr 8) and 0xFF) / 255f)} ${n((c and 0xFF) / 255f)}"
        val bg = spec.background

        out.write("%PDF-1.4\n%\u00e2\u00e3\u00cf\u00d3\n")
        offsets[1] = out.pos
        out.write("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n")
        offsets[2] = out.pos
        val kids = (0 until total).joinToString(" ") { "${4 + STRIDE * it} 0 R" }
        out.write("2 0 obj\n<< /Type /Pages /Kids [$kids] /Count $total >>\nendobj\n")
        offsets[3] = out.pos
        out.write("3 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>\nendobj\n")

        for (p in 0 until total) {
            onProgress(p)
            val isCover = p < shift
            val i = p - shift
            val pageObj = 4 + STRIDE * p
            val contentObj = pageObj + 1
            val photoObj = pageObj + 2

            val photo = if (isCover) null else photoAt(i)
            val l = if (photo != null) layout(i, photo.width, photo.height, spec, decor) else coverLayout(spec, decor)
            val pl = l.photo
            var photoImg: PdfImage? = null
            if (photo != null && pl != null) {
                val pxW = min(photo.width, (pl.w * PDF_MAX_DPI / 72f).roundToInt()).coerceAtLeast(1)
                val pxH = min(photo.height, (pl.h * PDF_MAX_DPI / 72f).roundToInt()).coerceAtLeast(1)
                photoImg = PdfImage(jpegOf(flattened(photo, pxW, pxH, bg)), pxW, pxH)
            }
            val textImgs = l.overlays.take(MAX_TEXTS).map { o ->
                val tw = min(o.bitmap.width, (o.rect.width() * PDF_MAX_DPI / 72f).roundToInt()).coerceAtLeast(1)
                val th = (tw * o.bitmap.height.toFloat() / o.bitmap.width).roundToInt().coerceAtLeast(1)
                PdfImage(jpegOf(flattened(o.bitmap, tw, th, bg)), tw, th)
            }

            val content = StringBuilder()
            content.append("${rgb(bg)} rg 0 0 ${n(pageW)} ${n(pageH)} re f\n")
            if (pl != null) {
                content.append("q ${n(pl.w)} 0 0 ${n(pl.h)} ${n(pl.x)} ${n(pageH - pl.y - pl.h)} cm /Im0 Do Q\n")
            }
            l.overlays.take(MAX_TEXTS).forEachIndexed { k, o ->
                val r = o.rect
                content.append("q ${n(r.width())} 0 0 ${n(r.height())} ${n(r.left)} ${n(pageH - r.bottom)} cm /T$k Do Q\n")
            }
            l.numberBaseline?.let { baseline ->
                val label = (i + 1).toString()
                // Helvetica: las cifras miden 0,556 em.
                val width = label.length * 0.556f * NUMBER_PT
                val x = when (l.numberAlign) {
                    HAlign.LEFT -> l.numberX
                    HAlign.CENTER -> l.numberX - width / 2f
                    HAlign.RIGHT -> l.numberX - width
                }
                content.append(
                    "BT /F1 ${n(NUMBER_PT)} Tf ${rgb(contrast(bg))} rg " +
                        "${n(x)} ${n(pageH - baseline)} Td ($label) Tj ET\n",
                )
            }
            val contentBytes = content.toString().toByteArray(Charsets.ISO_8859_1)

            val xobjects = StringBuilder()
            if (photoImg != null) xobjects.append("/Im0 $photoObj 0 R ")
            textImgs.indices.forEach { k -> xobjects.append("/T$k ${pageObj + 3 + k} 0 R ") }

            offsets[pageObj] = out.pos
            out.write(
                "$pageObj 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 ${n(pageW)} ${n(pageH)}] " +
                    "/Contents $contentObj 0 R /Resources << /XObject << $xobjects>> /Font << /F1 3 0 R >> >> >>\nendobj\n",
            )
            offsets[contentObj] = out.pos
            out.write("$contentObj 0 obj\n<< /Length ${contentBytes.size} >>\nstream\n")
            out.write(contentBytes)
            out.write("endstream\nendobj\n")
            offsets[photoObj] = out.pos
            if (photoImg != null) writeImageObject(out, photoObj, photoImg) else out.write("$photoObj 0 obj\nnull\nendobj\n")
            for (k in 0 until MAX_TEXTS) {
                val obj = pageObj + 3 + k
                offsets[obj] = out.pos
                val img = textImgs.getOrNull(k)
                if (img != null) writeImageObject(out, obj, img) else out.write("$obj 0 obj\nnull\nendobj\n")
            }
        }

        val xref = out.pos
        out.write("xref\n0 ${offsets.size}\n0000000000 65535 f \n")
        for (k in 1 until offsets.size) {
            out.write(String.format(Locale.US, "%010d 00000 n \n", offsets[k]))
        }
        out.write("trailer\n<< /Size ${offsets.size} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
    }
}

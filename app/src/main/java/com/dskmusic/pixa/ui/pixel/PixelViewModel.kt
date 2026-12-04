package com.dskmusic.pixa.ui.pixel

import android.app.Application
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.dskmusic.pixa.R
import com.dskmusic.pixa.core.bitmap.BitmapUtils
import com.dskmusic.pixa.core.export.Exporter
import com.dskmusic.pixa.core.pixel.CustomPalette
import com.dskmusic.pixa.core.pixel.GifEncoder
import com.dskmusic.pixa.core.pixel.Painter
import com.dskmusic.pixa.core.pixel.ImportRect
import com.dskmusic.pixa.core.pixel.PixelCompose
import com.dskmusic.pixa.core.pixel.PixelImport
import com.dskmusic.pixa.core.pixel.PixelEntry
import com.dskmusic.pixa.core.pixel.PixelPalettes
import com.dskmusic.pixa.core.pixel.PixelStore
import com.dskmusic.pixa.core.pixel.PxDoc
import com.dskmusic.pixa.core.pixel.PxRect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

enum class PxTool { PENCIL, ERASER, BUCKET, PICKER, LINE, RECT, OVAL, DITHER, GRADIENT, SELECT, PAN }

enum class PxExport(val mime: String, val ext: String) {
    PNG("image/png", "png"),
    GIF("image/gif", "gif"),
    SHEET("image/png", "png"),
}

class PxOutput(val bytes: ByteArray, val mime: String, val ext: String)

/**
 * Estado de la herramienta de Pixel Art: galeria de proyectos y editor, en un solo
 * ViewModel para que sobrevivan juntos a la navegacion.
 *
 * El documento es inmutable: durante un trazo se edita una copia de la celda activa (que ya
 * cuelga del documento visible) y al soltar se apila el documento anterior para deshacer.
 */
class PixelViewModel(app: Application) : AndroidViewModel(app) {

    private val store = PixelStore(app.filesDir)
    private fun str(@StringRes id: Int, vararg args: Any): String =
        getApplication<Application>().getString(id, *args)

    var message by mutableStateOf<String?>(null)

    // ================================================================ galeria

    var entries by mutableStateOf<List<PixelEntry>>(emptyList())
        private set
    val thumbs = mutableStateMapOf<String, ImageBitmap>()
    private val loadingThumbs = HashSet<String>()

    fun refresh() {
        viewModelScope.launch { entries = withContext(Dispatchers.IO) { store.list() } }
    }

    fun requestThumb(id: String) {
        if (thumbs.containsKey(id) || !loadingThumbs.add(id)) return
        viewModelScope.launch {
            val bmp = withContext(Dispatchers.IO) {
                runCatching { BitmapFactory.decodeFile(store.thumbFile(id).absolutePath) }.getOrNull()
            }
            loadingThumbs.remove(id)
            if (bmp != null) thumbs[id] = bmp.asImageBitmap()
        }
    }

    fun defaultName(): String = str(R.string.px_default_name, entries.size + 1)

    fun rename(id: String, name: String) {
        val n = name.trim().ifEmpty { return }
        viewModelScope.launch {
            withContext(Dispatchers.IO) { store.rename(id, n) }
            if (id == projectId) projectName = n
            refresh()
        }
    }

    fun duplicate(e: PixelEntry) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { store.duplicate(e.id, str(R.string.px_copy_name, e.name)) }
            refresh()
        }
    }

    fun delete(id: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { store.delete(id) }
            thumbs.remove(id)
            refresh()
        }
    }

    // ================================================================= editor

    var inEditor by mutableStateOf(false)
        private set
    private var projectId: String? = null
    var projectName by mutableStateOf("")
        private set
    var doc by mutableStateOf(PxDoc.blank(32, 32, 0, ""))
        private set

    /** Se incrementa con cada cambio en pixeles (que no cambia la referencia del documento). */
    var version by mutableIntStateOf(0)
        private set
    var frame by mutableIntStateOf(0)
        private set
    var layer by mutableIntStateOf(0)
        private set
    var dirty by mutableStateOf(false)
        private set

    var tool by mutableStateOf(PxTool.PENCIL)
    var primary by mutableIntStateOf(0xFF000000.toInt())
    var secondary by mutableIntStateOf(0xFFFFFFFF.toInt())
    var brush by mutableIntStateOf(1)
    var round by mutableStateOf(false)
    var filled by mutableStateOf(false)
    var mirrorX by mutableStateOf(false)
    var mirrorY by mutableStateOf(false)
    var grid by mutableStateOf(false)
    var checker by mutableStateOf(true)
    var onion by mutableStateOf(false)

    var palette by mutableStateOf(PixelPalettes.builtIn[0].colors)
        private set
    var recents by mutableStateOf<List<Int>>(emptyList())
        private set
    var customPalettes by mutableStateOf<List<CustomPalette>>(emptyList())
        private set

    var sel by mutableStateOf<PxRect?>(null)
        private set

    private val undoStack = ArrayList<PxDoc>()
    private val redoStack = ArrayList<PxDoc>()
    var canUndo by mutableStateOf(false)
        private set
    var canRedo by mutableStateOf(false)
        private set

    // ---- vista (zoom y desplazamiento) ----
    var cell by mutableFloatStateOf(8f)
        private set
    var offset by mutableStateOf(Offset.Zero)
        private set
    private var viewW = 0
    private var viewH = 0
    private var needFit = true

    fun createProject(name: String, w: Int, h: Int, bg: Int) {
        val d = PxDoc.blank(w.coerceIn(1, PxDoc.MAX_SIDE), h.coerceIn(1, PxDoc.MAX_SIDE), bg, str(R.string.px_layer_n, 1))
        val n = name.trim().ifEmpty { defaultName() }
        val pal = PixelPalettes.builtIn[0].colors
        viewModelScope.launch {
            val entry = withContext(Dispatchers.IO) { store.save(null, n, d, pal, makeThumb(d)) }
            projectId = entry.id
            thumbs.remove(entry.id)
            enter(d, n, pal)
            refresh()
        }
    }

    fun openProject(id: String) {
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) { runCatching { store.load(id) }.getOrNull() }
            val name = entries.firstOrNull { it.id == id }?.name.orEmpty()
            if (loaded == null) { message = str(R.string.px_open_error); return@launch }
            projectId = id
            enter(loaded.first, name, loaded.second.ifEmpty { PixelPalettes.builtIn[0].colors })
        }
    }

    private fun enter(d: PxDoc, name: String, pal: List<Int>) {
        doc = d; projectName = name; palette = pal
        frame = 0; layer = d.layerCount - 1
        undoStack.clear(); redoStack.clear(); syncUndo()
        sel = null; dirty = false; tool = PxTool.PENCIL; imp = null
        primary = pal.firstOrNull() ?: 0xFF000000.toInt()
        needFit = true
        inEditor = true
        version++
    }

    fun closeEditor() {
        cancelStroke()
        imp = null
        inEditor = false
        refresh()
    }

    fun save(then: () -> Unit = {}) {
        val id = projectId ?: return
        cancelStroke()
        val d = doc; val name = projectName; val pal = palette
        viewModelScope.launch {
            withContext(Dispatchers.IO) { store.save(id, name, d, pal, makeThumb(d)) }
            thumbs.remove(id)
            dirty = false
            message = str(R.string.px_saved)
            refresh()
            then()
        }
    }

    /** Guardado silencioso al salir de la app con cambios pendientes. */
    fun autosave() {
        val id = projectId ?: return
        if (!inEditor || !dirty) return
        val d = doc; val name = projectName; val pal = palette
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { store.save(id, name, d, pal, makeThumb(d)) }
            thumbs.remove(id)
        }
    }

    private fun makeThumb(d: PxDoc): ByteArray {
        val px = IntArray(d.w * d.h)
        PixelCompose.frame(d, 0, px)
        val (t, tw, th) = PixelCompose.thumb(px, d.w, d.h, 160)
        return encodePng(t, tw, th)
    }

    private fun encodePng(px: IntArray, w: Int, h: Int): ByteArray {
        val bmp = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        return out.toByteArray()
    }

    fun renameProject(name: String) {
        val id = projectId ?: return
        val n = name.trim().ifEmpty { return }
        projectName = n
        rename(id, n)
    }

    // ================================================================== vista

    fun setViewSize(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        val dx = (w - viewW) / 2f
        val dy = (h - viewH) / 2f
        val first = viewW == 0
        viewW = w; viewH = h
        // Solo se reajusta al abrir; si cambia la altura (paneles, opciones) se conserva el zoom.
        if (needFit || first) fit() else offset = Offset(offset.x + dx, offset.y + dy)
    }

    fun fit() {
        if (viewW <= 0) return
        val k = min(viewW.toFloat() / doc.w, viewH.toFloat() / doc.h)
        // Escala entera cuando cabe: los pixeles se ven todos del mismo tamano.
        cell = (if (k >= 1f) floor(k) else k).coerceAtLeast(0.25f)
        offset = Offset((viewW - doc.w * cell) / 2f, (viewH - doc.h * cell) / 2f)
        needFit = false
    }

    fun zoomBy(factor: Float, cx: Float, cy: Float, panX: Float, panY: Float) {
        val nc = (cell * factor).coerceIn(0.25f, 80f)
        val k = nc / cell
        offset = Offset(cx - (cx - offset.x) * k + panX, cy - (cy - offset.y) * k + panY)
        cell = nc
    }

    fun panBy(dx: Float, dy: Float) { offset = Offset(offset.x + dx, offset.y + dy) }

    fun pixelX(sx: Float): Int = floor((sx - offset.x) / cell).toInt()
    fun pixelY(sy: Float): Int = floor((sy - offset.y) / cell).toInt()

    // ============================================================== historial

    private val undoLimit: Int get() = (24_000_000 / max(1, doc.w * doc.h)).coerceIn(10, 100)

    private fun syncUndo() { canUndo = undoStack.isNotEmpty(); canRedo = redoStack.isNotEmpty() }

    private fun pushUndo(old: PxDoc) {
        undoStack.add(old)
        if (undoStack.size > undoLimit) undoStack.removeAt(0)
        redoStack.clear()
        dirty = true
        syncUndo()
    }

    /** Cambio estructural (capas, fotogramas...): un paso de historial. */
    private fun commit(next: PxDoc) {
        pushUndo(doc)
        doc = next
        clampIndices()
        version++
    }

    private fun clampIndices() {
        frame = frame.coerceIn(0, doc.frameCount - 1)
        layer = layer.coerceIn(0, doc.layerCount - 1)
    }

    fun undo() {
        if (imp != null) return
        cancelStroke()
        if (undoStack.isEmpty()) return
        redoStack.add(doc)
        doc = undoStack.removeAt(undoStack.size - 1)
        afterHistory()
    }

    fun redo() {
        if (imp != null) return
        cancelStroke()
        if (redoStack.isEmpty()) return
        undoStack.add(doc)
        doc = redoStack.removeAt(redoStack.size - 1)
        afterHistory()
    }

    private fun afterHistory() {
        clampIndices(); dirty = true; sel = null; syncUndo(); version++
    }

    // =============================================================== trazos

    private var pre: PxDoc? = null
    private var work: IntArray? = null
    private var base: IntArray? = null
    private var sx = 0
    private var sy = 0
    private var lx = 0
    private var ly = 0
    private var selMode = 0 // 0 nada, 1 creando, 2 moviendo
    private var floating: IntArray? = null
    private var floatRect: PxRect? = null
    private var moveBase: IntArray? = null

    private fun painter(): Painter = Painter(work!!, doc.w, doc.h).also {
        it.mirrorX = mirrorX; it.mirrorY = mirrorY
    }

    private fun startEdit(): Boolean {
        if (!doc.layers[layer].visible) { message = str(R.string.px_layer_hidden); return false }
        pre = doc
        base = doc.cel(frame, layer)
        work = base!!.copyOf()
        doc = doc.withCel(frame, layer, work!!)
        return true
    }

    fun strokeBegin(x: Int, y: Int) {
        if (tool == PxTool.PAN) return
        sx = x; sy = y; lx = x; ly = y
        when (tool) {
            PxTool.PICKER -> { pick(x, y); return }
            PxTool.SELECT -> { selectBegin(x, y); return }
            else -> {}
        }
        if (!startEdit()) return
        val p = painter()
        when (tool) {
            PxTool.PENCIL -> p.stamp(x, y, brush, round, primary)
            PxTool.ERASER -> p.stamp(x, y, brush, round, 0)
            PxTool.DITHER -> { p.checker = true; p.stamp(x, y, brush, round, primary) }
            PxTool.BUCKET -> p.fill(x, y, primary)
            PxTool.LINE, PxTool.RECT, PxTool.OVAL -> shapeUpdate(x, y)
            else -> {}
        }
        version++
    }

    fun strokeMove(x: Int, y: Int) {
        if (x == lx && y == ly) return
        when (tool) {
            PxTool.PICKER -> { pick(x, y); lx = x; ly = y; return }
            PxTool.SELECT -> { selectMove(x, y); lx = x; ly = y; return }
            else -> {}
        }
        if (work == null) return
        when (tool) {
            PxTool.PENCIL -> painter().line(lx, ly, x, y, brush, round, primary)
            PxTool.ERASER -> painter().line(lx, ly, x, y, brush, round, 0)
            PxTool.DITHER -> painter().also { it.checker = true }.line(lx, ly, x, y, brush, round, primary)
            PxTool.LINE, PxTool.RECT, PxTool.OVAL, PxTool.GRADIENT -> shapeUpdate(x, y)
            else -> {}
        }
        lx = x; ly = y
        version++
    }

    /** Las formas se redibujan completas desde la celda original en cada movimiento. */
    private fun shapeUpdate(x: Int, y: Int) {
        val w = work ?: return
        System.arraycopy(base!!, 0, w, 0, w.size)
        val p = painter()
        when (tool) {
            PxTool.LINE -> p.line(sx, sy, x, y, brush, round, primary)
            PxTool.RECT -> p.rect(sx, sy, x, y, filled, brush, round, primary)
            PxTool.OVAL -> p.oval(sx, sy, x, y, filled, brush, primary)
            PxTool.GRADIENT -> p.gradient(sx, sy, x, y, primary, secondary, sel)
            else -> {}
        }
    }

    fun strokeEnd() {
        // Una seleccion arrastrada fuera del lienzo se recorta: las operaciones posteriores
        // no admiten rectangulos con bordes fuera de rango.
        if (tool == PxTool.SELECT && selMode == 2) {
            sel = sel?.let { PxRect.of(it.l, it.t, it.r, it.b, doc.w, doc.h) }
        }
        if (tool == PxTool.SELECT) {
            if (selMode == 1) {
                val s = sel
                if (s != null && s.width == 1 && s.height == 1 && sx == lx && sy == ly) sel = null
            }
            selMode = 0
        }
        val w = work
        val p = pre
        if (w != null && p != null) {
            if (!w.contentEquals(base!!)) {
                pushUndo(p)
                if (tool != PxTool.ERASER && tool != PxTool.SELECT) addRecent(primary)
            } else {
                doc = p
            }
        }
        work = null; pre = null; base = null; floating = null; moveBase = null; floatRect = null
        version++
    }

    /** Un segundo dedo en pantalla: se abandona el trazo sin dejar rastro. */
    fun cancelStroke() {
        val p = pre
        if (p != null) doc = p
        if (selMode == 2) sel = floatRect ?: sel
        work = null; pre = null; base = null; floating = null; moveBase = null; floatRect = null
        selMode = 0
        version++
    }

    private fun pick(x: Int, y: Int) {
        if (x !in 0 until doc.w || y !in 0 until doc.h) return
        val px = IntArray(doc.w * doc.h)
        PixelCompose.frame(doc, frame, px)
        val c = px[y * doc.w + x]
        if (c ushr 24 != 0) primary = c
    }

    // ============================================================ seleccion

    private fun selectBegin(x: Int, y: Int) {
        val s = sel
        if (s != null && s.contains(x, y)) {
            if (!startEdit()) return
            floatRect = s
            floating = Painter.copyRegion(base!!, doc.w, s)
            Painter.clearRegion(work!!, doc.w, s)
            moveBase = work!!.copyOf()
            selMode = 2
        } else {
            selMode = 1
            sel = PxRect.of(x, y, x, y, doc.w, doc.h)
        }
        version++
    }

    private fun selectMove(x: Int, y: Int) {
        if (selMode == 1) {
            sel = PxRect.of(sx, sy, x, y, doc.w, doc.h)
        } else if (selMode == 2) {
            val fr = floatRect ?: return
            val dx = x - sx
            val dy = y - sy
            val w = work ?: return
            System.arraycopy(moveBase!!, 0, w, 0, w.size)
            Painter.pasteRegion(w, doc.w, doc.h, floating!!, fr.width, fr.height, fr.l + dx, fr.t + dy)
            sel = fr.shifted(dx, dy)
        }
        version++
    }

    fun selectAll() { sel = PxRect(0, 0, doc.w - 1, doc.h - 1); version++ }
    fun deselect() { sel = null; version++ }

    /** Borra el contenido de la seleccion. */
    fun deleteSelection() {
        val s = sel ?: return
        if (!startEdit()) return
        Painter.clearRegion(work!!, doc.w, s)
        strokeEnd()
    }

    fun flipSelection(horizontal: Boolean) {
        val s = sel ?: return
        if (!startEdit()) return
        val flipped = Painter.flipRegion(Painter.copyRegion(base!!, doc.w, s), s.width, s.height, horizontal)
        Painter.clearRegion(work!!, doc.w, s)
        Painter.pasteRegion(work!!, doc.w, doc.h, flipped, s.width, s.height, s.l, s.t)
        strokeEnd()
    }

    // ============================================================ importar imagen

    /** Imagen importada pendiente de aplicar: origen, tamano y rectangulo en coordenadas de lienzo. */
    class ImportState(val src: IntArray, val sw: Int, val sh: Int, val rect: ImportRect)

    var imp by mutableStateOf<ImportState?>(null)
        private set

    private var impMode = 0 // 0 nada, 1 mover, 2 redimensionar
    private var impHx = 0
    private var impHy = 0
    private var impStart = ImportRect(0f, 0f, 1f, 1f)
    private var impDocX = 0f
    private var impDocY = 0f

    fun importFromUri(uri: Uri) {
        viewModelScope.launch {
            val bmp = withContext(Dispatchers.IO) {
                runCatching { BitmapUtils.decodeUri(getApplication<Application>(), uri, 1024) }.getOrNull()
            }
            if (bmp == null) message = str(R.string.px_import_error) else startImport(bmp)
        }
    }

    fun startImport(bmp: Bitmap) {
        if (!doc.canAddLayer()) { message = str(R.string.px_limit_layers); return }
        val px = IntArray(bmp.width * bmp.height)
        bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        cancelStroke()
        imp = ImportState(px, bmp.width, bmp.height, PixelImport.fit(bmp.width, bmp.height, doc.w, doc.h))
    }

    private fun setRect(r: ImportRect) { imp?.let { imp = ImportState(it.src, it.sw, it.sh, r) } }

    fun importFit() { imp?.let { setRect(PixelImport.fit(it.sw, it.sh, doc.w, doc.h)) } }

    /** Estira la imagen hasta cubrir todo el lienzo, sin respetar la proporcion. */
    fun importFill() { setRect(ImportRect(0f, 0f, doc.w.toFloat(), doc.h.toFloat())) }

    fun importCancel() { imp = null; impMode = 0 }

    fun importApply() {
        val s = imp ?: return
        val out = PixelImport.render(s.src, s.sw, s.sh, s.rect, doc.w, doc.h)
        val next = doc.addLayer(layer, str(R.string.px_layer_image)).withCel(frame, layer + 1, out)
        imp = null; impMode = 0
        commit(next)
        layer += 1
    }

    fun importBegin(sx: Float, sy: Float) {
        val s = imp ?: return
        val r = s.rect
        val l = offset.x + r.x * cell
        val t = offset.y + r.y * cell
        val rr = l + r.w * cell
        val b = t + r.h * cell
        // Tiradores: esquinas y puntos medios de los lados; gana el mas cercano al dedo.
        var best = -1f
        var bhx = 0
        var bhy = 0
        for (hy in -1..1) for (hx in -1..1) {
            if (hx == 0 && hy == 0) continue
            val px = l + (rr - l) * (hx + 1) / 2f
            val py = t + (b - t) * (hy + 1) / 2f
            val d = kotlin.math.hypot(sx - px, sy - py)
            if (d <= 56f && (best < 0f || d < best)) { best = d; bhx = hx; bhy = hy }
        }
        impDocX = (sx - offset.x) / cell
        impDocY = (sy - offset.y) / cell
        impStart = r
        impMode = when {
            best >= 0f -> { impHx = bhx; impHy = bhy; 2 }
            sx in l..rr && sy in t..b -> 1
            else -> 0
        }
    }

    fun importMove(sx: Float, sy: Float) {
        if (imp == null || impMode == 0) return
        val px = (sx - offset.x) / cell
        val py = (sy - offset.y) / cell
        val st = impStart
        if (impMode == 1) {
            setRect(st.copy(x = st.x + (px - impDocX), y = st.y + (py - impDocY)))
            return
        }
        val minSize = 1f
        val left = st.x
        val top = st.y
        val right = st.x + st.w
        val bottom = st.y + st.h
        if (impHx != 0 && impHy != 0) {
            // Esquina: se conserva la proporcion y el vertice opuesto queda fijo.
            val ax = if (impHx > 0) left else right
            val ay = if (impHy > 0) top else bottom
            val wantW = if (impHx > 0) px - ax else ax - px
            val wantH = if (impHy > 0) py - ay else ay - py
            val k = max(wantW / st.w, wantH / st.h).coerceAtLeast(minSize / min(st.w, st.h))
            val nw = st.w * k
            val nh = st.h * k
            setRect(ImportRect(if (impHx > 0) ax else ax - nw, if (impHy > 0) ay else ay - nh, nw, nh))
        } else {
            // Lado: estira solo en esa direccion.
            var l2 = left; var r2 = right; var t2 = top; var b2 = bottom
            if (impHx > 0) r2 = max(px, left + minSize) else if (impHx < 0) l2 = min(px, right - minSize)
            if (impHy > 0) b2 = max(py, top + minSize) else if (impHy < 0) t2 = min(py, bottom - minSize)
            setRect(ImportRect(l2, t2, r2 - l2, b2 - t2))
        }
    }

    fun importEnd() { impMode = 0 }

    // ============================================================= colores

    private fun addRecent(c: Int) {
        if (c ushr 24 == 0) return
        recents = (listOf(c) + recents.filter { it != c }).take(12)
    }

    fun applyPalette(colors: List<Int>) { palette = colors; dirty = true }

    fun addToPalette(c: Int) {
        if (c !in palette && palette.size < 256) { palette = palette + c; dirty = true }
    }

    fun paletteFromImage() {
        val colors = PixelPalettes.fromDoc(doc)
        if (colors.isNotEmpty()) { palette = colors; dirty = true }
    }

    fun savePaletteAs(name: String) {
        val n = name.trim().ifEmpty { return }
        val list = customPalettes.filterNot { it.name == n } + CustomPalette(n, palette)
        customPalettes = list
        viewModelScope.launch(Dispatchers.IO) { store.savePalettes(list) }
    }

    fun deletePalette(p: CustomPalette) {
        val list = customPalettes - p
        customPalettes = list
        viewModelScope.launch(Dispatchers.IO) { store.savePalettes(list) }
    }

    fun swapColors() { val t = primary; primary = secondary; secondary = t }

    // ============================================================== capas

    fun selectLayer(i: Int) { layer = i.coerceIn(0, doc.layerCount - 1) }

    fun addLayer() {
        if (!doc.canAddLayer()) { message = str(R.string.px_limit_layers); return }
        val next = doc.addLayer(layer, str(R.string.px_layer_n, doc.layerCount + 1))
        commit(next); layer = (layer + 1).coerceAtMost(doc.layerCount - 1)
    }

    fun duplicateLayer() {
        if (!doc.canAddLayer()) { message = str(R.string.px_limit_layers); return }
        val next = doc.duplicateLayer(layer, str(R.string.px_copy_name, doc.layers[layer].name))
        commit(next); layer += 1
    }

    fun deleteLayer() { if (doc.layerCount > 1) commit(doc.deleteLayer(layer)) }

    fun moveLayer(delta: Int) {
        val to = layer + delta
        if (to !in 0 until doc.layerCount) return
        commit(doc.moveLayer(layer, to)); layer = to
    }

    fun mergeDown() { if (layer > 0) { val l = layer; commit(doc.mergeDown(l)); layer = l - 1 } }

    fun toggleLayerVisible(i: Int) = commit(doc.withLayerMeta(i) { it.copy(visible = !it.visible) })

    fun renameLayer(i: Int, name: String) {
        val n = name.trim().ifEmpty { return }
        commit(doc.withLayerMeta(i) { it.copy(name = n) })
    }

    /** El deslizador cambia la opacidad sin historial hasta soltar. */
    fun setLayerOpacity(i: Int, v: Int) {
        doc = doc.withLayerMeta(i) { it.copy(opacity = v.coerceIn(0, 100)) }
        dirty = true; version++
    }

    // ========================================================== fotogramas

    fun selectFrame(i: Int) { frame = i.coerceIn(0, doc.frameCount - 1); sel = null; version++ }

    fun addFrame(duplicate: Boolean) {
        if (!doc.canAddFrame()) { message = str(R.string.px_limit_frames); return }
        commit(doc.addFrame(frame, duplicate)); frame += 1; version++
    }

    fun deleteFrame() { if (doc.frameCount > 1) { commit(doc.deleteFrame(frame)); version++ } }

    fun moveFrame(delta: Int) {
        val to = frame + delta
        if (to !in 0 until doc.frameCount) return
        commit(doc.moveFrame(frame, to)); frame = to
    }

    fun setFps(v: Int) { doc = doc.copy(fps = v.coerceIn(1, 30)); dirty = true }

    // ============================================================ exportacion

    /** Mayor ampliacion permitida: el lado de salida no pasa de 4096 (2048 en GIF). */
    fun maxScale(kind: PxExport): Int {
        val limit = if (kind == PxExport.GIF) 2048 else 4096
        return (limit / max(doc.w, doc.h)).coerceIn(1, 32)
    }

    private fun build(kind: PxExport, scale: Int): PxOutput {
        val d = doc
        val k = scale.coerceIn(1, maxScale(kind))
        fun comp(f: Int): IntArray {
            val px = IntArray(d.w * d.h)
            PixelCompose.frame(d, f, px)
            return PixelCompose.upscale(px, d.w, d.h, k)
        }
        val w = d.w * k
        val h = d.h * k
        return when (kind) {
            PxExport.PNG -> PxOutput(encodePng(comp(frame), w, h), kind.mime, kind.ext)
            PxExport.GIF -> PxOutput(
                GifEncoder.encode(List(d.frameCount) { comp(it) }, w, h, d.fps), kind.mime, kind.ext,
            )
            PxExport.SHEET -> {
                val cols = min(d.frameCount, max(1, 4096 / w))
                val (px, sw, sh) = PixelCompose.sheet(List(d.frameCount) { comp(it) }, w, h, cols)
                PxOutput(encodePng(px, sw, sh), kind.mime, kind.ext)
            }
        }
    }

    private fun safeName(): String =
        projectName.replace(Regex("[^A-Za-z0-9 _.-]"), "_").trim().ifEmpty { "pixel_art" }

    fun suggestedFileName(kind: PxExport): String =
        safeName() + (if (kind == PxExport.SHEET) "_sheet" else "") + "." + kind.ext

    fun exportToGallery(kind: PxExport, scale: Int) {
        cancelStroke()
        viewModelScope.launch {
            val ok = withContext(Dispatchers.Default) {
                runCatching { insertGallery(build(kind, scale)) }.getOrDefault(false)
            }
            message = str(if (ok) R.string.px_export_ok else R.string.px_export_fail)
        }
    }

    private fun insertGallery(out: PxOutput): Boolean {
        val resolver = getApplication<Application>().contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, safeName() + "." + out.ext)
            put(MediaStore.Images.Media.MIME_TYPE, out.mime)
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Pixa")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
        val stream = resolver.openOutputStream(uri)
        if (stream == null) { resolver.delete(uri, null, null); return false }
        stream.use { it.write(out.bytes) }
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        return true
    }

    fun exportToUri(uri: Uri, kind: PxExport, scale: Int) {
        cancelStroke()
        viewModelScope.launch {
            val ok = withContext(Dispatchers.Default) {
                runCatching {
                    val out = build(kind, scale)
                    getApplication<Application>().contentResolver.openOutputStream(uri, "wt")!!
                        .use { it.write(out.bytes) }
                }.isSuccess
            }
            message = str(if (ok) R.string.px_export_ok else R.string.px_export_fail)
        }
    }

    fun share(kind: PxExport, scale: Int, onReady: (Intent) -> Unit) {
        cancelStroke()
        viewModelScope.launch {
            val intent = withContext(Dispatchers.Default) {
                runCatching {
                    val out = build(kind, scale)
                    val dir = File(getApplication<Application>().cacheDir, "shared").apply { mkdirs() }
                    val file = File(dir, suggestedFileName(kind))
                    file.writeBytes(out.bytes)
                    val uri = Exporter.fileUri(getApplication<Application>(), file)
                    Intent.createChooser(Exporter.shareIntent(uri, out.mime), null)
                }.getOrNull()
            }
            if (intent == null) message = str(R.string.px_export_fail) else onReady(intent)
        }
    }

    /** Composicion del fotograma [f] para pintarla en pantalla; con papel cebolla opcional. */
    fun composeInto(out: IntArray, f: Int, withOnion: Boolean) {
        if (withOnion) PixelCompose.frameWithOnion(doc, f, out) else PixelCompose.frame(doc, f, out)
    }

    // Al final de la clase: las propiedades de arriba ya estan inicializadas.
    init {
        refresh()
        viewModelScope.launch { customPalettes = withContext(Dispatchers.IO) { store.loadPalettes() } }
    }
}

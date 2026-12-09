package com.dskmusic.pixa.ui.stitch

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import com.dskmusic.pixa.ui.common.PixaToastHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dskmusic.pixa.R
import com.dskmusic.pixa.core.bitmap.BitmapUtils
import com.dskmusic.pixa.core.model.CanvasBackground
import com.dskmusic.pixa.core.model.LayerContent
import com.dskmusic.pixa.core.model.PixaDocument
import com.dskmusic.pixa.core.model.PixaLayer
import com.dskmusic.pixa.core.model.Xf
import com.dskmusic.pixa.data.settings.PixaSettings
import com.dskmusic.pixa.pixa
import com.dskmusic.pixa.ui.common.EditorMessages
import com.dskmusic.pixa.ui.common.GeneratorActions
import com.dskmusic.pixa.ui.common.GeneratorPreview
import com.dskmusic.pixa.ui.common.IntSliderRow
import com.dskmusic.pixa.ui.common.OptionRow
import com.dskmusic.pixa.ui.common.PixaTopBar
import com.dskmusic.pixa.ui.common.rememberLeaveGuard
import com.dskmusic.pixa.core.project.DraftStore
import com.dskmusic.pixa.ui.common.DraftSnapshot
import com.dskmusic.pixa.ui.common.rememberDraft
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import com.dskmusic.pixa.ui.common.SectionTitle
import com.dskmusic.pixa.ui.common.ToggleRow
import com.dskmusic.pixa.ui.common.rememberMultiImagePicker
import com.dskmusic.pixa.ui.editor.EditorViewModel
import com.dskmusic.pixa.ui.editor.panels.ColorRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.rememberCoroutineScope
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import com.dskmusic.pixa.core.export.DocumentExport
import com.dskmusic.pixa.core.export.ExportFormat
import com.dskmusic.pixa.core.export.HAlign
import com.dskmusic.pixa.core.export.PageDecor
import com.dskmusic.pixa.core.export.VAlign
import com.dskmusic.pixa.ui.common.pageSwipe
import com.dskmusic.pixa.core.export.PageSpec
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.DisposableEffect
import com.dskmusic.pixa.core.bitmap.BitmapStore
import com.dskmusic.pixa.core.model.FillSpec
import com.dskmusic.pixa.core.model.FontRef
import com.dskmusic.pixa.core.model.TextAlign
import com.dskmusic.pixa.core.model.TextSpec
import com.dskmusic.pixa.core.render.TextRenderer
import com.dskmusic.pixa.core.render.TextTextures
import com.dskmusic.pixa.ui.editor.panels.PRESETS
import com.dskmusic.pixa.ui.editor.panels.TextPreset
import com.dskmusic.pixa.ui.editor.panels.TextPresetsBrowser
import com.dskmusic.pixa.ui.editor.panels.withPreset
import com.dskmusic.pixa.core.export.PaperSize

/** Foto de la tira: el bitmap para la miniatura y su id para la capa. */
private class StitchPhoto(val bitmap: Bitmap, val bitmapId: String) {
    val width: Int get() = bitmap.width
    val height: Int get() = bitmap.height
}

private val DRAFT_JSON = Json { encodeDefaults = true; ignoreUnknownKeys = true }

/** Estado de "unir fotos" para recuperarlo tras un cierre inesperado. */
@Serializable
private class StitchDraft(
    val photoIds: List<String>,
    val horizontal: Boolean,
    val match: Boolean,
    val gap: Int,
    val background: Int,
    val document: Boolean = false,
    val paper: String = "A4",
    val landscape: Boolean = false,
    val bleed: Boolean = true,
    val marginMm: Int = 10,
    val centerH: Boolean = true,
    val centerV: Boolean = true,
    val outFormat: String = "PDF",
    val numbering: Boolean = false,
    val titleOn: Boolean = false,
    val titleText: String = "",
    val titleHeader: Boolean = false,
    val titlePreset: Int = -1,
    val titleCover: Boolean = false,
    val titleTexts: List<String> = emptyList(),
    val titlePresets: List<Int> = emptyList(),
    val numberAlign: Int = 1,
    val headerAlign: Int = 1,
    val coverH: Int = 1,
    val coverV: Int = 1,
)

/** Un texto del titulo / portada con su plantilla (null = sin plantilla). */
private data class TitleItem(val text: String, val preset: TextPreset?)

private fun alignLabel(context: android.content.Context, a: HAlign) = context.getString(
    when (a) {
        HAlign.LEFT -> R.string.doc_left
        HAlign.CENTER -> R.string.doc_center
        HAlign.RIGHT -> R.string.doc_right
    },
)

private fun alignLabel(context: android.content.Context, a: VAlign) = context.getString(
    when (a) {
        VAlign.TOP -> R.string.doc_top
        VAlign.MIDDLE -> R.string.doc_middle
        VAlign.BOTTOM -> R.string.doc_bottom
    },
)

/** Las tres formas de unir: tira horizontal, tira vertical o documento de una foto por pagina. */
private enum class StitchMode { HORIZONTAL, VERTICAL, DOCUMENT }

/** Formatos de salida del documento; el primero es el de por defecto. */
private val DOC_FORMATS = listOf(ExportFormat.PDF, ExportFormat.JPEG, ExportFormat.PNG, ExportFormat.WEBP)

/** Tope del lado mayor del resultado, igual que el del lienzo del editor. */
private const val MAX_SIDE = 8192f

/** Maximo de fotos por tira: mas que esto no se distingue en pantalla. */
private const val MAX_PHOTOS = 20

/** Tope al que se puede ampliar, solo mientras dura esta pantalla (el selector admite hasta 100). */
private const val EXTENDED_MAX_PHOTOS = 60

/**
 * Unir fotos en una tira (requisito 23).
 *
 * Las fotos no se reescalan en memoria: se colocan con la escala del propio
 * transform de cada capa, asi que ajustar al alto comun o cambiar la separacion no
 * vuelve a decodificar nada y el documento que sale al editor sigue teniendo las fotos
 * a resolucion completa, cada una en su capa.
 */
@Composable
fun StitchScreen(
    editor: EditorViewModel,
    initialPhotos: List<Uri>,
    onPhotosConsumed: () -> Unit,
    onBack: () -> Unit,
    onOpenEditor: () -> Unit,
) {
    val vm = editor
    val context = LocalContext.current
    val renderer = remember(context) { context.pixa.renderer }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val settings by context.pixa.settings.settings.collectAsStateWithLifecycle(PixaSettings())

    val photos = remember { mutableStateListOf<StitchPhoto>() }
    var horizontal by remember { mutableStateOf(true) }
    var match by remember { mutableStateOf(true) }
    var gap by remember { mutableStateOf(0) }
    var background by remember { mutableStateOf(0xFFFFFFFF.toInt()) }
    var document by remember { mutableStateOf(false) }
    var paper by remember { mutableStateOf(PaperSize.A4) }
    var landscape by remember { mutableStateOf(false) }
    var bleed by remember { mutableStateOf(true) }
    var marginMm by remember { mutableStateOf(10) }
    var centerH by remember { mutableStateOf(true) }
    var centerV by remember { mutableStateOf(true) }
    var outFormat by remember { mutableStateOf(ExportFormat.PDF) }
    var page by remember { mutableStateOf(0) }
    var numbering by remember { mutableStateOf(false) }
    var titleOn by remember { mutableStateOf(false) }
    val texts = remember { mutableStateListOf(TitleItem("", null)) }
    var selText by remember { mutableStateOf(0) }
    var numberAlign by remember { mutableStateOf(HAlign.CENTER) }
    var headerAlign by remember { mutableStateOf(HAlign.CENTER) }
    var coverH by remember { mutableStateOf(HAlign.CENTER) }
    var coverV by remember { mutableStateOf(VAlign.MIDDLE) }
    var titleHeader by remember { mutableStateOf(false) }
    var titleCover by remember { mutableStateOf(false) }
    var titleBmps by remember { mutableStateOf<List<Bitmap>>(emptyList()) }
    val titleStore = remember { BitmapStore() }
    DisposableEffect(Unit) { onDispose { titleStore.clear() } }
    var exportStatus by remember { mutableStateOf<String?>(null) }
    // Tope de fotos de esta pantalla; se puede ampliar una vez, y solo hasta que se sale.
    var maxPhotos by remember { mutableStateOf(MAX_PHOTOS) }
    // No nulo = dialogo de limite visible; la lista son las fotos que no cupieron.
    var overflow by remember { mutableStateOf<List<Uri>?>(null) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var busy by remember { mutableStateOf(false) }

    val addUris: (List<Uri>) -> Unit = { uris ->
        scope.launch {
            busy = true
            val free = maxPhotos - photos.size
            val loaded = withContext(Dispatchers.IO) {
                uris.take(free.coerceAtLeast(0)).mapNotNull { uri ->
                    runCatching { BitmapUtils.decodeUri(context, uri, 4096) }.getOrNull()
                }
            }
            loaded.forEach { bitmap -> photos.add(StitchPhoto(bitmap, vm.putBitmap(bitmap))) }
            busy = false
            if (uris.size > free.coerceAtLeast(0)) overflow = uris.drop(free.coerceAtLeast(0))
        }
    }

    // Las fotos que llegan desde el inicio se consumen una sola vez: si no, volver a esta
    // pantalla las volveria a anadir.
    LaunchedEffect(initialPhotos) {
        if (initialPhotos.isNotEmpty()) {
            addUris(initialPhotos)
            onPhotosConsumed()
        }
    }

    val pickPhotos = rememberMultiImagePicker(max = maxPhotos, onPicked = addUris)

    val layerName = stringResource(R.string.layer_image)

    val makeSpec = {
        PageSpec(
            paper = paper,
            landscape = landscape,
            marginPt = if (bleed) 0f else DocumentExport.mmToPt(marginMm),
            centerH = centerH,
            centerV = centerV,
            background = background,
        )
    }
    val makeDecor = {
        PageDecor(
            // Fuera de la portada solo se usa el titulo (el primero).
            titles = if (!titleOn) emptyList() else if (titleCover) titleBmps else titleBmps.take(1),
            titleAsHeader = titleHeader,
            numbering = numbering,
            cover = titleCover,
            numberAlign = numberAlign,
            headerAlign = headerAlign,
            coverH = coverH,
            coverV = coverV,
        )
    }
    val docName = stringResource(R.string.stitch_title)
    val fonts = remember(context) { context.pixa.fonts }

    // Los textos se dibujan una vez (con su plantilla) y las paginas los reutilizan. El
    // primero es el titulo y va a cuerpo grande; los demas (portada) a la mitad.
    LaunchedEffect(document, titleOn, texts.toList(), background) {
        val items = texts.toList().filter { it.text.isNotBlank() }
        if (!document || !titleOn || items.isEmpty()) {
            titleBmps = emptyList()
            return@LaunchedEffect
        }
        delay(250)
        val color = DocumentExport.contrast(background)
        titleBmps = withContext(Dispatchers.Default) {
            titleStore.clear()
            items.mapIndexedNotNull { idx, item ->
                runCatching {
                    var spec = TextSpec(
                        text = item.text.trim(),
                        sizePx = if (idx == 0) 160f else 80f,
                        boxWidth = 1400f,
                        align = TextAlign.CENTER,
                        color = color,
                    )
                    val preset = item.preset
                    if (preset != null) {
                        val fill = preset.texture?.let { FillSpec.Image(bitmapId = titleStore.put(TextTextures.make(it))) }
                        spec = spec.withPreset(preset, fill)
                    }
                    if (spec.font.source == FontRef.Source.GOOGLE) fonts.load(spec.font)
                    DocumentExport.trimTransparent(
                        TextRenderer.render(spec, fonts.cached(spec.font), titleStore),
                    )
                }.getOrNull()
            }
        }
    }

    // La portada (pagina solo con el titulo) se suma delante de las fotos.
    val coverShift = if (document && makeDecor().hasCover) 1 else 0
    val pageCount = photos.size + coverShift
    val reducedPages = if (document) {
        val spec = makeSpec()
        val decor = makeDecor()
        photos.mapIndexedNotNull { i, photo ->
            if (DocumentExport.layout(i, photo.width, photo.height, spec, decor).photo?.reduced == true) i + coverShift + 1 else null
        }
    } else {
        emptyList()
    }

    LaunchedEffect(pageCount) { if (page > pageCount - 1) page = (pageCount - 1).coerceAtLeast(0) }

    val build: () -> PixaDocument? = {
        buildStitch(
            photos = photos.toList(),
            horizontal = horizontal,
            match = match,
            gapPx = gap,
            background = background,
            layerName = layerName,
        )
    }

    LaunchedEffect(renderer) {
        snapshotFlow {
            listOf(
                photos.map { it.bitmapId }, horizontal, match, gap, background,
                document, makeSpec(), page, numbering, titleOn, titleHeader, titleCover, titleBmps,
                numberAlign, headerAlign, coverH, coverV,
            )
        }
            .collectLatest {
                // Mismo antirrebote que en el resto de generadores: collectLatest cancela
                // el render anterior, asi que arrastrar el deslizador no encola renders.
                delay(160)
                if (document) {
                    // Modo documento: se ve la pagina elegida, no la tira.
                    val spec = makeSpec()
                    val decor = makeDecor()
                    val shift = if (decor.hasCover) 1 else 0
                    val index = page.coerceAtMost(photos.lastIndex + shift) - shift
                    val photo = photos.getOrNull(index)
                    preview = when {
                        photos.isEmpty() -> null
                        index < 0 -> withContext(Dispatchers.Default) {
                            runCatching {
                                DocumentExport.renderCover(spec, DocumentExport.previewScale(spec), decor)
                            }.getOrNull()
                        }
                        photo == null -> null
                        else -> withContext(Dispatchers.Default) {
                            runCatching {
                                DocumentExport.renderPage(photo.bitmap, spec, DocumentExport.previewScale(spec), index, decor)
                            }.getOrNull()
                        }
                    }
                    return@collectLatest
                }
                val doc = build()
                preview = if (doc == null) {
                    null
                } else {
                    withContext(Dispatchers.Default) {
                        runCatching { renderer.renderPreview(doc, budgetPx = 1_200_000) }.getOrNull()
                    }
                }
            }
    }

    EditorMessages(vm, snackbar)
    val draft = rememberDraft(
        kind = DraftStore.STITCH,
        vm = vm,
        snapshot = {
            if (photos.isEmpty()) {
                null
            } else {
                val ids = photos.map { it.bitmapId }
                DraftSnapshot(
                    DRAFT_JSON.encodeToString(
                        StitchDraft(
                            ids, horizontal, match, gap, background,
                            document, paper.name, landscape, bleed, marginMm,
                            centerH, centerV, outFormat.name,
                            numbering, titleOn, texts[0].text, titleHeader,
                            texts[0].preset?.let { PRESETS.indexOf(it) } ?: -1, titleCover,
                            texts.map { it.text }, texts.map { t -> t.preset?.let { PRESETS.indexOf(it) } ?: -1 },
                            numberAlign.ordinal, headerAlign.ordinal, coverH.ordinal, coverV.ordinal,
                        ),
                    ),
                    ids,
                )
            }
        },
        restore = { json, loadImage ->
            val d = DRAFT_JSON.decodeFromString<StitchDraft>(json)
            val loaded = d.photoIds.filter { loadImage(it) }
            photos.clear()
            loaded.forEach { id -> vm.getBitmap(id)?.let { photos.add(StitchPhoto(it, id)) } }
            horizontal = d.horizontal; match = d.match; gap = d.gap; background = d.background
            document = d.document
            paper = PaperSize.values().firstOrNull { it.name == d.paper } ?: PaperSize.A4
            landscape = d.landscape; bleed = d.bleed; marginMm = d.marginMm
            centerH = d.centerH; centerV = d.centerV
            outFormat = DOC_FORMATS.firstOrNull { it.name == d.outFormat } ?: ExportFormat.PDF
            numbering = d.numbering; titleOn = d.titleOn
            titleHeader = d.titleHeader; titleCover = d.titleCover
            texts.clear()
            if (d.titleTexts.isNotEmpty()) {
                d.titleTexts.forEachIndexed { i, t -> texts.add(TitleItem(t, PRESETS.getOrNull(d.titlePresets.getOrElse(i) { -1 }))) }
            } else {
                texts.add(TitleItem(d.titleText, PRESETS.getOrNull(d.titlePreset)))
            }
            selText = 0
            numberAlign = HAlign.values().getOrElse(d.numberAlign) { HAlign.CENTER }
            headerAlign = HAlign.values().getOrElse(d.headerAlign) { HAlign.CENTER }
            coverH = HAlign.values().getOrElse(d.coverH) { HAlign.CENTER }
            coverV = VAlign.values().getOrElse(d.coverV) { VAlign.MIDDLE }
            if (loaded.size > MAX_PHOTOS) maxPhotos = EXTENDED_MAX_PHOTOS
        },
    )
    val guardedBack = rememberLeaveGuard(
        dirty = photos.isNotEmpty(),
        onLeave = { draft.discard(); onBack() },
        // El documento no es un proyecto del editor: sin vm, sale con el aviso sencillo.
        vm = if (document) null else vm,
        defaultName = docName,
        build = if (document) null else build,
    )

    overflow?.let { rest ->
        val canRaise = maxPhotos < EXTENDED_MAX_PHOTOS
        AlertDialog(
            onDismissRequest = { overflow = null },
            title = { Text(stringResource(R.string.doc_limit_title)) },
            text = {
                Text(
                    if (canRaise) {
                        stringResource(R.string.doc_limit_body, maxPhotos, EXTENDED_MAX_PHOTOS)
                    } else {
                        stringResource(R.string.doc_limit_max, maxPhotos)
                    },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        overflow = null
                        if (canRaise) {
                            maxPhotos = EXTENDED_MAX_PHOTOS
                            if (rest.isNotEmpty()) addUris(rest)
                        }
                    },
                ) { Text(stringResource(if (canRaise) R.string.doc_limit_raise else R.string.action_ok)) }
            },
            dismissButton = if (canRaise) {
                { TextButton(onClick = { overflow = null }) { Text(stringResource(R.string.action_cancel)) } }
            } else {
                null
            },
        )
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            PixaTopBar(
                title = stringResource(R.string.stitch_title),
                onBack = guardedBack,
                actions = {
                    TextButton(
                        onClick = { if (photos.size >= maxPhotos) overflow = emptyList() else pickPhotos() },
                    ) {
                        Icon(
                            Icons.Filled.AddCircle,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.size(6.dp))
                        Text(stringResource(R.string.action_select_image))
                    }
                },
            )
        },
        snackbarHost = { PixaToastHost(snackbar) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            GeneratorPreview(
                bitmap = preview,
                emptyText = stringResource(R.string.stitch_add_photos),
                contentDescription = stringResource(R.string.label_preview),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                // Deslizar de lado cambia de pagina (tambien en pantalla completa).
                onSwipe = if (document && pageCount > 1) {
                    { d -> page = (page + d).coerceIn(0, pageCount - 1) }
                } else {
                    null
                },
                pageLabel = if (document && pageCount > 0) {
                    stringResource(R.string.doc_page_of, page.coerceAtMost(pageCount - 1) + 1, pageCount)
                } else {
                    null
                },
            )
            if (document && photos.isNotEmpty()) {
                PageNavigator(
                    page = page.coerceAtMost(pageCount - 1),
                    count = pageCount,
                    onPage = { page = it },
                )
                if (reducedPages.isNotEmpty()) {
                    Text(
                        text = stringResource(
                            R.string.doc_reduced,
                            if (paper == PaperSize.LETTER) stringResource(R.string.paper_letter) else paper.name,
                            reducedPages.joinToString(", "),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                    )
                }
            }
            HorizontalDivider()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
            ) {
                PhotoStrip(
                    photos = photos,
                    onRemove = { index -> photos.removeAt(index) },
                    onMoveBy = { id, steps ->
                        // El arrastre identifica la foto por id, no por posicion: mientras
                        // se arrastra la posicion cambia y el indice quedaria obsoleto.
                        val from = photos.indexOfFirst { it.bitmapId == id }
                        val target = (from + steps).coerceIn(0, photos.lastIndex)
                        if (from >= 0 && target != from) photos.add(target, photos.removeAt(from))
                    },
                )
                SectionTitle(stringResource(R.string.stitch_direction))
                OptionRow(
                    options = StitchMode.values().toList(),
                    selected = when {
                        document -> StitchMode.DOCUMENT
                        horizontal -> StitchMode.HORIZONTAL
                        else -> StitchMode.VERTICAL
                    },
                    onSelect = { mode ->
                        document = mode == StitchMode.DOCUMENT
                        if (!document) horizontal = mode == StitchMode.HORIZONTAL
                    },
                    label = { mode ->
                        context.getString(
                            when (mode) {
                                StitchMode.HORIZONTAL -> R.string.label_horizontal
                                StitchMode.VERTICAL -> R.string.label_vertical
                                StitchMode.DOCUMENT -> R.string.stitch_mode_document
                            },
                        )
                    },
                )
                if (!document) {
                    ToggleRow(
                        label = stringResource(
                            if (horizontal) R.string.stitch_match_height else R.string.stitch_match_width,
                        ),
                        checked = match,
                        onCheckedChange = { match = it },
                    )
                    IntSliderRow(
                        label = stringResource(R.string.stitch_gap),
                        value = gap,
                        onValueChange = { gap = it },
                        range = 0..200,
                        suffix = " px",
                        defaultValue = 0,
                    )
                } else {
                    SectionTitle(stringResource(R.string.doc_orientation))
                    OptionRow(
                        options = listOf(false, true),
                        selected = landscape,
                        onSelect = { landscape = it },
                        label = { value ->
                            context.getString(if (value) R.string.label_horizontal else R.string.label_vertical)
                        },
                    )
                    SectionTitle(stringResource(R.string.doc_paper))
                    OptionRow(
                        options = PaperSize.values().toList(),
                        selected = paper,
                        onSelect = { paper = it },
                        label = { size ->
                            if (size == PaperSize.LETTER) context.getString(R.string.paper_letter) else size.name
                        },
                    )
                    SectionTitle(stringResource(R.string.doc_align))
                    ToggleRow(
                        label = stringResource(R.string.doc_center_h),
                        checked = centerH,
                        onCheckedChange = { centerH = it },
                    )
                    ToggleRow(
                        label = stringResource(R.string.doc_center_v),
                        checked = centerV,
                        onCheckedChange = { centerV = it },
                    )
                    SectionTitle(stringResource(R.string.doc_title))
                    ToggleRow(
                        label = stringResource(R.string.doc_title_on),
                        checked = titleOn,
                        onCheckedChange = { titleOn = it },
                    )
                    if (titleOn) {
                        // Fuera de la portada solo hay un texto (el titulo); en portada, varios.
                        val sel = if (titleCover) selText.coerceIn(0, texts.lastIndex) else 0
                        if (titleCover) {
                            OptionRow(
                                options = texts.indices.toList(),
                                selected = sel,
                                onSelect = { selText = it },
                                label = { context.getString(R.string.doc_text_n, it + 1) },
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                TextButton(
                                    onClick = {
                                        texts.add(TitleItem("", null))
                                        selText = texts.lastIndex
                                    },
                                    enabled = texts.size < DocumentExport.MAX_TEXTS,
                                ) { Text(stringResource(R.string.doc_add_text)) }
                                if (sel > 0) {
                                    TextButton(
                                        onClick = {
                                            texts.removeAt(sel)
                                            selText = sel - 1
                                        },
                                    ) { Text(stringResource(R.string.action_remove)) }
                                }
                            }
                        }
                        OutlinedTextField(
                            value = texts[sel].text,
                            onValueChange = { texts[sel] = texts[sel].copy(text = it) },
                            label = { Text(stringResource(R.string.doc_title_hint)) },
                            maxLines = 2,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                        TextPresetsBrowser(
                            onPick = { texts[sel] = texts[sel].copy(preset = it) },
                            selected = texts[sel].preset,
                        )
                        OptionRow(
                            options = listOf(false, true),
                            selected = titleCover,
                            onSelect = { titleCover = it },
                            label = { cover ->
                                context.getString(
                                    if (cover) R.string.doc_title_cover else R.string.doc_title_over_first,
                                )
                            },
                        )
                        SectionTitle(stringResource(R.string.doc_title_halign))
                        OptionRow(
                            options = HAlign.values().toList(),
                            selected = coverH,
                            onSelect = { coverH = it },
                            label = { alignLabel(context, it) },
                        )
                        if (titleCover) {
                            SectionTitle(stringResource(R.string.doc_title_valign))
                            OptionRow(
                                options = VAlign.values().toList(),
                                selected = coverV,
                                onSelect = { coverV = it },
                                label = { alignLabel(context, it) },
                            )
                        }
                        ToggleRow(
                            label = stringResource(R.string.doc_title_header),
                            checked = titleHeader,
                            onCheckedChange = { titleHeader = it },
                        )
                        if (titleHeader) {
                            SectionTitle(stringResource(R.string.doc_header_align))
                            OptionRow(
                                options = HAlign.values().toList(),
                                selected = headerAlign,
                                onSelect = { headerAlign = it },
                                label = { alignLabel(context, it) },
                            )
                        }
                    }
                    ToggleRow(
                        label = stringResource(R.string.doc_numbering),
                        checked = numbering,
                        onCheckedChange = { numbering = it },
                    )
                    if (numbering) {
                        SectionTitle(stringResource(R.string.doc_number_align))
                        OptionRow(
                            options = HAlign.values().toList(),
                            selected = numberAlign,
                            onSelect = { numberAlign = it },
                            label = { alignLabel(context, it) },
                        )
                    }
                    ToggleRow(
                        label = stringResource(R.string.doc_bleed),
                        checked = bleed,
                        onCheckedChange = { bleed = it },
                    )
                    if (!bleed) {
                        IntSliderRow(
                            label = stringResource(R.string.doc_margin),
                            value = marginMm,
                            onValueChange = { marginMm = it },
                            range = 1..40,
                            suffix = " mm",
                            defaultValue = 10,
                        )
                    }
                }
                ColorRow(
                    label = stringResource(R.string.label_background),
                    color = background,
                    settings = settings,
                    onPick = { background = it },
                    withAlpha = false,
                )
                HorizontalDivider()
                if (document) {
                    SectionTitle(stringResource(R.string.doc_output))
                    OptionRow(
                        options = DOC_FORMATS,
                        selected = outFormat,
                        onSelect = { outFormat = it },
                        label = { it.name },
                    )
                    exportStatus?.let { status ->
                        Text(
                            text = status,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        Button(
                            onClick = {
                                val list = photos.toList()
                                val spec = makeSpec()
                                val decor = makeDecor()
                                val total = list.size + if (decor.hasCover) 1 else 0
                                val format = outFormat
                                scope.launch {
                                    exportStatus = context.getString(R.string.doc_exporting, 1, total)
                                    val result = withContext(Dispatchers.IO) {
                                        runCatching {
                                            DocumentExport.save(
                                                context, list.size, { list[it].bitmap }, spec, format, 92, docName, decor,
                                            ) { i ->
                                                exportStatus = context.getString(R.string.doc_exporting, i + 1, total)
                                            }
                                        }
                                    }
                                    exportStatus = null
                                    val uri = result.getOrNull()
                                    when {
                                        uri == null -> vm.post(R.string.export_failed)
                                        format == ExportFormat.PDF ->
                                            vm.postWithView(R.string.doc_saved_pdf, uri, format.mime)
                                        total == 1 -> vm.postWithView(R.string.image_saved, uri, format.mime)
                                        else -> vm.postWithView(
                                            R.string.doc_saved_images, uri, format.mime, total.toString(),
                                        )
                                    }
                                }
                            },
                            enabled = photos.isNotEmpty() && !busy && exportStatus == null,
                        ) { Text(stringResource(R.string.action_export)) }
                    }
                } else {
                    GeneratorActions(
                        vm = vm,
                        defaultName = docName,
                        onOpenEditor = { draft.discard(); onOpenEditor() },
                        enabled = photos.isNotEmpty() && !busy,
                        build = build,
                    )
                }
            }
        }
    }
}

/** Pagina anterior / siguiente del documento. */
@Composable
private fun PageNavigator(page: Int, count: Int, onPage: (Int) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = { onPage(page - 1) }, enabled = page > 0) {
            Icon(Icons.Filled.ChevronLeft, contentDescription = null)
        }
        Text(
            text = stringResource(R.string.doc_page_of, page + 1, count),
            style = MaterialTheme.typography.bodyMedium,
        )
        IconButton(onClick = { onPage(page + 1) }, enabled = page < count - 1) {
            Icon(Icons.Filled.ChevronRight, contentDescription = null)
        }
    }
}

/** Tira de miniaturas: arrastrar el asa reordena, el aspa quita la foto. */
@Composable
private fun PhotoStrip(
    photos: List<StitchPhoto>,
    onRemove: (Int) -> Unit,
    onMoveBy: (String, Int) -> Unit,
) {
    if (photos.isEmpty()) return
    val itemWidth = 88.dp
    val stepPx = with(LocalDensity.current) { itemWidth.toPx() }

    Text(
        text = stringResource(R.string.stitch_reorder_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        photos.forEachIndexed { index, photo ->
            Column(
                modifier = Modifier.width(itemWidth),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Image(
                    bitmap = photo.bitmap.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(itemWidth),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // Mismo gesto que la lista de capas: se acumula el arrastre y cada vez
                    // que suma el ancho de una miniatura se mueve una posicion.
                    var accumulated by remember(photo.bitmapId) { mutableStateOf(0f) }
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .pointerInput(photo.bitmapId) {
                                detectDragGestures(
                                    onDragEnd = { accumulated = 0f },
                                    onDragCancel = { accumulated = 0f },
                                ) { _, delta ->
                                    accumulated += delta.x
                                    val steps = (accumulated / stepPx).toInt()
                                    if (steps != 0) {
                                        accumulated -= steps * stepPx
                                        onMoveBy(photo.bitmapId, steps)
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Filled.DragHandle,
                            contentDescription = stringResource(R.string.cd_drag_handle),
                        )
                    }
                    IconButton(onClick = { onRemove(index) }) {
                        Icon(
                            Icons.Filled.Delete,
                            contentDescription = stringResource(R.string.action_remove),
                        )
                    }
                }
            }
        }
    }
}

// ======================================================================================
// Montaje del documento
// ======================================================================================

/**
 * Coloca las fotos una detras de otra en el eje elegido.
 *
 * Con [match] todas se llevan a la medida comun del eje corto (el alto si la tira es
 * horizontal), tomando la menor de las fotos para no ampliar ninguna. Sin [match] cada
 * foto conserva su tamano y se centra en el eje corto.
 *
 * El escalado se hace con el transform de la capa, no tocando bitmaps, de modo que la
 * posicion hay que corregirla: al escalar respecto al centro del contenido, la esquina
 * superior izquierda se desplaza (w/2)*(1-s).
 */
private fun buildStitch(
    photos: List<StitchPhoto>,
    horizontal: Boolean,
    match: Boolean,
    gapPx: Int,
    background: Int,
    layerName: String,
): PixaDocument? {
    if (photos.isEmpty()) return null

    val common = if (!match) {
        0f
    } else if (horizontal) {
        photos.minOf { it.height }.toFloat()
    } else {
        photos.minOf { it.width }.toFloat()
    }

    val scales = photos.map { photo ->
        when {
            !match -> 1f
            horizontal -> common / photo.height
            else -> common / photo.width
        }
    }

    val widths = photos.mapIndexed { i, photo -> photo.width * scales[i] }
    val heights = photos.mapIndexed { i, photo -> photo.height * scales[i] }
    val gaps = gapPx.toFloat() * (photos.size - 1)

    val rawWidth = if (horizontal) widths.sum() + gaps else widths.max()
    val rawHeight = if (horizontal) heights.max() else heights.sum() + gaps

    // Una tira de muchas fotos grandes se pasa de cualquier limite razonable, asi que se
    // reduce entera manteniendo la proporcion en vez de recortar la ultima foto.
    val fit = min(1f, MAX_SIDE / max(rawWidth, rawHeight))
    val docWidth = (rawWidth * fit).roundToInt().coerceAtLeast(1)
    val docHeight = (rawHeight * fit).roundToInt().coerceAtLeast(1)

    var cursor = 0f
    val layers = photos.mapIndexed { i, photo ->
        val scale = scales[i] * fit
        val width = widths[i] * fit
        val height = heights[i] * fit
        val x = if (horizontal) cursor else (docWidth - width) / 2f
        val y = if (horizontal) (docHeight - height) / 2f else cursor
        cursor += (if (horizontal) width else height) + gapPx * fit

        PixaLayer(
            name = "$layerName ${i + 1}",
            content = LayerContent.Raster(photo.bitmapId),
            transform = Xf(
                tx = x - photo.width / 2f * (1f - scale),
                ty = y - photo.height / 2f * (1f - scale),
                scaleX = scale,
                scaleY = scale,
            ),
        )
    }

    return PixaDocument(
        width = docWidth,
        height = docHeight,
        background = CanvasBackground(color = background),
        layers = layers,
        selectedLayerId = layers.last().id,
    )
}

package com.dskmusic.pixa.ui.pixel

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.dskmusic.pixa.R
import com.dskmusic.pixa.core.pixel.CustomPalette
import com.dskmusic.pixa.core.pixel.PixelCompose
import com.dskmusic.pixa.core.pixel.PixelPalettes
import com.dskmusic.pixa.ui.common.NumberField
import com.dskmusic.pixa.ui.common.SaveAsContract
import com.dskmusic.pixa.ui.common.TextPromptDialog
import kotlinx.coroutines.delay
import kotlin.math.max
import kotlin.math.min

@Composable
private fun <T> OptionRow(options: List<T>, selected: T, onSelect: (T) -> Unit, label: (T) -> String) {
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        options.forEach { o ->
            FilterChip(selected = o == selected, onClick = { onSelect(o) }, label = { Text(label(o)) })
        }
    }
}

private val SIZE_PRESETS = listOf(16, 32, 48, 64, 96, 128, 192, 256)

// ======================================================================= nuevo

@Composable
fun NewProjectDialog(
    defaultName: String,
    onDismiss: () -> Unit,
    onCreate: (name: String, w: Int, h: Int, bg: Int) -> Unit,
) {
    var name by remember { mutableStateOf(defaultName) }
    var w by remember { mutableIntStateOf(32) }
    var h by remember { mutableIntStateOf(32) }
    var bg by remember { mutableIntStateOf(0) }
    val bgNames = listOf(
        stringResource(R.string.px_bg_transparent),
        stringResource(R.string.px_bg_white),
        stringResource(R.string.px_bg_black),
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.px_new_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.label_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.px_size), style = MaterialTheme.typography.labelLarge)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(SIZE_PRESETS) { s ->
                        FilterChip(
                            selected = w == s && h == s,
                            onClick = { w = s; h = s },
                            label = { Text("$s × $s") },
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberField(
                        label = stringResource(R.string.px_width),
                        value = w,
                        onValueChange = { w = it },
                        modifier = Modifier.weight(1f),
                        range = 1..512,
                    )
                    NumberField(
                        label = stringResource(R.string.px_height),
                        value = h,
                        onValueChange = { h = it },
                        modifier = Modifier.weight(1f),
                        range = 1..512,
                    )
                }
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.px_background), style = MaterialTheme.typography.labelLarge)
                OptionRow(
                    options = listOf(0, 1, 2),
                    selected = bg,
                    onSelect = { bg = it },
                    label = { bgNames[it] },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val color = when (bg) { 1 -> 0xFFFFFFFF.toInt(); 2 -> 0xFF000000.toInt(); else -> 0 }
                onCreate(name, w, h, color)
            }) { Text(stringResource(R.string.px_create)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

// ===================================================================== exportar

/** Tamano en pixeles del archivo de salida, para ensenarlo antes de exportar. */
private fun outputSize(vm: PixelViewModel, kind: PxExport, k: Int): Pair<Int, Int> {
    val w = vm.doc.w * k
    val h = vm.doc.h * k
    if (kind != PxExport.SHEET) return w to h
    val n = vm.doc.frameCount
    val cols = min(n, max(1, 4096 / w))
    return (w * cols) to (h * ((n + cols - 1) / cols))
}

@Composable
fun ExportDialog(vm: PixelViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var kind by remember { mutableStateOf(if (vm.doc.frameCount > 1) PxExport.GIF else PxExport.PNG) }
    var scale by remember { mutableIntStateOf(1) }
    val maxScale = vm.maxScale(kind)
    val k = scale.coerceIn(1, maxScale)
    val scales = remember(maxScale) {
        listOf(1, 2, 3, 4, 6, 8, 10, 12, 16, 20, 24, 32).filter { it <= maxScale }
    }
    val names = mapOf(
        PxExport.PNG to stringResource(R.string.px_fmt_png),
        PxExport.GIF to stringResource(R.string.px_fmt_gif),
        PxExport.SHEET to stringResource(R.string.px_fmt_sheet),
    )
    val saveAs = rememberLauncherForActivityResult(SaveAsContract()) { uri ->
        if (uri != null) { vm.exportToUri(uri, kind, k); onDismiss() }
    }
    val (ow, oh) = outputSize(vm, kind, k)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.px_export)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OptionRow(
                    options = PxExport.entries.toList(),
                    selected = kind,
                    onSelect = { kind = it },
                    label = { names[it].orEmpty() },
                )
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.px_export_scale), style = MaterialTheme.typography.labelLarge)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(scales) { s ->
                        FilterChip(
                            selected = k == s,
                            onClick = { scale = s },
                            label = {
                                Text(if (s == 1) stringResource(R.string.px_scale_real) else "×$s")
                            },
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.px_output_size, ow, oh),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(12.dp))
                Column(Modifier.fillMaxWidth()) {
                    TextButton(onClick = { vm.exportToGallery(kind, k); onDismiss() }) {
                        Text(stringResource(R.string.px_to_gallery))
                    }
                    TextButton(onClick = {
                        saveAs.launch(vm.suggestedFileName(kind) to kind.mime)
                    }) { Text(stringResource(R.string.px_save_as)) }
                    TextButton(onClick = {
                        vm.share(kind, k) { intent -> context.startActivity(intent); onDismiss() }
                    }) { Text(stringResource(R.string.px_share)) }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.px_close)) }
        },
    )
}

// ===================================================================== paletas

@Composable
private fun Swatches(colors: List<Int>, modifier: Modifier = Modifier) {
    Row(modifier) {
        colors.take(24).forEach { c ->
            Box(Modifier.size(width = 10.dp, height = 22.dp).background(Color(c)))
        }
    }
}

@Composable
fun PalettesDialog(vm: PixelViewModel, onDismiss: () -> Unit) {
    var naming by remember { mutableStateOf(false) }
    if (naming) {
        TextPromptDialog(
            title = stringResource(R.string.px_pal_save_current),
            initial = "",
            label = stringResource(R.string.px_pal_name),
            onConfirm = { vm.savePaletteAs(it); naming = false },
            onDismiss = { naming = false },
        )
    }
    @Composable
    fun Entry(name: String, colors: List<Int>, onDelete: (() -> Unit)? = null) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable { vm.applyPalette(colors); onDismiss() }
                .padding(vertical = 6.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.bodyMedium)
                Swatches(colors)
            }
            if (onDelete != null) {
                IconButton(onClick = onDelete) {
                    Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.px_delete))
                }
            }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.px_palettes)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row {
                    TextButton(onClick = { vm.paletteFromImage(); onDismiss() }) {
                        Text(stringResource(R.string.px_pal_from_image))
                    }
                    TextButton(onClick = { naming = true }) {
                        Text(stringResource(R.string.px_pal_save_current))
                    }
                }
                if (vm.customPalettes.isNotEmpty()) {
                    Text(stringResource(R.string.px_pal_custom), style = MaterialTheme.typography.labelLarge)
                    vm.customPalettes.forEach { p: CustomPalette ->
                        Entry(p.name, p.colors) { vm.deletePalette(p) }
                    }
                    Spacer(Modifier.height(8.dp))
                }
                PixelPalettes.builtIn.forEach { Entry(it.name, it.colors) }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.px_close)) }
        },
    )
}

// ================================================================ vista previa

/** Reproduce la animacion en bucle con los FPS del proyecto. */
@Composable
fun PreviewDialog(vm: PixelViewModel, onDismiss: () -> Unit) {
    val d = vm.doc
    var idx by remember { mutableIntStateOf(0) }
    var fps by remember { mutableIntStateOf(d.fps) }
    val pixels = remember(d.w, d.h) { IntArray(d.w * d.h) }
    val bitmap = remember(d.w, d.h) { Bitmap.createBitmap(d.w, d.h, Bitmap.Config.ARGB_8888) }
    LaunchedEffect(fps, d.frameCount) {
        while (true) {
            delay(1000L / fps.coerceAtLeast(1))
            idx = (idx + 1) % vm.doc.frameCount
        }
    }
    val frame = idx.coerceIn(0, vm.doc.frameCount - 1)
    val image = remember(frame, bitmap) {
        vm.composeInto(pixels, frame, false)
        bitmap.setPixels(pixels, 0, d.w, 0, 0, d.w, d.h)
        bitmap.asImageBitmap()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        // Dialogo casi a todo el ancho: la animacion se ve grande.
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier.padding(12.dp),
        title = { Text(stringResource(R.string.px_preview)) },
        text = {
            Column {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(420.dp)
                        .background(Color(0xFF3A3A3A)),
                ) {
                    // fillMaxSize + Fit: escala a lo que quepa; FilterQuality.None evita el
                    // desenfoque al ampliar (cada pixel es un bloque nitido).
                    Image(
                        bitmap = image,
                        contentDescription = null,
                        filterQuality = FilterQuality.None,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.px_fps, fps), style = MaterialTheme.typography.bodyMedium)
                Slider(
                    value = fps.toFloat(),
                    onValueChange = { fps = it.toInt().coerceIn(1, 30); vm.setFps(fps) },
                    valueRange = 1f..30f,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.px_close)) }
        },
    )
}

/** Marco fino alrededor de un color, usado por las muestras de paleta. */
val SwatchBorder = BorderStroke(1.dp, Color(0x66000000))

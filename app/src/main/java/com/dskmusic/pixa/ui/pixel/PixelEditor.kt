package com.dskmusic.pixa.ui.pixel

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BlurOn
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.Colorize
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.CropSquare
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FormatColorFill
import androidx.compose.material.icons.filled.Gradient
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.dskmusic.pixa.R
import com.dskmusic.pixa.ui.common.ColorPickerDialog
import com.dskmusic.pixa.ui.common.PixaToastHost
import com.dskmusic.pixa.ui.common.PixaTopBar
import com.dskmusic.pixa.ui.common.rememberImagePicker
import com.dskmusic.pixa.ui.common.TextPromptDialog
import kotlin.math.roundToInt

private enum class Panel { NONE, LAYERS, FRAMES }

private fun toolIcon(t: PxTool): ImageVector = when (t) {
    PxTool.PENCIL -> Icons.Filled.Edit
    PxTool.ERASER -> Icons.Filled.Clear
    PxTool.BUCKET -> Icons.Filled.FormatColorFill
    PxTool.PICKER -> Icons.Filled.Colorize
    PxTool.LINE -> Icons.Filled.Remove
    PxTool.RECT -> Icons.Filled.CropSquare
    PxTool.OVAL -> Icons.Filled.RadioButtonUnchecked
    PxTool.DITHER -> Icons.Filled.BlurOn
    PxTool.GRADIENT -> Icons.Filled.Gradient
    PxTool.SELECT -> Icons.Filled.Crop
    PxTool.PAN -> Icons.Filled.PanTool
}

private fun toolLabel(t: PxTool): Int = when (t) {
    PxTool.PENCIL -> R.string.px_tool_pencil
    PxTool.ERASER -> R.string.px_tool_eraser
    PxTool.BUCKET -> R.string.px_tool_bucket
    PxTool.PICKER -> R.string.px_tool_picker
    PxTool.LINE -> R.string.px_tool_line
    PxTool.RECT -> R.string.px_tool_rect
    PxTool.OVAL -> R.string.px_tool_oval
    PxTool.DITHER -> R.string.px_tool_dither
    PxTool.GRADIENT -> R.string.px_tool_gradient
    PxTool.SELECT -> R.string.px_tool_select
    PxTool.PAN -> R.string.px_tool_pan
}

@Composable
fun PixelEditorScreen(vm: PixelViewModel) {
    val snackbar = remember { SnackbarHostState() }
    var panel by remember { mutableStateOf(Panel.NONE) }
    var menu by remember { mutableStateOf(false) }
    var exportOpen by remember { mutableStateOf(false) }
    var previewOpen by remember { mutableStateOf(false) }
    var palettesOpen by remember { mutableStateOf(false) }
    var renameOpen by remember { mutableStateOf(false) }
    var exitAsk by remember { mutableStateOf(false) }
    // null = sin dialogo; false = color principal; true = secundario.
    var pickFor by remember { mutableStateOf<Boolean?>(null) }

    val leave: () -> Unit = { if (vm.dirty) exitAsk = true else vm.closeEditor() }
    val pickImage = rememberImagePicker { uri -> vm.importFromUri(uri) }
    BackHandler {
        if (vm.imp != null) vm.importCancel()
        else if (panel != Panel.NONE) panel = Panel.NONE else leave()
    }

    // Guardado silencioso si la app pasa a segundo plano con cambios pendientes.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) vm.autosave()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(vm.message) {
        vm.message?.let { snackbar.showSnackbar(it); vm.message = null }
    }

    if (exportOpen) ExportDialog(vm) { exportOpen = false }
    if (previewOpen) PreviewDialog(vm) { previewOpen = false }
    if (palettesOpen) PalettesDialog(vm) { palettesOpen = false }
    if (renameOpen) {
        TextPromptDialog(
            title = stringResource(R.string.px_rename_project),
            initial = vm.projectName,
            onConfirm = { vm.renameProject(it); renameOpen = false },
            onDismiss = { renameOpen = false },
        )
    }
    pickFor?.let { second ->
        ColorPickerDialog(
            initial = if (second) vm.secondary else vm.primary,
            palette = vm.palette,
            recents = vm.recents,
            withAlpha = true,
            onDismiss = { pickFor = null },
            onConfirm = { c ->
                if (second) vm.secondary = c else vm.primary = c
                pickFor = null
            },
            onAddToPalette = { vm.addToPalette(it) },
        )
    }
    if (exitAsk) {
        AlertDialog(
            onDismissRequest = { exitAsk = false },
            title = { Text(stringResource(R.string.px_exit_title)) },
            text = { Text(stringResource(R.string.px_exit_body)) },
            confirmButton = {
                TextButton(onClick = { exitAsk = false; vm.save { vm.closeEditor() } }) {
                    Text(stringResource(R.string.px_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { exitAsk = false; vm.closeEditor() }) {
                    Text(stringResource(R.string.action_discard))
                }
            },
        )
    }

    Scaffold(
        snackbarHost = { PixaToastHost(snackbar) },
        topBar = {
            PixaTopBar(
                title = vm.projectName,
                onBack = leave,
                actions = {
                    IconButton(onClick = vm::undo, enabled = vm.canUndo) {
                        Icon(Icons.AutoMirrored.Filled.Undo, stringResource(R.string.action_undo))
                    }
                    IconButton(onClick = vm::redo, enabled = vm.canRedo) {
                        Icon(Icons.AutoMirrored.Filled.Redo, stringResource(R.string.action_redo))
                    }
                    IconButton(onClick = { previewOpen = true }, enabled = vm.doc.frameCount > 1) {
                        Icon(Icons.Filled.PlayArrow, stringResource(R.string.px_preview))
                    }
                    Box {
                        IconButton(onClick = { menu = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = null)
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.px_import)) },
                                onClick = { menu = false; pickImage() },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.px_save)) },
                                onClick = { menu = false; vm.save() },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.px_export)) },
                                onClick = { menu = false; exportOpen = true },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.px_rename_project)) },
                                onClick = { menu = false; renameOpen = true },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.px_grid)) },
                                leadingIcon = { if (vm.grid) Icon(Icons.Filled.Check, null) },
                                onClick = { menu = false; vm.grid = !vm.grid },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.px_checker)) },
                                leadingIcon = { if (vm.checker) Icon(Icons.Filled.Check, null) },
                                onClick = { menu = false; vm.checker = !vm.checker },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.px_onion)) },
                                leadingIcon = { if (vm.onion) Icon(Icons.Filled.Check, null) },
                                onClick = { menu = false; vm.onion = !vm.onion },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.px_fit)) },
                                onClick = { menu = false; vm.fit() },
                            )
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(Color(0xFF1E1E1E)),
            ) {
                PixelCanvas(vm)
                Text(
                    stringResource(R.string.px_canvas_info, vm.doc.w, vm.doc.h) +
                        "  ·  ${vm.frame + 1}/${vm.doc.frameCount}",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                        .background(Color(0x99000000), RoundedCornerShape(6.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }

            when (panel) {
                Panel.LAYERS -> PanelSurface { LayersPanel(vm) }
                Panel.FRAMES -> PanelSurface { FramesPanel(vm) { previewOpen = true } }
                Panel.NONE -> {}
            }

            if (vm.imp != null) ImportBar(vm) else ToolOptions(vm)

            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 4.dp),
            ) {
                PxTool.entries.forEach { t ->
                    ToolButton(toolIcon(t), stringResource(toolLabel(t)), vm.tool == t) { vm.tool = t }
                }
                ToolButton(Icons.Filled.Layers, stringResource(R.string.px_layers), panel == Panel.LAYERS) {
                    panel = if (panel == Panel.LAYERS) Panel.NONE else Panel.LAYERS
                }
                ToolButton(Icons.Filled.Collections, stringResource(R.string.px_frames), panel == Panel.FRAMES) {
                    panel = if (panel == Panel.FRAMES) Panel.NONE else Panel.FRAMES
                }
            }

            ColorBar(
                vm,
                onPick = { pickFor = it },
                onPalettes = { palettesOpen = true },
            )
        }
    }
}

@Composable
private fun ToolButton(icon: ImageVector, label: String, selected: Boolean, onClick: () -> Unit) {
    Column(
        Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
    }
}

/** Opciones de la herramienta activa: pincel, relleno, simetria y acciones de seleccion. */
@Composable
private fun ToolOptions(vm: PixelViewModel) {
    val t = vm.tool
    val hasBrush = t == PxTool.PENCIL || t == PxTool.ERASER || t == PxTool.LINE ||
        t == PxTool.RECT || t == PxTool.OVAL || t == PxTool.DITHER
    val drawing = t != PxTool.PICKER && t != PxTool.SELECT && t != PxTool.PAN
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (hasBrush) {
            // Selector con - / +: un Slider dentro de una fila desplazable se desbordaba.
            IconButton(onClick = { vm.brush = (vm.brush - 1).coerceAtLeast(1) }) {
                Icon(Icons.Filled.Remove, contentDescription = null)
            }
            Text(stringResource(R.string.px_brush_size, vm.brush), style = MaterialTheme.typography.labelLarge)
            IconButton(onClick = { vm.brush = (vm.brush + 1).coerceAtMost(16) }) {
                Icon(Icons.Filled.Add, contentDescription = null)
            }
            if (t != PxTool.OVAL) {
                FilterChip(
                    selected = vm.round,
                    onClick = { vm.round = !vm.round },
                    label = { Text(stringResource(if (vm.round) R.string.px_round else R.string.px_square)) },
                )
            }
        }
        if (t == PxTool.RECT || t == PxTool.OVAL) {
            FilterChip(
                selected = vm.filled,
                onClick = { vm.filled = !vm.filled },
                label = { Text(stringResource(R.string.px_filled)) },
            )
        }
        if (drawing) {
            FilterChip(
                selected = vm.mirrorX,
                onClick = { vm.mirrorX = !vm.mirrorX },
                label = { Text(stringResource(R.string.px_mirror_x)) },
            )
            FilterChip(
                selected = vm.mirrorY,
                onClick = { vm.mirrorY = !vm.mirrorY },
                label = { Text(stringResource(R.string.px_mirror_y)) },
            )
        }
        if (t == PxTool.SELECT) {
            TextButton(onClick = vm::selectAll) { Text(stringResource(R.string.px_select_all)) }
            TextButton(onClick = vm::deselect, enabled = vm.sel != null) {
                Text(stringResource(R.string.px_deselect))
            }
            TextButton(onClick = vm::deleteSelection, enabled = vm.sel != null) {
                Text(stringResource(R.string.px_delete))
            }
            TextButton(onClick = { vm.flipSelection(true) }, enabled = vm.sel != null) {
                Text(stringResource(R.string.px_flip_h))
            }
            TextButton(onClick = { vm.flipSelection(false) }, enabled = vm.sel != null) {
                Text(stringResource(R.string.px_flip_v))
            }
        }
    }
}

/** Color principal y secundario, y la paleta activa. */
@Composable
private fun ColorBar(vm: PixelViewModel, onPick: (Boolean) -> Unit, onPalettes: () -> Unit) {
    val border = Color(0x88000000)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(54.dp)) {
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .size(34.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(vm.secondary))
                    .border(1.dp, border, RoundedCornerShape(8.dp))
                    .clickable { onPick(true) },
            )
            Box(
                Modifier
                    .align(Alignment.TopStart)
                    .size(34.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(vm.primary))
                    .border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp))
                    .clickable { onPick(false) },
            )
        }
        IconButton(onClick = vm::swapColors) {
            Icon(Icons.Filled.SwapHoriz, contentDescription = stringResource(R.string.px_swap_colors))
        }
        LazyRow(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(vm.palette) { c ->
                Box(
                    Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(c))
                        .border(
                            if (c == vm.primary) 3.dp else 1.dp,
                            if (c == vm.primary) MaterialTheme.colorScheme.primary else border,
                            RoundedCornerShape(6.dp),
                        )
                        .clickable { vm.primary = c },
                )
            }
        }
        IconButton(onClick = { vm.addToPalette(vm.primary) }) {
            Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.px_add_color))
        }
        IconButton(onClick = onPalettes) {
            Icon(Icons.Filled.Palette, contentDescription = stringResource(R.string.px_palettes))
        }
    }
}

/** Barra mientras se coloca una imagen importada: ajustar, rellenar, cancelar y aplicar. */
@Composable
private fun ImportBar(vm: PixelViewModel) {
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        TextButton(onClick = vm::importCancel) { Text(stringResource(R.string.action_cancel)) }
        FilterChip(selected = false, onClick = vm::importFit, label = { Text(stringResource(R.string.px_import_fit)) })
        FilterChip(selected = false, onClick = vm::importFill, label = { Text(stringResource(R.string.px_import_fill)) })
        TextButton(onClick = vm::importApply) {
            Icon(Icons.Filled.Check, contentDescription = null)
            Text(stringResource(R.string.px_apply))
        }
    }
}

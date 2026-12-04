package com.dskmusic.pixa.ui.pixel

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.dskmusic.pixa.R
import com.dskmusic.pixa.core.pixel.PixelCompose
import com.dskmusic.pixa.ui.common.TextPromptDialog

/** Panel de capas: de arriba (la ultima de la lista) a abajo. */
@Composable
fun LayersPanel(vm: PixelViewModel) {
    var renaming by remember { mutableStateOf(false) }
    val doc = vm.doc
    val active = vm.layer.coerceIn(0, doc.layerCount - 1)
    if (renaming) {
        TextPromptDialog(
            title = stringResource(R.string.px_rename),
            initial = doc.layers[active].name,
            onConfirm = { vm.renameLayer(active, it); renaming = false },
            onDismiss = { renaming = false },
        )
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = vm::addLayer) {
                Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.px_add))
            }
            IconButton(onClick = vm::duplicateLayer) {
                Icon(Icons.Filled.ContentCopy, contentDescription = stringResource(R.string.px_duplicate))
            }
            IconButton(onClick = { renaming = true }) {
                Icon(Icons.Filled.Edit, contentDescription = stringResource(R.string.px_rename))
            }
            IconButton(onClick = { vm.moveLayer(1) }) {
                Icon(Icons.Filled.KeyboardArrowUp, contentDescription = null)
            }
            IconButton(onClick = { vm.moveLayer(-1) }) {
                Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null)
            }
            TextButton(onClick = vm::mergeDown, enabled = active > 0) {
                Text(stringResource(R.string.px_merge_down))
            }
            IconButton(onClick = vm::deleteLayer, enabled = doc.layerCount > 1) {
                Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.px_delete))
            }
        }
        Column(Modifier.heightIn(max = 150.dp).verticalScroll(rememberScrollState())) {
            for (i in doc.layerCount - 1 downTo 0) {
                val l = doc.layers[i]
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (i == active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                        )
                        .clickable { vm.selectLayer(i) }
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { vm.toggleLayerVisible(i) }) {
                        Icon(
                            if (l.visible) Icons.Filled.Visibility else Icons.Filled.VisibilityOff,
                            contentDescription = null,
                        )
                    }
                    Text(l.name, modifier = Modifier.weight(1f), maxLines = 1)
                    Text("${l.opacity} %", style = MaterialTheme.typography.labelSmall)
                    Spacer(Modifier.width(8.dp))
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.px_opacity), style = MaterialTheme.typography.labelMedium)
            Slider(
                value = doc.layers[active].opacity.toFloat(),
                onValueChange = { vm.setLayerOpacity(active, it.toInt()) },
                valueRange = 0f..100f,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        }
    }
}

/** Miniatura de un fotograma; solo se recompone cuando ese fotograma o las capas cambian. */
@Composable
private fun FrameThumb(vm: PixelViewModel, f: Int, selected: Boolean) {
    val d = vm.doc
    val tick = if (f == vm.frame) vm.version else 0
    val image = remember(d.frames[f], d.layers, tick) {
        val px = IntArray(d.w * d.h)
        PixelCompose.frame(d, f, px)
        val bmp = Bitmap.createBitmap(px, d.w, d.h, Bitmap.Config.ARGB_8888)
        bmp.asImageBitmap()
    }
    Box(
        Modifier
            .size(60.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFFBDBDBD))
            .border(
                if (selected) 3.dp else 1.dp,
                if (selected) MaterialTheme.colorScheme.primary else Color(0x55000000),
                RoundedCornerShape(8.dp),
            )
            .clickable { vm.selectFrame(f) },
    ) {
        Image(
            bitmap = image,
            contentDescription = null,
            filterQuality = FilterQuality.None,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxWidth().height(60.dp),
        )
        Text(
            "${f + 1}",
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier
                .align(Alignment.TopStart)
                .background(Color(0xAA000000))
                .padding(horizontal = 4.dp),
            color = Color.White,
        )
    }
}

@Composable
fun FramesPanel(vm: PixelViewModel, onPreview: () -> Unit) {
    val doc = vm.doc
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onPreview) {
                Icon(Icons.Filled.PlayArrow, contentDescription = stringResource(R.string.px_preview))
            }
            IconButton(onClick = { vm.addFrame(false) }) {
                Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.px_add))
            }
            IconButton(onClick = { vm.addFrame(true) }) {
                Icon(Icons.Filled.ContentCopy, contentDescription = stringResource(R.string.px_duplicate))
            }
            IconButton(onClick = { vm.moveFrame(-1) }) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = stringResource(R.string.px_move_back))
            }
            IconButton(onClick = { vm.moveFrame(1) }) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = stringResource(R.string.px_move_forward))
            }
            IconButton(onClick = vm::deleteFrame, enabled = doc.frameCount > 1) {
                Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.px_delete))
            }
            Spacer(Modifier.weight(1f))
            Text(stringResource(R.string.px_fps, doc.fps), style = MaterialTheme.typography.labelMedium)
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 4.dp)) {
            itemsIndexed(List(doc.frameCount) { it }) { _, f -> FrameThumb(vm, f, f == vm.frame) }
        }
        Slider(
            value = doc.fps.toFloat(),
            onValueChange = { vm.setFps(it.toInt()) },
            valueRange = 1f..30f,
        )
    }
}

/** Contenedor comun de los paneles desplegables sobre la barra de herramientas. */
@Composable
fun PanelSurface(content: @Composable () -> Unit) {
    Surface(
        tonalElevation = 3.dp,
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
        modifier = Modifier.fillMaxWidth(),
    ) { content() }
}

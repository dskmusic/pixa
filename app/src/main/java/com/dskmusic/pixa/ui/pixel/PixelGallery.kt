package com.dskmusic.pixa.ui.pixel

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.dskmusic.pixa.R
import com.dskmusic.pixa.ui.common.GalleryItem
import com.dskmusic.pixa.ui.common.GallerySort
import com.dskmusic.pixa.ui.common.ProjectGallery

@Composable
fun PixelGalleryScreen(vm: PixelViewModel, onExit: () -> Unit) {
    var newOpen by remember { mutableStateOf(false) }
    val frames = stringResource(R.string.px_frames_count, 0).substringAfter(' ', "")
    val items = vm.entries.map { e ->
        GalleryItem(
            id = e.id,
            name = e.name,
            subtitle = "${e.w}×${e.h}" + if (e.frames > 1) " · ${e.frames} $frames" else "",
            created = e.createdAt,
            updated = e.updatedAt,
            size = e.w.toLong() * e.h,
        )
    }
    if (newOpen) {
        NewProjectDialog(
            defaultName = vm.defaultName(),
            onDismiss = { newOpen = false },
            onCreate = { n, w, h, bg -> newOpen = false; vm.createProject(n, w, h, bg) },
        )
    }
    ProjectGallery(
        title = stringResource(R.string.px_title),
        items = items,
        thumbs = vm.thumbs,
        requestThumb = vm::requestThumb,
        sorts = GallerySort.entries,
        pixelated = true,
        emptyText = stringResource(R.string.px_empty),
        message = vm.message,
        onMessageShown = { vm.message = null },
        onBack = onExit,
        onNew = { newOpen = true },
        onOpen = vm::openProject,
        onRename = vm::rename,
        onDuplicate = { id -> vm.entries.firstOrNull { it.id == id }?.let(vm::duplicate) },
        onDelete = vm::delete,
    )
}

/** Entrada de la herramienta: galeria de proyectos o editor segun el estado. */
@Composable
fun PixelArtScreen(vm: PixelViewModel, onExit: () -> Unit) {
    if (vm.inEditor) PixelEditorScreen(vm) else PixelGalleryScreen(vm, onExit)
}

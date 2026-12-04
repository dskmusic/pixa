package com.dskmusic.pixa.ui.common

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dskmusic.pixa.R
import java.text.DateFormat
import java.util.Date

/** Una ficha de la galeria; [size] solo sirve para ordenar por tamano. */
data class GalleryItem(
    val id: String,
    val name: String,
    val subtitle: String,
    val created: Long,
    val updated: Long,
    val size: Long = 0L,
)

enum class GallerySort { UPDATED, CREATED, NAME, SIZE }

private fun fold(s: String): String =
    java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "")

/**
 * Galeria de proyectos de una herramienta: buscador dinamico por nombre, orden, rejilla de
 * miniaturas y menu por proyecto (renombrar, duplicar, eliminar). La usan Pixel Art y
 * Nube de formas, que guardan sus proyectos cada una en su propio espacio.
 */
@Composable
fun ProjectGallery(
    title: String,
    items: List<GalleryItem>,
    thumbs: Map<String, ImageBitmap>,
    requestThumb: (String) -> Unit,
    sorts: List<GallerySort>,
    pixelated: Boolean,
    emptyText: String,
    message: String?,
    onMessageShown: () -> Unit,
    onBack: () -> Unit,
    onNew: () -> Unit,
    onOpen: (String) -> Unit,
    onRename: (String, String) -> Unit,
    onDuplicate: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    val snackbar = remember { SnackbarHostState() }
    var query by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableStateOf(sorts.first()) }
    var ascending by rememberSaveable { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<GalleryItem?>(null) }
    var deleting by remember { mutableStateOf<GalleryItem?>(null) }

    val shown = remember(items, query, sort, ascending) {
        val words = fold(query).split(' ').filter { it.isNotBlank() }
        val filtered = items.filter { e -> val n = fold(e.name); words.all { n.contains(it) } }
        val cmp: Comparator<GalleryItem> = when (sort) {
            GallerySort.UPDATED -> compareBy { it.updated }
            GallerySort.CREATED -> compareBy { it.created }
            GallerySort.NAME -> compareBy { fold(it.name) }
            GallerySort.SIZE -> compareBy { it.size }
        }
        filtered.sortedWith(if (ascending) cmp else cmp.reversed())
    }

    BackHandler(onBack = onBack)
    LaunchedEffect(message) {
        if (message != null) { snackbar.showSnackbar(message); onMessageShown() }
    }

    renaming?.let { e ->
        TextPromptDialog(
            title = stringResource(R.string.px_rename),
            initial = e.name,
            onConfirm = { onRename(e.id, it); renaming = null },
            onDismiss = { renaming = null },
        )
    }
    deleting?.let { e ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.px_delete_title)) },
            text = { Text(stringResource(R.string.px_delete_body, e.name)) },
            confirmButton = {
                TextButton(onClick = { onDelete(e.id); deleting = null }) {
                    Text(stringResource(R.string.px_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }

    Scaffold(
        snackbarHost = { PixaToastHost(snackbar) },
        topBar = { PixaTopBar(title = title, onBack = onBack) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onNew,
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = { Text(stringResource(R.string.px_new)) },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                placeholder = { Text(stringResource(R.string.px_search)) },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Filled.Clear, contentDescription = stringResource(R.string.px_clear))
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            )
            Row(
                Modifier.fillMaxWidth().padding(start = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val labels = mapOf(
                    GallerySort.UPDATED to R.string.px_sort_updated,
                    GallerySort.CREATED to R.string.px_sort_created,
                    GallerySort.NAME to R.string.px_sort_name,
                    GallerySort.SIZE to R.string.px_sort_size,
                )
                LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(sorts) { s ->
                        FilterChip(
                            selected = sort == s,
                            onClick = { sort = s },
                            label = { Text(stringResource(labels.getValue(s))) },
                        )
                    }
                }
                IconButton(onClick = { ascending = !ascending }) {
                    Icon(
                        if (ascending) Icons.Filled.ArrowUpward else Icons.Filled.ArrowDownward,
                        contentDescription = stringResource(R.string.px_sort_direction),
                    )
                }
            }

            if (shown.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        if (items.isEmpty()) emptyText else stringResource(R.string.px_no_results),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(32.dp),
                    )
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(150.dp),
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 96.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(shown, key = { it.id }) { e ->
                        ProjectCard(
                            e, thumbs[e.id], pixelated, requestThumb,
                            onOpen = { onOpen(e.id) },
                            onRename = { renaming = e },
                            onDuplicate = { onDuplicate(e.id) },
                            onDelete = { deleting = e },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProjectCard(
    e: GalleryItem,
    thumb: ImageBitmap?,
    pixelated: Boolean,
    requestThumb: (String) -> Unit,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
) {
    LaunchedEffect(e.id, e.updated) { requestThumb(e.id) }
    var menu by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth().clickable(onClick = onOpen)) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .background(Color(if (pixelated) 0xFFCFCFCF else 0xFF1B1B1F)),
            contentAlignment = Alignment.Center,
        ) {
            // Fondos transparentes: tablero oscuro y apagado en lugar de un gris claro.
            if (!pixelated) {
                Canvas(Modifier.fillMaxSize()) {
                    val t = 12.dp.toPx()
                    val dark = Color(0xFF2A2A30)
                    var y = 0f
                    var r = 0
                    while (y < size.height) {
                        var x = if (r % 2 == 0) 0f else t
                        while (x < size.width) {
                            drawRect(dark, Offset(x, y), Size(t, t))
                            x += 2 * t
                        }
                        y += t
                        r++
                    }
                }
            }
            if (thumb != null) {
                Image(
                    bitmap = thumb,
                    contentDescription = null,
                    // Pixel Art se ve en bloques nitidos; las nubes, suavizadas.
                    filterQuality = if (pixelated) FilterQuality.None else FilterQuality.Medium,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().padding(6.dp),
                )
            }
        }
        Row(Modifier.padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(e.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                if (e.subtitle.isNotEmpty()) {
                    Text(
                        e.subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(e.updated)),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Box {
                IconButton(onClick = { menu = true }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = null)
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.px_rename)) },
                        onClick = { menu = false; onRename() },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.px_duplicate)) },
                        onClick = { menu = false; onDuplicate() },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.px_delete)) },
                        onClick = { menu = false; onDelete() },
                    )
                }
            }
        }
    }
}

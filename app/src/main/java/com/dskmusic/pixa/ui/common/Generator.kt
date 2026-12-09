package com.dskmusic.pixa.ui.common

import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.window.Dialog
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import kotlin.math.abs
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dskmusic.pixa.R
import com.dskmusic.pixa.core.export.ExportOptions
import com.dskmusic.pixa.core.model.PixaDocument
import com.dskmusic.pixa.ui.editor.EditorMessage
import com.dskmusic.pixa.ui.editor.EditorViewModel

/**
 * Avisos del editor en cualquier pantalla que comparta su ViewModel.
 *
 * Esta aqui y no en cada pantalla porque el editor, la edicion rapida y los ocho
 * generadores muestran exactamente los mismos mensajes, incluido el boton "Ver" que abre
 * la imagen recien guardada en la galeria.
 */
@Composable
fun EditorMessages(vm: EditorViewModel, snackbar: SnackbarHostState) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val message = state.message

    // El aviso se da por servido en cuanto se recoge del ViewModel, no cuando el usuario
    // cierra el snackbar: si se sale de la pantalla mientras esta visible, este efecto
    // muere antes de llegar a consumeMessage() y el mensaje se quedaba en el estado, listo
    // para reaparecer en la siguiente imagen. Se copia aqui y se limpia alli.
    var showing by remember { mutableStateOf<EditorMessage?>(null) }
    LaunchedEffect(message?.id) {
        val pending = message ?: return@LaunchedEffect
        showing = pending
        vm.consumeMessage()
    }

    LaunchedEffect(showing?.id) {
        val msg = showing ?: return@LaunchedEffect
        val text = if (msg.arg != null) {
            context.getString(msg.textRes, msg.arg)
        } else {
            context.getString(msg.textRes)
        }
        val result = snackbar.showSnackbar(
            message = text,
            actionLabel = if (msg.viewUri != null) context.getString(R.string.action_view) else null,
        )
        if (result == SnackbarResult.ActionPerformed && msg.viewUri != null) {
            runCatching {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(msg.viewUri, msg.viewMime ?: "image/*")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    },
                )
            }
        }
        showing = null
    }
}

/**
 * Las tres salidas de todo generador (requisitos 17 a 24): guardar el proyecto editable,
 * exportar la imagen plana o seguir trabajando en el editor de capas.
 *
 * Las tres empiezan igual: el generador entrega su documento con [build] y se instala en
 * el editor. Asi "Abrir en el editor" no tiene que trasladar nada, y guardar o exportar
 * reutilizan el mismo camino que el editor, con los mismos avisos y el mismo "Ver".
 *
 * [build] devuelve null cuando todavia no hay nada que entregar (sin fotos elegidas, sin
 * texto escrito), y entonces no se hace nada.
 */
@Composable
fun GeneratorActions(
    vm: EditorViewModel,
    defaultName: String,
    onOpenEditor: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    build: () -> PixaDocument?,
) {
    var naming by remember { mutableStateOf(false) }

    val install: (() -> Unit) -> Unit = { then ->
        val doc = build()
        if (doc != null) {
            vm.install(
                document = doc,
                projectId = null,
                name = defaultName,
                initialLabel = R.string.history_initial,
            )
            then()
        }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TextButton(
            onClick = { install { naming = true } },
            enabled = enabled,
        ) { Text(stringResource(R.string.save_project)) }
        TextButton(
            onClick = {
                install {
                    vm.exportImage(ExportOptions(baseName = defaultName))
                }
            },
            enabled = enabled,
        ) { Text(stringResource(R.string.action_export)) }
        Button(
            onClick = { install(onOpenEditor) },
            enabled = enabled,
        ) { Text(stringResource(R.string.action_open_in_editor)) }
    }

    if (naming) {
        TextPromptDialog(
            title = stringResource(R.string.save_project),
            initial = defaultName,
            onConfirm = { name -> vm.saveProject(name) },
            onDismiss = { naming = false },
        )
    }
}

/**
 * Deslizar de lado para cambiar de pagina: [onSwipe] recibe +1 (siguiente, dedo hacia la
 * izquierda) o -1 (anterior).
 *
 * Distingue bien los gestos para convivir con el zoom, el desplazamiento y el toque:
 *  - observa los eventos en la pasada Initial y sin consumirlos, asi que no roba nada a los
 *    detectores de toque, pellizco o arrastre que haya en el mismo elemento;
 *  - solo cuenta un gesto de UN dedo (si en algun momento hay dos, es un pellizco);
 *  - tiene que ser claramente horizontal (el doble de ancho que de alto) y mas largo que
 *    72 dp, asi que un toque o un temblor no cambian de pagina;
 *  - [canSwipe] permite desactivarlo, p. ej. con zoom, donde arrastrar es desplazar la imagen.
 */
@Composable
fun Modifier.pageSwipe(canSwipe: () -> Boolean = { true }, onSwipe: ((Int) -> Unit)?): Modifier {
    if (onSwipe == null) return this
    val currentSwipe by rememberUpdatedState(onSwipe)
    val currentCan by rememberUpdatedState(canSwipe)
    val threshold = with(LocalDensity.current) { 72.dp.toPx() }
    return this.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            var multi = false
            var dx = 0f
            var dy = 0f
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.changes.size > 1) multi = true
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                val delta = change.positionChange()
                dx += delta.x
                dy += delta.y
                if (!change.pressed) break
            }
            if (!multi && currentCan() && abs(dx) > threshold && abs(dx) > 2f * abs(dy)) {
                currentSwipe(if (dx < 0f) 1 else -1)
            }
        }
    }
}

/**
 * Vista previa de un generador: la imagen compuesta, encajada y centrada.
 *
 * Mientras no hay nada que ensenar (sin fotos, sin texto) se explica con [emptyText] en
 * vez de dejar un hueco gris, que es lo que pide el requisito 1 para los estados vacios.
 */
@Composable
fun GeneratorPreview(
    bitmap: Bitmap?,
    emptyText: String,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    /** Solo para la pantalla completa: deslizar de lado llama a esto con +1 / -1 (paginas de un documento). */
    onSwipe: ((Int) -> Unit)? = null,
    /** Texto fijo en la pantalla completa, p. ej. "Pagina 2 de 5". */
    pageLabel: String? = null,
) {
    // Tocar la vista previa la abre a pantalla completa para verla bien sin exportar.
    var full by remember { mutableStateOf(false) }
    Box(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
            .clickable(enabled = bitmap != null) { full = true },
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap == null) {
            EmptyState(emptyText)
        } else {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = contentDescription,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().padding(8.dp),
            )
        }
    }
    if (full && bitmap != null) {
        FullscreenImageDialog(bitmap, contentDescription, onSwipe = onSwipe, pageLabel = pageLabel) { full = false }
    }
}

/**
 * Imagen a pantalla completa sobre negro. Se cierra tocandola o con la X de arriba; con
 * dos dedos se amplia (hasta 6x) y con doble toque vuelve al encaje.
 */
@Composable
fun FullscreenImageDialog(
    bitmap: Bitmap,
    contentDescription: String?,
    onSwipe: ((Int) -> Unit)? = null,
    pageLabel: String? = null,
    onDismiss: () -> Unit,
) {
    var scale by remember { mutableStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    // Otra pagina (otro bitmap): vuelve al encaje, no se hereda el zoom de la anterior.
    LaunchedEffect(bitmap) {
        scale = 1f
        offset = Offset.Zero
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = contentDescription,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    // Solo con la imagen sin ampliar: ampliada, arrastrar es desplazarla.
                    .pageSwipe(canSwipe = { scale <= 1.02f }, onSwipe = onSwipe)
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onTap = { onDismiss() },
                            onDoubleTap = {
                                scale = 1f
                                offset = Offset.Zero
                            },
                        )
                    }
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            scale = (scale * zoom).coerceIn(1f, 6f)
                            offset = if (scale <= 1f) Offset.Zero else offset + pan
                        }
                    }
                    .graphicsLayer(
                        scaleX = scale,
                        scaleY = scale,
                        translationX = offset.x,
                        translationY = offset.y,
                    ),
            )
            if (pageLabel != null) {
                Text(
                    text = pageLabel,
                    color = Color.White,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().padding(16.dp),
                )
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(8.dp),
            ) {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = stringResource(R.string.action_close),
                    tint = Color.White,
                )
            }
        }
    }
}

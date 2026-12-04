package com.dskmusic.pixa.ui.editor

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.shape.RoundedCornerShape
import com.dskmusic.pixa.pixa
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.dskmusic.pixa.R
import com.dskmusic.pixa.ui.common.LocalSimpleMode
import com.dskmusic.pixa.ui.common.ToolButton

/**
 * Paneles de la barra inferior en modo avanzado.
 *
 * Texto, forma y QR se insertan desde el "+" junto al gestor rapido de capas; medidas e
 * historial se han quitado (la alineacion vive en el menu de tres puntos y deshacer/rehacer
 * ya estan en la barra superior); exportar e informacion tienen su propio acceso.
 */
internal val BOTTOM_BAR_PANELS = EditorPanel.entries.filterNot {
    it == EditorPanel.TEXT || it == EditorPanel.SHAPES || it == EditorPanel.QR ||
        it == EditorPanel.BUBBLE || it == EditorPanel.GRADIENT ||
        it == EditorPanel.DRAW || it == EditorPanel.FRAMES ||
        it == EditorPanel.MEASURE || it == EditorPanel.HISTORY ||
        it == EditorPanel.EXPORT || it == EditorPanel.IMAGE ||
        it == EditorPanel.AI // la IA vive en su propio boton junto al "+"
}

/** "Eliminar fondo" se queda corto a "Fondo" en los botones inferiores. */
internal fun toolBarLabel(panel: EditorPanel): Int =
    if (panel == EditorPanel.BACKGROUND) R.string.bg_remove_short else panel.titleRes

/**
 * Botones de la barra (horizontal o vertical: no dependen del contenedor).
 * Modo sencillo: solo lo habitual y un "Mas…" con el resto agrupado por intencion.
 */
@Composable
internal fun BarButtons(ui: EditorUi) {
    val simple = LocalSimpleMode.current
    var more by remember { mutableStateOf(false) }
    (if (simple) SIMPLE_PANELS else BOTTOM_BAR_PANELS).forEach { panel ->
        ToolButton(
            icon = panel.icon,
            label = stringResource(toolBarLabel(panel)),
            selected = ui.panel == panel,
            onClick = { ui.openPanel(panel) },
        )
    }
    if (simple) {
        ToolButton(
            icon = Icons.Filled.MoreHoriz,
            label = stringResource(R.string.tools_more),
            selected = ui.panel != null && ui.panel !in SIMPLE_PANELS,
            onClick = { more = true },
        )
        if (more) MoreToolsDialog(ui) { more = false }
    }
}

/** Grupos de "Mas herramientas": por que quiere hacer el usuario, no por tipo tecnico. */
private val MORE_GROUPS: List<Pair<Int, List<EditorPanel>>> = listOf(
    R.string.tools_group_fix to listOf(EditorPanel.TONE, EditorPanel.RETOUCH, EditorPanel.FACES, EditorPanel.PRIVACY),
    R.string.tools_group_shape to listOf(EditorPanel.TRANSFORM, EditorPanel.SELECT, EditorPanel.CANVAS),
    R.string.tools_group_style to listOf(EditorPanel.WATERMARK),
)

@Composable
private fun MoreToolsDialog(ui: EditorUi, onDismiss: () -> Unit) {
    val grouped = MORE_GROUPS.flatMap { it.second }.toSet()
    // Cualquier panel de la barra avanzada que no este en un grupo cae en "Otros".
    val rest = BOTTOM_BAR_PANELS.filter { it !in SIMPLE_PANELS && it !in grouped }
    val groups = MORE_GROUPS + if (rest.isEmpty()) emptyList() else listOf(R.string.tools_group_other to rest)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tools_more_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                groups.forEach { (titleRes, panels) ->
                    Text(
                        stringResource(titleRes),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
                    )
                    panels.chunked(3).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            row.forEach { panel ->
                                ToolButton(
                                    icon = panel.icon,
                                    label = stringResource(toolBarLabel(panel)),
                                    selected = ui.panel == panel,
                                    width = 84.dp,
                                    onClick = { onDismiss(); ui.openPanel(panel) },
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) } },
    )
}

/**
 * Interruptor discreto Sencillo/Avanzado sobre el lienzo. Va aqui y no en la cabecera: la
 * cabecera ya lleva atras, deshacer, rehacer, guardar, exportar y menu.
 */
@Composable
internal fun ModeSwitchPill(modifier: Modifier = Modifier) {
    val simple = LocalSimpleMode.current
    val repo = LocalContext.current.pixa.settings
    val scope = rememberCoroutineScope()
    Surface(
        modifier = modifier
            .alpha(0.85f)
            .clickable { scope.launch { repo.setSimpleMode(!simple) } },
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceVariant,
        tonalElevation = 2.dp,
    ) {
        Text(
            stringResource(if (simple) R.string.mode_simple_title else R.string.mode_advanced_title),
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

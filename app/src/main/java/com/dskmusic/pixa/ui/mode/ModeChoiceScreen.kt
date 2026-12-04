package com.dskmusic.pixa.ui.mode

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.dskmusic.pixa.R
import com.dskmusic.pixa.pixa
import kotlinx.coroutines.launch

/**
 * Pantalla de primer arranque (antes del tutorial): elegir modo Sencillo o Avanzado.
 * Se puede cambiar despues en Ajustes y desde el editor.
 */
@Composable
fun ModeChoiceScreen(onDone: (simple: Boolean) -> Unit) {
    val repo = LocalContext.current.pixa.settings
    val scope = rememberCoroutineScope()
    var simple by remember { mutableStateOf(true) }
    // Atras sin elegir: se queda en Avanzado (como era la app hasta ahora) y no se vuelve a preguntar.
    BackHandler {
        scope.launch { repo.setSimpleMode(false) }
        onDone(false)
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            stringResource(R.string.mode_title),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(20.dp))
        ModeCard(R.string.mode_simple_title, R.string.mode_simple_body, simple) { simple = true }
        Spacer(Modifier.height(12.dp))
        ModeCard(R.string.mode_advanced_title, R.string.mode_advanced_body, !simple) { simple = false }
        Spacer(Modifier.height(16.dp))
        Text(
            stringResource(R.string.mode_change_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 420.dp),
        )
        Spacer(Modifier.height(20.dp))
        Button(
            onClick = {
                scope.launch { repo.setSimpleMode(simple) }
                onDone(simple)
            },
            modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth(),
        ) { Text(stringResource(R.string.mode_continue)) }
    }
}

@Composable
private fun ModeCard(titleRes: Int, bodyRes: Int, selected: Boolean, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth(),
        border = BorderStroke(
            if (selected) 2.dp else 1.dp,
            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
        ),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceVariant,
        ),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(stringResource(titleRes), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(stringResource(bodyRes), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

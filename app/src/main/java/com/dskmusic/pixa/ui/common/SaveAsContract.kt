package com.dskmusic.pixa.ui.common

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContract

/**
 * Selector "Guardar como" del sistema (carpeta y nombre a eleccion) con nombre sugerido y tipo
 * MIME variables: entrada (nombre, mime), salida la uri creada. CreateDocument fija el MIME al
 * crear el contrato, y aqui cambia segun el formato elegido.
 */
class SaveAsContract : ActivityResultContract<Pair<String, String>, Uri?>() {
    override fun createIntent(context: Context, input: Pair<String, String>): Intent =
        Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(input.second)
            .putExtra(Intent.EXTRA_TITLE, input.first)

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
        if (resultCode == Activity.RESULT_OK) intent?.data else null
}

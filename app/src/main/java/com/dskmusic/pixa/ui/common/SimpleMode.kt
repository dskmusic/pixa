package com.dskmusic.pixa.ui.common

import androidx.compose.runtime.compositionLocalOf

/**
 * Modo sencillo activo. Se provee una vez en PixaRoot; cualquier panel lo lee con
 * `LocalSimpleMode.current` sin necesidad de pasar un parametro por toda la jerarquia.
 * En modo avanzado (false) nada cambia respecto a siempre.
 */
val LocalSimpleMode = compositionLocalOf { false }

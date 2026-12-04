package com.dskmusic.pixa.ui.pixel

import android.graphics.Bitmap
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.dskmusic.pixa.core.pixel.PixelImport
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private val CheckLight = Color(0xFFD9D9D9)
private val CheckDark = Color(0xFFBDBDBD)

/**
 * Lienzo de dibujo: un dedo dibuja (o desplaza con la herramienta Mano), dos dedos hacen
 * zoom y desplazamiento. Todo en un unico detector de gestos: si se apilaran dos, se
 * pelearian por los mismos eventos.
 */
@Composable
fun PixelCanvas(vm: PixelViewModel, modifier: Modifier = Modifier) {
    val w = vm.doc.w
    val h = vm.doc.h
    val pixels = remember(w, h) { IntArray(w * h) }
    val bitmap = remember(w, h) { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) }

    // Leer estas propiedades hace que el lienzo se repinte cuando cambian.
    val ver = vm.version
    val frame = vm.frame
    val onion = vm.onion
    val doc = vm.doc
    val image = remember(ver, frame, onion, doc, bitmap) {
        vm.composeInto(pixels, frame, onion)
        bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
        bitmap.asImageBitmap()
    }

    // Imagen importada en curso: se pinta encima con su marco y sus tiradores.
    val imp = vm.imp
    val impBitmap = remember(w, h) { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) }
    val impImage = remember(imp, impBitmap) {
        if (imp == null) null else {
            val px = PixelImport.render(imp.src, imp.sw, imp.sh, imp.rect, w, h)
            impBitmap.setPixels(px, 0, w, 0, 0, w, h)
            impBitmap.asImageBitmap()
        }
    }
    // Ultimo toque, para reconocer el doble toque que reajusta la vista.
    val lastTap = remember { LongArray(3) } // [0]=instante, [1]=x, [2]=y (como bits)
    Canvas(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .onSizeChanged { vm.setViewSize(it.width, it.height) }
            .pointerInput(vm) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val importing = vm.imp != null
                    val panOnly = vm.tool == PxTool.PAN && !importing
                    var multi = false
                    // Doble toque fuera del dibujo (o con la Mano en cualquier sitio): ajusta a
                    // pantalla. Sobre el dibujo no se usa: dos toques seguidos son dos pixeles.
                    val px0 = vm.pixelX(down.position.x)
                    val py0 = vm.pixelY(down.position.y)
                    val outside = px0 !in 0 until vm.doc.w || py0 !in 0 until vm.doc.h
                    val eligible = outside || panOnly
                    val dx0 = down.position.x - Float.fromBits(lastTap[1].toInt())
                    val dy0 = down.position.y - Float.fromBits(lastTap[2].toInt())
                    val isDouble = !importing && eligible && down.uptimeMillis - lastTap[0] < 300L &&
                        dx0 * dx0 + dy0 * dy0 < 60f * 60f
                    if (importing) {
                        vm.importBegin(down.position.x, down.position.y)
                    } else if (isDouble) {
                        lastTap[0] = 0L
                        vm.fit()
                    } else if (!panOnly) {
                        vm.strokeBegin(px0, py0)
                    }
                    var travelled = 0f
                    do {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.count { it.pressed }
                        if (pressed >= 2) {
                            if (!multi) {
                                multi = true
                                if (importing) vm.importEnd() else if (!panOnly) vm.cancelStroke()
                            }
                            val c = event.calculateCentroid()
                            val pan = event.calculatePan()
                            vm.zoomBy(event.calculateZoom(), c.x, c.y, pan.x, pan.y)
                        } else if (!multi && pressed == 1) {
                            val ch = event.changes.first { it.pressed }
                            travelled += ch.positionChange().getDistance()
                            if (importing) {
                                vm.importMove(ch.position.x, ch.position.y)
                            } else if (isDouble) {
                                // el doble toque no dibuja ni desplaza
                            } else if (panOnly) {
                                val d = ch.positionChange()
                                vm.panBy(d.x, d.y)
                            } else {
                                vm.strokeMove(vm.pixelX(ch.position.x), vm.pixelY(ch.position.y))
                            }
                        }
                        event.changes.forEach { it.consume() }
                    } while (event.changes.any { it.pressed })
                    if (importing) vm.importEnd()
                    else if (!multi && !panOnly && !isDouble) vm.strokeEnd()
                    if (!multi && !isDouble && travelled < 20f && eligible) {
                        lastTap[0] = down.uptimeMillis
                        lastTap[1] = down.position.x.toBits().toLong()
                        lastTap[2] = down.position.y.toBits().toLong()
                    } else if (!isDouble) lastTap[0] = 0L
                }
            },
    ) {
        val cell = vm.cell
        val off = vm.offset
        val dw = w * cell
        val dh = h * cell
        val left = off.x
        val top = off.y

        // Zona visible del lienzo dentro de la vista.
        val vx0 = max(left, 0f)
        val vy0 = max(top, 0f)
        val vx1 = min(left + dw, size.width)
        val vy1 = min(top + dh, size.height)
        if (vx1 <= vx0 || vy1 <= vy0) return@Canvas

        if (vm.checker) {
            // Tablero de fondo en pixeles de pantalla; solo se dibuja la parte visible.
            val t = 16f
            drawRect(CheckLight, Offset(vx0, vy0), Size(vx1 - vx0, vy1 - vy0))
            val ix0 = floor((vx0 - left) / t).toInt()
            val iy0 = floor((vy0 - top) / t).toInt()
            val ix1 = ceil((vx1 - left) / t).toInt()
            val iy1 = ceil((vy1 - top) / t).toInt()
            for (iy in iy0 until iy1) for (ix in ix0 until ix1) {
                if ((ix + iy) and 1 == 0) continue
                val x0 = max(left + ix * t, vx0)
                val y0 = max(top + iy * t, vy0)
                val x1 = min(left + (ix + 1) * t, vx1)
                val y1 = min(top + (iy + 1) * t, vy1)
                if (x1 > x0 && y1 > y0) drawRect(CheckDark, Offset(x0, y0), Size(x1 - x0, y1 - y0))
            }
        } else {
            drawRect(Color(0xFF2B2B2B), Offset(vx0, vy0), Size(vx1 - vx0, vy1 - vy0))
        }

        // Sin suavizado: cada pixel se ve como un bloque nitido.
        drawImage(
            image = image,
            srcOffset = IntOffset.Zero,
            srcSize = IntSize(w, h),
            dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
            dstSize = IntSize(dw.roundToInt().coerceAtLeast(1), dh.roundToInt().coerceAtLeast(1)),
            filterQuality = FilterQuality.None,
        )

        if (impImage != null) {
            drawImage(
                image = impImage,
                srcOffset = IntOffset.Zero,
                srcSize = IntSize(w, h),
                dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
                dstSize = IntSize(dw.roundToInt().coerceAtLeast(1), dh.roundToInt().coerceAtLeast(1)),
                filterQuality = FilterQuality.None,
            )
        }

        if (vm.grid && cell >= 6f) {
            val gx0 = max(0, floor((vx0 - left) / cell).toInt())
            val gx1 = min(w, ceil((vx1 - left) / cell).toInt())
            val gy0 = max(0, floor((vy0 - top) / cell).toInt())
            val gy1 = min(h, ceil((vy1 - top) / cell).toInt())
            val line = Color(0x55000000)
            for (gx in gx0..gx1) {
                val x = left + gx * cell
                drawLine(line, Offset(x, vy0), Offset(x, vy1), 1f)
            }
            for (gy in gy0..gy1) {
                val y = top + gy * cell
                drawLine(line, Offset(vx0, y), Offset(vx1, y), 1f)
            }
        }

        // Ejes de simetria: linea vertical (X), horizontal (Y) o cruz si estan los dos.
        val axis = Color(0xFFFF2DAA)
        val dash = PathEffect.dashPathEffect(floatArrayOf(14f, 8f))
        if (vm.mirrorX) {
            val x = left + dw / 2f
            drawLine(axis, Offset(x, vy0), Offset(x, vy1), 2.5f, pathEffect = dash)
        }
        if (vm.mirrorY) {
            val y = top + dh / 2f
            drawLine(axis, Offset(vx0, y), Offset(vx1, y), 2.5f, pathEffect = dash)
        }

        // Marco del lienzo.
        drawRect(
            Color(0x88000000), Offset(left, top), Size(dw, dh), style = Stroke(width = 1f),
        )

        imp?.let { s ->
            val r = s.rect
            val tl = Offset(left + r.x * cell, top + r.y * cell)
            val sz = Size(r.w * cell, r.h * cell)
            drawRect(Color.Black, tl, sz, style = Stroke(width = 4f))
            drawRect(Color.White, tl, sz, style = Stroke(width = 2f))
            for (hy in -1..1) for (hx in -1..1) {
                if (hx == 0 && hy == 0) continue
                val c = Offset(tl.x + sz.width * (hx + 1) / 2f, tl.y + sz.height * (hy + 1) / 2f)
                val hs = Size(22f, 22f)
                val o = Offset(c.x - 11f, c.y - 11f)
                drawRect(Color.Black, o - Offset(2f, 2f), Size(26f, 26f))
                drawRect(Color.White, o, hs)
            }
        }

        vm.sel?.let { s ->
            val tl = Offset(left + s.l * cell, top + s.t * cell)
            val sz = Size(s.width * cell, s.height * cell)
            drawRect(Color.Black, tl, sz, style = Stroke(width = 3f))
            drawRect(
                Color.White, tl, sz,
                style = Stroke(width = 1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 10f))),
            )
        }
    }
}

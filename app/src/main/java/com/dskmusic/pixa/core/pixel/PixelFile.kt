package com.dskmusic.pixa.core.pixel

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.util.zip.DeflaterOutputStream
import java.util.zip.InflaterInputStream

/**
 * Formato binario propio de un proyecto de Pixel Art (comprimido con deflate).
 *
 * Los pixeles se guardan como enteros ARGB exactos; un PNG los pasaria por alfa premultiplicado
 * y perderia informacion en los semitransparentes.
 *
 *   int  magic "PXA1" | int version | int w | int h | int fps
 *   int  layers | por capa: int id, UTF nombre, bool visible, int opacidad
 *   int  frames | int paleta n | n * int
 *   por fotograma, por capa: w*h * int
 */
object PixelFile {
    private const val MAGIC = 0x50584131
    private const val VERSION = 1

    fun write(out: OutputStream, doc: PxDoc, palette: List<Int>) {
        val deflate = DeflaterOutputStream(out)
        val d = DataOutputStream(deflate)
        d.writeInt(MAGIC); d.writeInt(VERSION)
        d.writeInt(doc.w); d.writeInt(doc.h); d.writeInt(doc.fps)
        d.writeInt(doc.layerCount)
        for (l in doc.layers) {
            d.writeInt(l.id); d.writeUTF(l.name); d.writeBoolean(l.visible); d.writeInt(l.opacity)
        }
        d.writeInt(doc.frameCount)
        d.writeInt(palette.size)
        for (c in palette) d.writeInt(c)
        val buf = ByteBuffer.allocate(doc.w * doc.h * 4)
        for (fr in doc.frames) for (cel in fr) {
            buf.clear()
            buf.asIntBuffer().put(cel)
            d.write(buf.array(), 0, buf.capacity())
        }
        d.flush()
        deflate.finish()
    }

    fun read(input: InputStream): Pair<PxDoc, List<Int>> {
        val d = DataInputStream(InflaterInputStream(input))
        if (d.readInt() != MAGIC) throw IOException("No es un proyecto de Pixel Art")
        if (d.readInt() != VERSION) throw IOException("Version no soportada")
        val w = d.readInt(); val h = d.readInt(); val fps = d.readInt()
        if (w !in 1..PxDoc.MAX_SIDE || h !in 1..PxDoc.MAX_SIDE) throw IOException("Tamano invalido")
        val nl = d.readInt()
        if (nl !in 1..PxDoc.MAX_LAYERS) throw IOException("Capas invalidas")
        val layers = List(nl) { PxLayer(d.readInt(), d.readUTF(), d.readBoolean(), d.readInt().coerceIn(0, 100)) }
        val nf = d.readInt()
        if (nf !in 1..PxDoc.MAX_FRAMES || w.toLong() * h * nf * nl > PxDoc.MAX_PIXELS) throw IOException("Fotogramas invalidos")
        val np = d.readInt()
        if (np !in 0..4096) throw IOException("Paleta invalida")
        val palette = List(np) { d.readInt() }
        val bytes = ByteArray(w * h * 4)
        val frames = List(nf) {
            List(nl) {
                d.readFully(bytes)
                IntArray(w * h).also { ByteBuffer.wrap(bytes).asIntBuffer().get(it) }
            }
        }
        return PxDoc(w, h, layers, frames, fps.coerceIn(1, 60)) to palette
    }
}

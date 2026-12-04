package com.dskmusic.pixa.core.pixel

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/** Ficha de un proyecto de Pixel Art en el indice de la galeria. */
@Serializable
data class PixelEntry(
    val id: String,
    val name: String,
    val w: Int,
    val h: Int,
    val frames: Int,
    val createdAt: Long,
    val updatedAt: Long,
)

@Serializable
data class CustomPalette(val name: String, val colors: List<Int>)

/**
 * Almacen de proyectos de Pixel Art: independiente del de proyectos de Pixa.
 *
 *   filesDir/pixel/index.json          fichas
 *   filesDir/pixel/projects/<id>.pxa   proyecto (ver [PixelFile])
 *   filesDir/pixel/thumbs/<id>.png     miniatura
 *   filesDir/pixel/palettes.json       paletas propias
 *
 * Todo es bloqueante: llamar desde un hilo de fondo.
 */
class PixelStore(filesDir: File) {
    private val root = File(filesDir, "pixel").apply { mkdirs() }
    private val projects = File(root, "projects").apply { mkdirs() }
    private val thumbs = File(root, "thumbs").apply { mkdirs() }
    private val indexFile = File(root, "index.json")
    private val palettesFile = File(root, "palettes.json")
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()

    fun thumbFile(id: String) = File(thumbs, "$id.png")
    private fun projectFile(id: String) = File(projects, "$id.pxa")

    fun list(): List<PixelEntry> = synchronized(lock) { readIndex() }

    private fun readIndex(): List<PixelEntry> = runCatching {
        if (!indexFile.exists()) emptyList()
        else json.decodeFromString(ListSerializer(PixelEntry.serializer()), indexFile.readText())
    }.getOrDefault(emptyList())

    private fun writeIndex(list: List<PixelEntry>) {
        atomicWrite(indexFile) { it.write(json.encodeToString(ListSerializer(PixelEntry.serializer()), list).toByteArray()) }
    }

    /** Escribe en un temporal y lo renombra: si algo falla, el archivo anterior sigue intacto. */
    private fun atomicWrite(target: File, block: (java.io.OutputStream) -> Unit) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.outputStream().buffered().use { block(it) }
        if (!tmp.renameTo(target)) {
            target.delete()
            if (!tmp.renameTo(target)) { tmp.copyTo(target, overwrite = true); tmp.delete() }
        }
    }

    /** Guarda el proyecto; [id] null crea uno nuevo. [thumbPng] es la miniatura ya codificada. */
    fun save(id: String?, name: String, doc: PxDoc, palette: List<Int>, thumbPng: ByteArray?): PixelEntry =
        synchronized(lock) {
            val pid = id ?: UUID.randomUUID().toString()
            atomicWrite(projectFile(pid)) { PixelFile.write(it, doc, palette) }
            if (thumbPng != null) thumbFile(pid).writeBytes(thumbPng)
            val now = System.currentTimeMillis()
            val list = readIndex()
            val old = list.firstOrNull { it.id == pid }
            val entry = PixelEntry(pid, name, doc.w, doc.h, doc.frameCount, old?.createdAt ?: now, now)
            writeIndex(list.filterNot { it.id == pid } + entry)
            entry
        }

    fun load(id: String): Pair<PxDoc, List<Int>> = synchronized(lock) {
        projectFile(id).inputStream().buffered().use { PixelFile.read(it) }
    }

    fun rename(id: String, name: String) = synchronized(lock) {
        writeIndex(readIndex().map { if (it.id == id) it.copy(name = name) else it })
    }

    fun duplicate(id: String, name: String): PixelEntry? = synchronized(lock) {
        val src = readIndex().firstOrNull { it.id == id } ?: return null
        val newId = UUID.randomUUID().toString()
        projectFile(id).copyTo(projectFile(newId), overwrite = true)
        if (thumbFile(id).exists()) thumbFile(id).copyTo(thumbFile(newId), overwrite = true)
        val now = System.currentTimeMillis()
        val entry = src.copy(id = newId, name = name, createdAt = now, updatedAt = now)
        writeIndex(readIndex() + entry)
        entry
    }

    fun delete(id: String) = synchronized(lock) {
        projectFile(id).delete()
        thumbFile(id).delete()
        writeIndex(readIndex().filterNot { it.id == id })
    }

    fun loadPalettes(): List<CustomPalette> = synchronized(lock) {
        runCatching {
            if (!palettesFile.exists()) emptyList()
            else json.decodeFromString(ListSerializer(CustomPalette.serializer()), palettesFile.readText())
        }.getOrDefault(emptyList())
    }

    fun savePalettes(list: List<CustomPalette>) = synchronized(lock) {
        atomicWrite(palettesFile) { it.write(json.encodeToString(ListSerializer(CustomPalette.serializer()), list).toByteArray()) }
    }

    /** Copia de seguridad: incorpora las fichas del indice restaurado sin perder las actuales. */
    fun mergeIndexJson(text: String) = synchronized(lock) {
        val incoming = runCatching {
            json.decodeFromString(ListSerializer(PixelEntry.serializer()), text)
        }.getOrNull() ?: return@synchronized
        writeIndex(readIndex().filterNot { c -> incoming.any { it.id == c.id } } + incoming)
    }

    /** Copia de seguridad: une las paletas restauradas con las actuales (gana la restaurada por nombre). */
    fun mergePalettesJson(text: String) = synchronized(lock) {
        val incoming = runCatching {
            json.decodeFromString(ListSerializer(CustomPalette.serializer()), text)
        }.getOrNull() ?: return@synchronized
        val cur = loadPalettes()
        savePalettes(cur.filterNot { c -> incoming.any { it.name == c.name } } + incoming)
    }
}

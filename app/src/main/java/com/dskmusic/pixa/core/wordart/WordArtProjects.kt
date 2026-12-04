package com.dskmusic.pixa.core.wordart

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/** Ficha de un proyecto de Nube de formas en su galeria. */
@Serializable
data class WaEntry(
    val id: String,
    val name: String,
    val createdAt: Long,
    val updatedAt: Long,
)

/**
 * Proyectos de Nube de formas, independientes del resto de proyectos de Pixa:
 *
 *   filesDir/wordart/projects/index.json
 *   filesDir/wordart/projects/<id>.json     configuracion completa
 *   filesDir/wordart/projects/thumbs/<id>.png
 *
 * Bloqueante: llamar desde un hilo de fondo.
 */
class WordArtProjects(filesDir: File) {
    private val root = File(filesDir, "wordart/projects").apply { mkdirs() }
    private val thumbs = File(root, "thumbs").apply { mkdirs() }
    private val indexFile = File(root, "index.json")
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()

    fun thumbFile(id: String) = File(thumbs, "$id.png")
    private fun projectFile(id: String) = File(root, "$id.json")

    fun list(): List<WaEntry> = synchronized(lock) { readIndex() }

    private fun readIndex(): List<WaEntry> = runCatching {
        if (!indexFile.exists()) emptyList()
        else json.decodeFromString(ListSerializer(WaEntry.serializer()), indexFile.readText())
    }.getOrDefault(emptyList())

    private fun writeIndex(list: List<WaEntry>) {
        val tmp = File(root, "index.json.tmp")
        tmp.writeText(json.encodeToString(ListSerializer(WaEntry.serializer()), list))
        if (!tmp.renameTo(indexFile)) { indexFile.delete(); tmp.renameTo(indexFile) }
    }

    /** Guarda el proyecto; [id] null crea uno nuevo. [configJson] es la configuracion serializada. */
    fun save(id: String?, name: String, configJson: String, thumbPng: ByteArray?): WaEntry = synchronized(lock) {
        val pid = id ?: UUID.randomUUID().toString()
        projectFile(pid).writeText(configJson)
        if (thumbPng != null) thumbFile(pid).writeBytes(thumbPng)
        val now = System.currentTimeMillis()
        val list = readIndex()
        val old = list.firstOrNull { it.id == pid }
        val entry = WaEntry(pid, name, old?.createdAt ?: now, now)
        writeIndex(list.filterNot { it.id == pid } + entry)
        entry
    }

    fun load(id: String): String = synchronized(lock) { projectFile(id).readText() }

    fun rename(id: String, name: String) = synchronized(lock) {
        writeIndex(readIndex().map { if (it.id == id) it.copy(name = name) else it })
    }

    fun duplicate(id: String, name: String) = synchronized(lock) {
        val src = readIndex().firstOrNull { it.id == id } ?: return@synchronized
        val newId = UUID.randomUUID().toString()
        projectFile(id).copyTo(projectFile(newId), overwrite = true)
        if (thumbFile(id).exists()) thumbFile(id).copyTo(thumbFile(newId), overwrite = true)
        val now = System.currentTimeMillis()
        writeIndex(readIndex() + src.copy(id = newId, name = name, createdAt = now, updatedAt = now))
    }

    fun delete(id: String) = synchronized(lock) {
        projectFile(id).delete()
        thumbFile(id).delete()
        writeIndex(readIndex().filterNot { it.id == id })
    }

    /** Copia de seguridad: incorpora las fichas del indice restaurado sin perder las actuales. */
    fun mergeIndexJson(text: String) = synchronized(lock) {
        val incoming = runCatching {
            json.decodeFromString(ListSerializer(WaEntry.serializer()), text)
        }.getOrNull() ?: return@synchronized
        writeIndex(readIndex().filterNot { c -> incoming.any { it.id == c.id } } + incoming)
    }
}

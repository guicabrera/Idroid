package com.idroid.app.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Answer of POST /orchestrator/archive and /orchestrator/restore (curl without -f: only the body is visible). */
sealed interface ArchiveResult {
    data object Ok : ArchiveResult
    /** 409: can't archive/restore now (running, name taken…). */
    data class Refused(val message: String) : ArchiveResult
    /** 501 or a bridge/plugin without the route. */
    data object Outdated : ArchiveResult
}

@Serializable
data class ArchivedRun(val path: String, val title: String = "", val floor: String = "", val archivedAt: String? = null)

@Serializable
data class ArchivedFloor(val name: String, val path: String, val archivedAt: String? = null)

@Serializable
data class ArchivedList(val runs: List<ArchivedRun> = emptyList(), val floors: List<ArchivedFloor> = emptyList())

sealed interface ArchivedListResult {
    data class Available(val list: ArchivedList) : ArchivedListResult
    data object Outdated : ArchivedListResult
    data class Failed(val message: String) : ArchivedListResult
}

object OrchArchive {
    const val OUTDATED_MESSAGE = "O plugin Copilot Orchestrator do Mac não sabe arquivar: atualize o plugin no Mac e recarregue o Obsidian."

    private val outdatedHints = listOf("501", "not implemented", "não implementad", "nao implementad", "not found", "404", "unknown route", "unknown endpoint", "rota desconhecida", "cannot post", "cannot get", "atualize")
    private val json = Json { ignoreUnknownKeys = true }

    fun runBody(path: String, reason: String? = null): String =
        buildJsonObject { put("run", path); reason?.takeIf { it.isNotBlank() }?.let { put("reason", it) } }.toString()

    fun floorBody(name: String, reason: String? = null): String =
        buildJsonObject { put("floor", name); reason?.takeIf { it.isNotBlank() }?.let { put("reason", it) } }.toString()

    fun restoreBody(path: String): String = buildJsonObject { put("path", path) }.toString()

    private fun lastJson(answer: String): JsonObject? =
        answer.lines().lastOrNull { it.trimStart().startsWith("{") }?.trim()
            ?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() }

    fun parse(answer: String, fallback: String = "não foi possível arquivar"): ArchiveResult {
        val obj = lastJson(answer)
            ?: return if (looksOutdated(answer)) ArchiveResult.Outdated else ArchiveResult.Refused(answer.trim().take(200).ifEmpty { "resposta vazia" })
        if ((obj["ok"] as? JsonPrimitive)?.booleanOrNull == true) return ArchiveResult.Ok
        val error = (obj["error"] as? JsonPrimitive)?.content?.trim().orEmpty()
        val status = (obj["status"] as? JsonPrimitive)?.content
        if (status == "501" || looksOutdated(error)) return ArchiveResult.Outdated
        if ("já está arquivado" in error || "already archived" in error) return ArchiveResult.Ok
        return ArchiveResult.Refused(error.ifEmpty { fallback })
    }

    fun parseList(answer: String): ArchivedListResult {
        val obj = lastJson(answer)
            ?: return if (looksOutdated(answer)) ArchivedListResult.Outdated else ArchivedListResult.Failed(answer.trim().take(200).ifEmpty { "resposta vazia" })
        val error = (obj["error"] as? JsonPrimitive)?.content?.trim()
        if (error != null && "runs" !in obj && "floors" !in obj) {
            return if (looksOutdated(error)) ArchivedListResult.Outdated else ArchivedListResult.Failed(error)
        }
        return runCatching { json.decodeFromJsonElement(ArchivedList.serializer(), obj) }
            .fold({ l -> ArchivedListResult.Available(sorted(l)) }, { ArchivedListResult.Failed(it.message ?: "resposta inválida") })
    }

    /** Most recently archived first; missing dates last. */
    fun sorted(l: ArchivedList): ArchivedList = ArchivedList(
        runs = l.runs.sortedByDescending { it.archivedAt ?: "" },
        floors = l.floors.sortedByDescending { it.archivedAt ?: "" },
    )

    fun message(result: ArchiveResult): String? = when (result) {
        ArchiveResult.Ok -> null
        is ArchiveResult.Refused -> result.message
        ArchiveResult.Outdated -> OUTDATED_MESSAGE
    }

    /** "2026-12-06T14:42:12Z" → "2026-12-06 14:42". */
    fun shortDate(iso: String?): String? = iso?.takeIf { it.length >= 10 }?.let {
        if (it.length >= 16 && it[10] == 'T') it.substring(0, 10) + " " + it.substring(11, 16) else it.substring(0, 10)
    }

    fun runTitle(r: ArchivedRun): String = r.title.ifBlank { r.path.substringAfterLast('/').removeSuffix(".md") }

    private fun looksOutdated(text: String): Boolean = text.lowercase().let { t -> outdatedHints.any { it in t } }
}

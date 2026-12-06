package com.idroid.app.data

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Answer of POST /orchestrator/hibernate, read from the bridge helper's output (curl without -f: the status code is not visible, only the body). */
sealed interface HibernateResult {
    data object Ok : HibernateResult
    /** 409: the run can't be hibernated now (running, waiting input…). */
    data class Refused(val message: String) : HibernateResult
    /** 501 or a bridge/plugin without the route. */
    data object Outdated : HibernateResult
}

/** Orchestrator settings for idle-chat hibernation and compaction (spec items A and D). */
data class MemorySettings(
    val hibernateAfterMinutes: Int,
    val maxLiveChats: Int,
    val autoCompact: Boolean,
    val compactThreshold: Int,
    val autoArchiveDays: Int,
)

object OrchHibernate {
    const val OUTDATED_MESSAGE = "O plugin Copilot Orchestrator do Mac não sabe hibernar: atualize o plugin no Mac e recarregue o Obsidian."

    private val outdatedHints = listOf("501", "not implemented", "não implementad", "nao implementad", "not found", "404", "unknown route", "unknown endpoint", "rota desconhecida", "cannot post", "atualize")

    fun body(runPath: String): String = buildJsonObject { put("run", runPath) }.toString()

    fun parse(answer: String): HibernateResult {
        val line = answer.lines().lastOrNull { it.trimStart().startsWith("{") }?.trim()
        val obj = line?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
        if (obj == null) return if (looksOutdated(answer)) HibernateResult.Outdated else HibernateResult.Refused(answer.trim().take(200).ifEmpty { "resposta vazia" })
        if ((obj["ok"] as? JsonPrimitive)?.booleanOrNull == true) return HibernateResult.Ok
        val error = (obj["error"] as? JsonPrimitive)?.content?.trim().orEmpty()
        val status = (obj["status"] as? JsonPrimitive)?.content
        if (status == "501" || looksOutdated(error)) return HibernateResult.Outdated
        return HibernateResult.Refused(error.ifEmpty { "não foi possível hibernar" })
    }

    fun message(result: HibernateResult): String? = when (result) {
        HibernateResult.Ok -> null
        is HibernateResult.Refused -> result.message
        HibernateResult.Outdated -> OUTDATED_MESSAGE
    }

    private fun looksOutdated(text: String): Boolean = text.lowercase().let { t -> outdatedHints.any { it in t } }

    /** Clamps user input to sane ranges; 0 minutes turns auto-hibernation off. */
    fun normalize(s: MemorySettings): MemorySettings = s.copy(
        hibernateAfterMinutes = s.hibernateAfterMinutes.coerceIn(0, 24 * 60),
        maxLiveChats = s.maxLiveChats.coerceIn(1, 50),
        compactThreshold = s.compactThreshold.coerceIn(10, 95),
        autoArchiveDays = s.autoArchiveDays.coerceIn(0, 365),
    )

    fun settingsPatch(s: MemorySettings): String {
        val n = normalize(s)
        return buildJsonObject {
            put("patch", buildJsonObject {
                put("hibernateAfterMinutes", n.hibernateAfterMinutes)
                put("maxLiveChats", n.maxLiveChats)
                put("autoCompact", n.autoCompact)
                put("compactThreshold", n.compactThreshold)
                put("autoArchiveDays", n.autoArchiveDays)
            })
        }.toString()
    }

    /** Parses a numeric text field; blank or invalid falls back. */
    fun parseInt(text: String, fallback: Int): Int = text.trim().toIntOrNull() ?: fallback
}

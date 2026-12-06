package com.idroid.app.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

data class OrchModel(val id: String, val name: String, val backendId: String?)

sealed interface ModelsResult {
    data class Available(val models: List<OrchModel>) : ModelsResult
    data class Unavailable(val reason: String) : ModelsResult
}

/** What a library role fills in the new-chat form; the user can change both afterwards. */
data class RolePrefill(val teammate: String?, val model: String?)

object OrchModels {
    private val json = Json { ignoreUnknownKeys = true }

    fun parseModels(answer: String): ModelsResult {
        val obj = runCatching { json.parseToJsonElement(answer.trim()) as? JsonObject }.getOrNull()
            ?: return ModelsResult.Unavailable(answer.trim().take(200).ifEmpty { "resposta vazia" })
        val arr = obj["models"] as? JsonArray
            ?: return ModelsResult.Unavailable((obj["error"] as? JsonPrimitive)?.content ?: "rota de modelos ausente")
        val models = arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val id = o.str("id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            OrchModel(id, o.str("name")?.takeIf { it.isNotBlank() } ?: id, o.str("backendId"))
        }.distinctBy { it.id }
        return ModelsResult.Available(models)
    }

    fun prefill(role: LibraryItem?): RolePrefill =
        RolePrefill(role?.teammate?.trim()?.ifEmpty { null }, role?.model?.trim()?.ifEmpty { null })

    /** Tool names of a role: accepts strings or objects with name/id. */
    fun tools(role: LibraryItem?): List<String> = when (val t = role?.tools) {
        is JsonArray -> t.mapNotNull { e ->
            when (e) {
                is JsonPrimitive -> e.content.takeIf { e.isString && it.isNotBlank() }
                is JsonObject -> e.str("name") ?: e.str("id")
                else -> null
            }
        }
        is JsonPrimitive -> t.content.split(',').map { it.trim() }.filter { it.isNotEmpty() && t.isString }
        else -> emptyList()
    }

    fun modelLabel(id: String?, models: List<OrchModel>): String =
        if (id.isNullOrBlank()) "padrão" else models.firstOrNull { it.id == id }?.name ?: id

    private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
}

/** Badge text for a run: liveness when the bridge sends it, the old status label otherwise. */
object OrchLiveness {
    private val terminal = setOf("done", "failed", "blocked", "cancelled")

    fun label(status: String, live: String?, liveness: String?, waitingFor: List<String>): String = when {
        live == "awaiting_permission" -> "pede permissão"
        status == "needs-input" -> "aguardando você"
        status in terminal -> statusText(status)
        liveness == "working" -> "trabalhando"
        liveness == "idle" -> "ocioso"
        liveness == "waiting" -> if (waitingFor.isEmpty()) "aguardando sub-chats" else "aguardando ${waitingFor.size} sub-chat" + if (waitingFor.size == 1) "" else "s"
        liveness == "stalled" -> "travado"
        liveness == "no-session" -> "sem sessão"
        liveness == "not-started" -> "não iniciado"
        else -> statusText(status)
    }

    private fun statusText(status: String) = when (status) {
        "running" -> "rodando"
        "waiting" -> "aguardando"
        "done" -> "concluído"
        "failed" -> "falhou"
        "blocked" -> "bloqueado"
        "cancelled" -> "cancelado"
        "queued" -> "na fila"
        else -> status
    }

    /** Color key: attention, busy, waiting, stalled, done, failed, blocked, idle. */
    fun tone(status: String, live: String?, liveness: String?): String = when {
        status == "needs-input" || live == "awaiting_permission" -> "attention"
        status == "done" -> "done"
        status == "failed" -> "failed"
        status == "blocked" -> "blocked"
        status == "cancelled" -> "idle"
        liveness == "stalled" -> "stalled"
        liveness == "working" -> "busy"
        liveness == "waiting" -> "waiting"
        liveness != null -> "idle"
        status == "waiting" -> "waiting"
        status == "running" || live == "running" -> "busy"
        else -> "idle"
    }

    fun pendingLabel(pending: Int?): String? =
        pending?.takeIf { it > 0 }?.let { "$it msg" + (if (it == 1) "" else "s") + " pendente" + if (it == 1) "" else "s" }

    fun waitingDetail(waitingFor: List<String>): String? =
        waitingFor.takeIf { it.isNotEmpty() }?.joinToString(", ") { OrchLibrary.normalizeName(it) }?.let { "aguarda: $it" }
}


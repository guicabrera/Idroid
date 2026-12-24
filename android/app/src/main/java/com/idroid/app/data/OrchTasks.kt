package com.idroid.app.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** One queued task of an agent, as sent by GET /orchestrator/tasks (ADR-0023 of the orchestrator). */
data class OrchTask(
    val id: String,
    val owner: String,
    val from: String,
    val priority: String,
    val task: String,
    val at: String,
    val state: String,
    val parent: String?,
)

data class OrchTaskNode(val task: OrchTask, val children: List<OrchTaskNode>, val done: Int, val total: Int)

sealed interface TasksResult {
    data class Ok(val tasks: List<OrchTask>) : TasksResult
    data class Failed(val message: String) : TasksResult
    data object Outdated : TasksResult
}

/** Answer of the POST actions (cancel, move, jump, close, queue, clean with summary). */
sealed interface TaskActionResult {
    data class Ok(val summaryPath: String? = null) : TaskActionResult
    data class Refused(val message: String) : TaskActionResult
    /** The task has open sub-tasks; the user may confirm with force. */
    data class OpenChildren(val open: Int) : TaskActionResult
    data object Outdated : TaskActionResult
}

object OrchTasks {
    const val OUTDATED_MESSAGE = "O plugin Copilot Orchestrator do Mac não tem a fila de tarefas: atualize o plugin e recarregue o Obsidian (Cmd+R)."
    /** "Limpar com sumário" writes a note and opens new sessions: the bridge may take ~90 s. */
    const val SUMMARY_TIMEOUT_S = 150

    private val json = Json { ignoreUnknownKeys = true }
    private val outdatedHints = listOf("501", "not implemented", "não implementad", "not found", "404", "unknown route", "unknown endpoint", "rota desconhecida", "cannot post", "recarregue", "atualize")
    private val openStates = setOf("pendente", "andamento")
    private val priorityRank = mapOf("high" to 0, "normal" to 1, "low" to 2)

    fun isOpen(t: OrchTask) = t.state in openStates

    fun parseTasks(answer: String): TasksResult {
        val obj = lastObject(answer) ?: return if (looksOutdated(answer)) TasksResult.Outdated else TasksResult.Failed(answer.trim().take(200).ifEmpty { "resposta vazia" })
        val error = obj.str("error")
        if (error != null) return if (looksOutdated(error)) TasksResult.Outdated else TasksResult.Failed(error)
        val arr = obj["tasks"] as? kotlinx.serialization.json.JsonArray ?: return TasksResult.Failed("resposta sem tarefas")
        return TasksResult.Ok(arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val id = o.str("id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            OrchTask(
                id = id, owner = o.str("owner").orEmpty(), from = o.str("from") ?: "Você",
                priority = o.str("priority") ?: "normal", task = o.str("task").orEmpty(), at = o.str("at").orEmpty(),
                state = o.str("state") ?: "pendente", parent = o.str("parent")?.takeIf { it.isNotBlank() },
            )
        })
    }

    fun parseAction(answer: String): TaskActionResult {
        val obj = lastObject(answer) ?: return if (looksOutdated(answer)) TaskActionResult.Outdated else TaskActionResult.Refused(answer.trim().take(200).ifEmpty { "resposta vazia" })
        if ((obj["ok"] as? JsonPrimitive)?.booleanOrNull == true) return TaskActionResult.Ok(obj.str("summaryPath")?.takeIf { it.isNotBlank() })
        val error = obj.str("error").orEmpty().trim()
        val open = (obj["open"] as? JsonPrimitive)?.content?.toIntOrNull()
        if (open != null && open > 0) return TaskActionResult.OpenChildren(open)
        if (looksOutdated(error)) return TaskActionResult.Outdated
        return TaskActionResult.Refused(error.ifEmpty { "não foi possível concluir" })
    }

    fun message(r: TaskActionResult): String? = when (r) {
        is TaskActionResult.Ok -> null
        is TaskActionResult.Refused -> r.message
        is TaskActionResult.OpenChildren -> "Há ${r.open} tarefa(s) filha(s) em aberto."
        TaskActionResult.Outdated -> OUTDATED_MESSAGE
    }

    /** Roots are tasks without a parent (or whose parent is unknown); order: priority, then arrival. */
    fun buildTree(tasks: List<OrchTask>): List<OrchTaskNode> {
        val ids = tasks.map { it.id }.toSet()
        val byParent = tasks.groupBy { if (it.parent != null && it.parent in ids) it.parent else null }
        fun build(t: OrchTask, seen: Set<String>): OrchTaskNode {
            val kids = if (t.id in seen) emptyList() else byParent[t.id].orEmpty().sortedWith(order).map { build(it, seen + t.id) }
            val own = if (t.state == "cancelada") 0 else 1
            val doneOwn = if (t.state == "feita") 1 else 0
            return OrchTaskNode(t, kids, doneOwn + kids.sumOf { it.done }, own + kids.sumOf { it.total })
        }
        return byParent[null].orEmpty().sortedWith(order).map { build(it, emptySet()) }
    }

    private val order = compareBy<OrchTask>({ priorityRank[it.priority] ?: 1 }, { it.at })

    fun queueBody(target: String, task: String, priority: String, parent: String?): String = buildJsonObject {
        put("target", target); put("task", task); put("priority", priority)
        parent?.takeIf { it.isNotBlank() }?.let { put("parent", it) }
    }.toString()

    fun taskBody(run: String, id: String): String = buildJsonObject { put("run", run); put("id", id) }.toString()
    fun moveBody(run: String, id: String, up: Boolean): String = buildJsonObject { put("run", run); put("id", id); put("direction", if (up) "up" else "down") }.toString()
    fun closeBody(run: String, id: String, force: Boolean): String = buildJsonObject { put("run", run); put("id", id); if (force) put("force", true) }.toString()
    fun cleanSummaryBody(floor: String): String = buildJsonObject { put("floor", floor) }.toString()

    private fun lastObject(answer: String): JsonObject? =
        answer.lines().lastOrNull { it.trimStart().startsWith("{") }?.trim()?.let { runCatching { json.parseToJsonElement(it) as? JsonObject }.getOrNull() }

    private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun looksOutdated(text: String): Boolean = text.lowercase().let { t -> outdatedHints.any { it in t } }
}

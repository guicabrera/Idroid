package com.idroid.app.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

data class PlanNote(val path: String, val name: String, val kind: String, val status: String, val priority: Int?, val progress: Int?, val dueDate: String?, val project: String?, val epic: String?)
/** An agent as seen by GET /orchestrator/planning; [task] is the stem of the task note it works on. */
data class PlanAgent(val path: String, val title: String, val status: String, val task: String?)
data class PlanNode(val note: PlanNote, val children: List<PlanNode>, val done: Int, val total: Int)
data class PlanningData(val notes: List<PlanNote>, val agents: List<PlanAgent>)

sealed interface PlanningResult {
    data class Ok(val data: PlanningData) : PlanningResult
    data class Failed(val message: String) : PlanningResult
}

data class ChannelMessageItem(val id: String, val at: Long, val device: String, val from: String, val to: String, val text: String)
data class ChannelAgent(val run: String, val title: String, val status: String, val doing: String, val device: String, val online: Boolean)
data class ChannelTask(val run: String, val title: String, val task: String, val device: String)
data class ChannelLock(val resource: String, val ownerTitle: String, val reason: String, val device: String)
data class ChannelDevice(val device: String, val updatedAt: Long, val online: Boolean)
data class ChannelData(
    val devices: List<ChannelDevice>, val agents: List<ChannelAgent>, val tasks: List<ChannelTask>,
    val locks: List<ChannelLock>, val messages: List<ChannelMessageItem>,
)

sealed interface ChannelResult {
    data class Ok(val data: ChannelData) : ChannelResult
    data class Failed(val message: String) : ChannelResult
}

object OrchPlanning {
    const val OUTDATED_MESSAGE = "A ponte do Idroid no Mac é antiga: copie obsidian-bridge/main.js para o plugin, desative/ative o Idroid Bridge e recarregue o Obsidian (Cmd+R)."
    private val json = Json { ignoreUnknownKeys = true }
    private val closed = setOf("done", "cancelled")

    private fun lastObject(answer: String): JsonObject? =
        answer.lines().lastOrNull { it.trimStart().startsWith("{") }?.trim()
            ?.let { runCatching { json.parseToJsonElement(it) as? JsonObject }.getOrNull() }

    private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonObject.num(k: String): Double? = (this[k] as? JsonPrimitive)?.doubleOrNull
    private fun JsonObject.flag(k: String): Boolean = (this[k] as? JsonPrimitive)?.booleanOrNull == true
    private fun JsonObject.list(k: String): List<JsonObject> = (this[k] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }

    private fun failure(answer: String): String? {
        val obj = lastObject(answer) ?: return answer.trim().take(200).ifEmpty { "resposta vazia" }.let { if (looksOutdated(it)) OUTDATED_MESSAGE else it }
        val error = obj.str("error") ?: return null
        return if (looksOutdated(error)) OUTDATED_MESSAGE else error
    }

    private fun looksOutdated(t: String) = t.lowercase().let { s -> listOf("501", "404", "not found", "recarregue", "cannot get", "unknown route").any { it in s } }

    fun parsePlanning(answer: String): PlanningResult {
        failure(answer)?.let { return PlanningResult.Failed(it) }
        val obj = lastObject(answer) ?: return PlanningResult.Failed("resposta vazia")
        val notes = obj.list("notes").mapNotNull { o ->
            val path = o.str("path") ?: return@mapNotNull null
            PlanNote(
                path, o.str("name") ?: path.substringAfterLast('/').removeSuffix(".md"), o.str("kind") ?: return@mapNotNull null,
                o.str("status") ?: "backlog", o.num("priority")?.toInt(), o.num("progress")?.toInt(), o.str("dueDate"), o.str("project"), o.str("epic"),
            )
        }
        val agents = obj.list("agents").mapNotNull { o ->
            PlanAgent(o.str("path") ?: return@mapNotNull null, o.str("title").orEmpty(), o.str("status").orEmpty(), o.str("task")?.takeIf { it.isNotBlank() })
        }
        return PlanningResult.Ok(PlanningData(notes, agents))
    }

    fun isOpen(n: PlanNote) = n.status !in closed

    /** Project → epic → task. Epics point to the project, tasks to the epic (or straight to the project). */
    fun buildTree(notes: List<PlanNote>): List<PlanNode> {
        val projects = notes.filter { it.kind == "Project" }
        val epics = notes.filter { it.kind == "Epic" }
        val tasks = notes.filter { it.kind == "Task" }
        fun leaf(t: PlanNote) = PlanNode(t, emptyList(), if (t.status == "done") 1 else 0, if (t.status == "cancelled") 0 else 1)
        fun epicNode(e: PlanNote): PlanNode {
            val kids = tasks.filter { it.epic == e.name }.map(::leaf)
            return PlanNode(e, kids, kids.sumOf { it.done }, kids.sumOf { it.total })
        }
        val epicNames = epics.map { it.name }.toSet()
        val usedEpics = mutableSetOf<String>()
        val roots = projects.map { p ->
            val es = epics.filter { it.project == p.name }.also { l -> usedEpics += l.map { it.name } }.map(::epicNode)
            val direct = tasks.filter { (it.epic == null || it.epic !in epicNames) && it.project == p.name }.map(::leaf)
            val kids = es + direct
            PlanNode(p, kids, kids.sumOf { it.done }, kids.sumOf { it.total })
        }
        val orphanEpics = epics.filter { it.name !in usedEpics }.map(::epicNode)
        val knownProjects = projects.map { it.name }.toSet()
        val orphanTasks = tasks.filter { (it.epic == null || it.epic !in epicNames) && (it.project == null || it.project !in knownProjects) }.map(::leaf)
        return roots + orphanEpics + orphanTasks
    }

    /** Agents working on the note (by stem) — the "task atual" of each agent. */
    fun agentsOf(note: PlanNote, agents: List<PlanAgent>) = agents.filter { it.task == note.name }

    fun assignBody(task: String, run: String, high: Boolean): String =
        buildJsonObject { put("task", task); put("run", run); put("priority", if (high) "high" else "normal") }.toString()

    /** `{ok:true}` → null; otherwise the message to show. */
    fun parseAssign(answer: String): String? {
        val obj = lastObject(answer)
        if (obj != null && obj.flag("ok")) return null
        return failure(answer) ?: "não foi possível atribuir"
    }

    fun parseChannel(answer: String): ChannelResult {
        failure(answer)?.let { return ChannelResult.Failed(it) }
        val obj = lastObject(answer) ?: return ChannelResult.Failed("resposta vazia")
        return ChannelResult.Ok(ChannelData(
            devices = obj.list("devices").map { ChannelDevice(it.str("device").orEmpty(), it.num("updatedAt")?.toLong() ?: 0, it.flag("online")) },
            agents = obj.list("agents").map { ChannelAgent(it.str("run").orEmpty(), it.str("title").orEmpty(), it.str("status").orEmpty(), it.str("doing").orEmpty(), it.str("device").orEmpty(), it.flag("online")) },
            tasks = obj.list("tasks").map { ChannelTask(it.str("run").orEmpty(), it.str("title").orEmpty(), it.str("task").orEmpty(), it.str("device").orEmpty()) },
            locks = obj.list("locks").map { ChannelLock(it.str("resource").orEmpty(), it.str("ownerTitle").orEmpty(), it.str("reason").orEmpty(), it.str("device").orEmpty()) },
            messages = obj.list("messages").map { ChannelMessageItem(it.str("id").orEmpty(), it.num("at")?.toLong() ?: 0, it.str("device").orEmpty(), it.str("from") ?: "?", it.str("to") ?: "all", it.str("text").orEmpty()) },
        ))
    }
}

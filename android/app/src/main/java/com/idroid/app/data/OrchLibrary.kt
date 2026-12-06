package com.idroid.app.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.add

/** A role or instruction block of the agent library (ADR-0009 of Copilot Orchestrator). */
@Serializable
data class LibraryItem(
    val kind: String,
    val name: String,
    val version: Int = 1,
    val description: String = "",
    val instructions: List<String> = emptyList(),
    val scope: String = "global",
    val tools: kotlinx.serialization.json.JsonElement? = null,
    val canSpawn: Boolean? = null,
    val teammate: String? = null,
    val model: String? = null,
)

sealed interface LibraryResult {
    data class Available(val roles: List<LibraryItem>, val instructions: List<LibraryItem>) : LibraryResult
    /** The bridge on the Mac predates the library (404/400 or another answer shape). */
    data class Unavailable(val reason: String) : LibraryResult
}

data class LibraryPreview(val text: String, val used: List<String>)

object OrchLibrary {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    fun libraryPath(projectId: String?): String =
        "/orchestrator/library" + if (projectId.isNullOrBlank()) "" else "?projectId=" + java.net.URLEncoder.encode(projectId, "UTF-8").replace("+", "%20")

    /** "[[Instructions/Regras do repo|x]]" → "Regras do repo". */
    fun normalizeName(raw: String): String =
        raw.trim().removePrefix("[[").removeSuffix("]]").substringBefore('|').substringBefore('#')
            .substringAfterLast('/').removeSuffix(".md").trim()

    fun parseLibrary(answer: String): LibraryResult {
        val obj = runCatching { json.parseToJsonElement(answer.trim()) as? JsonObject }.getOrNull()
            ?: return LibraryResult.Unavailable(answer.trim().take(200).ifEmpty { "resposta vazia" })
        val items = obj["items"] as? JsonArray
            ?: return LibraryResult.Unavailable((obj["error"] as? JsonPrimitive)?.content ?: "rota da biblioteca ausente")
        val parsed = items.mapNotNull { runCatching { json.decodeFromJsonElement(LibraryItem.serializer(), it) }.getOrNull() }
        return LibraryResult.Available(
            roles = parsed.filter { it.kind == "role" }.sortedBy { it.name.lowercase() },
            instructions = parsed.filter { it.kind == "instruction" }.sortedBy { it.name.lowercase() },
        )
    }

    /** Instructions that always come with the role: shown checked and locked. */
    fun lockedInstructions(role: LibraryItem?): Set<String> =
        role?.instructions.orEmpty().map(::normalizeName).filter { it.isNotEmpty() }.toSet()

    /** Extra instructions to send, in library order, without the ones the role already brings. */
    fun extraInstructions(selected: Set<String>, role: LibraryItem?, all: List<LibraryItem>): List<String> {
        val locked = lockedInstructions(role)
        val ordered = all.map { it.name }.filter { it in selected && it !in locked }
        return ordered + (selected - locked - ordered.toSet()).sorted()
    }

    /** Checkbox list: every library instruction plus role instructions missing from the library. */
    fun instructionRows(role: LibraryItem?, all: List<LibraryItem>, selected: Set<String>): List<InstructionRow> {
        val locked = lockedInstructions(role)
        val known = all.map { it.name }.toSet()
        return all.map { InstructionRow(it.name, it, checked = it.name in locked || it.name in selected, locked = it.name in locked) } +
            (locked - known).sorted().map { InstructionRow(it, null, checked = true, locked = true) }
    }

    fun previewBody(prompt: String, role: String?, extras: List<String>, projectId: String?): String = buildJsonObject {
        put("prompt", prompt)
        if (!role.isNullOrBlank()) put("libraryRole", role)
        if (extras.isNotEmpty()) putJsonArray("libraryInstructions") { extras.forEach { add(it) } }
        if (!projectId.isNullOrBlank()) put("projectId", projectId)
    }.toString()

    /** Throws with the bridge's error (400 when a name does not exist). */
    fun parsePreview(answer: String): LibraryPreview {
        val obj = runCatching { json.parseToJsonElement(answer.trim()) as? JsonObject }.getOrNull()
            ?: throw IllegalStateException(answer.trim().take(200).ifEmpty { "Sem resposta da ponte" })
        (obj["error"] as? JsonPrimitive)?.let { throw IllegalStateException(it.content) }
        val text = (obj["text"] as? JsonPrimitive)?.content ?: throw IllegalStateException("Prévia sem texto")
        val used = (obj["used"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty()
        return LibraryPreview(text, used)
    }
}

data class InstructionRow(val name: String, val item: LibraryItem?, val checked: Boolean, val locked: Boolean)

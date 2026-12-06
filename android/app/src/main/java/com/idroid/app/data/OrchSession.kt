package com.idroid.app.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Answer of POST /orchestrator/compact and /orchestrator/new-session (curl without -f: only the body is visible). */
sealed interface SessionResult {
    data class Ok(val session: String?) : SessionResult
    /** 409/400: the bridge explains why. */
    data class Refused(val message: String) : SessionResult
    /** 501 or a bridge without the route. */
    data object Outdated : SessionResult
}

enum class NewSessionMode(val wire: String) { HANDOFF("handoff"), CLEAN("clean") }

/** Context rotation settings (item C2). */
data class RotationSettings(val rotateOnContext: Boolean, val rotateThreshold: Int, val stallAfterMinutes: Int)

object OrchSession {
    const val OUTDATED_MESSAGE = "O plugin Copilot Orchestrator do Mac não sabe compactar nem abrir nova sessão: atualize o plugin e recarregue o Obsidian (Cmd+R)."
    const val ALERT_PCT = 70
    /** Handoff writes a summary first: the bridge may take ~90 s. */
    const val NEW_SESSION_TIMEOUT_S = 120

    private val outdatedHints = listOf("501", "not implemented", "não implementad", "not found", "404", "unknown route", "unknown endpoint", "rota desconhecida", "cannot post", "recarregue")

    fun compactBody(run: String): String = buildJsonObject { put("run", run) }.toString()

    /** Blank objective = keep the current one (field omitted). */
    fun newSessionBody(run: String, mode: NewSessionMode, objective: String? = null): String = buildJsonObject {
        put("run", run)
        put("mode", mode.wire)
        if (mode == NewSessionMode.CLEAN) objective?.trim()?.takeIf { it.isNotEmpty() }?.let { put("objective", it) }
    }.toString()

    fun parse(answer: String, fallback: String = "não foi possível concluir"): SessionResult {
        val line = answer.lines().lastOrNull { it.trimStart().startsWith("{") }?.trim()
        val obj = line?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
        if (obj == null) return if (looksOutdated(answer)) SessionResult.Outdated else SessionResult.Refused(answer.trim().take(200).ifEmpty { "resposta vazia" })
        if ((obj["ok"] as? JsonPrimitive)?.booleanOrNull == true) {
            return SessionResult.Ok((obj["session"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() })
        }
        val error = (obj["error"] as? JsonPrimitive)?.content?.trim().orEmpty()
        if (error.startsWith("501") || looksOutdated(error)) return SessionResult.Outdated
        return SessionResult.Refused(error.ifEmpty { fallback })
    }

    fun message(result: SessionResult): String? = when (result) {
        is SessionResult.Ok -> null
        is SessionResult.Refused -> result.message
        SessionResult.Outdated -> OUTDATED_MESSAGE
    }

    private fun looksOutdated(text: String): Boolean = text.lowercase().let { t -> outdatedHints.any { it in t } }

    fun busyLabel(mode: NewSessionMode?): String = when (mode) {
        null -> "Compactando…"
        NewSessionMode.HANDOFF -> "Gerando resumo e abrindo nova sessão…"
        NewSessionMode.CLEAN -> "Abrindo nova sessão limpa…"
    }

    fun doneNotice(mode: NewSessionMode?, title: String): String = when (mode) {
        null -> "“$title” compactado."
        NewSessionMode.HANDOFF -> "Nova sessão com resumo aberta para “$title”."
        NewSessionMode.CLEAN -> "Nova sessão limpa aberta para “$title”."
    }

    /** "· 42%" or null when unknown. */
    fun contextLabel(pct: Number?): String? = pct?.let { "· ${Math.round(it.toDouble()).coerceIn(0, 100)}%" }

    fun contextAlert(pct: Number?): Boolean = pct != null && pct.toDouble() >= ALERT_PCT

    fun sessionsLabel(sessions: Int?): String? = sessions?.takeIf { it > 1 }?.let { "$it sessões" }

    fun showNextDemand(role: String?, status: String): Boolean = role == "orchestrator" && status == "done"

    fun normalize(s: RotationSettings): RotationSettings = s.copy(
        rotateThreshold = s.rotateThreshold.coerceIn(10, 95),
        stallAfterMinutes = s.stallAfterMinutes.coerceIn(0, 24 * 60),
    )

    fun settingsPatch(s: RotationSettings): String {
        val n = normalize(s)
        return buildJsonObject {
            put("patch", buildJsonObject {
                put("rotateOnContext", n.rotateOnContext)
                put("rotateThreshold", n.rotateThreshold)
                put("stallAfterMinutes", n.stallAfterMinutes)
            })
        }.toString()
    }

    /**
     * Shell command for new-session: the bridge helper's curl stops at 60 s, the handoff may take ~90 s.
     * Same port/token lookup as ~/.idroid/copilot, with a longer --max-time; the body arrives as $1.
     */
    fun longCallCommand(path: String, timeoutS: Int = NEW_SESSION_TIMEOUT_S): String =
        "info=\"\$HOME/.idroid/copilot-bridge.json\"; " +
            "[[ -r \"\$info\" ]] || { \"\$HOME/.idroid/copilot\" GET /orchestrator/config >/dev/null || exit 3; }; " +
            "port=\$(/usr/bin/plutil -extract port raw -o - \"\$info\"); token=\$(/usr/bin/plutil -extract token raw -o - \"\$info\"); " +
            "/usr/bin/curl -sS --max-time $timeoutS -X POST -H \"Authorization: Bearer \$token\" -H 'Content-Type: application/json' " +
            "--data-binary \"\$1\" \"http://127.0.0.1:\$port$path\""
}

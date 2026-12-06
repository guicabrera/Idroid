package com.idroid.app.service

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.idroid.app.IdroidApplication
import com.idroid.app.MainActivity
import com.idroid.app.R
import com.idroid.app.data.ExecRequest
import com.idroid.app.data.PairingConfig
import com.idroid.app.ui.OrchState
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.serialization.json.Json
import kotlin.coroutines.coroutineContext

/**
 * Copilot Orchestrator no Mac: avisa no celular quando um agente precisa de você
 * (pergunta, pedido de permissão ou mensagem parada num gate), mesmo com o app fechado.
 * Faz long-poll de /orchestrator/state pela ponte do Idroid no Obsidian do Mac.
 */
class AgentWatcher(private val context: Context) {
    private val app get() = context.applicationContext as IdroidApplication
    private val json = Json { ignoreUnknownKeys = true }
    private val seen = mutableSetOf<String>()
    private var primed = false
    private var macId: String? = null

    suspend fun run() {
        var since = -1
        while (coroutineContext.isActive) {
            val pairing = app.pairingRepository.load()
            if (pairing == null) { delay(60_000); continue }
            val state = runCatching { fetch(pairing, since) }.getOrElse {
                Log.d(TAG, "orchestrator state unavailable: ${it.message}")
                macId = null
                delay(30_000)
                null
            } ?: continue
            since = state.version
            notifyNew(state)
        }
    }

    private suspend fun fetch(pairing: PairingConfig, since: Int): OrchState {
        val wait = if (since < 0) 0 else 50
        val path = "/orchestrator/state?since=$since&wait=$wait"
        val candidates = macId?.let { listOf(it) }
            ?: app.relayApiClient.listDevices(pairing).devices.filter { it.online }.map { it.id }
        var last: Throwable? = null
        for (id in candidates) {
            val out = StringBuilder()
            val result = runCatching {
                app.relayApiClient.execCommand(pairing, id, ExecRequest(command = "$HELPER GET '$path'")) { out.append(it) }
            }
            if (result.isFailure || result.getOrNull()?.exit != 0) { last = result.exceptionOrNull(); continue }
            val line = out.lines().lastOrNull { it.startsWith("{") } ?: continue
            val state = runCatching { json.decodeFromString<OrchState>(line) }.getOrNull() ?: continue
            macId = id
            return state
        }
        throw last ?: IllegalStateException("nenhum Mac com o Copilot Orchestrator respondeu")
    }

    private fun notifyNew(state: OrchState) {
        val waiting = buildList {
            state.runs.filter { it.status == "needs-input" || it.live == "awaiting_permission" }.forEach {
                add(Triple("run:${it.path}:${it.updated}", it.title, if (it.live == "awaiting_permission") "pede permissão" else it.ask?.question ?: "tem uma pergunta para você"))
            }
            state.gates.forEach { add(Triple("gate:${it.id}", "${it.fromTitle} → ${it.toTitle}", "mensagem aguardando aprovação no gate")) }
        }
        val fresh = waiting.filter { it.first !in seen }
        seen += waiting.map { it.first }
        if (!primed) { primed = true; return }
        if (fresh.isEmpty()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val first = fresh.first()
        val notification = NotificationCompat.Builder(context, IdroidApplication.CHANNEL_AGENTS)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(if (fresh.size == 1) first.second else "${fresh.size} agentes precisam de você")
            .setContentText(if (fresh.size == 1) first.third else fresh.joinToString(" · ") { it.second })
            .setStyle(NotificationCompat.BigTextStyle().bigText(fresh.joinToString("\n") { "${it.second}: ${it.third}" }))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(openAgents())
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID_AGENTS, notification)
    }

    private fun openAgents(): PendingIntent = PendingIntent.getActivity(
        context,
        NOTIFICATION_ID_AGENTS,
        Intent(context, MainActivity::class.java)
            .setAction(ACTION_OPEN_AGENTS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    companion object {
        private const val TAG = "AgentWatcher"
        private const val HELPER = "\"\$HOME/.idroid/copilot\""
        const val NOTIFICATION_ID_AGENTS = 40
        const val ACTION_OPEN_AGENTS = "com.idroid.app.OPEN_AGENTS"
    }
}

package com.idroid.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.idroid.app.IdroidApplication
import com.idroid.app.data.ExecRequest
import com.idroid.app.data.PairingConfig
import com.idroid.app.data.PeerDevice
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Serializable
data class OrchFloor(
    val name: String,
    val paused: Boolean = false,
    val total: Int = 0,
    val running: Int = 0,
    val waiting: Int = 0,
    val done: Int = 0,
    val failed: Int = 0,
)

@Serializable
data class OrchRun(
    val path: String,
    val title: String,
    val status: String,
    val floor: String,
    val live: String? = null,
    val sessionId: String? = null,
    val updated: String? = null,
    val agent: String? = null,
)

@Serializable
data class OrchGate(
    val id: String,
    val from: String,
    val to: String,
    val fromTitle: String,
    val toTitle: String,
    val text: String,
    val createdAt: String,
)

@Serializable
data class OrchState(
    val version: Int = 0,
    val floors: List<OrchFloor> = emptyList(),
    val runs: List<OrchRun> = emptyList(),
    val gates: List<OrchGate> = emptyList(),
)

private fun String.orchJsonLine(): String =
    lines().lastOrNull { it.startsWith("{") }
        ?: throw IllegalStateException(trim().take(300).ifEmpty { "Sem resposta do Idroid Bridge no Obsidian" })

private fun statusColor(status: String, live: String?): Color = when {
    status == "needs-input" || live == "awaiting_permission" -> Color(0xFFF97316)
    status == "running" || live == "running" -> Color(0xFF3B82F6)
    status == "done" -> Color(0xFF22C55E)
    status == "failed" -> Color(0xFFEF4444)
    status == "blocked" -> Color(0xFFEAB308)
    else -> Color(0xFF9CA3AF)
}

private fun statusLabel(status: String, live: String?): String = when {
    live == "awaiting_permission" -> "pede permissão"
    status == "needs-input" -> "aguardando você"
    status == "running" -> "rodando"
    status == "done" -> "concluído"
    status == "failed" -> "falhou"
    status == "blocked" -> "bloqueado"
    status == "queued" -> "na fila"
    else -> status
}

private const val ALL_FLOORS = "__all__"

/**
 * Copilot Orchestrator no celular: caixa de entrada (perguntas, permissões e gates),
 * floors e chats. Tocar num chat abre a aba Copilot daquela sessão (reabre se estiver fechado).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AgentsScreen(
    device: PeerDevice,
    pairing: PairingConfig,
    onBack: () -> Unit,
    active: Boolean = true,
    chrome: Boolean = true,
    onOpenChat: (session: String, title: String) -> Unit,
    onStatus: (TabStatus) -> Unit = {},
) {
    BackHandler(enabled = active, onBack = onBack)
    val app = LocalContext.current.applicationContext as IdroidApplication
    val api = app.relayApiClient
    val scope = rememberCoroutineScope()
    val json = remember { Json { ignoreUnknownKeys = true } }
    var state by remember { mutableStateOf<OrchState?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var floor by remember { mutableStateOf(ALL_FLOORS) }
    var creating by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }

    suspend fun call(method: String, path: String, body: String? = null): String {
        val out = StringBuilder()
        val command = "$HELPER $method '$path'" + if (body != null) " \"\$1\"" else ""
        val result = api.execCommand(pairing, device.id, ExecRequest(command = command, input = body)) { out.append(it) }
        if (result.exit != 0) throw IllegalStateException(out.toString().trim().ifEmpty { "bridge saiu com ${result.exit}" })
        return out.toString().trim()
    }

    fun act(label: String, method: String, path: String, body: String, after: (String) -> Unit = {}) {
        busy = label
        scope.launch {
            runCatching { call(method, path, body) }
                .onSuccess { after(it); error = null; reload++ }
                .onFailure { error = it.message }
            busy = null
        }
    }

    fun openRun(run: OrchRun) {
        val session = run.sessionId
        if (session != null) {
            onOpenChat(session, run.title)
            return
        }
        busy = "Reabrindo “${run.title}”…"
        scope.launch {
            runCatching {
                val answer = call("POST", "/orchestrator/reopen", buildJsonObject { put("run", run.path) }.toString())
                json.parseToJsonElementSafe(answer.orchJsonLine())
            }.onSuccess { s -> if (s != null) onOpenChat(s, run.title); error = null; reload++ }
                .onFailure { error = it.message }
            busy = null
        }
    }

    LaunchedEffect(reload) {
        var since = -1
        while (true) {
            val path = "/orchestrator/state?since=$since&wait=" + (if (since < 0) 0 else 25)
            runCatching { json.decodeFromString<OrchState>(call("GET", path).orchJsonLine()) }
                .onSuccess { s ->
                    error = null
                    state = s
                    since = s.version
                    val waiting = s.runs.count { it.status == "needs-input" || it.live == "awaiting_permission" } + s.gates.size
                    onStatus(
                        when {
                            waiting > 0 -> TabStatus.ATTENTION
                            s.runs.any { it.live == "running" } -> TabStatus.BUSY
                            else -> TabStatus.NONE
                        },
                    )
                }
                .onFailure { error = it.message; delay(3000) }
        }
    }

    if (creating) {
        var title by remember { mutableStateOf("") }
        var prompt by remember { mutableStateOf("") }
        var target by remember { mutableStateOf(if (floor == ALL_FLOORS) (state?.floors?.firstOrNull()?.name ?: "Geral") else floor) }
        AlertDialog(
            onDismissRequest = { creating = false },
            title = { Text("Novo chat no floor") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(target, { target = it }, label = { Text("Floor") }, singleLine = true)
                    OutlinedTextField(title, { title = it }, label = { Text("Título (opcional)") }, singleLine = true)
                    OutlinedTextField(prompt, { prompt = it }, label = { Text("Primeira mensagem (opcional)") }, minLines = 3)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    creating = false
                    val body = buildJsonObject {
                        put("floor", target.trim().ifEmpty { "Geral" })
                        put("title", title.trim().ifEmpty { "Chat do celular" })
                        if (prompt.isNotBlank()) put("prompt", prompt.trim())
                    }.toString()
                    act("Criando chat…", "POST", "/orchestrator/spawn", body) { answer ->
                        json.parseToJsonElementSafe(answer.orchJsonLine())?.let { onOpenChat(it, title.trim().ifEmpty { "Chat do celular" }) }
                    }
                }) { Text("Criar") }
            },
            dismissButton = { TextButton(onClick = { creating = false }) { Text("Cancelar") } },
        )
    }

    Scaffold(
        topBar = {
            if (chrome) TopAppBar(
                title = {
                    Column {
                        Text("Agentes", style = MaterialTheme.typography.titleMedium)
                        Text(
                            busy ?: if (floor == ALL_FLOORS) "Todos os floors" else floor,
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                        )
                    }
                },
                actions = {
                    val f = state?.floors?.firstOrNull { it.name == floor }
                    if (f != null) {
                        IconButton(onClick = {
                            val body = buildJsonObject { put("floor", f.name); put("paused", !f.paused) }.toString()
                            act(if (f.paused) "Retomando…" else "Pausando…", "POST", "/orchestrator/pause", body)
                        }) { Icon(if (f.paused) Icons.Filled.PlayArrow else Icons.Filled.Pause, if (f.paused) "Retomar floor" else "Pausar floor") }
                    }
                    IconButton(onClick = { creating = true }) { Icon(Icons.Filled.Add, "Novo chat") }
                },
            )
        },
    ) { padding ->
        val s = state
        val runs = s?.runs.orEmpty().filter { floor == ALL_FLOORS || it.floor == floor }
        val inbox = runs.filter { it.status == "needs-input" || it.live == "awaiting_permission" }
        val gates = s?.gates.orEmpty().filter { g -> floor == ALL_FLOORS || runs.any { it.path == g.to || it.path == g.from } }
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            error?.let { item { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) } }
            if (s == null && error == null) item { Text("Carregando…", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (s != null) item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    item { FilterChip(selected = floor == ALL_FLOORS, onClick = { floor = ALL_FLOORS }, label = { Text("Todos") }) }
                    items(s.floors, key = { it.name }) { f ->
                        FilterChip(
                            selected = floor == f.name,
                            onClick = { floor = f.name },
                            label = { Text(buildString { append(f.name); if (f.waiting > 0) append(" · ${f.waiting}⚠"); if (f.paused) append(" ⏸") }) },
                        )
                    }
                }
            }
            if (inbox.isNotEmpty() || gates.isNotEmpty()) item {
                Text("Esperando você", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
            }
            items(gates, key = { "gate:" + it.id }) { g ->
                Card(colors = CardDefaults.cardColors(containerColor = Color(0x22A855F7))) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Gate: “${g.fromTitle}” → “${g.toTitle}”", style = MaterialTheme.typography.titleSmall)
                        Text(g.text.take(400), fontSize = 13.sp, maxLines = 6)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                act("Aprovando…", "POST", "/orchestrator/gate", buildJsonObject { put("id", g.id); put("approve", true) }.toString())
                            }, enabled = busy == null) { Text("Aprovar") }
                            OutlinedButton(onClick = {
                                act("Rejeitando…", "POST", "/orchestrator/gate", buildJsonObject { put("id", g.id); put("approve", false) }.toString())
                            }, enabled = busy == null) { Text("Rejeitar") }
                        }
                    }
                }
            }
            items(inbox, key = { "inbox:" + it.path }) { r -> RunRow(r, highlight = true, onClick = { openRun(r) }) }
            if (runs.isNotEmpty()) item {
                Text("Chats", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
            }
            items(runs.sortedByDescending { it.updated ?: "" }, key = { it.path }) { r -> RunRow(r, highlight = false, onClick = { openRun(r) }) }
            if (s != null && runs.isEmpty()) item {
                Text("Nenhum chat neste floor. Toque em + para criar.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun RunRow(r: OrchRun, highlight: Boolean, onClick: () -> Unit) {
    Card(
        Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = if (highlight) CardDefaults.cardColors(containerColor = Color(0x22F97316)) else CardDefaults.cardColors(),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.size(10.dp).background(statusColor(r.status, r.live), CircleShape))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(r.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                Text(
                    listOfNotNull(statusLabel(r.status, r.live), r.floor, r.agent?.let { "🤖 $it" }, if (r.sessionId == null) "chat fechado" else null)
                        .joinToString(" · "),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                )
            }
            Text(if (r.sessionId == null) "Reabrir" else "Abrir", fontSize = 13.sp, color = MaterialTheme.colorScheme.primary)
        }
    }
}

/** The `session` field of a bridge answer, if any. */
private fun Json.parseToJsonElementSafe(line: String): String? =
    runCatching {
        val obj = parseToJsonElement(line) as? kotlinx.serialization.json.JsonObject
        (obj?.get("session") as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
    }.getOrNull()

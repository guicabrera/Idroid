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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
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
    val projectId: String? = null,
)

@Serializable
data class OrchProject(val id: String, val name: String)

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
    val role: String? = null,
    val projectId: String? = null,
    val parent: String? = null,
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
data class OrchLink(val from: String, val to: String, val filter: String = "done", val gate: Boolean = false)

@Serializable
data class OrchState(
    val version: Int = 0,
    val floors: List<OrchFloor> = emptyList(),
    val runs: List<OrchRun> = emptyList(),
    val gates: List<OrchGate> = emptyList(),
    val projects: List<OrchProject> = emptyList(),
    val links: List<OrchLink> = emptyList(),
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
private const val ALL_PROJECTS = "__all_projects__"
private const val NO_PROJECT = "__none__"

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
    var projectFilter by remember { mutableStateOf(ALL_PROJECTS) }
    var projectMenu by remember { mutableStateOf(false) }
    var moveMenu by remember { mutableStateOf(false) }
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
        var role by remember { mutableStateOf("worker") }
        var roleMenu by remember { mutableStateOf(false) }
        var floorMenu by remember { mutableStateOf(false) }
        val floorNames = state?.floors?.map { it.name }.orEmpty()
        var target by remember { mutableStateOf(if (floor == ALL_FLOORS) (floorNames.firstOrNull() ?: "Geral") else floor) }
        AlertDialog(
            onDismissRequest = { creating = false },
            title = { Text(if (floor == ALL_FLOORS) "Novo chat" else "Novo chat em $floor") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (floor == ALL_FLOORS) {
                        Box {
                            OutlinedButton(onClick = { floorMenu = true }, modifier = Modifier.fillMaxWidth()) { Text("Floor: $target ▾", maxLines = 1) }
                            DropdownMenu(expanded = floorMenu, onDismissRequest = { floorMenu = false }) {
                                floorNames.forEach { n -> DropdownMenuItem(text = { Text(n) }, onClick = { target = n; floorMenu = false }) }
                            }
                        }
                    }
                    Box {
                        OutlinedButton(onClick = { roleMenu = true }, modifier = Modifier.fillMaxWidth()) {
                            Text(if (role == "orchestrator") "Papel: 🧭 Orquestrador ▾" else "Papel: Executor ▾", maxLines = 1)
                        }
                        DropdownMenu(expanded = roleMenu, onDismissRequest = { roleMenu = false }) {
                            DropdownMenuItem(text = { Text("Executor — faz o trabalho") }, onClick = { role = "worker"; roleMenu = false })
                            DropdownMenuItem(text = { Text("🧭 Orquestrador — pode abrir outros chats") }, onClick = { role = "orchestrator"; roleMenu = false })
                        }
                    }
                    OutlinedTextField(title, { title = it }, label = { Text("Título (opcional)") }, singleLine = true)
                    OutlinedTextField(prompt, { prompt = it }, label = { Text("Primeira mensagem (opcional)") }, minLines = 3)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    creating = false
                    val name = title.trim().ifEmpty { if (role == "orchestrator") "Orquestrador" else "Chat do celular" }
                    val projectId = state?.floors?.firstOrNull { it.name == target }?.projectId
                    val body = buildJsonObject {
                        put("floor", target.trim().ifEmpty { "Geral" })
                        put("title", name)
                        put("role", role)
                        if (projectId != null) put("projectId", projectId)
                        if (prompt.isNotBlank()) put("prompt", prompt.trim())
                    }.toString()
                    act("Criando chat…", "POST", "/orchestrator/spawn", body) { answer ->
                        json.parseToJsonElementSafe(answer.orchJsonLine())?.let { onOpenChat(it, name) }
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
        val allRuns = s?.runs.orEmpty()
        val inFloor = floor != ALL_FLOORS
        val runs = if (inFloor) allRuns.filter { it.floor == floor } else allRuns
        val inbox = runs.filter { it.status == "needs-input" || it.live == "awaiting_permission" }
        val gates = s?.gates.orEmpty().filter { g -> !inFloor || runs.any { it.path == g.to || it.path == g.from } }
        val projectName = { id: String? -> s?.projects?.firstOrNull { it.id == id }?.name }
        val key = { path: String -> path.substringAfterLast('/').removeSuffix(".md") }
        BackHandler(enabled = active && inFloor) { floor = ALL_FLOORS }
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            error?.let { item { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) } }
            if (s == null && error == null) item { Text("Carregando…", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (inFloor) item {
                val f = s?.floors?.firstOrNull { it.name == floor }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { floor = ALL_FLOORS }) { Text("‹ Floors") }
                    Column(Modifier.weight(1f)) {
                        Text(floor, style = MaterialTheme.typography.titleMedium)
                        if (f?.paused == true) Text("pausado", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Box {
                        OutlinedButton(onClick = { moveMenu = true }) {
                            Text("Projeto: ${projectName(f?.projectId) ?: "Sem projeto"} ▾", maxLines = 1)
                        }
                        DropdownMenu(expanded = moveMenu, onDismissRequest = { moveMenu = false }) {
                            (listOf(OrchProject(NO_PROJECT, "Sem projeto")) + s?.projects.orEmpty()).forEach { p ->
                                DropdownMenuItem(
                                    text = { Text(p.name) },
                                    onClick = {
                                        moveMenu = false
                                        val body = buildJsonObject {
                                            put("floor", floor)
                                            if (p.id != NO_PROJECT) put("projectId", p.id)
                                        }.toString()
                                        act("Movendo para ${p.name}…", "POST", "/orchestrator/move-floor", body)
                                    },
                                )
                            }
                        }
                    }
                }
            }
            if (inFloor) item {
                Button(onClick = { creating = true }, modifier = Modifier.fillMaxWidth(), enabled = busy == null) {
                    Text("+ Novo chat neste floor")
                }
            }
            if (inbox.isNotEmpty() || gates.isNotEmpty()) item {
                Text("Esperando você", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp))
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

            if (!inFloor && s != null) {
                item {
                    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Floors", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        Box {
                            OutlinedButton(onClick = { projectMenu = true }) {
                                Text(
                                    when (projectFilter) {
                                        ALL_PROJECTS -> "Todos os projetos ▾"
                                        NO_PROJECT -> "Sem projeto ▾"
                                        else -> (projectName(projectFilter) ?: "Projeto") + " ▾"
                                    },
                                    maxLines = 1,
                                )
                            }
                            DropdownMenu(expanded = projectMenu, onDismissRequest = { projectMenu = false }) {
                                (listOf(OrchProject(ALL_PROJECTS, "Todos os projetos"), OrchProject(NO_PROJECT, "Sem projeto")) + s.projects).forEach { p ->
                                    DropdownMenuItem(text = { Text(p.name) }, onClick = { projectFilter = p.id; projectMenu = false })
                                }
                            }
                        }
                    }
                }
                val shownFloors = s.floors.filter {
                    when (projectFilter) {
                        ALL_PROJECTS -> true
                        NO_PROJECT -> it.projectId == null
                        else -> it.projectId == projectFilter
                    }
                }
                items(shownFloors, key = { "floor:" + it.name }) { f ->
                    val mine = allRuns.filter { it.floor == f.name }
                    Card(Modifier.fillMaxWidth().clickable { floor = f.name }) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(f.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                                if (f.paused) Text("⏸", fontSize = 14.sp)
                                Text("  ›", color = MaterialTheme.colorScheme.primary)
                            }
                            Text(projectName(f.projectId) ?: "Sem projeto", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                listOfNotNull(
                                    "${f.total} chat" + if (f.total == 1) "" else "s",
                                    mine.count { it.role == "orchestrator" }.takeIf { it > 0 }?.let { "🧭 $it orquestrador" + if (it == 1) "" else "es" },
                                    f.running.takeIf { it > 0 }?.let { "🔵 $it rodando" },
                                    f.waiting.takeIf { it > 0 }?.let { "🟠 $it esperando" },
                                    f.done.takeIf { it > 0 }?.let { "🟢 $it concluído" + if (it == 1) "" else "s" },
                                ).joinToString(" · "),
                                fontSize = 13.sp,
                            )
                        }
                    }
                }
                if (shownFloors.isEmpty()) item {
                    Text("Nenhum floor ainda. Toque em + para criar um chat num floor.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            if (inFloor) {
                val orchestrators = runs.filter { it.role == "orchestrator" }
                val links = s?.links.orEmpty()
                val linked = { a: String, b: String -> links.any { (it.from == a && it.to == b) || (it.from == b && it.to == a) } }
                val titleOf = { path: String -> runs.firstOrNull { it.path == path }?.title ?: key(path) }
                val connText = { r: OrchRun ->
                    val out = links.filter { it.from == r.path }.map { "→ ${titleOf(it.to)}" + if (it.gate) " 🔒" else "" }
                    val inc = links.filter { it.to == r.path }.map { "← ${titleOf(it.from)}" }
                    (out + inc).joinToString("  ").ifBlank { null }
                }
                val childrenOf = { r: OrchRun ->
                    runs.filter { it.role != "orchestrator" && (it.parent == key(r.path) || linked(r.path, it.path)) }
                }
                val nested = orchestrators.flatMap(childrenOf).map { it.path }.toSet()
                val others = runs.filter { it.role != "orchestrator" && it.path !in nested }.sortedByDescending { it.updated ?: "" }
                if (orchestrators.isNotEmpty()) item {
                    Text("Orquestradores", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
                }
                orchestrators.forEach { o ->
                    item(key = "orch:" + o.path) { RunRow(o, highlight = false, onClick = { openRun(o) }, connections = connText(o), onSetRole = { role -> act(if (role == "orchestrator") "Tornando orquestrador…" else "Tornando executor…", "POST", "/orchestrator/role", buildJsonObject { put("run", o.path); put("role", role) }.toString()) }) }
                    childrenOf(o).forEach { c ->
                        item(key = "child:" + o.path + ":" + c.path) {
                            Row {
                                Text("↳", Modifier.padding(start = 12.dp, end = 6.dp, top = 14.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Column(Modifier.weight(1f)) { RunRow(c, highlight = false, onClick = { openRun(c) }, connections = connText(c), onSetRole = { role -> act(if (role == "orchestrator") "Tornando orquestrador…" else "Tornando executor…", "POST", "/orchestrator/role", buildJsonObject { put("run", c.path); put("role", role) }.toString()) }) }
                            }
                        }
                    }
                }
                if (others.isNotEmpty()) item {
                    Text("Chats", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
                }
                items(others, key = { it.path }) { r -> RunRow(r, highlight = false, onClick = { openRun(r) }, connections = connText(r), onSetRole = { role -> act(if (role == "orchestrator") "Tornando orquestrador…" else "Tornando executor…", "POST", "/orchestrator/role", buildJsonObject { put("run", r.path); put("role", role) }.toString()) }) }
                if (runs.isEmpty()) item {
                    Text("Nenhum chat neste floor. Toque em + para criar.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun RunRow(
    r: OrchRun,
    highlight: Boolean,
    onClick: () -> Unit,
    connections: String? = null,
    onSetRole: ((String) -> Unit)? = null,
) {
    var menu by remember { mutableStateOf(false) }
    Card(
        Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = if (highlight) CardDefaults.cardColors(containerColor = Color(0x22F97316)) else CardDefaults.cardColors(),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.size(10.dp).background(statusColor(r.status, r.live), CircleShape))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text((if (r.role == "orchestrator") "🧭 " else "") + r.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                Text(
                    listOfNotNull(statusLabel(r.status, r.live), r.floor, r.agent?.let { "🤖 $it" }, if (r.sessionId == null) "chat fechado" else null)
                        .joinToString(" · "),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                )
                if (!connections.isNullOrBlank()) Text(connections, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary, maxLines = 2)
            }
            if (onSetRole != null) Box {
                TextButton(onClick = { menu = true }) { Text("⋮") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    if (r.role == "orchestrator") {
                        DropdownMenuItem(text = { Text("Tornar executor") }, onClick = { menu = false; onSetRole("worker") })
                    } else {
                        DropdownMenuItem(text = { Text("🧭 Tornar orquestrador") }, onClick = { menu = false; onSetRole("orchestrator") })
                    }
                }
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

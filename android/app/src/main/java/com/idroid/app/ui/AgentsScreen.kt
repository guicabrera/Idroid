package com.idroid.app.ui

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Refresh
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
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.filled.Settings
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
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
import com.idroid.app.data.LibraryItem
import com.idroid.app.data.LibraryPreview
import com.idroid.app.data.LibraryResult
import com.idroid.app.data.HibernateResult
import com.idroid.app.data.MemorySettings
import com.idroid.app.data.OrchHibernate
import com.idroid.app.data.OrchTasks
import com.idroid.app.data.OrchArchive
import com.idroid.app.data.ArchiveResult
import com.idroid.app.data.ArchivedListResult
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Unarchive
import com.idroid.app.data.OrchLibrary
import com.idroid.app.data.NewSessionMode
import com.idroid.app.data.OrchSession
import com.idroid.app.data.RotationSettings
import com.idroid.app.data.SessionResult
import com.idroid.app.data.OrchLiveness
import com.idroid.app.data.OrchModel
import com.idroid.app.data.OrchModels
import com.idroid.app.data.ModelsResult
import com.idroid.app.data.PairingConfig
import com.idroid.app.data.PeerDevice
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.add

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
    val hibernated: Boolean = false,
    val archived: Boolean = false,
    val liveness: String? = null,
    val waitingFor: List<String> = emptyList(),
    val pendingInbox: Int? = null,
    val lastActivityAt: String? = null,
    val contextPct: Double? = null,
    val sessions: Int = 1,
    val ask: OrchAsk? = null,
)

/** Pergunta tipada pendente (orchestrator_ask, ADR-0013 do orquestrador). */
@Serializable
data class OrchAskOption(val label: String, val description: String? = null)

@Serializable
data class OrchAsk(
    val id: String,
    val question: String,
    val kind: String = "approve",
    val options: List<OrchAskOption> = emptyList(),
    @SerialName("allow_edit") val allowEdit: Boolean = false,
    @SerialName("default") val defaultValue: String? = null,
    @SerialName("expires_at") val expiresAt: String? = null,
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
data class OrchSettings(
    val spawnPolicy: String = "orchestrators",
    val maxChildren: Int = 5,
    val maxDepth: Int = 2,
    val autoArchiveDays: Int = 0,
    val hibernateAfterMinutes: Int = 10,
    val maxLiveChats: Int = 6,
    val autoCompact: Boolean = false,
    val compactThreshold: Int = 60,
    val rotateOnContext: Boolean = false,
    val rotateThreshold: Int = 70,
    val stallAfterMinutes: Int = 15,
)

@Serializable
data class OrchTeammate(val slug: String, val name: String)

@Serializable
data class OrchConfig(
    val settings: OrchSettings? = null,
    val floorInstructions: String? = null,
    val canEditFloorInstructions: Boolean = false,
    val teammates: List<OrchTeammate> = emptyList(),
)

@Serializable
data class OrchLock(
    val resource: String,
    val owner: String = "",
    val ownerTitle: String = "",
    val reason: String = "",
    val expires: Long = 0,
    val auto: Boolean = false,
)

@Serializable
data class OrchActivity(val run: String, val title: String = "", val doing: String = "", val at: Long = 0)

@Serializable
data class OrchState(
    val version: Int = 0,
    val floors: List<OrchFloor> = emptyList(),
    val runs: List<OrchRun> = emptyList(),
    val gates: List<OrchGate> = emptyList(),
    val projects: List<OrchProject> = emptyList(),
    val links: List<OrchLink> = emptyList(),
    val locks: List<OrchLock> = emptyList(),
    val activity: List<OrchActivity> = emptyList(),
)

private fun String.orchJsonLine(): String =
    lines().lastOrNull { it.startsWith("{") }
        ?: throw IllegalStateException(trim().take(300).ifEmpty { "Sem resposta do Idroid Bridge no Obsidian" })

private fun statusColor(r: OrchRun): Color = when (OrchLiveness.tone(r.status, r.live, r.liveness)) {
    "attention" -> Color(0xFFF97316)
    "busy" -> Color(0xFF3B82F6)
    "waiting" -> Color(0xFF06B6D4)
    "stalled" -> Color(0xFFEF4444)
    "done" -> Color(0xFF22C55E)
    "failed" -> Color(0xFFEF4444)
    "blocked" -> Color(0xFFEAB308)
    else -> Color(0xFF9CA3AF)
}

private const val ALL_FLOORS = "__all__"
private const val ALL_PROJECTS = "__all_projects__"
private const val NO_PROJECT = "__none__"

/**
 * Copilot Orchestrator no celular: caixa de entrada (perguntas, permissões e gates),
 * floors e chats. Tocar num chat abre a aba Copilot daquela sessão (reabre se estiver fechado).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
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
    var configOpen by remember { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    var archiveAsk by remember { mutableStateOf<ArchiveAsk?>(null) }
    var showArchived by remember { mutableStateOf(false) }
    var panel by remember { mutableStateOf<AgentsPanel?>(null) }
    var archivedList by remember { mutableStateOf<ArchivedListResult?>(null) }
    var archivedReload by remember { mutableIntStateOf(0) }
    var notice by remember { mutableStateOf<String?>(null) }
    var sessionAsk by remember { mutableStateOf<SessionAsk?>(null) }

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
            runCatching { call(method, path, body).also(after) }
                .onSuccess { error = null; reload++ }
                .onFailure { error = it.message ?: "Falhou sem detalhe; tente de novo." }
            busy = null
        }
    }

    fun openRun(run: OrchRun) {
        val session = run.sessionId
        if (session != null && !run.hibernated) {
            onOpenChat(session, run.title)
            return
        }
        busy = "Reabrindo “${run.title}”…"
        scope.launch {
            runCatching {
                val answer = call("POST", "/orchestrator/reopen", buildJsonObject { put("run", run.path) }.toString())
                json.parseToJsonElementSafe(answer.orchJsonLine())
            }.onSuccess { s -> if (s != null) onOpenChat(s, run.title); error = null; reload++ }
                .onFailure { error = it.message ?: "Falhou sem detalhe; tente de novo." }
            busy = null
        }
    }

    fun hibernate(run: OrchRun) {
        busy = "Hibernando “${run.title}”…"
        scope.launch {
            runCatching { OrchHibernate.parse(call("POST", "/orchestrator/hibernate", OrchHibernate.body(run.path))) }
                .onSuccess { res -> error = OrchHibernate.message(res); if (res == HibernateResult.Ok) reload++ }
                .onFailure { error = it.message ?: "Falhou sem detalhe; tente de novo." }
            busy = null
        }
    }

    fun archive(ask: ArchiveAsk) {
        busy = "Arquivando “${ask.title}”…"
        notice = null
        scope.launch {
            val body = if (ask.floor) OrchArchive.floorBody(ask.target) else OrchArchive.runBody(ask.target)
            runCatching { OrchArchive.parse(call("POST", "/orchestrator/archive", body)) }
                .onSuccess { res ->
                    error = OrchArchive.message(res)
                    if (res == ArchiveResult.Ok) {
                        notice = "“${ask.title}” arquivado. Veja em Arquivados."
                        if (ask.floor && floor == ask.target) floor = ALL_FLOORS
                        reload++; archivedReload++
                    }
                }
                .onFailure { error = it.message ?: "Falhou sem detalhe; tente de novo." }
            busy = null
        }
    }

    fun restore(path: String, title: String) {
        busy = "Restaurando “$title”…"
        notice = null
        scope.launch {
            runCatching { OrchArchive.parse(call("POST", "/orchestrator/restore", OrchArchive.restoreBody(path)), "não foi possível restaurar") }
                .onSuccess { res ->
                    error = OrchArchive.message(res)
                    if (res == ArchiveResult.Ok) { notice = "“$title” restaurado."; reload++; archivedReload++ }
                }
                .onFailure { error = it.message ?: "Falhou sem detalhe; tente de novo." }
            busy = null
        }
    }

    LaunchedEffect(showArchived, archivedReload) {
        if (!showArchived) return@LaunchedEffect
        archivedList = null
        archivedList = runCatching { OrchArchive.parseList(call("GET", "/orchestrator/archived")) }
            .getOrElse { ArchivedListResult.Failed(it.message ?: "falha ao carregar os arquivados") }
    }

    archiveAsk?.let { ask ->
        AlertDialog(
            onDismissRequest = { archiveAsk = null },
            title = { Text(if (ask.floor) "Arquivar o floor?" else "Arquivar o chat?") },
            text = {
                Text(
                    if (ask.floor) "“${ask.title}” e todos os seus chats serão hibernados e movidos para _archive. Dá para restaurar em Arquivados."
                    else "“${ask.title}” será hibernado e movido para _archive. Dá para restaurar em Arquivados.",
                )
            },
            confirmButton = { Button(onClick = { archiveAsk = null; archive(ask) }, enabled = busy == null) { Text("Arquivar") } },
            dismissButton = { TextButton(onClick = { archiveAsk = null }) { Text("Cancelar") } },
        )
    }

    suspend fun callLong(path: String, body: String, timeoutS: Int = OrchSession.NEW_SESSION_TIMEOUT_S): String {
        val out = StringBuilder()
        val result = api.execCommand(pairing, device.id, ExecRequest(command = OrchSession.longCallCommand(path, timeoutS), input = body)) { out.append(it) }
        if (result.exit != 0) throw IllegalStateException(out.toString().trim().ifEmpty { if (result.exit == 28) "Tempo esgotado esperando o Mac (120 s)." else "bridge saiu com ${result.exit}" })
        return out.toString().trim()
    }

    fun session(run: OrchRun, mode: NewSessionMode?, objective: String? = null) {
        busy = OrchSession.busyLabel(mode)
        notice = null
        scope.launch {
            runCatching {
                OrchSession.parse(
                    if (mode == null) call("POST", "/orchestrator/compact", OrchSession.compactBody(run.path))
                    else callLong("/orchestrator/new-session", OrchSession.newSessionBody(run.path, mode, objective)),
                )
            }.onSuccess { res ->
                error = OrchSession.message(res)
                if (res is SessionResult.Ok) { notice = OrchSession.doneNotice(mode, run.title); reload++ }
            }.onFailure { error = it.message ?: "falha na sessão" }
            busy = null
        }
    }

    sessionAsk?.let { ask ->
        var objective by remember(ask) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { sessionAsk = null },
            title = { Text(if (ask.mode == NewSessionMode.CLEAN) "Nova sessão limpa?" else "Nova sessão com resumo?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (ask.mode == NewSessionMode.CLEAN) "“${ask.run.title}” recomeça sem o histórico da conversa; o run e o objetivo continuam."
                        else "O Mac gera um resumo de “${ask.run.title}” e abre uma sessão nova com ele. Pode levar até 1 min e meio.",
                    )
                    if (ask.mode == NewSessionMode.CLEAN) OutlinedTextField(
                        objective, { objective = it }, minLines = 2, maxLines = 6, modifier = Modifier.fillMaxWidth(),
                        label = { Text("Objetivo (vazio = manter o atual)") },
                    )
                }
            },
            confirmButton = { Button(onClick = { sessionAsk = null; session(ask.run, ask.mode, objective) }, enabled = busy == null) { Text("Abrir nova sessão") } },
            dismissButton = { TextButton(onClick = { sessionAsk = null }) { Text("Cancelar") } },
        )
    }

    fun reopen(run: OrchRun) {
        busy = "Reabrindo “${run.title}”…"
        scope.launch {
            runCatching { call("POST", "/orchestrator/reopen", buildJsonObject { put("run", run.path) }.toString()) }
                .onSuccess { error = null; reload++ }
                .onFailure { error = it.message ?: "Falhou sem detalhe; tente de novo." }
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
                            s.runs.any { it.live == "running" || it.liveness == "working" } -> TabStatus.BUSY
                            else -> TabStatus.NONE
                        },
                    )
                }
                .onFailure { error = it.message ?: "Falhou sem detalhe; tente de novo."; delay(3000) }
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
        val targetProject = state?.floors?.firstOrNull { it.name == target }?.projectId
        var library by remember { mutableStateOf<LibraryResult?>(null) }
        var libraryError by remember { mutableStateOf<String?>(null) }
        var libraryRole by remember { mutableStateOf<String?>(null) }
        var libraryPicked by remember { mutableStateOf(setOf<String>()) }
        var libRoleMenu by remember { mutableStateOf(false) }
        var previewing by remember { mutableStateOf(false) }
        var preview by remember { mutableStateOf<LibraryPreview?>(null) }
        var previewError by remember { mutableStateOf<String?>(null) }
        var libraryReload by remember { mutableIntStateOf(0) }
        var models by remember { mutableStateOf<ModelsResult?>(null) }
        var modelsError by remember { mutableStateOf<String?>(null) }
        var modelsReload by remember { mutableIntStateOf(0) }
        var model by remember { mutableStateOf<String?>(null) }
        var modelMenu by remember { mutableStateOf(false) }
        var teammates by remember { mutableStateOf<List<OrchTeammate>?>(null) }
        var teammatesError by remember { mutableStateOf<String?>(null) }
        var teammate by remember { mutableStateOf<String?>(null) }
        var teammateMenu by remember { mutableStateOf(false) }
        LaunchedEffect(modelsReload) {
            models = null; modelsError = null
            runCatching { OrchModels.parseModels(call("GET", "/orchestrator/models").bridgeJson()) }
                .onSuccess { models = it }
                .onFailure { modelsError = it.message ?: "Falha ao carregar os modelos" }
            if (teammates == null) runCatching { json.decodeFromString<OrchConfig>(call("GET", "/orchestrator/config").orchJsonLine()).teammates }
                .onSuccess { teammates = it; teammatesError = null }
                .onFailure { teammatesError = it.message ?: "Falha ao carregar os teammates" }
        }
        val modelList = (models as? ModelsResult.Available)?.models.orEmpty()
        LaunchedEffect(targetProject, libraryReload) {
            library = null
            libraryError = null
            runCatching { OrchLibrary.parseLibrary(call("GET", OrchLibrary.libraryPath(targetProject)).bridgeJson()) }
                .onSuccess { library = it }
                .onFailure { libraryError = it.message ?: "Falha ao carregar a biblioteca" }
        }
        val lib = library as? LibraryResult.Available
        val roleItem = lib?.roles?.firstOrNull { it.name == libraryRole }
        val extras = lib?.let { OrchLibrary.extraInstructions(libraryPicked, roleItem, it.instructions) }.orEmpty()
        if (preview != null || previewError != null) {
            AlertDialog(
                onDismissRequest = { preview = null; previewError = null },
                title = { Text(if (previewError != null) "Prévia indisponível" else "Prompt composto") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        previewError?.let { ErrorBanner(it) }
                        preview?.let { p ->
                            if (p.used.isNotEmpty()) Text("Usa: " + p.used.joinToString(", "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                            Text(p.text, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { preview = null; previewError = null }) { Text("Fechar") } },
            )
        }
        AlertDialog(
            onDismissRequest = { creating = false },
            title = { Text(if (floor == ALL_FLOORS) "Novo chat" else "Novo chat em $floor") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                            Text(if (role == "orchestrator") "Papel: Orquestrador ▾" else "Papel: Executor ▾", maxLines = 1)
                        }
                        DropdownMenu(expanded = roleMenu, onDismissRequest = { roleMenu = false }) {
                            DropdownMenuItem(text = { Text("Executor — faz o trabalho") }, onClick = { role = "worker"; roleMenu = false })
                            DropdownMenuItem(text = { Text("Orquestrador — pode abrir outros chats") }, onClick = { role = "orchestrator"; roleMenu = false })
                        }
                    }
                    OutlinedTextField(title, { title = it }, label = { Text("Título (opcional)") }, singleLine = true)
                    OutlinedTextField(prompt, { prompt = it }, label = { Text("Primeira mensagem (opcional)") }, minLines = 3)

                    when {
                        modelsError != null -> {
                            ErrorBanner("Modelos: $modelsError")
                            TextButton(onClick = { modelsReload++ }) { Text("Tentar de novo") }
                        }
                        models == null -> Text("Carregando modelos…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        models is ModelsResult.Unavailable -> Text(
                            "Lista de modelos indisponível: atualize o Copilot Orchestrator no Mac.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        else -> Box {
                            OutlinedButton(onClick = { modelMenu = true }, modifier = Modifier.fillMaxWidth()) {
                                Text("Modelo: " + OrchModels.modelLabel(model, modelList) + " ▾", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            DropdownMenu(expanded = modelMenu, onDismissRequest = { modelMenu = false }) {
                                DropdownMenuItem(text = { Text("Padrão") }, onClick = { model = null; modelMenu = false })
                                (modelList + listOfNotNull(model?.takeIf { m -> modelList.none { it.id == m } }?.let { OrchModel(it, "$it (do role)", null) })).forEach { m ->
                                    DropdownMenuItem(text = { Text(m.name, maxLines = 1) }, onClick = { model = m.id; modelMenu = false })
                                }
                            }
                        }
                    }
                    when {
                        teammatesError != null -> ErrorBanner("Teammates: $teammatesError")
                        teammates == null -> Text("Carregando teammates…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        else -> Box {
                            val tms = teammates.orEmpty()
                            OutlinedButton(onClick = { teammateMenu = true }, modifier = Modifier.fillMaxWidth()) {
                                Text("Teammate: " + (teammate?.let { t -> tms.firstOrNull { it.slug == t }?.name ?: t } ?: "nenhum") + " ▾", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            DropdownMenu(expanded = teammateMenu, onDismissRequest = { teammateMenu = false }) {
                                DropdownMenuItem(text = { Text("Nenhum") }, onClick = { teammate = null; teammateMenu = false })
                                tms.forEach { t -> DropdownMenuItem(text = { Text(t.name, maxLines = 1) }, onClick = { teammate = t.slug; teammateMenu = false }) }
                            }
                        }
                    }

                    Text("BIBLIOTECA", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                    when {
                        libraryError != null -> {
                            ErrorBanner("Biblioteca: $libraryError")
                            TextButton(onClick = { libraryReload++ }) { Text("Tentar de novo") }
                        }
                        library == null -> Text("Carregando roles e instruções…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        library is LibraryResult.Unavailable -> Text(
                            "Biblioteca indisponível: atualize o Copilot Orchestrator no Mac.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        lib != null -> {
                            Box {
                                OutlinedButton(onClick = { libRoleMenu = true }, modifier = Modifier.fillMaxWidth(), enabled = lib.roles.isNotEmpty()) {
                                    Text("Role: " + (libraryRole ?: if (lib.roles.isEmpty()) "nenhum na biblioteca" else "nenhum") + " ▾", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                DropdownMenu(expanded = libRoleMenu, onDismissRequest = { libRoleMenu = false }) {
                                    DropdownMenuItem(text = { Text("Nenhum") }, onClick = { libraryRole = null; teammate = null; model = null; libRoleMenu = false })
                                    lib.roles.forEach { r ->
                                        DropdownMenuItem(
                                            text = { Text(r.name + " · v" + r.version + if (r.scope == "project") " · projeto" else "", maxLines = 1) },
                                            onClick = {
                                                libraryRole = r.name; libRoleMenu = false
                                                val pre = OrchModels.prefill(r)
                                                teammate = pre.teammate; model = pre.model
                                            },
                                        )
                                    }
                                }
                            }
                            roleItem?.let { LibraryItemInfo(it) }
                            roleItem?.let { r ->
                                val tools = OrchModels.tools(r)
                                Text(
                                    "Tools do role: " + (if (tools.isEmpty()) "todas (sem restrição)" else tools.joinToString(", ")) +
                                        (if (r.canSpawn == true) " · pode abrir sub-chats" else if (r.canSpawn == false) " · não abre sub-chats" else ""),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (lib.instructions.isEmpty() && roleItem == null) {
                                Text("Nenhuma instrução na biblioteca.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            OrchLibrary.instructionRows(roleItem, lib.instructions, libraryPicked).forEach { row ->
                                Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth()) {
                                    Checkbox(
                                        checked = row.checked,
                                        enabled = !row.locked,
                                        onCheckedChange = { on -> libraryPicked = if (on) libraryPicked + row.name else libraryPicked - row.name },
                                    )
                                    Column(Modifier.weight(1f).padding(top = 12.dp)) {
                                        Text(row.name + if (row.locked) "  (do role)" else "", style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        if (row.item != null) LibraryItemInfo(row.item) else Text("não encontrada na biblioteca", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                            OutlinedButton(
                                onClick = {
                                    previewing = true
                                    scope.launch {
                                        runCatching {
                                            OrchLibrary.parsePreview(
                                                call("POST", "/orchestrator/library/preview", OrchLibrary.previewBody(prompt.trim(), libraryRole, extras, targetProject)).bridgeJson(),
                                            )
                                        }.onSuccess { preview = it; previewError = null }
                                            .onFailure { previewError = it.message ?: "Falha na prévia" }
                                        previewing = false
                                    }
                                },
                                enabled = !previewing && (libraryRole != null || extras.isNotEmpty() || prompt.isNotBlank()),
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(if (previewing) "Montando prévia…" else "Prévia do prompt") }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    creating = false
                    val name = title.trim().ifEmpty { libraryRole ?: if (role == "orchestrator") "Orquestrador" else "Chat do celular" }
                    val body = buildJsonObject {
                        put("floor", target.trim().ifEmpty { "Geral" })
                        put("title", name)
                        put("role", role)
                        if (targetProject != null) put("projectId", targetProject)
                        if (prompt.isNotBlank()) put("prompt", prompt.trim())
                        model?.let { put("model", it) }
                        teammate?.let { put("agent", it) }
                        if (lib != null) {
                            libraryRole?.let { put("libraryRole", it) }
                            if (extras.isNotEmpty()) putJsonArray("libraryInstructions") { extras.forEach { add(it) } }
                        }
                    }.toString()
                    act("Criando chat…", "POST", "/orchestrator/spawn", body) { answer ->
                        val line = answer.bridgeJson()
                        runCatching { json.parseToJsonElement(line) as? kotlinx.serialization.json.JsonObject }.getOrNull()
                            ?.get("error")?.let { throw IllegalStateException((it as? kotlinx.serialization.json.JsonPrimitive)?.content ?: it.toString()) }
                        json.parseToJsonElementSafe(answer.orchJsonLine())?.let { onOpenChat(it, name) }
                    }
                }) { Text("Criar") }
            },
            dismissButton = { TextButton(onClick = { creating = false }) { Text("Cancelar") } },
        )
    }

    if (configOpen) {
        var config by remember { mutableStateOf<OrchConfig?>(null) }
        var brief by remember { mutableStateOf("") }
        var policy by remember { mutableStateOf("orchestrators") }
        var maxChildren by remember { mutableStateOf(5) }
        var maxDepth by remember { mutableStateOf(2) }
        var policyMenu by remember { mutableStateOf(false) }
        var childMenu by remember { mutableStateOf(false) }
        var depthMenu by remember { mutableStateOf(false) }
        var hibMinutes by remember { mutableStateOf("10") }
        var maxLive by remember { mutableStateOf("6") }
        var autoCompact by remember { mutableStateOf(false) }
        var compactPct by remember { mutableStateOf("60") }
        var archiveDays by remember { mutableStateOf("0") }
        var rotateOn by remember { mutableStateOf(false) }
        var rotatePct by remember { mutableStateOf("70") }
        var stallMin by remember { mutableStateOf("15") }
        val inFloorCfg = floor != ALL_FLOORS
        LaunchedEffect(Unit) {
            runCatching {
                json.decodeFromString<OrchConfig>(call("GET", "/orchestrator/config?floor=" + java.net.URLEncoder.encode(if (inFloorCfg) floor else "", "UTF-8").replace("+", "%20")).orchJsonLine())
            }.onSuccess { c ->
                config = c
                brief = c.floorInstructions.orEmpty()
                c.settings?.let {
                    policy = it.spawnPolicy; maxChildren = it.maxChildren; maxDepth = it.maxDepth
                    hibMinutes = it.hibernateAfterMinutes.toString(); maxLive = it.maxLiveChats.toString()
                    autoCompact = it.autoCompact; compactPct = it.compactThreshold.toString(); archiveDays = it.autoArchiveDays.toString()
                    rotateOn = it.rotateOnContext; rotatePct = it.rotateThreshold.toString(); stallMin = it.stallAfterMinutes.toString()
                }
            }.onFailure { error = it.message ?: "Falhou sem detalhe; tente de novo." }
        }
        val policyLabel = mapOf("orchestrators" to "Só orquestradores", "all" to "Qualquer chat", "none" to "Ninguém")
        AlertDialog(
            onDismissRequest = { configOpen = false },
            title = { Text(if (inFloorCfg) "Configurar · $floor" else "Configurar agentes", maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                val c = config
                if (c == null) { Text("Carregando…"); return@AlertDialog }
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (inFloorCfg) {
                        Text("INSTRUÇÕES DO FLOOR", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (c.canEditFloorInstructions) {
                            OutlinedTextField(brief, { brief = it }, minLines = 3, maxLines = 8, modifier = Modifier.fillMaxWidth(),
                                placeholder = { Text("Objetivo, regras, entregáveis… vale para os chats novos deste floor.") })
                            OutlinedButton(onClick = {
                                act("Salvando instruções…", "POST", "/orchestrator/floor-instructions", buildJsonObject { put("floor", floor); put("text", brief) }.toString())
                            }, enabled = busy == null) { Text("Salvar instruções") }
                        } else {
                            Text("Disponível depois de recarregar o Obsidian do Mac (Cmd+R).", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Text("ORQUESTRAÇÃO", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Box {
                        OutlinedButton(onClick = { policyMenu = true }, modifier = Modifier.fillMaxWidth()) { Text("Quem abre subchats: ${policyLabel[policy] ?: policy} ▾", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        DropdownMenu(expanded = policyMenu, onDismissRequest = { policyMenu = false }) {
                            policyLabel.forEach { (k, v) -> DropdownMenuItem(text = { Text(v) }, onClick = { policy = k; policyMenu = false }) }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.weight(1f)) {
                            OutlinedButton(onClick = { childMenu = true }, modifier = Modifier.fillMaxWidth()) { Text("Até $maxChildren filhos ▾", maxLines = 1) }
                            DropdownMenu(expanded = childMenu, onDismissRequest = { childMenu = false }) {
                                listOf(1, 2, 3, 5, 8, 10, 15, 20).forEach { n -> DropdownMenuItem(text = { Text("Até $n") }, onClick = { maxChildren = n; childMenu = false }) }
                            }
                        }
                        Box(Modifier.weight(1f)) {
                            OutlinedButton(onClick = { depthMenu = true }, modifier = Modifier.fillMaxWidth()) { Text("$maxDepth nível(is) ▾", maxLines = 1) }
                            DropdownMenu(expanded = depthMenu, onDismissRequest = { depthMenu = false }) {
                                (1..5).forEach { n -> DropdownMenuItem(text = { Text("$n") }, onClick = { maxDepth = n; depthMenu = false }) }
                            }
                        }
                    }
                    OutlinedButton(onClick = {
                        val patch = buildJsonObject {
                            put("patch", buildJsonObject { put("spawnPolicy", policy); put("maxChildren", maxChildren); put("maxDepth", maxDepth) })
                        }.toString()
                        act("Salvando…", "POST", "/orchestrator/settings", patch)
                    }, enabled = busy == null) { Text("Salvar orquestração") }
                    Text("MEMÓRIA E ARQUIVAMENTO", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    NumField("Hibernar chats ociosos após (min, 0 desliga)", hibMinutes) { hibMinutes = it }
                    NumField("Máximo de chats vivos", maxLive) { maxLive = it }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Compactar sozinho chats longos", Modifier.weight(1f))
                        androidx.compose.material3.Switch(checked = autoCompact, onCheckedChange = { autoCompact = it })
                    }
                    NumField("Compactar acima de (% do contexto)", compactPct) { compactPct = it }
                    NumField("Arquivar runs após (dias, 0 desliga)", archiveDays) { archiveDays = it }
                    OutlinedButton(onClick = {
                        val cur = c.settings ?: OrchSettings()
                        val m = MemorySettings(
                            hibernateAfterMinutes = OrchHibernate.parseInt(hibMinutes, cur.hibernateAfterMinutes),
                            maxLiveChats = OrchHibernate.parseInt(maxLive, cur.maxLiveChats),
                            autoCompact = autoCompact,
                            compactThreshold = OrchHibernate.parseInt(compactPct, cur.compactThreshold),
                            autoArchiveDays = OrchHibernate.parseInt(archiveDays, cur.autoArchiveDays),
                        )
                        act("Salvando memória…", "POST", "/orchestrator/settings", OrchHibernate.settingsPatch(m))
                    }, enabled = busy == null) { Text("Salvar memória e arquivamento") }
                    Text("SESSÕES E CONTEXTO", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Abrir nova sessão com resumo ao encher o contexto", Modifier.weight(1f))
                        androidx.compose.material3.Switch(checked = rotateOn, onCheckedChange = { rotateOn = it })
                    }
                    NumField("Trocar de sessão acima de (% do contexto)", rotatePct) { rotatePct = it }
                    NumField("Considerar travado após (min sem atividade, 0 desliga)", stallMin) { stallMin = it }
                    OutlinedButton(onClick = {
                        val cur = c.settings ?: OrchSettings()
                        val rs = RotationSettings(
                            rotateOnContext = rotateOn,
                            rotateThreshold = OrchHibernate.parseInt(rotatePct, cur.rotateThreshold),
                            stallAfterMinutes = OrchHibernate.parseInt(stallMin, cur.stallAfterMinutes),
                        )
                        act("Salvando sessões…", "POST", "/orchestrator/settings", OrchSession.settingsPatch(rs))
                    }, enabled = busy == null) { Text("Salvar sessões e contexto") }
                    Text("TEAMMATES (PERSONAS)", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (c.teammates.isEmpty()) {
                        Text("Nenhum teammate ainda. Crie no Mac: Agentes → Configurar agentes → Nova persona.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        c.teammates.forEach { t -> Text("• ${t.name}", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                    Text("MCPs, skills, comandos e chaves ficam no Obsidian do Mac: Agentes → Configurar agentes.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = { TextButton(onClick = { configOpen = false }) { Text("Fechar") } },
        )
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    Scaffold(
        modifier = Modifier.widthIn(max = 840.dp),
        topBar = {
            if (chrome) TopAppBar(
                navigationIcon = {
                    if (showArchived) IconButton(onClick = { showArchived = false }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar aos agentes")
                    } else if (floor != ALL_FLOORS) IconButton(onClick = { floor = ALL_FLOORS }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar aos floors")
                    }
                },
                title = {
                    Column {
                        Text(
                            if (showArchived) "Arquivados" else if (floor == ALL_FLOORS) "Agentes" else floor,
                            style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        busy?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary, maxLines = 1) }
                    }
                },
                actions = {
                    var moreOpen by remember { mutableStateOf(false) }
                    val f = state?.floors?.firstOrNull { it.name == floor }
                    if (!showArchived && panel == null) {
                        IconButton(onClick = { panel = AgentsPanel.Routines }) { Icon(Icons.Filled.Refresh, "Rotinas") }
                    }
                    if (!showArchived) IconButton(onClick = { showArchived = true }) { Icon(Icons.Outlined.Archive, "Arquivados") }
                    IconButton(onClick = { moreOpen = true }) { Icon(Icons.Filled.MoreVert, "Mais opções") }
                    DropdownMenu(expanded = moreOpen, onDismissRequest = { moreOpen = false }) {
                        if (!showArchived && panel == null && floor != ALL_FLOORS) {
                            DropdownMenuItem(text = { Text("Digest") }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.List, null) },
                                onClick = { moreOpen = false; panel = AgentsPanel.Digest })
                            DropdownMenuItem(text = { Text("Fila e tarefas") }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.List, null) },
                                onClick = { moreOpen = false; panel = AgentsPanel.Tasks })
                            DropdownMenuItem(text = { Text("Repo do floor") }, leadingIcon = { Icon(Icons.Filled.Folder, null) },
                                onClick = { moreOpen = false; panel = AgentsPanel.Repo })
                        }
                        if (!showArchived && panel == null) {
                            DropdownMenuItem(text = { Text("Planejamento") }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.List, null) },
                                onClick = { moreOpen = false; panel = AgentsPanel.Planning })
                            DropdownMenuItem(text = { Text("Canal") }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.List, null) },
                                onClick = { moreOpen = false; panel = AgentsPanel.Channel })
                        }
                        if (f != null && !showArchived) {
                            DropdownMenuItem(
                                text = { Text(if (f.paused) "Retomar floor" else "Pausar floor") },
                                leadingIcon = { Icon(if (f.paused) Icons.Filled.PlayArrow else Icons.Filled.Pause, null) },
                                onClick = {
                                    moreOpen = false
                                    val body = buildJsonObject { put("floor", f.name); put("paused", !f.paused) }.toString()
                                    act(if (f.paused) "Retomando…" else "Pausando…", "POST", "/orchestrator/pause", body)
                                },
                            )
                        }
                        DropdownMenuItem(text = { Text("Configurar") }, leadingIcon = { Icon(Icons.Filled.Settings, null) },
                            onClick = { moreOpen = false; configOpen = true })
                    }
                },
            )
        },
        floatingActionButton = {
            if (!showArchived && panel == null) ExtendedFloatingActionButton(
                onClick = { if (busy == null) creating = true },
                icon = { Icon(Icons.Filled.Add, null) },
                text = { Text(if (floor == ALL_FLOORS) "Novo chat" else "Novo chat aqui") },
            )
        },
    ) { padding ->
        panel?.let { p ->
            BackHandler(enabled = active) { panel = null }
            AgentsPanelHost(
                panel = p,
                floor = if (floor == ALL_FLOORS) "" else floor,
                runs = state?.runs.orEmpty().filter { floor == ALL_FLOORS || it.floor == floor },
                call = { m, path, body -> call(m, path, body) },
                callLong = { path, body -> callLong(path, body, OrchTasks.SUMMARY_TIMEOUT_S) },
                onBack = { panel = null },
                modifier = Modifier.padding(padding),
            )
            return@Scaffold
        }
        if (showArchived) {
            BackHandler(enabled = active) { showArchived = false }
            ArchivedPane(
                list = archivedList,
                busy = busy,
                error = error,
                notice = notice,
                showBack = !chrome,
                onBack = { showArchived = false },
                onRetry = { archivedReload++ },
                onRestore = { path, title -> restore(path, title) },
                modifier = Modifier.fillMaxSize().padding(padding),
            )
            return@Scaffold
        }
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
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            error?.let { item { ErrorBanner(it) { error = null } } }
            if (error == null) notice?.let { item { NoticeBanner(it) { notice = null } } }
            if (s == null && error == null) item {
                Text("Conectando ao Mac…", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 24.dp))
            }

            if (inFloor) item {
                val f = s?.floors?.firstOrNull { it.name == floor }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box {
                        AssistChip(
                            onClick = { moveMenu = true },
                            label = { Text(projectName(f?.projectId) ?: "Sem projeto", maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 220.dp)) },
                            leadingIcon = { Icon(Icons.Filled.Folder, null, Modifier.size(18.dp)) },
                            trailingIcon = { Icon(Icons.Filled.ArrowDropDown, null, Modifier.size(18.dp)) },
                        )
                        DropdownMenu(expanded = moveMenu, onDismissRequest = { moveMenu = false }) {
                            Text("Mover o floor para", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                    if (f?.paused == true) AssistChip(onClick = {}, label = { Text("Pausado") }, leadingIcon = { Icon(Icons.Filled.Pause, null, Modifier.size(18.dp)) })
                    AssistChip(
                        onClick = { if (busy == null) archiveAsk = ArchiveAsk(floor = true, target = floor, title = floor) },
                        label = { Text("Arquivar floor") },
                        leadingIcon = { Icon(Icons.Outlined.Archive, null, Modifier.size(18.dp)) },
                    )
                }
            }

            val nowItems = s?.activity.orEmpty().filter { a -> !inFloor || runs.any { it.path == a.run } }
            val lockItems = s?.locks.orEmpty().filter { l -> !inFloor || runs.any { it.path == l.owner } }
            if (nowItems.isNotEmpty() || lockItems.isNotEmpty()) {
                item { SectionHeader("Agora", nowItems.size + lockItems.size) }
                items(nowItems, key = { "act:" + it.run }) { a ->
                    Text("${a.title}: ${a.doing}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                items(lockItems, key = { "lock:" + it.resource }) { l ->
                    Text("🔒 ${l.resource} — ${l.ownerTitle}" + if (l.reason.isNotBlank()) " (${l.reason})" else "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (inbox.isNotEmpty() || gates.isNotEmpty()) item { SectionHeader("Esperando você", inbox.size + gates.size) }
            items(gates, key = { "gate:" + it.id }) { g ->
                ElevatedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StatusDot(Color(0xFFA855F7))
                            Text("${g.fromTitle} → ${g.toTitle}", style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        }
                        Text(g.text.take(400), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 5, overflow = TextOverflow.Ellipsis)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(onClick = {
                                act("Rejeitando…", "POST", "/orchestrator/gate", buildJsonObject { put("id", g.id); put("approve", false) }.toString())
                            }, enabled = busy == null) { Text("Rejeitar") }
                            Button(onClick = {
                                act("Aprovando…", "POST", "/orchestrator/gate", buildJsonObject { put("id", g.id); put("approve", true) }.toString())
                            }, enabled = busy == null) { Text("Aprovar") }
                        }
                    }
                }
            }
            items(inbox, key = { "inbox:" + it.path }) { r ->
                val q = r.ask
                if (q == null) RunRow(r, onClick = { openRun(r) }, subtitle = if (inFloor) null else r.floor)
                else AskCard(r, q, enabled = busy == null, onOpen = { openRun(r) }) { decision, value, note ->
                    val body = buildJsonObject {
                        put("run", r.path); put("id", q.id); put("decision", decision)
                        if (value != null) put("value", value)
                        if (note.isNotBlank()) put("note", note.trim())
                    }.toString()
                    act("Respondendo…", "POST", "/orchestrator/answer", body)
                }
            }

            if (!inFloor && s != null) {
                item {
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { SectionHeader("Floors", null) }
                        if (!chrome) AssistChip(
                            onClick = { showArchived = true },
                            label = { Text("Arquivados") },
                            leadingIcon = { Icon(Icons.Outlined.Archive, null, Modifier.size(18.dp)) },
                            modifier = Modifier.padding(end = 8.dp),
                        )
                        Box {
                            AssistChip(
                                onClick = { projectMenu = true },
                                label = {
                                    Text(
                                        when (projectFilter) {
                                            ALL_PROJECTS -> "Todos os projetos"
                                            NO_PROJECT -> "Sem projeto"
                                            else -> projectName(projectFilter) ?: "Projeto"
                                        },
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                leadingIcon = { Icon(Icons.Filled.Folder, null, Modifier.size(18.dp)) },
                                trailingIcon = { Icon(Icons.Filled.ArrowDropDown, null, Modifier.size(18.dp)) },
                            )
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
                val floorCard: @Composable (OrchFloor) -> Unit = { f ->
                    val mine = allRuns.filter { it.floor == f.name }
                    val orch = mine.count { it.role == "orchestrator" }
                    ElevatedCard(onClick = { floor = f.name }, modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.secondaryContainer),
                                contentAlignment = Alignment.Center,
                            ) { Icon(Icons.Outlined.Layers, null, tint = MaterialTheme.colorScheme.onSecondaryContainer) }
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(f.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    (projectName(f.projectId) ?: "Sem projeto") + if (f.paused) " · pausado" else "",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                                )
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    CountBadge("${f.total} chat" + if (f.total == 1) "" else "s", MaterialTheme.colorScheme.onSurfaceVariant)
                                    if (orch > 0) CountBadge("$orch orq.", Color(0xFF8B5CF6))
                                    if (f.running > 0) CountBadge("${f.running} rodando", Color(0xFF3B82F6))
                                    if (f.waiting > 0) CountBadge("${f.waiting} esperando", Color(0xFFF97316))
                                }
                            }
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                if (projectFilter == ALL_PROJECTS && s.projects.isNotEmpty()) {
                    val groups = shownFloors.groupBy { f -> f.projectId?.takeIf { id -> s.projects.any { it.id == id } } }
                    val ordered = s.projects.mapNotNull { p -> groups[p.id]?.let { p.name to it } } +
                        listOfNotNull(groups[null]?.let { "Sem projeto" to it })
                    ordered.forEach { (name, fs) ->
                        item(key = "proj:$name") {
                            Text(
                                "$name · ${fs.size}",
                                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                        }
                        items(fs, key = { "floor:" + it.name }) { f -> floorCard(f) }
                    }
                } else items(shownFloors, key = { "floor:" + it.name }) { f -> floorCard(f) }
                if (shownFloors.isEmpty()) item { EmptyHint("Nenhum floor aqui. Toque em “Novo chat” para criar um chat num floor.") }
            }

            if (inFloor) {
                val orchestrators = runs.filter { it.role == "orchestrator" }
                val links = s?.links.orEmpty()
                val linked = { a: String, b: String -> links.any { (it.from == a && it.to == b) || (it.from == b && it.to == a) } }
                val titleOf = { path: String -> runs.firstOrNull { it.path == path }?.title ?: key(path) }
                val connText = { r: OrchRun ->
                    val out = links.filter { it.from == r.path }.map { "→ ${titleOf(it.to)}" + if (it.gate) " (gate)" else "" }
                    val inc = links.filter { it.to == r.path }.map { "← ${titleOf(it.from)}" }
                    (out + inc).joinToString("   ").ifBlank { null }
                }
                val setRole = { r: OrchRun -> { role: String ->
                    act(if (role == "orchestrator") "Tornando orquestrador…" else "Tornando executor…", "POST", "/orchestrator/role", buildJsonObject { put("run", r.path); put("role", role) }.toString())
                } }
                val askArchive = { r: OrchRun -> { if (busy == null) archiveAsk = ArchiveAsk(floor = false, target = r.path, title = r.title) } }
                val askSession = { r: OrchRun -> { mode: NewSessionMode? ->
                    if (busy == null) { if (mode == null) session(r, null) else sessionAsk = SessionAsk(r, mode) }
                } }
                val childrenOf = { r: OrchRun ->
                    runs.filter { it.role != "orchestrator" && (it.parent == key(r.path) || linked(r.path, it.path)) }
                }
                val nested = orchestrators.flatMap(childrenOf).map { it.path }.toSet()
                val others = runs.filter { it.role != "orchestrator" && it.path !in nested }.sortedByDescending { it.updated ?: "" }
                if (orchestrators.isNotEmpty()) item { SectionHeader("Orquestradores", orchestrators.size) }
                orchestrators.forEach { o ->
                    item(key = "orch:" + o.path) { RunRow(o, onClick = { openRun(o) }, connections = connText(o), onSetRole = setRole(o), onHibernate = { hibernate(o) }, onReopen = { reopen(o) }, onArchive = askArchive(o), onSession = askSession(o)) }
                    childrenOf(o).forEach { c ->
                        item(key = "child:" + o.path + ":" + c.path) {
                            Row(Modifier.padding(start = 20.dp)) {
                                Box(Modifier.padding(top = 8.dp, end = 8.dp).width(2.dp).height(48.dp).background(MaterialTheme.colorScheme.outlineVariant))
                                Box(Modifier.weight(1f)) { RunRow(c, onClick = { openRun(c) }, connections = connText(c), onSetRole = setRole(c), onHibernate = { hibernate(c) }, onReopen = { reopen(c) }, onArchive = askArchive(c), onSession = askSession(c)) }
                            }
                        }
                    }
                }
                if (others.isNotEmpty()) item { SectionHeader("Chats", others.size) }
                items(others, key = { it.path }) { r -> RunRow(r, onClick = { openRun(r) }, connections = connText(r), onSetRole = setRole(r), onHibernate = { hibernate(r) }, onReopen = { reopen(r) }, onArchive = askArchive(r), onSession = askSession(r)) }
                if (runs.isEmpty()) item { EmptyHint("Nenhum chat neste floor ainda. Toque em “Novo chat aqui”.") }
            }
        }
    }
    }
}

@Composable
private fun LibraryItemInfo(item: LibraryItem) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        CountBadge(if (item.scope == "project") "projeto" else "global", if (item.scope == "project") Color(0xFF8B5CF6) else MaterialTheme.colorScheme.onSurfaceVariant)
        if (item.description.isNotBlank()) Text(item.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** Last JSON line of a bridge answer, or the whole answer when there is none (an old bridge's 404 text). */
private fun String.bridgeJson(): String = lines().lastOrNull { it.startsWith("{") } ?: trim()

@Composable
private fun SectionHeader(text: String, count: Int?) {
    Row(Modifier.padding(top = 12.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text.uppercase(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (count != null) Text("  $count", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun StatusDot(color: Color) {
    Box(Modifier.size(10.dp).clip(CircleShape).background(color))
}

@Composable
private fun CountBadge(text: String, color: Color) {
    Text(
        text,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        style = MaterialTheme.typography.labelSmall,
        color = color,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.12f)).padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

@Composable
private fun EmptyHint(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 24.dp))
}

@Composable
private fun ErrorBanner(text: String, onDismiss: (() -> Unit)? = null) {
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.errorContainer)
            .padding(start = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.weight(1f).padding(vertical = 12.dp),
        )
        if (onDismiss != null) TextButton(onClick = onDismiss) { Text("Fechar", color = MaterialTheme.colorScheme.onErrorContainer) }
    }
}

@Composable
private fun NumField(label: String, value: String, set: (String) -> Unit) {
    OutlinedTextField(value, { v -> set(v.filter(Char::isDigit).take(4)) }, label = { Text(label) }, singleLine = true,
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
        modifier = Modifier.fillMaxWidth())
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun RunRow(
    r: OrchRun,
    onClick: () -> Unit,
    connections: String? = null,
    onSetRole: ((String) -> Unit)? = null,
    subtitle: String? = null,
    onHibernate: (() -> Unit)? = null,
    onReopen: (() -> Unit)? = null,
    onArchive: (() -> Unit)? = null,
    onSession: ((NewSessionMode?) -> Unit)? = null,
) {
    var sessionMenu by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val color = statusColor(r)
    val orchestrator = r.role == "orchestrator"
    ElevatedCard(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(40.dp).clip(CircleShape).background(color.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) { Icon(if (orchestrator) Icons.Outlined.AccountTree else Icons.AutoMirrored.Outlined.Chat, null, tint = color, modifier = Modifier.size(22.dp)) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(r.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    CountBadge(OrchLiveness.label(r.status, r.live, r.liveness, r.waitingFor) + (OrchSession.contextLabel(r.contextPct)?.let { " $it" } ?: ""), if (OrchSession.contextAlert(r.contextPct)) Color(0xFFF97316) else color)
                    OrchSession.sessionsLabel(r.sessions)?.let { CountBadge(it, MaterialTheme.colorScheme.onSurfaceVariant) }
                    OrchLiveness.pendingLabel(r.pendingInbox)?.let { CountBadge(it, Color(0xFFF97316)) }
                    if (orchestrator) CountBadge("orquestrador", Color(0xFF8B5CF6))
                    if (r.archived) CountBadge("arquivado", Color(0xFF78716C))
                    if (r.hibernated) CountBadge("hibernado", Color(0xFF64748B))
                    else if (r.sessionId == null) CountBadge("fechado", MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val meta = listOfNotNull(subtitle, r.agent, OrchLiveness.waitingDetail(r.waitingFor)).joinToString(" · ")
                if (meta.isNotBlank()) Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                if (!connections.isNullOrBlank()) Text(connections, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (onSession != null && OrchSession.showNextDemand(r.role, r.status)) {
                    OutlinedButton(onClick = { onSession(NewSessionMode.HANDOFF) }, modifier = Modifier.padding(top = 4.dp)) { Text("Nova sessão para a próxima demanda") }
                }
            }
            if (onSetRole != null) Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "Mais opções") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text(if (r.sessionId == null) "Reabrir chat" else "Abrir chat") }, onClick = { menu = false; onClick() })
                    if (!r.hibernated && onHibernate != null) DropdownMenuItem(text = { Text("Hibernar agora") }, onClick = { menu = false; onHibernate() })
                    if (onReopen != null) DropdownMenuItem(text = { Text("Reabrir") }, onClick = { menu = false; onReopen() })
                    if (!r.archived && onArchive != null) DropdownMenuItem(text = { Text("Arquivar…") }, onClick = { menu = false; onArchive() })
                    if (onSession != null) DropdownMenuItem(text = { Text("Sessão ▸") }, onClick = { menu = false; sessionMenu = true })
                    if (orchestrator) {
                        DropdownMenuItem(text = { Text("Tornar executor") }, onClick = { menu = false; onSetRole("worker") })
                    } else {
                        DropdownMenuItem(text = { Text("Tornar orquestrador") }, onClick = { menu = false; onSetRole("orchestrator") })
                    }
                }
                if (onSession != null) DropdownMenu(expanded = sessionMenu, onDismissRequest = { sessionMenu = false }) {
                    Text("Sessão", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                    DropdownMenuItem(text = { Text("Compactar") }, onClick = { sessionMenu = false; onSession(null) })
                    DropdownMenuItem(text = { Text("Nova sessão com resumo…") }, onClick = { sessionMenu = false; onSession(NewSessionMode.HANDOFF) })
                    DropdownMenuItem(text = { Text("Nova sessão limpa…") }, onClick = { sessionMenu = false; onSession(NewSessionMode.CLEAN) })
                }
            } else {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 10.dp))
            }
        }
    }
}

/** The `session` field of a bridge answer, if any. */
private fun Json.parseToJsonElementSafe(line: String): String? =
    runCatching {
        val obj = parseToJsonElement(line) as? kotlinx.serialization.json.JsonObject
        (obj?.get("session") as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
    }.getOrNull()

/** Pending new-session confirmation. */
private data class SessionAsk(val run: OrchRun, val mode: NewSessionMode)

/** Pending archive confirmation: a run (path) or a whole floor (name). */
private data class ArchiveAsk(val floor: Boolean, val target: String, val title: String)

@Composable
private fun NoticeBanner(text: String, onDismiss: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(12.dp), onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
        Text(text, color = MaterialTheme.colorScheme.onSecondaryContainer, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(12.dp))
    }
}

@Composable
private fun ArchivedPane(
    list: ArchivedListResult?,
    busy: String?,
    error: String?,
    notice: String?,
    showBack: Boolean,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onRestore: (path: String, title: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (showBack) item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar aos agentes") }
                Text("Arquivados", style = MaterialTheme.typography.titleMedium)
            }
        }
        busy?.let { item { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) } }
        error?.let { item { ErrorBanner(it) } }
        if (error == null) notice?.let { item { NoticeBanner(it) {} } }
        when (list) {
            null -> item { Text("Carregando arquivados…", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 24.dp)) }
            ArchivedListResult.Outdated -> item { ErrorBanner(OrchArchive.OUTDATED_MESSAGE) }
            is ArchivedListResult.Failed -> item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ErrorBanner(list.message)
                    OutlinedButton(onClick = onRetry) { Text("Tentar de novo") }
                }
            }
            is ArchivedListResult.Available -> {
                val l = list.list
                item { SectionHeader("Floors arquivados", l.floors.size) }
                if (l.floors.isEmpty()) item { EmptyHint("Nenhum floor arquivado.") }
                items(l.floors, key = { "af:" + it.path }) { f ->
                    ArchivedRow(f.name, listOfNotNull("floor", OrchArchive.shortDate(f.archivedAt)).joinToString(" · "), true, busy == null) { onRestore(f.path, f.name) }
                }
                item { SectionHeader("Chats arquivados", l.runs.size) }
                if (l.runs.isEmpty()) item { EmptyHint("Nenhum chat arquivado.") }
                items(l.runs, key = { "ar:" + it.path }) { r ->
                    val title = OrchArchive.runTitle(r)
                    ArchivedRow(title, listOfNotNull(r.floor.ifBlank { null }, OrchArchive.shortDate(r.archivedAt)).joinToString(" · "), false, busy == null) { onRestore(r.path, title) }
                }
            }
        }
    }
}

@Composable
private fun ArchivedRow(title: String, meta: String, isFloor: Boolean, enabled: Boolean, onRestore: () -> Unit) {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (isFloor) Icons.Outlined.Layers else Icons.AutoMirrored.Outlined.Chat, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                CountBadge("arquivado", Color(0xFF78716C))
                if (meta.isNotBlank()) Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            OutlinedButton(onClick = onRestore, enabled = enabled) {
                Icon(Icons.Outlined.Unarchive, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Restaurar")
            }
        }
    }
}


@Composable
private fun AskCard(
    run: OrchRun,
    ask: OrchAsk,
    enabled: Boolean,
    onOpen: () -> Unit,
    answer: (decision: String, value: String?, note: String) -> Unit,
) {
    var editing by remember(ask.id) { mutableStateOf(ask.kind == "text") }
    var value by remember(ask.id) { mutableStateOf(ask.defaultValue.orEmpty()) }
    var note by remember(ask.id) { mutableStateOf("") }
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.clickable(onClick = onOpen),
            ) {
                StatusDot(Color(0xFFF97316))
                Text(run.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            }
            Text(ask.question, style = MaterialTheme.typography.bodyMedium)
            if (ask.kind == "choice") ask.options.forEach { o ->
                OutlinedButton(onClick = { answer("choice", o.label, note) }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth()) {
                        Text(o.label)
                        o.description?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
            }
            if (editing) OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                label = { Text(if (ask.kind == "text") "Resposta" else "Versão editada") },
                modifier = Modifier.fillMaxWidth(),
                minLines = 2,
            )
            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                label = { Text("Nota opcional") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = { answer("reject", null, note) }, enabled = enabled) { Text("Rejeitar") }
                if (ask.kind == "approve" && ask.allowEdit && !editing) {
                    TextButton(onClick = { editing = true }, enabled = enabled) { Text("Editar") }
                }
                if (editing) Button(onClick = { answer("edit", value, note) }, enabled = enabled && value.isNotBlank()) {
                    Text(if (ask.kind == "text") "Responder" else "Aprovar editado")
                } else if (ask.kind == "approve") Button(onClick = { answer("approve", null, note) }, enabled = enabled) { Text("Aprovar") }
            }
        }
    }
}

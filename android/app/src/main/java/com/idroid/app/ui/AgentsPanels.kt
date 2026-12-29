package com.idroid.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Button
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Telas do digest, das rotinas e do repo do floor (rotas /orchestrator/digest, /routine e /floor-repo). */
enum class AgentsPanel { Digest, Routines, Repo, Tasks, Files }

@Serializable
data class DigestEntry(
    val path: String,
    val title: String = "",
    val status: String = "",
    val lastLog: String = "",
    val result: String = "",
    val openQuestions: List<String> = emptyList(),
)

@Serializable
data class DigestAnswer(val entries: List<DigestEntry> = emptyList(), val error: String? = null)

@Serializable
data class FloorRepoInfo(val path: String = "", val worktree: Boolean = false)

@Serializable
data class FloorRepoAnswer(val repo: FloorRepoInfo? = null, val error: String? = null)

private val panelJson = Json { ignoreUnknownKeys = true }

private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")

@Composable
fun AgentsPanelHost(
    panel: AgentsPanel,
    floor: String,
    runs: List<OrchRun>,
    call: suspend (method: String, path: String, body: String?) -> String,
    callLong: suspend (path: String, body: String) -> String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize().widthIn(max = 840.dp)) {
        Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar aos agentes") }
            Text(
                when (panel) {
                    AgentsPanel.Digest -> "Digest"
                    AgentsPanel.Routines -> "Rotinas"
                    AgentsPanel.Repo -> "Repo do floor"
                    AgentsPanel.Tasks -> "Fila e tarefas"
                    AgentsPanel.Files -> "Arquivos em uso"
                } + if (floor.isNotEmpty()) " · $floor" else "",
                style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        when (panel) {
            AgentsPanel.Digest -> DigestPane(floor, call)
            AgentsPanel.Routines -> RoutinesPane(runs, call)
            AgentsPanel.Repo -> RepoPane(floor, call)
            AgentsPanel.Tasks -> TasksPane(floor, runs, call, callLong)
            AgentsPanel.Files -> FilesPane(call)
        }
    }
}

@Composable
private fun PanelError(text: String, onRetry: (() -> Unit)? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        if (onRetry != null) OutlinedButton(onClick = onRetry) { Text("Tentar de novo") }
    }
}

@Composable
private fun DigestPane(floor: String, call: suspend (String, String, String?) -> String) {
    var reload by remember { mutableIntStateOf(0) }
    var entries by remember { mutableStateOf<List<DigestEntry>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(floor, reload) {
        entries = null; error = null
        runCatching {
            val raw = call("GET", "/orchestrator/digest?floor=" + enc(floor), null)
            val a = panelJson.decodeFromString(DigestAnswer.serializer(), raw)
            a.error?.let { throw IllegalStateException(it) }
            a.entries
        }.onSuccess { entries = it }.onFailure { error = it.message ?: "Falha ao carregar o digest" }
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        error?.let { item { PanelError(it) { reload++ } } }
        if (entries == null && error == null) item { Text("Carregando digest…", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        entries?.let { list ->
            if (list.isEmpty()) item { Text("Nada no digest deste floor.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(list, key = { it.path }) { e ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(e.title.ifEmpty { e.path.substringAfterLast('/') }, style = MaterialTheme.typography.titleSmall)
                        Text(e.status, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        if (e.lastLog.isNotBlank()) Text("Último log: ${e.lastLog}", style = MaterialTheme.typography.bodySmall)
                        if (e.result.isNotBlank()) Text(e.result, style = MaterialTheme.typography.bodyMedium)
                        if (e.openQuestions.isNotEmpty()) {
                            Text("Perguntas em aberto", style = MaterialTheme.typography.labelMedium)
                            e.openQuestions.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RoutinesPane(runs: List<OrchRun>, call: suspend (String, String, String?) -> String) {
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<OrchRun?>(null) }
    var every by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }

    fun save(run: OrchRun, clear: Boolean) {
        saving = true; status = null; failed = false
        scope.launch {
            runCatching {
                val body = buildJsonObject {
                    put("run", run.path)
                    if (!clear) { put("every", every.trim()); put("message", message) }
                }.toString()
                val raw = call("POST", "/orchestrator/routine", body)
                val obj = runCatching { panelJson.parseToJsonElement(raw) as? JsonObject }.getOrNull()
                val err = (obj?.get("error") as? kotlinx.serialization.json.JsonPrimitive)?.content
                if (err != null) throw IllegalStateException(err)
            }.onSuccess {
                status = if (clear) "Rotina de “${run.title}” desativada." else "Rotina de “${run.title}” a cada ${every.trim()} ativada."
                editing = null
            }.onFailure { failed = true; status = it.message ?: "Falha ao salvar a rotina" }
            saving = false
        }
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        status?.let { s -> item { if (failed) PanelError(s) else Text(s, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) } }
        item { Text("Escolha um chat para agendar uma mensagem recorrente (ex.: 30m, 2h, 1d). Deixe vazio e use “Desativar” para remover.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (runs.isEmpty()) item { Text("Nenhum chat neste floor.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        items(runs, key = { it.path }) { r ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(r.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(r.status, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        OutlinedButton(onClick = {
                            if (editing?.path == r.path) editing = null else { editing = r; every = ""; message = ""; status = null }
                        }) { Text(if (editing?.path == r.path) "Fechar" else "Rotina") }
                    }
                    if (editing?.path == r.path) {
                        OutlinedTextField(every, { every = it }, label = { Text("A cada (30m, 2h, 1d)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(message, { message = it }, label = { Text("Mensagem") }, modifier = Modifier.fillMaxWidth())
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(enabled = !saving && every.isNotBlank() && message.isNotBlank(), onClick = { save(r, false) }) { Text("Ativar") }
                            OutlinedButton(enabled = !saving, onClick = { save(r, true) }) { Text("Desativar") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RepoPane(floor: String, call: suspend (String, String, String?) -> String) {
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf(false) }
    var path by remember { mutableStateOf("") }
    var worktree by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(floor, reload) {
        loaded = false; error = null
        runCatching {
            val a = panelJson.decodeFromString(FloorRepoAnswer.serializer(), call("GET", "/orchestrator/floor-repo?floor=" + enc(floor), null))
            a.error?.let { throw IllegalStateException(it) }
            a.repo
        }.onSuccess { path = it?.path.orEmpty(); worktree = it?.worktree ?: false; loaded = true }
            .onFailure { error = it.message ?: "Falha ao carregar o repo" }
    }
    fun save(clear: Boolean) {
        saving = true; notice = null; error = null
        scope.launch {
            runCatching {
                val body = buildJsonObject {
                    put("floor", floor)
                    if (!clear) { put("path", path.trim()); put("worktree", worktree) }
                }.toString()
                val raw = call("POST", "/orchestrator/floor-repo", body)
                val err = ((runCatching { panelJson.parseToJsonElement(raw) as? JsonObject }.getOrNull())?.get("error") as? kotlinx.serialization.json.JsonPrimitive)?.content
                if (err != null) throw IllegalStateException(err)
            }.onSuccess {
                if (clear) { path = ""; worktree = false }
                notice = if (clear) "Repo removido do floor." else "Repo do floor salvo."
            }.onFailure { error = it.message ?: "Falha ao salvar o repo" }
            saving = false
        }
    }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        error?.let { PanelError(it) { reload++ } }
        notice?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) }
        if (!loaded && error == null) Text("Carregando repo…", color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (loaded) {
            Text(if (path.isBlank()) "Este floor não tem repo associado." else "Repo associado ao floor.", style = MaterialTheme.typography.bodyMedium)
            OutlinedTextField(path, { path = it }, label = { Text("Caminho do repo no Mac") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(worktree, { worktree = it })
                Text("Usar worktree por chat")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !saving && path.isNotBlank(), onClick = { save(false) }) { Text("Salvar") }
                OutlinedButton(enabled = !saving, onClick = { save(true) }) { Text("Remover") }
            }
        }
    }
}

@Serializable
data class CoordLock(val resource: String, val ownerTitle: String = "", val reason: String = "", val expires: Long = 0)

@Serializable
data class CoordActivity(val run: String, val title: String = "", val doing: String = "", val at: Long = 0)

@Serializable
data class CoordActor(val kind: String = "user", val title: String = "", val source: String = "")

@Serializable
data class CoordFile(
    val path: String,
    val repo: String = "",
    val actor: CoordActor = CoordActor(),
    val op: String = "read",
    val line: Int? = null,
    val contested: Boolean = false,
)

@Serializable
data class CoordAnswer(
    val locks: List<CoordLock> = emptyList(),
    val activity: List<CoordActivity> = emptyList(),
    val files: List<CoordFile> = emptyList(),
    val error: String? = null,
)

internal fun fileOpLabel(op: String) = when (op) { "write" -> "editando"; "exec" -> "executando"; else -> "lendo" }

@Composable
private fun FilesPane(call: suspend (String, String, String?) -> String) {
    var reload by remember { mutableIntStateOf(0) }
    var data by remember { mutableStateOf<CoordAnswer?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(reload) {
        data = null; error = null
        runCatching {
            val a = panelJson.decodeFromString(CoordAnswer.serializer(), call("GET", "/orchestrator/coordination", null))
            a.error?.let { throw IllegalStateException(it) }
            a
        }.onSuccess { data = it }.onFailure { error = it.message ?: "Falha ao carregar os arquivos em uso" }
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        error?.let { item { PanelError(it) { reload++ } } }
        if (data == null && error == null) item { Text("Carregando…", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        data?.let { d ->
            item { OutlinedButton(onClick = { reload++ }) { Text("Atualizar") } }
            if (d.files.isEmpty() && d.locks.isEmpty() && d.activity.isEmpty()) {
                item { Text("Nenhum arquivo em uso agora.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            if (d.files.isNotEmpty()) item { Text("Arquivos em uso", style = MaterialTheme.typography.titleSmall) }
            items(d.files, key = { it.path + "|" + it.actor.title + it.actor.source + it.op }) { f ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(f.path.substringAfterLast('/') + (f.line?.let { ":$it" } ?: ""), style = MaterialTheme.typography.titleSmall)
                        Text(f.path, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val who = if (f.actor.kind == "agent") f.actor.title else if (f.actor.source == "vscode") "VS Code" else "Você (Obsidian)"
                        Text(
                            "${fileOpLabel(f.op)} · $who" + if (f.contested) " · disputado" else "",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (f.contested) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
            if (d.locks.isNotEmpty()) item { Text("Travas", style = MaterialTheme.typography.titleSmall) }
            items(d.locks, key = { "lock:" + it.resource }) { l ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(l.resource, style = MaterialTheme.typography.titleSmall)
                        Text("${l.ownerTitle}" + if (l.reason.isNotBlank()) " · ${l.reason}" else "", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            if (d.activity.isNotEmpty()) item { Text("Atividade", style = MaterialTheme.typography.titleSmall) }
            items(d.activity, key = { "act:" + it.run }) { a ->
                Text("• ${a.title}: ${a.doing}", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

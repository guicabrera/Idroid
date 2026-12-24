package com.idroid.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.idroid.app.data.OrchTask
import com.idroid.app.data.OrchTaskNode
import com.idroid.app.data.OrchTasks
import com.idroid.app.data.TaskActionResult
import com.idroid.app.data.TasksResult
import kotlinx.coroutines.launch

private data class TaskRow(val node: OrchTaskNode, val depth: Int)

private fun flatten(nodes: List<OrchTaskNode>, depth: Int = 0): List<TaskRow> =
    nodes.flatMap { listOf(TaskRow(it, depth)) + flatten(it.children, depth + 1) }

private fun stateLabel(state: String) = when (state) {
    "pendente" -> "pendente"
    "andamento" -> "em andamento"
    "feita" -> "feita"
    "falhou" -> "falhou"
    "cancelada" -> "cancelada"
    else -> state
}

private fun priorityLabel(p: String) = when (p) { "high" -> "alta"; "low" -> "baixa"; else -> "normal" }

/** Per-agent panel, queue (cancel/reorder/jump), task tree and "Limpar com sumário" (ADR-0023 phase 5). */
@Composable
fun TasksPane(
    floor: String,
    runs: List<OrchRun>,
    call: suspend (method: String, path: String, body: String?) -> String,
    callLong: suspend (path: String, body: String) -> String,
) {
    val scope = rememberCoroutineScope()
    var reload by remember { mutableIntStateOf(0) }
    var tasks by remember { mutableStateOf<List<OrchTask>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var confirmClean by remember { mutableStateOf(false) }
    var confirmClose by remember { mutableStateOf<OrchTask?>(null) }
    var target by remember { mutableStateOf<OrchRun?>(null) }
    var text by remember { mutableStateOf("") }
    var priority by remember { mutableStateOf("normal") }
    var parentId by remember { mutableStateOf<String?>(null) }

    val runByPath = remember(runs) { runs.associateBy { it.path } }
    val inFloor = remember(runs) { runs.map { it.path }.toSet() }

    LaunchedEffect(reload) {
        error = null
        runCatching { OrchTasks.parseTasks(call("GET", "/orchestrator/tasks", null)) }
            .onSuccess { r ->
                when (r) {
                    is TasksResult.Ok -> tasks = r.tasks
                    is TasksResult.Failed -> error = r.message
                    TasksResult.Outdated -> error = OrchTasks.OUTDATED_MESSAGE
                }
            }.onFailure { error = it.message ?: "Falha ao carregar a fila" }
    }

    fun act(path: String, body: String, okNotice: String? = null, long: Boolean = false, onOpenChildren: (() -> Unit)? = null) {
        busy = true; error = null; notice = null
        scope.launch {
            runCatching { OrchTasks.parseAction(if (long) callLong(path, body) else call("POST", path, body)) }
                .onSuccess { r ->
                    when (r) {
                        is TaskActionResult.Ok -> {
                            notice = r.summaryPath?.let { "Sumário salvo em $it; sessões novas abertas." } ?: okNotice
                            reload++
                        }
                        is TaskActionResult.OpenChildren -> if (onOpenChildren != null) onOpenChildren() else error = OrchTasks.message(r)
                        else -> error = OrchTasks.message(r)
                    }
                }.onFailure { error = it.message ?: "Falhou sem detalhe; tente de novo." }
            busy = false
        }
    }

    val mine = tasks.orEmpty().filter { it.owner in inFloor }
    val tree = remember(mine) { OrchTasks.buildTree(mine) }
    val rows = remember(tree) { flatten(tree) }
    val queuedByOwner = mine.filter { it.state == "pendente" }.groupBy { it.owner }

    if (confirmClean) AlertDialog(
        onDismissRequest = { confirmClean = false },
        title = { Text("Limpar com sumário?") },
        text = { Text("O Mac gera uma nota de sumário (tarefas abertas, decisões, pendências) e abre uma sessão nova em cada orquestrador de “$floor” usando-a como handoff. Pode levar até 2 min.") },
        confirmButton = { Button(onClick = { confirmClean = false; act("/orchestrator/clean-floor-summary", OrchTasks.cleanSummaryBody(floor), long = true) }) { Text("Limpar") } },
        dismissButton = { TextButton(onClick = { confirmClean = false }) { Text("Cancelar") } },
    )
    confirmClose?.let { t ->
        AlertDialog(
            onDismissRequest = { confirmClose = null },
            title = { Text("Fechar com filhas abertas?") },
            text = { Text("“${t.task.take(80)}” ainda tem tarefas filhas em aberto. Fechar mesmo assim?") },
            confirmButton = { Button(onClick = { confirmClose = null; act("/orchestrator/task-close", OrchTasks.closeBody(t.owner, t.id, true)) }) { Text("Fechar mesmo assim") } },
            dismissButton = { TextButton(onClick = { confirmClose = null }) { Text("Cancelar") } },
        )
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        error?.let { item { PanelErrorText(it) { reload++ } } }
        notice?.let { item { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) } }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = !busy, onClick = { reload++ }) { Text("Atualizar") }
                if (floor.isNotEmpty()) OutlinedButton(enabled = !busy, onClick = { confirmClean = true }) { Text("Limpar com sumário") }
            }
        }
        item { Text("Por agente", style = MaterialTheme.typography.titleSmall) }
        if (runs.isEmpty()) item { Text("Nenhum chat neste floor.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        items(runs, key = { "agent:" + it.path }) { r ->
            val q = queuedByOwner[r.path].orEmpty()
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(r.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${r.liveness ?: r.status} · ${r.pendingInbox ?: 0} msg pendente(s) · ${q.size} na fila" +
                            if (r.waitingFor.isNotEmpty()) " · espera ${r.waitingFor.joinToString()}" else "",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val now = mine.firstOrNull { it.owner == r.path && it.state == "andamento" }
                    Text("Task atual: " + (now?.task ?: "nenhuma"), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    q.forEachIndexed { i, t ->
                        Column(Modifier.padding(top = 4.dp)) {
                            Text("${i + 1}. [${priorityLabel(t.priority)}] ${t.task}", style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(enabled = !busy && i > 0, onClick = { act("/orchestrator/queue-move", OrchTasks.moveBody(t.owner, t.id, true)) }) { Text("Subir") }
                                TextButton(enabled = !busy && i < q.lastIndex, onClick = { act("/orchestrator/queue-move", OrchTasks.moveBody(t.owner, t.id, false)) }) { Text("Descer") }
                                TextButton(enabled = !busy && i > 0, onClick = { act("/orchestrator/queue-jump", OrchTasks.taskBody(t.owner, t.id), "Tarefa passou na frente.") }) { Text("Furar") }
                                TextButton(enabled = !busy, onClick = { act("/orchestrator/queue-cancel", OrchTasks.taskBody(t.owner, t.id), "Tarefa cancelada.") }) { Text("Cancelar") }
                            }
                        }
                    }
                    OutlinedButton(onClick = { target = if (target?.path == r.path) null else r; text = ""; parentId = null }) {
                        Text(if (target?.path == r.path) "Fechar" else "Enfileirar tarefa")
                    }
                    if (target?.path == r.path) {
                        OutlinedTextField(text, { text = it }, label = { Text("Tarefa") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            listOf("high" to "Alta", "normal" to "Normal", "low" to "Baixa").forEach { (v, label) ->
                                if (priority == v) Button(onClick = { priority = v }) { Text(label) } else OutlinedButton(onClick = { priority = v }) { Text(label) }
                            }
                        }
                        val parents = rows.filter { it.node.task.owner == r.path && OrchTasks.isOpen(it.node.task) }
                        if (parents.isNotEmpty()) {
                            Text("Filha de (opcional):", style = MaterialTheme.typography.labelSmall)
                            parents.forEach { p ->
                                TextButton(onClick = { parentId = if (parentId == p.node.task.id) null else p.node.task.id }) {
                                    Text((if (parentId == p.node.task.id) "✓ " else "") + p.node.task.task.take(60), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                        Button(enabled = !busy && text.isNotBlank(), onClick = {
                            act("/orchestrator/queue", OrchTasks.queueBody(r.path, text.trim(), priority, parentId), "Tarefa enfileirada.")
                            target = null
                        }) { Text("Enfileirar") }
                    }
                }
            }
        }
        item { Text("Árvore de tarefas", style = MaterialTheme.typography.titleSmall) }
        if (tasks == null && error == null) item { Text("Carregando…", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (tasks != null && rows.isEmpty()) item { Text("Nenhuma tarefa na fila deste floor.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        items(rows, key = { "task:" + it.node.task.owner + ":" + it.node.task.id }) { row ->
            val t = row.node.task
            Card(Modifier.fillMaxWidth().padding(start = (row.depth * 16).dp)) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(t.task, style = MaterialTheme.typography.bodyMedium, maxLines = 4, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${stateLabel(t.state)} · ${priorityLabel(t.priority)} · ${runByPath[t.owner]?.title ?: t.owner.substringAfterLast('/')} · de ${t.from}" +
                            if (row.node.children.isNotEmpty()) " · ${row.node.done}/${row.node.total} feitas" else "",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (OrchTasks.isOpen(t)) TextButton(enabled = !busy, onClick = { act("/orchestrator/task-close", OrchTasks.closeBody(t.owner, t.id, false), "Tarefa fechada.", onOpenChildren = { confirmClose = t }) }) { Text("Fechar tarefa") }
                }
            }
        }
    }
}

@Composable
private fun PanelErrorText(text: String, onRetry: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = onRetry) { Text("Tentar de novo") }
    }
}

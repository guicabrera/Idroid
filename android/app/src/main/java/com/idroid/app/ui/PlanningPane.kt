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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import com.idroid.app.data.ChannelData
import com.idroid.app.data.ChannelResult
import com.idroid.app.data.OrchPlanning
import com.idroid.app.data.PlanNode
import com.idroid.app.data.PlanNote
import com.idroid.app.data.PlanningData
import com.idroid.app.data.PlanningResult
import kotlinx.coroutines.launch

private data class PlanRow(val node: PlanNode, val depth: Int)

private fun flattenPlan(nodes: List<PlanNode>, depth: Int = 0): List<PlanRow> =
    nodes.flatMap { listOf(PlanRow(it, depth)) + flattenPlan(it.children, depth + 1) }

private fun statusPt(s: String) = when (s) {
    "backlog" -> "backlog"; "todo" -> "a fazer"; "inprogress" -> "em andamento"; "blocked" -> "bloqueada"
    "waiting" -> "aguardando"; "paused" -> "pausada"; "review" -> "em revisão"; "done" -> "feita"; "cancelled" -> "cancelada"
    else -> s
}

private fun kindPt(k: String) = when (k) { "Project" -> "Projeto"; "Epic" -> "Epic"; else -> "Task" }

/** Project → epic → task tree, with the agent working on each task and "Atribuir" for tasks (CO-09-08). */
@Composable
fun PlanningPane(
    runs: List<OrchRun>,
    call: suspend (method: String, path: String, body: String?) -> String,
) {
    val scope = rememberCoroutineScope()
    var reload by remember { mutableIntStateOf(0) }
    var data by remember { mutableStateOf<PlanningData?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var assigning by remember { mutableStateOf<PlanNote?>(null) }
    var openOnly by remember { mutableStateOf(true) }
    var collapsed by remember { mutableStateOf(setOf<String>()) }

    LaunchedEffect(reload) {
        loading = true; error = null
        runCatching { OrchPlanning.parsePlanning(call("GET", "/orchestrator/planning", null)) }
            .onSuccess { r -> when (r) { is PlanningResult.Ok -> data = r.data; is PlanningResult.Failed -> error = r.message } }
            .onFailure { error = it.message ?: "Falha ao carregar o planejamento" }
        loading = false
    }

    fun assign(note: PlanNote, run: OrchRun, high: Boolean) {
        busy = "Atribuindo “${note.name}” a ${run.title}…"; error = null; notice = null
        scope.launch {
            runCatching { OrchPlanning.parseAssign(call("POST", "/orchestrator/assign-task", OrchPlanning.assignBody(note.path, run.path, high))) }
                .onSuccess { msg -> if (msg == null) { notice = "“${note.name}” entrou na fila de ${run.title}."; reload++ } else error = msg }
                .onFailure { error = it.message ?: "Falhou sem detalhe; tente de novo." }
            busy = null
        }
    }

    val current = data
    val rows = remember(current, openOnly, collapsed) {
        if (current == null) emptyList() else {
            val tree = OrchPlanning.buildTree(current.notes)
            fun prune(n: PlanNode): PlanNode? {
                val kids = n.children.mapNotNull(::prune)
                return if (!openOnly || OrchPlanning.isOpen(n.note) || kids.isNotEmpty()) n.copy(children = kids) else null
            }
            fun walk(nodes: List<PlanNode>, depth: Int): List<PlanRow> = nodes.flatMap {
                listOf(PlanRow(it, depth)) + if (it.note.path in collapsed) emptyList() else walk(it.children, depth + 1)
            }
            walk(tree.mapNotNull(::prune), 0)
        }
    }

    assigning?.let { note ->
        var high by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { assigning = null },
            title = { Text("Atribuir “${note.name.take(50)}”") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!high) Button(onClick = {}) { Text("Normal") } else OutlinedButton(onClick = { high = false }) { Text("Normal") }
                        if (high) Button(onClick = {}) { Text("Alta") } else OutlinedButton(onClick = { high = true }) { Text("Alta") }
                    }
                    val list = runs.filter { !it.archived }
                    if (list.isEmpty()) Text("Nenhum agente neste floor. Escolha outro floor.")
                    LazyColumn(Modifier.fillMaxWidth()) {
                        items(list, key = { it.path }) { r ->
                            TextButton(onClick = { assigning = null; assign(note, r, high) }) { Text(r.title, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { assigning = null }) { Text("Cancelar") } },
        )
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        busy?.let { item { Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.padding(2.dp), strokeWidth = 2.dp); Text(it, style = MaterialTheme.typography.bodySmall) } } }
        error?.let { item { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = { reload++ }) { Text("Tentar de novo") }
        } } }
        notice?.let { item { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) } }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = !loading && busy == null, onClick = { reload++ }) { Text(if (loading) "Carregando…" else "Atualizar") }
                OutlinedButton(onClick = { openOnly = !openOnly }) { Text(if (openOnly) "Só abertas" else "Todas") }
            }
        }
        if (loading && current == null) item { Text("Carregando o planejamento…", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (current != null && rows.isEmpty()) item { Text("Nada para mostrar.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        items(rows, key = { "plan:" + it.node.note.path }) { row ->
            val n = row.node.note
            val working = current?.let { OrchPlanning.agentsOf(n, it.agents) }.orEmpty()
            Card(Modifier.fillMaxWidth().padding(start = (row.depth * 14).dp)) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("${kindPt(n.kind)} · ${n.name}", style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        statusPt(n.status) + (if (row.node.total > 0 && n.kind != "Task") " · ${row.node.done}/${row.node.total} tasks" else "") +
                            (n.dueDate?.let { " · prazo $it" } ?: ""),
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (working.isNotEmpty()) Text("Agente: " + working.joinToString { it.title }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    Row {
                        if (row.node.children.isNotEmpty()) TextButton(onClick = { collapsed = if (n.path in collapsed) collapsed - n.path else collapsed + n.path }) { Text(if (n.path in collapsed) "Expandir" else "Recolher") }
                        if (n.kind == "Task" && OrchPlanning.isOpen(n)) TextButton(enabled = busy == null, onClick = { assigning = n }) { Text("Atribuir") }
                    }
                }
            }
        }
    }
}

private fun ago(ms: Long): String {
    val s = (System.currentTimeMillis() - ms) / 1000
    return when { s < 60 -> "agora"; s < 3600 -> "${s / 60} min"; s < 86400 -> "${s / 3600} h"; else -> "${s / 86400} d" }
}

/** Read-only view of Agents/Channel: devices, agents, locks and the latest messages. */
@Composable
fun ChannelPane(call: suspend (method: String, path: String, body: String?) -> String) {
    var reload by remember { mutableIntStateOf(0) }
    var data by remember { mutableStateOf<ChannelData?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(reload) {
        loading = true; error = null
        runCatching { OrchPlanning.parseChannel(call("GET", "/orchestrator/channel", null)) }
            .onSuccess { r -> when (r) { is ChannelResult.Ok -> data = r.data; is ChannelResult.Failed -> error = r.message } }
            .onFailure { error = it.message ?: "Falha ao ler o canal" }
        loading = false
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        error?.let { item { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) } }
        item { OutlinedButton(enabled = !loading, onClick = { reload++ }) { Text(if (loading) "Carregando…" else "Atualizar") } }
        val d = data
        if (d == null) { if (loading) item { Text("Lendo o canal…", color = MaterialTheme.colorScheme.onSurfaceVariant) }; return@LazyColumn }
        item { Text("Máquinas", style = MaterialTheme.typography.titleSmall) }
        if (d.devices.isEmpty()) item { Text("Nenhuma máquina publicou o board ainda.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        items(d.devices, key = { "dev:" + it.device }) { Text("${if (it.online) "●" else "○"} ${it.device} · ${if (it.online) "online" else "offline"} (${ago(it.updatedAt)})", style = MaterialTheme.typography.bodySmall) }
        item { Text("Agentes (${d.agents.size})", style = MaterialTheme.typography.titleSmall) }
        items(d.agents, key = { "ag:" + it.device + it.run }) { a ->
            Text("${a.title} · ${a.status}" + (if (a.doing.isNotBlank()) " · ${a.doing}" else "") + " · ${a.device}", style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        if (d.locks.isNotEmpty()) {
            item { Text("Arquivos em uso", style = MaterialTheme.typography.titleSmall) }
            items(d.locks, key = { "lk:" + it.device + it.resource }) { Text("${it.resource} — ${it.ownerTitle}" + (if (it.reason.isNotBlank()) " (${it.reason})" else ""), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
        item { Text("Mensagens", style = MaterialTheme.typography.titleSmall) }
        if (d.messages.isEmpty()) item { Text("Nenhuma mensagem no canal.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        items(d.messages.asReversed(), key = { "msg:" + it.id }) { m ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(10.dp)) {
                    Text("${m.from} → ${m.to} · ${ago(m.at)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(m.text, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

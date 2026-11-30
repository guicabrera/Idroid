package com.idroid.app.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import com.idroid.app.IdroidApplication
import com.idroid.app.data.ExecRequest
import com.idroid.app.data.PairingConfig
import com.idroid.app.data.PeerDevice
import kotlinx.coroutines.launch

/** A TCP port something listens on, on the Mac. */
private data class MacPort(val port: Int, val process: String, val localOnly: Boolean)

/** A port the Mac currently publishes on the tailnet with `tailscale serve`. */
private data class ServedPort(val url: String, val target: String)

/** Locates the Tailscale CLI on the Mac (app, Homebrew or /usr/local). */
private const val TS = "TS=; for p in /Applications/Tailscale.app/Contents/MacOS/Tailscale /opt/homebrew/bin/tailscale /usr/local/bin/tailscale; do " +
    "[ -x \"\$p\" ] && TS=\"\$p\" && break; done; [ -n \"\$TS\" ] || { echo 'ERR Tailscale CLI não encontrado no Mac'; exit 3; }; "

/** Lists listening ports (lsof -F: c=command, n=address) and what's being served, in one call. */
private const val LIST = TS +
    "echo '#PORTS'; /usr/sbin/lsof -nP -iTCP -sTCP:LISTEN -F cn 2>/dev/null; " +
    "echo '#SERVE'; \"\$TS\" serve status 2>/dev/null; echo '#END'"

/**
 * Publishes the port in "$1" over HTTPS on the tailnet (same port number) and
 * prints its URL. Proxies to localhost, so apps bound to 127.0.0.1 work too.
 */
private const val OPEN = TS +
    "P=\"\$1\"; case \"\$P\" in ''|*[!0-9]*) echo 'ERR porta inválida'; exit 2;; esac; " +
    "\"\$TS\" serve --bg --https=\"\$P\" \"http://localhost:\$P\" >/dev/null 2>&1 || { echo 'ERR tailscale serve falhou'; exit 4; }; " +
    "H=\$(\"\$TS\" status --json --peers=false | /usr/bin/grep -o '\"DNSName\": *\"[^\"]*\"' | /usr/bin/head -1 | /usr/bin/sed 's/.*\"\\([^\"]*\\)\"\$/\\1/; s/\\.\$//'); " +
    "echo \"URL https://\$H:\$P\""

/** Just the Mac's tailnet name: for ports already open to the network (no serve needed). */
private const val HOST = TS +
    "H=\$(\"\$TS\" status --json --peers=false | /usr/bin/grep -o '\"DNSName\": *\"[^\"]*\"' | /usr/bin/head -1 | /usr/bin/sed 's/.*\"\\([^\"]*\\)\"\$/\\1/; s/\\.\$//'); " +
    "echo \"HOST \$H\""

private const val STOP = TS +
    "P=\"\$1\"; case \"\$P\" in ''|*[!0-9]*) echo 'ERR porta inválida'; exit 2;; esac; " +
    "\"\$TS\" serve --https=\"\$P\" off >/dev/null 2>&1; echo OK"

private fun parseList(out: String): Pair<List<MacPort>, List<ServedPort>> {
    val ports = sortedMapOf<Int, MacPort>()
    val served = mutableListOf<ServedPort>()
    var section = ""
    var command = ""
    var lastUrl: String? = null
    for (raw in out.lines()) {
        val line = raw.trim()
        when {
            line.startsWith("#") -> section = line
            section == "#PORTS" && line.startsWith("c") -> command = line.drop(1)
            section == "#PORTS" && line.startsWith("n") -> {
                val addr = line.drop(1)
                val port = addr.substringAfterLast(':').toIntOrNull() ?: continue
                val host = addr.substringBeforeLast(':')
                val local = host == "127.0.0.1" || host == "[::1]" || host == "localhost"
                // Same port on several addresses: it's reachable if any of them isn't loopback.
                val prev = ports[port]
                ports[port] = MacPort(port, prev?.process ?: command, (prev?.localOnly ?: true) && local)
            }
            section == "#SERVE" && line.startsWith("https://") -> lastUrl = line.substringBefore(' ')
            section == "#SERVE" && line.contains("proxy ") && lastUrl != null -> {
                served += ServedPort(lastUrl!!, line.substringAfter("proxy ").trim())
                lastUrl = null
            }
        }
    }
    // Hide the Mac's system noise and ports tailscale itself listens on.
    val hidden = setOf("rapportd", "ControlCe", "ControlCenter", "sharingd", "launchd", "mDNSRespo", "tailscale", "Tailscale", "IPNExtens")
    return ports.values.filter { p -> hidden.none { p.process.startsWith(it) } } to served
}

/**
 * "Mac ports": what listens on the Mac right now, published on the tailnet with
 * `tailscale serve` on demand and opened in the phone's browser. Nothing is
 * hard-coded: the list comes from lsof, the host name from tailscale status.
 */
@Composable
fun MacPortsDialog(device: PeerDevice, pairing: PairingConfig, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val api = (context.applicationContext as IdroidApplication).relayApiClient
    val scope = rememberCoroutineScope()
    var ports by remember { mutableStateOf<List<MacPort>?>(null) }
    var served by remember { mutableStateOf<List<ServedPort>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<Int?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var manual by remember { mutableStateOf("") }

    suspend fun run(script: String, input: String? = null): String {
        val out = StringBuilder()
        val result = api.execCommand(pairing, device.id, ExecRequest(command = script, input = input)) { out.append(it) }
        val text = out.toString()
        text.lines().firstOrNull { it.startsWith("ERR ") }?.let { throw IllegalStateException(it.removePrefix("ERR ")) }
        if (result.exit != 0) throw IllegalStateException(text.trim().ifEmpty { "O Mac respondeu com erro ${result.exit}" })
        return text
    }

    LaunchedEffect(reload) {
        error = null
        runCatching { parseList(run(LIST)) }
            .onSuccess { (p, s) -> ports = p; served = s }
            .onFailure { error = it.message; ports = ports ?: emptyList() }
    }

    /**
     * localhost-only → `tailscale serve` (HTTPS, same port number). Already open to
     * the network → straight http://mac:port: serving the same port there would
     * lose to the app's own listener.
     */
    fun open(port: Int) {
        busy = port
        error = null
        val direct = ports?.firstOrNull { it.port == port }?.localOnly == false
        scope.launch {
            runCatching { run(if (direct) HOST else OPEN, port.toString()) }
                .onSuccess { out ->
                    val url = if (direct) {
                        out.lines().firstOrNull { it.startsWith("HOST ") }?.removePrefix("HOST ")?.trim()
                            ?.takeIf { it.isNotEmpty() }?.let { "http://$it:$port" }
                    } else out.lines().firstOrNull { it.startsWith("URL ") }?.removePrefix("URL ")?.trim()
                    if (url == null || url.contains("://:")) error = "Não consegui o endereço do Mac no Tailscale"
                    else context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    reload++
                }
                .onFailure { error = it.message }
            busy = null
        }
    }

    fun stop(url: String) {
        val port = url.substringAfterLast(':').trimEnd('/').toIntOrNull() ?: return
        busy = port
        scope.launch {
            runCatching { run(STOP, port.toString()) }.onFailure { error = it.message }
            busy = null
            reload++
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Portas do ${device.name}", Modifier.weight(1f))
                IconButton(onClick = { reload++ }) { Icon(Icons.Filled.Refresh, "Atualizar") }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Toque numa porta para abri-la no navegador do celular, pelo Tailscale. Portas \"só localhost\" são publicadas em HTTPS só enquanto você quiser (pare em \"Abertas no celular\").",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                val list = ports
                if (list == null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text("Lendo as portas do Mac…")
                    }
                } else {
                    LazyColumn(Modifier.heightIn(max = 380.dp)) {
                        if (served.isNotEmpty()) {
                            item { Text("Abertas no celular", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(vertical = 4.dp)) }
                            items(served, key = { "s" + it.url }) { s ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(s.url.removePrefix("https://"), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                                        Text("→ ${s.target}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    IconButton(onClick = {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(s.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                    }) { Icon(Icons.AutoMirrored.Filled.OpenInNew, "Abrir") }
                                    IconButton(onClick = { stop(s.url) }, enabled = busy == null) { Icon(Icons.Filled.Stop, "Parar de publicar") }
                                }
                            }
                            item { HorizontalDivider(Modifier.padding(vertical = 6.dp)) }
                        }
                        item { Text("Escutando no Mac", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(vertical = 4.dp)) }
                        if (list.isEmpty()) item { Text("Nada escutando agora.", style = MaterialTheme.typography.bodySmall) }
                        items(list, key = { "p" + it.port }) { p ->
                            TextButton(onClick = { open(p.port) }, enabled = busy == null, modifier = Modifier.fillMaxWidth()) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text(":${p.port}", fontFamily = FontFamily.Monospace, modifier = Modifier.weight(0.35f))
                                    Text(p.process + if (p.localOnly) " · só localhost" else "", modifier = Modifier.weight(0.65f),
                                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                                    if (busy == p.port) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                                }
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(
                            value = manual, onValueChange = { v -> manual = v.filter(Char::isDigit).take(5) },
                            label = { Text("Outra porta") }, singleLine = true, modifier = Modifier.weight(1f),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        )
                        TextButton(onClick = { manual.toIntOrNull()?.takeIf { it in 1..65535 }?.let(::open) }, enabled = busy == null && manual.isNotEmpty()) { Text("Abrir") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fechar") } },
    )
}

package com.idroid.app.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.idroid.app.IdroidApplication
import com.idroid.app.data.CommandCatalog
import com.idroid.app.data.PairingConfig
import com.idroid.app.data.PeerDevice
import kotlinx.coroutines.launch

/** What a tab shows next to its title: working, or something waiting for you. */
enum class TabStatus { NONE, BUSY, ATTENTION }

private sealed class TermTab(val id: Int, title: String) {
    /** Renamable (long press on the tab). */
    var title by mutableStateOf(title)
    /** Live status the screen reports. */
    var status by mutableStateOf(TabStatus.NONE)
    /** Something finished or changed while the tab was hidden; cleared when it's shown. */
    var unread by mutableStateOf(false)
    class Shell(id: Int, title: String) : TermTab(id, title)
    class Ssh(id: Int, title: String, val catalog: CommandCatalog) : TermTab(id, title)
    class VsCode(id: Int, title: String) : TermTab(id, title)
    class Copilot(id: Int, title: String, val startNew: Boolean, val session: String? = null) : TermTab(id, title)
    class Agents(id: Int, title: String) : TermTab(id, title)
}

/**
 * Several terminals on one Mac at once: relay terminals (with Commands, AI
 * and Copilot) and interactive SSH shells, each in its own tab. Every tab
 * stays composed while hidden, so commands keep running and SSH sessions stay
 * connected; hidden tabs sit transparent under the visible one.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TerminalTabs(
    device: PeerDevice,
    pairing: PairingConfig,
    onBack: () -> Unit,
    onHome: () -> Unit = onBack,
    visible: Boolean = true,
) {
    val app = LocalContext.current.applicationContext as IdroidApplication
    val scope = rememberCoroutineScope()
    var nextId by remember { mutableIntStateOf(2) }
    var shells by remember { mutableIntStateOf(1) }
    var sshes by remember { mutableIntStateOf(0) }
    val tabs = remember { mutableStateListOf<TermTab>(TermTab.Shell(1, "Terminal 1")) }
    var selected by remember { mutableIntStateOf(1) }
    var addMenu by remember { mutableStateOf(false) }
    // Full screen: no tab row, no title bars, no system bars — just the terminal/VS Code.
    var fullscreen by remember { mutableStateOf(false) }
    val view = LocalView.current
    DisposableEffect(fullscreen) {
        val window = (view.context as? Activity)?.window
        val bars = window?.let { WindowCompat.getInsetsController(it, view) }
        if (fullscreen) {
            // Bars come back over the content with a swipe from the edge, then hide again.
            bars?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars?.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            bars?.show(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { bars?.show(WindowInsetsCompat.Type.systemBars()) }
    }

    fun addShell() {
        shells++
        tabs += TermTab.Shell(nextId, "Terminal $shells").also { selected = it.id }
        nextId++
    }

    fun addSsh(catalog: CommandCatalog) {
        sshes++
        tabs += TermTab.Ssh(nextId, "SSH $sshes", catalog).also { selected = it.id }
        nextId++
    }

    var copilots by remember { mutableIntStateOf(0) }

    /** The first Copilot tab shows the Mac's open chat; later ones start a new chat. */
    fun addCopilot() {
        copilots++
        tabs += TermTab.Copilot(nextId, "Copilot $copilots", startNew = tabs.any { it is TermTab.Copilot })
            .also { selected = it.id }
        nextId++
    }

    var portsOpen by remember { mutableStateOf(false) }
    if (portsOpen) MacPortsDialog(device, pairing, onDismiss = { portsOpen = false })

    fun addAgents() {
        tabs.firstOrNull { it is TermTab.Agents }?.let { selected = it.id; return }
        tabs += TermTab.Agents(nextId, "Agentes").also { selected = it.id }
        nextId++
    }

    /** Opens an orchestrated chat (by bridge session id) in its own Copilot tab, or focuses it. */
    fun openAgentChat(session: String, title: String) {
        tabs.firstOrNull { it is TermTab.Copilot && it.session == session }?.let { selected = it.id; return }
        tabs += TermTab.Copilot(nextId, title, startNew = false, session = session).also { selected = it.id }
        nextId++
    }

    fun addVsCode() {
        tabs += TermTab.VsCode(nextId, "VS Code").also { selected = it.id }
        nextId++
    }

    var renaming by remember { mutableStateOf<TermTab?>(null) }
    renaming?.let { tab ->
        var text by remember(tab.id) { mutableStateOf(tab.title) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Renomear aba") },
            text = { OutlinedTextField(text, { text = it }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = { text.trim().takeIf { it.isNotEmpty() }?.let { tab.title = it }; renaming = null }) { Text("Salvar") }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Cancelar") } },
        )
    }

    /** A screen reports its status; finishing work while hidden leaves the tab marked. */
    fun report(tab: TermTab, status: TabStatus) {
        if (tab.id != selected || !visible) {
            if (status == TabStatus.ATTENTION || (tab.status == TabStatus.BUSY && status == TabStatus.NONE)) tab.unread = true
        }
        tab.status = status
    }

    /** Hidden content changed (e.g. VS Code's title): mark it to look at later. */
    fun changed(tab: TermTab) {
        if (tab.id != selected || !visible) tab.unread = true
    }

    LaunchedEffect(selected, visible) {
        if (visible) tabs.firstOrNull { it.id == selected }?.unread = false
    }

    fun close(tab: TermTab) {
        val index = tabs.indexOf(tab)
        tabs.remove(tab)
        if (tabs.isEmpty()) { onBack(); return }
        if (selected == tab.id) selected = tabs[(index - 1).coerceAtLeast(0)].id
    }

    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
        if (!fullscreen) Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
            Row(Modifier.fillMaxWidth().statusBarsPadding(), verticalAlignment = Alignment.CenterVertically) {
                // Home keeps every tab alive in the background; opening the same Mac again returns here.
                IconButton(onClick = onHome) { Icon(Icons.Filled.Home, "Início") }
                val selectedIndex = tabs.indexOfFirst { it.id == selected }.coerceAtLeast(0)
                ScrollableTabRow(
                    selectedTabIndex = selectedIndex,
                    modifier = Modifier.weight(1f),
                    edgePadding = 4.dp,
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    // The default indicator reads tabPositions[selectedIndex] before a just-added
                    // tab has been measured (IndexOutOfBounds): skip that one frame instead.
                    indicator = { positions ->
                        positions.getOrNull(selectedIndex)?.let {
                            TabRowDefaults.SecondaryIndicator(Modifier.tabIndicatorOffset(it))
                        }
                    },
                ) {
                    tabs.forEach { tab ->
                        Tab(
                            selected = tab.id == selected,
                            onClick = { selected = tab.id },
                            text = {
                                Row(
                                    Modifier.combinedClickable(
                                        onClick = { selected = tab.id },
                                        onLongClick = { renaming = tab },
                                    ),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        when (tab) {
                                            is TermTab.Ssh -> Icons.Filled.Computer
                                            is TermTab.VsCode -> Icons.Filled.Code
                                            is TermTab.Copilot -> Icons.AutoMirrored.Outlined.Chat
                                            is TermTab.Agents -> Icons.Outlined.AccountTree
                                            else -> Icons.Filled.Terminal
                                        },
                                        null, Modifier.size(16.dp),
                                    )
                                    Text(" ${tab.title}", fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 120.dp))
                                    TabStatusMark(tab.status, tab.unread)
                                    IconButton(onClick = { close(tab) }, modifier = Modifier.size(48.dp)) {
                                        Icon(Icons.Filled.Close, "Close ${tab.title}", Modifier.size(14.dp))
                                    }
                                }
                            },
                        )
                    }
                }
                IconButton(onClick = { fullscreen = true }) { Icon(Icons.Filled.Fullscreen, "Full screen") }
                Box {
                    IconButton(onClick = { addMenu = true }) { Icon(Icons.Filled.Add, "New tab") }
                    DropdownMenu(expanded = addMenu, onDismissRequest = { addMenu = false }) {
                        DropdownMenuItem(
                            text = { Text("New terminal") },
                            leadingIcon = { Icon(Icons.Filled.Terminal, null) },
                            onClick = { addMenu = false; addShell() },
                        )
                        DropdownMenuItem(
                            text = { Text("Copilot") },
                            leadingIcon = { Icon(Icons.AutoMirrored.Outlined.Chat, null) },
                            onClick = { addMenu = false; addCopilot() },
                        )
                        DropdownMenuItem(
                            text = { Text("Agentes (floors)") },
                            leadingIcon = { Icon(Icons.Outlined.AccountTree, null) },
                            onClick = { addMenu = false; addAgents() },
                        )
                        DropdownMenuItem(
                            text = { Text("VS Code") },
                            leadingIcon = { Icon(Icons.Filled.Code, null) },
                            onClick = { addMenu = false; addVsCode() },
                        )
                        DropdownMenuItem(
                            text = { Text("Portas do Mac") },
                            leadingIcon = { Icon(Icons.Filled.Lan, null) },
                            onClick = { addMenu = false; portsOpen = true },
                        )
                        DropdownMenuItem(
                            text = { Text("New SSH session") },
                            leadingIcon = { Icon(Icons.Filled.Computer, null) },
                            onClick = {
                                addMenu = false
                                scope.launch {
                                    runCatching { app.relayApiClient.commandCatalog(pairing, device.id) }
                                        .onSuccess(::addSsh)
                                }
                            },
                        )
                    }
                }
            }
        }
        // The tab row already took the status bar: screens below must not pad for it again.
        Box(Modifier.weight(1f).fillMaxWidth().consumeWindowInsets(WindowInsets.statusBars)) {
            tabs.forEach { tab ->
                key(tab.id) {
                    val active = visible && tab.id == selected
                    // Every tab stays placed full size, stacked: the visible one on top (its
                    // Scaffold surface takes the touches), the others transparent underneath.
                    // 0-size or unplaced tabs drew over the tab row (native views included).
                    Box(Modifier.fillMaxSize().zIndex(if (active) 1f else 0f).graphicsLayer { alpha = if (active) 1f else 0f }) {
                        when (tab) {
                            is TermTab.Shell -> TerminalScreen(
                                device, pairing,
                                onBack = onHome,
                                active = active,
                                onOpenSsh = ::addSsh,
                                chrome = !fullscreen,
                                onOpenCopilot = ::addCopilot,
                                onOutput = { changed(tab) },
                            )
                            is TermTab.Ssh -> SshScreen(device, pairing, tab.catalog, onBack = onHome, active = active, chrome = !fullscreen)
                            is TermTab.Copilot -> CopilotScreen(
                                device, pairing, onBack = onHome, active = active,
                                startNew = tab.startNew, chrome = !fullscreen,
                                onStatus = { report(tab, it) },
                                initialSession = tab.session,
                            )
                            is TermTab.Agents -> AgentsScreen(
                                device, pairing, onBack = onHome, active = active, chrome = !fullscreen,
                                onOpenChat = ::openAgentChat,
                                onStatus = { report(tab, it) },
                            )
                            is TermTab.VsCode -> VsCodeScreen(
                                device, pairing, onBack = onHome, active = active, chrome = !fullscreen,
                                onChange = { changed(tab) },
                            )
                        }
                    }
                }
            }
        }
    }
    if (fullscreen) {
        // Small, translucent way out; Back also leaves full screen first.
        IconButton(
            onClick = { fullscreen = false },
            modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(36.dp)
                .background(Color.Black.copy(alpha = 0.35f), CircleShape),
        ) { Icon(Icons.Filled.FullscreenExit, "Exit full screen", tint = Color.White, modifier = Modifier.size(20.dp)) }
    }
    }
    // Registered after the tabs, so it takes Back before them.
    BackHandler(enabled = visible && fullscreen) { fullscreen = false }
}

/** Spinner while working; a colored dot when something waits (red) or is new (accent). */
@Composable
private fun TabStatusMark(status: TabStatus, unread: Boolean) {
    when {
        status == TabStatus.ATTENTION -> Box(Modifier.padding(start = 6.dp).size(8.dp).background(MaterialTheme.colorScheme.error, CircleShape))
        status == TabStatus.BUSY -> CircularProgressIndicator(Modifier.padding(start = 6.dp).size(10.dp), strokeWidth = 1.5.dp)
        unread -> Box(Modifier.padding(start = 6.dp).size(8.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
    }
}

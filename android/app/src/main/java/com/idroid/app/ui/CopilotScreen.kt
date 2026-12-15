package com.idroid.app.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.content.consume
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.content.hasMediaType
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Description
import androidx.compose.material3.AssistChip
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Checkbox
import androidx.compose.material3.RadioButton
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlinx.serialization.json.add
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.idroid.app.IdroidApplication
import com.idroid.app.data.COPILOT_GLOBAL
import com.idroid.app.data.CopilotMessage
import com.idroid.app.data.CopilotPermission
import com.idroid.app.data.CopilotQuestionRequest
import com.idroid.app.data.CopilotState
import com.idroid.app.data.ExecRequest
import com.idroid.app.data.PairingConfig
import com.idroid.app.data.PeerDevice
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The bridge's JSON answer; anything else (e.g. the Mac has no Idroid Bridge) becomes a readable error. */
private fun String.jsonLine(): String =
    lines().lastOrNull { it.startsWith("{") }
        ?: throw IllegalStateException(trim().take(300).ifEmpty { "No answer from the Idroid Bridge plugin in Obsidian on the Mac" })

/**
 * A screenshot as the bridge takes it: JPEG, longest side ≤ 1568 px (what Claude
 * reads without downscaling), small enough for the command tunnel, which passes
 * the body as an argument (macOS caps arguments at ~1 MB in total).
 */
private class Shot(val uri: Uri, val preview: Bitmap, val base64: String)

private const val MAX_SHOT_SIDE = 1568
private const val MAX_SHOTS_BASE64 = 700_000
private const val MAX_SHOTS = 3

private fun loadShot(context: android.content.Context, uri: Uri, budget: Int): Shot? {
    val resolver = context.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    // Bounds-only decoding always returns null: check the size it filled in instead.
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SHOT_SIDE) sample *= 2
    val raw = resolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
    } ?: return null
    val scale = MAX_SHOT_SIDE.toFloat() / maxOf(raw.width, raw.height)
    val bmp = if (scale < 1f) Bitmap.createScaledBitmap(raw, (raw.width * scale).toInt(), (raw.height * scale).toInt(), true) else raw
    var quality = 85
    while (true) {
        val out = java.io.ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)
        val b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        if (b64.length <= budget || quality <= 35) {
            if (b64.length > budget) return null
            val thumbScale = 160f / maxOf(bmp.width, bmp.height)
            val thumb = Bitmap.createScaledBitmap(bmp, (bmp.width * thumbScale).toInt().coerceAtLeast(1), (bmp.height * thumbScale).toInt().coerceAtLeast(1), true)
            return Shot(uri, thumb, b64)
        }
        quality -= 15
    }
}

/** A file to attach (PDF, doc, anything): uploaded to the vault when the message is sent. */
private class PickedFile(val uri: Uri, val name: String, val size: Long)

/** Reads up to [max] bytes (fewer only at the end of the stream). */
private fun java.io.InputStream.readChunk(max: Int): ByteArray {
    val out = ByteArray(max)
    var n = 0
    while (n < max) {
        val r = read(out, n, max - n)
        if (r < 0) break
        n += r
    }
    return if (n == max) out else out.copyOf(n)
}

private const val MAX_FILES = 5
private const val MAX_FILE_BYTES = 50L * 1024 * 1024
/** Raw bytes per /upload call: ~600 KB of base64, under the ~1 MB argument cap. */
private const val UPLOAD_CHUNK = 450 * 1024

private fun describeFile(context: android.content.Context, uri: Uri): PickedFile {
    var name = uri.lastPathSegment?.substringAfterLast('/') ?: "file"
    var size = -1L
    context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE), null, null, null)?.use { c ->
        if (c.moveToFirst()) {
            c.getString(0)?.let { name = it }
            if (!c.isNull(1)) size = c.getLong(1)
        }
    }
    return PickedFile(uri, name, size)
}

/** Ids from the bridge go on a command line only if they look like ids. */
private val BRIDGE_ID = Regex("^[A-Za-z0-9_-]{1,80}$")

/** The helper the Idroid Bridge plugin writes on the Mac: copilot <METHOD> <PATH> [JSON body as $1]. */
internal const val HELPER = "\"\$HOME/.idroid/copilot\""

/**
 * Obsidian Copilot's agent chat on the phone (ADR-0006): the same live
 * conversations as the Copilot sidebar on the Mac, with its tools, permission
 * prompts and saved history. Talks to the Idroid Bridge plugin through the
 * command tunnel; long-polls so replies show up as they are written.
 */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun CopilotScreen(
    device: PeerDevice,
    pairing: PairingConfig,
    onBack: () -> Unit,
    active: Boolean = true,
    startNew: Boolean = false,
    chrome: Boolean = true,
    onStatus: (TabStatus) -> Unit = {},
    initialSession: String? = null,
) {
    BackHandler(enabled = active, onBack = onBack)
    val app = LocalContext.current.applicationContext as IdroidApplication
    val api = app.relayApiClient
    val scope = rememberCoroutineScope()
    val json = remember { Json { ignoreUnknownKeys = true } }

    var state by remember { mutableStateOf<CopilotState?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var sessionId by remember { mutableStateOf(initialSession) }
    var lastChat by remember { mutableStateOf<com.idroid.app.data.CopilotChat?>(null) }
    // Composing a new chat: show no conversation until the first message creates one
    // (otherwise the Mac's open chat would be adopted).
    var newChat by remember { mutableStateOf(startNew) }
    val inputState = androidx.compose.foundation.text.input.rememberTextFieldState()
    val shots = remember { mutableStateListOf<Shot>() }
    val files = remember { mutableStateListOf<PickedFile>() }
    var loadingShots by remember { mutableStateOf(false) }
    val context = LocalContext.current
    fun addShots(uris: List<Uri>) {
        if (uris.isEmpty()) return
        loadingShots = true
        scope.launch {
            for (uri in uris) {
                if (shots.size >= MAX_SHOTS) { error = "Up to $MAX_SHOTS images per message"; break }
                val budget = MAX_SHOTS_BASE64 - shots.sumOf { it.base64.length }
                val result = withContext(Dispatchers.IO) { runCatching { loadShot(context, uri, budget) } }
                val shot = result.getOrNull()
                if (shot != null) { shots += shot; continue }
                // Couldn't shrink it into an inline image (format, size, budget):
                // send the original as a file instead; the agent reads it from the vault.
                android.util.Log.w("CopilotScreen", "inline image failed for $uri", result.exceptionOrNull())
                val f = runCatching { describeFile(context, uri) }.getOrNull()
                if (f == null || files.size >= MAX_FILES) {
                    error = "Couldn't attach that image: " + (result.exceptionOrNull()?.message ?: "unreadable")
                    break
                }
                val type = context.contentResolver.getType(uri) ?: "image/png"
                files += if (f.name.contains('.')) f else PickedFile(f.uri, "image.${type.substringAfter('/')}", f.size)
            }
            loadingShots = false
        }
    }
    val pickShots = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_SHOTS)) { addShots(it) }
    /**
     * Images pasted in the message box (keyboard clipboard, long-press → Paste):
     * copied right away, since the keyboard's read grant can end with the callback.
     */
    fun pastedImages(uris: List<Uri>) = addShots(uris.mapNotNull { uri ->
        runCatching {
            val f = java.io.File(context.cacheDir, "pasted-${System.nanoTime()}")
            context.contentResolver.openInputStream(uri)!!.use { s -> f.outputStream().use { s.copyTo(it) } }
            Uri.fromFile(f)
        }.getOrNull()
    })
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        for (uri in uris) {
            if (files.size >= MAX_FILES) { error = "Up to $MAX_FILES files per message"; break }
            val f = runCatching { describeFile(context, uri) }.getOrNull()
            if (f == null) { error = "Couldn't read that file"; continue }
            if (f.size > MAX_FILE_BYTES) { error = "${f.name} is over 50 MB"; continue }
            files += f
        }
    }
    var uploadStatus by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    var history by remember { mutableStateOf<List<com.idroid.app.data.CopilotSavedChat>?>(null) }
    var showHistory by remember { mutableStateOf(false) }
    var resuming by remember { mutableStateOf(false) }
    // Project picked on the phone (null until the first answer: then the Mac's project).
    var project by remember { mutableStateOf<String?>(null) }
    var projectMenuOpen by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    /** Runs the helper; [body] travels as "$1", never spliced into the command. */
    suspend fun call(method: String, path: String, body: String? = null): String {
        val out = StringBuilder()
        val command = "$HELPER $method '$path'" + if (body != null) " \"\$1\"" else ""
        val result = api.execCommand(pairing, device.id, ExecRequest(command = command, input = body)) { out.append(it) }
        if (result.exit != 0) throw IllegalStateException(out.toString().trim().ifEmpty { "bridge exited with ${result.exit}" })
        return out.toString().trim()
    }

    suspend fun post(path: String, vararg fields: Pair<String, String?>): String =
        call("POST", path, buildJsonObject { fields.forEach { (k, v) -> if (v != null) put(k, v) } }.toString())

    // Long-poll loop: each answer comes as soon as the chat changes (or after 25 s).
    LaunchedEffect(sessionId, reload) {
        var since = -1
        while (true) {
            val sid = sessionId?.takeIf { BRIDGE_ID.matches(it) }
            val path = "/state?since=$since&wait=" + (if (since < 0) 0 else 25) +
                (sid?.let { "&session=$it" } ?: if (newChat) "&session=new" else "")
            runCatching { json.decodeFromString<CopilotState>(call("GET", path).jsonLine()) }
                .onSuccess { s ->
                    error = null
                    state = s
                    s.session?.let { lastChat = it }
                    since = s.version
                    if (project == null) project = s.project
                    if (sessionId == null && !newChat) sessionId = s.session?.id
                }
                .onFailure {
                    error = it.message
                    delay(3_000)
                }
        }
    }

    // Closing the tab closes the chats it used on the Mac. The bridge only closes
    // ones the phone created, once their turn is over, and never the Mac's open chat.
    val used = remember { mutableSetOf<String>() }
    LaunchedEffect(sessionId) { sessionId?.takeIf { BRIDGE_ID.matches(it) }?.let { used += it } }
    DisposableEffect(Unit) {
        onDispose {
            if (used.isNotEmpty()) app.appScope.launch {
                for (id in used.toList()) runCatching { post("/close", "session" to id) }
            }
        }
    }

    // Keep the last transcript when the Mac stops serving the chat (hibernated,
    // closed or Obsidian reloading), instead of blanking the screen.
    val missing = state != null && state?.session == null && sessionId != null && lastChat?.id == sessionId
    val chat = state?.session ?: if (missing) lastChat else null
    LaunchedEffect(chat?.messages?.size, chat?.messages?.lastOrNull()?.text?.length, chat?.permissions?.size, chat?.questions?.size) {
        val count = (chat?.messages?.size ?: 0) + (chat?.permissions?.size ?: 0) + (chat?.questions?.size ?: 0)
        if (count > 0) listState.animateScrollToItem(count - 1)
    }
    val busy = chat?.status == "running" || chat?.status == "awaiting_permission" || chat?.status == "starting"
    val tabStatus = when {
        !chat?.permissions.isNullOrEmpty() || !chat?.questions.isNullOrEmpty() || chat?.status == "awaiting_permission" -> TabStatus.ATTENTION
        busy -> TabStatus.BUSY
        else -> TabStatus.NONE
    }
    LaunchedEffect(tabStatus) { onStatus(tabStatus) }

    fun send() {
        val text = inputState.text.toString().trim()
        if ((text.isEmpty() && shots.isEmpty() && files.isEmpty()) || sending || loadingShots) return
        val attached = shots.toList()
        val pickedFiles = files.toList()
        inputState.edit { replace(0, length, "") }
        shots.clear()
        files.clear()
        sending = true
        scope.launch {
            // Files first: each goes to the vault in chunks, then rides along as context.
            val uploaded = mutableListOf<String>()
            val failure = runCatching {
                for ((n, f) in pickedFiles.withIndex()) {
                    val id = java.util.UUID.randomUUID().toString().replace("-", "")
                    val stream = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(f.uri) }
                        ?: throw IllegalStateException("Couldn't open ${f.name}")
                    stream.use { s ->
                        val buf = ByteArray(UPLOAD_CHUNK)
                        var index = 0
                        var sent = 0L
                        var pending = withContext(Dispatchers.IO) { s.readChunk(buf.size) }
                        while (true) {
                            val next = if (pending.size < buf.size) ByteArray(0) else withContext(Dispatchers.IO) { s.readChunk(buf.size) }
                            val last = next.isEmpty()
                            sent += pending.size
                            uploadStatus = "Uploading ${f.name} (${n + 1}/${pickedFiles.size})" +
                                if (f.size > 0) " ${(sent * 100 / f.size).coerceAtMost(100)}%" else ""
                            val r = call("POST", "/upload", buildJsonObject {
                                put("upload", id); put("name", f.name); put("index", index); put("last", last)
                                put("data", Base64.encodeToString(pending, Base64.NO_WRAP))
                            }.toString())
                            if (last) {
                                val path = json.decodeFromString<Map<String, kotlinx.serialization.json.JsonElement>>(r.jsonLine())["path"]
                                    ?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
                                    ?: throw IllegalStateException("Upload of ${f.name} failed: ${r.take(200)}")
                                uploaded += path
                                break
                            }
                            pending = next
                            index++
                        }
                    }
                }
            }.exceptionOrNull()
            uploadStatus = null
            if (failure != null) {
                error = failure.message ?: "Upload failed"
                inputState.edit { replace(0, length, text) }; shots.addAll(0, attached); files.addAll(0, pickedFiles)
                sending = false
                return@launch
            }
            val body = buildJsonObject {
                if (uploaded.isNotEmpty()) putJsonArray("files") { uploaded.forEach { add(it) } }
                sessionId?.let { put("session", it) }
                put("text", text)
                project?.let { put("project", it) }
                if (attached.isNotEmpty()) putJsonArray("images") {
                    attached.forEach { add(buildJsonObject { put("mimeType", "image/jpeg"); put("data", it.base64) }) }
                }
            }.toString()
            runCatching { call("POST", "/send", body) }
                .onSuccess { r ->
                    runCatching { json.decodeFromString<Map<String, String>>(r.jsonLine())["session"] }
                        .getOrNull()?.let { newChat = false; if (it != sessionId) sessionId = it else reload++ }
                }
                .onFailure { error = it.message; inputState.edit { replace(0, length, text) }; shots.addAll(0, attached); files.addAll(0, pickedFiles) }
            sending = false
        }
    }

    if (showHistory) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { if (!resuming) showHistory = false },
            title = { Text("Saved Copilot chats") },
            text = {
                val list = history
                when {
                    list == null || resuming -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    list.isEmpty() -> Text("No saved agent chats.")
                    else -> LazyColumn {
                        items(list, key = { it.path }) { c ->
                            androidx.compose.material3.ListItem(
                                modifier = Modifier.clickable {
                                    resuming = true
                                    scope.launch {
                                        runCatching { post("/resume", "path" to c.path) }
                                            .onSuccess { r ->
                                                val answer = runCatching { json.decodeFromString<Map<String, String>>(r.jsonLine()) }.getOrNull()
                                                answer?.get("session")?.let { newChat = false; sessionId = it; reload++ }
                                                    ?: run { error = "Couldn't open that chat: " + (answer?.get("error") ?: r.take(200)) }
                                                showHistory = false
                                            }
                                            .onFailure { error = it.message }
                                        resuming = false
                                    }
                                },
                                headlineContent = { Text(c.title, maxLines = 2) },
                                supportingContent = {
                                    Text(android.text.format.DateUtils.getRelativeTimeSpanString(c.lastUsed).toString(), fontSize = 12.sp)
                                },
                            )
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showHistory = false }, enabled = !resuming) { Text("Close") } },
        )
    }

    Scaffold(
        topBar = {
            if (chrome) TopAppBar(
                title = {
                    Box {
                        Row(Modifier.padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f, fill = false)) {
                                val projectName = when (project) {
                                    null, COPILOT_GLOBAL -> null
                                    else -> state?.projects?.firstOrNull { it.id == project }?.name
                                }
                                Text(
                                    state?.sessions?.firstOrNull { it.id == sessionId }?.title ?: "New chat",
                                    style = MaterialTheme.typography.titleSmall, maxLines = 1,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                )
                                Text(
                                    projectName?.let { "Copilot · $it" } ?: "Copilot",
                                    fontSize = 11.sp, maxLines = 1, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                )
                            }
                            IconButton(onClick = { menuOpen = true }) { Icon(Icons.Filled.ArrowDropDown, "Conversations") }
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text("Saved chats…", color = MaterialTheme.colorScheme.primary) },
                                onClick = {
                                    menuOpen = false
                                    showHistory = true
                                    history = null
                                    scope.launch {
                                        history = runCatching {
                                            json.decodeFromString<com.idroid.app.data.CopilotHistory>(call("GET", "/history" + (project?.takeIf { BRIDGE_ID.matches(it) }?.let { "?project=$it" } ?: "")).jsonLine()).chats
                                        }.getOrElse { error = it.message; emptyList() }
                                    }
                                },
                            )
                            state?.sessions.orEmpty().filter { project == null || it.project == project }.forEach { s ->
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(s.title, maxLines = 1)
                                            Text(s.status + if (s.active) " · open on the Mac" else "", fontSize = 11.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    },
                                    onClick = { newChat = false; sessionId = s.id; menuOpen = false },
                                )
                            }
                        }
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    Box {
                        IconButton(onClick = { projectMenuOpen = true }) { Icon(Icons.Filled.Folder, "Project") }
                        DropdownMenu(expanded = projectMenuOpen, onDismissRequest = { projectMenuOpen = false }) {
                            val pick = { id: String ->
                                projectMenuOpen = false
                                if (id != project) {
                                    project = id
                                    // A chat belongs to one project: start fresh in the new one.
                                    newChat = true; sessionId = null; state = state?.copy(session = null); reload++
                                }
                            }
                            DropdownMenuItem(
                                text = { Text((if (project == COPILOT_GLOBAL) "✓ " else "") + "No project") },
                                onClick = { pick(COPILOT_GLOBAL) },
                            )
                            state?.projects.orEmpty().forEach { p ->
                                DropdownMenuItem(
                                    text = { Text((if (project == p.id) "✓ " else "") + p.name, maxLines = 1) },
                                    onClick = { pick(p.id) },
                                )
                            }
                        }
                    }
                    IconButton(onClick = { newChat = true; sessionId = null; state = state?.copy(session = null); reload++ }) {
                        Icon(Icons.Filled.Add, "New chat")
                    }
                },
            )
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize().imePadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.fillMaxSize().widthIn(max = 720.dp)) {
            error?.let {
                Text(
                    if (it.contains("isn't running")) "Open Obsidian on ${device.name}: the Idroid Bridge plugin runs inside it." else it,
                    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.errorContainer).padding(12.dp),
                    color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodySmall,
                )
            }
            if (missing) Text(
                "Este chat não está ativo no Mac (hibernado ou fechado). Mostrando a última versão.",
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.secondaryContainer).padding(horizontal = 16.dp, vertical = 6.dp),
                color = MaterialTheme.colorScheme.onSecondaryContainer, style = MaterialTheme.typography.labelMedium,
                maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (state == null && error == null) item {
                    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                }
                if (state != null && chat == null) item {
                    Text("New conversation with Copilot on ${device.name}. It works in your vault with Copilot's tools, like the sidebar on the Mac.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                items(chat?.messages.orEmpty(), key = { it.id }) { MessageBubble(it) }
                items(chat?.permissions.orEmpty(), key = { it.toolCallId }) { p ->
                    PermissionCard(p) { option ->
                        scope.launch {
                            runCatching { post("/permission", "session" to chat?.id, "toolCallId" to p.toolCallId, "optionId" to option) }
                                .onFailure { error = it.message }
                        }
                    }
                }
                items(chat?.questions.orEmpty(), key = { "q-" + it.requestId }) { q ->
                    QuestionCard(q) { answers ->
                        scope.launch {
                            val body = buildJsonObject {
                                put("session", chat?.id)
                                put("requestId", q.requestId)
                                putJsonObject("answers") { answers.forEach { (k, v) -> put(k, v) } }
                            }.toString()
                            runCatching { call("POST", "/answer", body) }.onFailure { error = it.message }
                        }
                    }
                }
                if (busy && chat?.permissions.isNullOrEmpty() && chat?.questions.isNullOrEmpty()) item {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                        Text("Working…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (shots.isNotEmpty() || loadingShots) Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                shots.forEach { shot ->
                    Box {
                        Image(shot.preview.asImageBitmap(), "Attached image", Modifier.size(64.dp).background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop)
                        IconButton(onClick = { shots.remove(shot) }, modifier = Modifier.size(24.dp).align(Alignment.TopEnd).background(MaterialTheme.colorScheme.surface.copy(alpha = 0.8f), RoundedCornerShape(12.dp))) {
                            Icon(Icons.Filled.Close, "Remove image", Modifier.size(14.dp))
                        }
                    }
                }
                if (loadingShots) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            }
            if (files.isNotEmpty()) Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                files.forEach { f ->
                    AssistChip(
                        onClick = { files.remove(f) },
                        label = { Text(f.name, maxLines = 1) },
                        leadingIcon = { Icon(Icons.Filled.Description, null, Modifier.size(16.dp)) },
                        trailingIcon = { Icon(Icons.Filled.Close, "Remove file", Modifier.size(14.dp)) },
                    )
                }
            }
            uploadStatus?.let {
                Text(it, Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = { pickShots.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    enabled = !sending && !loadingShots && shots.size < MAX_SHOTS,
                ) { Icon(Icons.Filled.AddPhotoAlternate, "Attach screenshot") }
                IconButton(
                    onClick = { pickFiles.launch(arrayOf("*/*")) },
                    enabled = !sending && files.size < MAX_FILES,
                ) { Icon(Icons.Filled.AttachFile, "Attach file") }
                // State-based field: the only kind that takes pasted images (contentReceiver).
                val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                androidx.compose.foundation.text.BasicTextField(
                    state = inputState,
                    modifier = Modifier.weight(1f).contentReceiver { content ->
                        if (!content.hasMediaType(androidx.compose.foundation.content.MediaType.Image)) return@contentReceiver content
                        val uris = mutableListOf<Uri>()
                        val rest = content.consume { item -> item.uri?.let { uris += it; true } ?: false }
                        pastedImages(uris)
                        rest
                    },
                    lineLimits = androidx.compose.foundation.text.input.TextFieldLineLimits.MultiLine(maxHeightInLines = 5),
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
                    interactionSource = interaction,
                    decorator = { inner ->
                        androidx.compose.material3.OutlinedTextFieldDefaults.DecorationBox(
                            value = inputState.text.toString(),
                            innerTextField = inner,
                            enabled = true,
                            singleLine = false,
                            visualTransformation = androidx.compose.ui.text.input.VisualTransformation.None,
                            interactionSource = interaction,
                            placeholder = { Text("Message Copilot… (paste images too)") },
                        )
                    },
                )
                if (busy) {
                    IconButton(onClick = { scope.launch { runCatching { post("/cancel", "session" to chat?.id) } } }) {
                        Icon(Icons.Filled.Stop, "Stop")
                    }
                }
                IconButton(onClick = ::send, enabled = (inputState.text.isNotBlank() || shots.isNotEmpty() || files.isNotEmpty()) && !sending && !loadingShots) {
                    if (sending) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Icon(Icons.AutoMirrored.Filled.Send, "Send")
                }
            }
        }
        }
    }
}

@Composable
private fun MessageBubble(m: CopilotMessage) {
    val mine = m.sender == "user"
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
        Column(
            Modifier.widthIn(max = 340.dp)
                .background(
                    when {
                        m.error -> MaterialTheme.colorScheme.errorContainer
                        mine -> MaterialTheme.colorScheme.primaryContainer
                        else -> MaterialTheme.colorScheme.surfaceContainer
                    },
                    RoundedCornerShape(14.dp),
                )
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            m.tools.forEach { t ->
                Text(
                    (if (t.status == "completed") "✓ " else if (t.status == "failed") "✗ " else "… ") + t.title +
                        (if (t.detail.isNotBlank()) " · ${t.detail}" else ""),
                    fontFamily = FontFamily.Monospace, fontSize = 11.sp, maxLines = 2,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (m.images.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                m.images.forEach { b64 ->
                    val bmp = remember(b64) {
                        b64?.let { runCatching { Base64.decode(it, Base64.DEFAULT).let { b -> BitmapFactory.decodeByteArray(b, 0, b.size) } }.getOrNull() }
                    }
                    if (bmp != null) Image(bmp.asImageBitmap(), "Attached image", Modifier.size(120.dp).background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop)
                    else Box(Modifier.size(64.dp).background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.AddPhotoAlternate, "Image")
                    }
                }
            }
            m.files.forEach { path ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(Icons.Filled.AttachFile, null, Modifier.size(14.dp))
                    Text(path.substringAfterLast('/'), style = MaterialTheme.typography.bodySmall, maxLines = 1)
                }
            }
            if (m.text.isNotBlank()) SelectionContainer {
                if (mine) Text(m.text, style = MaterialTheme.typography.bodyMedium) else MarkdownText(m.text)
            }
        }
    }
}

@Composable
private fun PermissionCard(p: CopilotPermission, onChoose: (String) -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer), shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Copilot wants to use ${p.title}", style = MaterialTheme.typography.titleSmall)
            if (p.detail.isNotBlank()) Text(p.detail, fontFamily = FontFamily.Monospace, fontSize = 11.sp, maxLines = 6)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                p.options.forEach { o ->
                    if (o.kind.startsWith("allow")) Button(onClick = { onChoose(o.id) }) { Text(o.name, fontSize = 12.sp) }
                    else OutlinedButton(onClick = { onChoose(o.id) }) { Text(o.name, fontSize = 12.sp) }
                }
            }
            Spacer(Modifier.size(0.dp))
        }
    }
}

/**
 * Copilot's AskUserQuestion, like its card on the Mac: pick an option (or several
 * for multi-select) or write another answer; Submit sends all, Skip dismisses.
 */
@Composable
private fun QuestionCard(q: CopilotQuestionRequest, onAnswer: (Map<String, String>) -> Unit) {
    val picked = remember(q.requestId) { mutableStateMapOf<String, Set<String>>() }
    val other = remember(q.requestId) { mutableStateMapOf<String, String>() }
    var sent by remember(q.requestId) { mutableStateOf(false) }
    fun answer(key: String): String =
        (picked[key].orEmpty().toList() + listOfNotNull(other[key]?.trim()?.takeIf { it.isNotEmpty() })).joinToString(", ")
    val complete = q.questions.all { answer(it.key).isNotEmpty() }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer), shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            q.questions.forEach { question ->
                if (question.header.isNotBlank()) Text(question.header.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(question.question, style = MaterialTheme.typography.titleSmall)
                question.options.forEach { o ->
                    val on = o.label in picked[question.key].orEmpty()
                    val toggle = {
                        val cur = picked[question.key].orEmpty()
                        if (question.multiSelect) picked[question.key] = if (on) cur - o.label else cur + o.label
                        else { picked[question.key] = setOf(o.label); other.remove(question.key) }
                    }
                    Row(Modifier.fillMaxWidth().clickable(enabled = !sent) { toggle() }, verticalAlignment = Alignment.CenterVertically) {
                        if (question.multiSelect) Checkbox(on, { toggle() }, enabled = !sent) else RadioButton(on, { toggle() }, enabled = !sent)
                        Column {
                            Text(o.label, style = MaterialTheme.typography.bodyMedium)
                            if (o.description.isNotBlank()) Text(o.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                OutlinedTextField(
                    value = other[question.key].orEmpty(),
                    onValueChange = {
                        other[question.key] = it
                        if (!question.multiSelect && it.isNotBlank()) picked.remove(question.key)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Other answer…") },
                    enabled = !sent,
                    maxLines = 3,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(onClick = { sent = true; onAnswer(q.questions.associate { it.key to answer(it.key) }) }, enabled = complete && !sent) {
                    if (sent) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp) else Text("Submit")
                }
                OutlinedButton(onClick = { sent = true; onAnswer(emptyMap()) }, enabled = !sent) { Text("Skip") }
            }
        }
    }
}

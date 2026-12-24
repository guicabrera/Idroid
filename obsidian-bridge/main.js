// Idroid Bridge (ADR-0006): exposes Copilot's agent chat to the Idroid phone
// app. A local HTTP server (127.0.0.1 only, bearer token) drives the live
// AgentSessionManager; the phone reaches it through Idroid's command tunnel by
// running ~/.idroid/copilot, which reads the port and token written here.
// Copilot has no public API for this: everything internal is touched in
// copilot() and summarize(), so an update that breaks it breaks only there.
const { Plugin } = require("obsidian");
const http = require("http");
const crypto = require("crypto");
const fs = require("fs");
const os = require("os");
const path = require("path");

const DIR = path.join(os.homedir(), ".idroid");
const INFO = path.join(DIR, "copilot-bridge.json");
const HELPER = path.join(DIR, "copilot");
const MAX_MESSAGES = 80;
/** Copilot's scope id for chats outside any project. */
const GLOBAL = "__global__";
/** tailnet HTTPS port the phone opens VS Code on (tailscale serve → the vscode-pane proxy). */
const VSCODE_TAILNET_PORT = 8445;
/**
 * Settings for the phone's VS Code window only (VS Code web keeps user settings
 * in each browser, so the Obsidian pane on the Mac is untouched). Claude Code's
 * lockEditorGroups sends every file opened next to a Claude tab into another
 * group, which splits a phone screen; the secondary side bar (Chat) halves it.
 * Applied through VS Code Pane's bridge extension, only where unset.
 */
const PHONE_VSCODE_SETTINGS = {
  "claudeCode.lockEditorGroups": false,
  "workbench.secondarySideBar.defaultVisibility": "hidden",
};
const PHONE_VSCODE_COMMANDS = ["workbench.action.joinAllGroups", "workbench.action.closeAuxiliaryBar"];
const TAILSCALE_CLI = ["/usr/local/bin/tailscale", "/opt/homebrew/bin/tailscale", "/Applications/Tailscale.app/Contents/MacOS/Tailscale"];
const MAX_TOOL_TEXT = 400;
/** Chats the phone created are closed this long after their last change (unless open on the Mac). */
const PHONE_CHAT_IDLE_MS = 30 * 60 * 1000;
/** `tailscale serve` for VS Code is turned off this long after the last phone window left. */
const VSCODE_SERVE_IDLE_MS = 10 * 60 * 1000;
const BUSY = new Set(["starting", "running", "streaming", "awaiting_permission"]);

const WATCHDOG = path.join(DIR, "obsidian-watchdog");

// When Obsidian's renderer crashes the info file stays behind with a dead port
// (and pid); the watchdog restarts Obsidian and the call is made once more.
const HELPER_SCRIPT = `#!/bin/zsh
# Calls the Idroid Bridge plugin in Obsidian: copilot <METHOD> <PATH> [JSON body]
info="$HOME/.idroid/copilot-bridge.json"
watchdog="$HOME/.idroid/obsidian-watchdog"
call() {
  port=$(/usr/bin/plutil -extract port raw -o - "$info")
  token=$(/usr/bin/plutil -extract token raw -o - "$info")
  data=()
  [[ -n "$3" ]] && data=(--data-binary "$3")
  /usr/bin/curl -sS --max-time 60 -X "$1" -H "Authorization: Bearer $token" -H "Content-Type: application/json" \\
    "\${data[@]}" "http://127.0.0.1:$port$2"
}
pid=$([[ -r "$info" ]] && /usr/bin/plutil -extract pid raw -o - "$info" 2>/dev/null)
if [[ ! -r "$info" ]] || { [[ -n "$pid" ]] && ! kill -0 "$pid" 2>/dev/null; }; then
  [[ -x "$watchdog" ]] || { print -u2 "Idroid Bridge isn't running: open Obsidian on this Mac."; exit 3; }
  "$watchdog" ensure || exit 3
fi
call "$@"; rc=$?
if (( rc == 7 )) && [[ -x "$watchdog" ]]; then
  "$watchdog" ensure || exit 3
  call "$@"; rc=$?
fi
exit $rc
`;

function libraryInput(body) {
  const value = {};
  if (body.libraryRole !== undefined && body.libraryRole !== null && body.libraryRole !== "") {
    if (typeof body.libraryRole !== "string") return { error: "libraryRole must be a string" };
    value.libraryRole = body.libraryRole;
  }
  if (body.libraryInstructions !== undefined && body.libraryInstructions !== null) {
    if (!Array.isArray(body.libraryInstructions) || body.libraryInstructions.some((n) => typeof n !== "string")) {
      return { error: "libraryInstructions must be an array of strings" };
    }
    if (body.libraryInstructions.length) value.libraryInstructions = body.libraryInstructions;
  }
  return { value };
}

const LIVENESS = ["working", "idle", "waiting", "stalled", "no-session", "not-started"];

// Contrato fixo com o app Android (ADR-0013 do orquestrador): mesmos campos do frontmatter `ask` da run note.
function askWire(ask) {
  if (!ask || typeof ask.id !== "string" || typeof ask.question !== "string") return null;
  const kind = ["approve", "choice", "text"].includes(ask.kind) ? ask.kind : "approve";
  return {
    id: ask.id,
    question: ask.question,
    kind,
    options: Array.isArray(ask.options)
      ? ask.options.filter((o) => o && typeof o.label === "string").map((o) => ({ label: o.label, description: typeof o.description === "string" ? o.description : null }))
      : [],
    allow_edit: ask.allowEdit === true,
    default: typeof ask.defaultValue === "string" ? ask.defaultValue : null,
    asked_at: ask.askedAt || null,
    expires_at: ask.expiresAt || null,
  };
}

module.exports = class IdroidBridge extends Plugin {
  async onload() {
    this.version = 0;
    this.signature = "";
    this.waiters = new Set();
    this.token = crypto.randomBytes(24).toString("hex");
    this.server = http.createServer((req, res) => {
      this.handle(req, res).catch((e) => this.json(res, 500, { error: String((e && e.message) || e) }));
    });
    this.server.listen(0, "127.0.0.1", () => {
      fs.mkdirSync(DIR, { recursive: true, mode: 0o700 });
      // pid: the renderer, so a file left behind by a crash is recognized as stale.
      fs.writeFileSync(INFO, JSON.stringify({ port: this.server.address().port, token: this.token, pid: process.pid }), { mode: 0o600 });
      fs.writeFileSync(HELPER, HELPER_SCRIPT, { mode: 0o755 });
      try {
        const src = path.join(this.app.vault.adapter.getBasePath(), this.manifest.dir, "watchdog.sh");
        fs.writeFileSync(WATCHDOG, fs.readFileSync(src), { mode: 0o755 });
      } catch (_) {}
    });
    // Copilot's own listeners differ per object; a cheap fingerprint of what
    // the phone shows is simpler and catches everything (messages, status,
    // permission prompts, new sessions).
    this.registerInterval(window.setInterval(() => this.watch(), 400));
    this.tuned = new Set();
    this.registerInterval(window.setInterval(() => this.tunePhoneWindows(), 1500));
    // Cleanup: chats the phone started (id → {close, sig, changed}) and the
    // tailnet VS Code endpoint. Serving is assumed on at load (it outlives
    // Obsidian), so it goes off if no phone shows up.
    this.phoneChats = new Map();
    this.vscodeServing = true;
    this.lastPhoneWindow = Date.now();
    this.registerInterval(window.setInterval(() => this.cleanup(), 30000));
  }

  onunload() {
    for (const w of this.waiters) w();
    this.server && this.server.close();
    try {
      if (JSON.parse(fs.readFileSync(INFO, "utf8")).token === this.token) fs.unlinkSync(INFO);
    } catch (_) {}
  }

  copilotPlugin() {
    const all = this.app.plugins.plugins;
    return all["copilot-orchestrator"] || all.copilot;
  }

  // Copilot Orchestrator (ADR-0006 do orquestrador): floors, chats, gates e caixa de entrada no celular.
  orchestrator() {
    const api = this.copilotPlugin()?.api;
    if (!api || !api.listRuns) throw new Error("O Copilot Orchestrator não está ativo no Obsidian");
    return api;
  }

  orchestratorSignature() {
    try {
      const api = this.orchestrator();
      return api.listRuns().map((r) => `${r.path}:${r.status}:${r.live || ""}:${r.updated || ""}:${r.hibernated ? 1 : 0}:${typeof r.contextPct === "number" ? r.contextPct : ""}:${r.sessions || 1}:${r.totalCostUsd || 0}:${r.ask?.id || ""}`).join("|")
        + "#" + api.pendingGates().map((g) => g.id).join(",");
    } catch (_) {
      return "";
    }
  }

  orchestratorState() {
    const api = this.orchestrator();
    const runs = api.listRuns().map((r) => ({
      path: r.path, title: r.title, status: r.status, floor: r.floor, live: r.live || null,
      sessionId: r.live ? r.sessionId : null, updated: r.updated || null, agent: r.agent || null,
      role: r.role || "worker", projectId: r.projectId || null, parent: r.parent || null,
      hibernated: !!r.hibernated, archived: !!r.archived,
      // Contrato fixo com o app Android: estado real da sessão (orquestrador antigo sem os campos → null/[]/0).
      liveness: LIVENESS.includes(r.liveness) ? r.liveness : (r.live ? (["running", "starting", "awaiting_permission"].includes(r.live) ? "working" : "idle") : r.status === "queued" ? "not-started" : "no-session"),
      waitingFor: Array.isArray(r.waitingFor) ? r.waitingFor.map(String) : [],
      pendingInbox: typeof r.pendingInbox === "number" ? r.pendingInbox : 0,
      lastActivityAt: typeof r.lastActivityAt === "string" ? r.lastActivityAt : null,
      // Contrato fixo (C/C2): % de contexto da sessão viva (null se desconhecido) e quantas sessões o run já teve.
      contextPct: typeof r.contextPct === "number" ? r.contextPct : null,
      sessions: typeof r.sessions === "number" && r.sessions > 0 ? r.sessions : 1,
      // ADR-0011 do orquestrador: custo estimado (US$) e orçamento; plugin antigo → 0/null.
      tokensIn: typeof r.tokensIn === "number" ? r.tokensIn : 0,
      tokensOut: typeof r.tokensOut === "number" ? r.tokensOut : 0,
      costUsd: typeof r.costUsd === "number" ? r.costUsd : 0,
      totalCostUsd: typeof r.totalCostUsd === "number" ? r.totalCostUsd : (typeof r.costUsd === "number" ? r.costUsd : 0),
      budgetUsd: typeof r.budgetUsd === "number" && r.budgetUsd > 0 ? r.budgetUsd : null,
      // ADR-0013 do orquestrador: pergunta tipada pendente (orchestrator_ask); plugin antigo → null.
      ask: askWire(r.ask),
    }));
    const penFloors = this.app.vault.getFiles()
      .filter((f) => f.extension === "pen" && f.parent?.path === "Agents/Floors")
      .map((f) => f.basename);
    const floorNames = [...new Set([...runs.map((r) => r.floor), ...penFloors].filter(Boolean))].sort((a, b) => a.localeCompare(b));
    const floors = floorNames.map((name) => {
      const mine = runs.filter((r) => r.floor === name);
      const count = (st) => mine.filter((r) => r.status === st).length;
      return {
        name, paused: !!api.isFloorPaused?.(name), total: mine.length, projectId: api.floorProject?.(name) || null,
        running: count("running"), waiting: mine.filter((r) => r.status === "needs-input" || r.live === "awaiting_permission").length,
        waitingChildren: mine.filter((r) => r.liveness === "waiting" || r.status === "waiting").length,
        stalled: mine.filter((r) => r.liveness === "stalled").length,
        done: count("done"), failed: count("failed"),
      };
    });
    const title = (path) => runs.find((r) => r.path === path)?.title || path.split("/").pop().replace(/\.md$/, "");
    const gates = api.pendingGates().map((g) => ({
      id: g.id, from: g.from, to: g.to, fromTitle: title(g.from), toTitle: title(g.to),
      text: g.text.split("\n").slice(1).join("\n").trim(), createdAt: g.createdAt,
    }));
    let projects = [];
    try { projects = this.projects(this.copilot()); } catch (_) { projects = []; }
    // Quadro de atividade e travas de recursos (orquestrador novo); plugin antigo → [].
    const locks = (api.locks?.() || []).map((l) => ({ resource: l.resource, owner: l.owner, ownerTitle: l.ownerTitle, reason: l.reason, since: l.since, expires: l.expires, auto: !!l.auto }));
    const activity = (api.activity?.() || []).map((a) => ({ run: a.run, title: a.title, doing: a.doing, at: a.at }));
    return { version: this.version, floors, runs, gates, projects, locks, activity };
  }

  // Ligações desenhadas no canvas do Pen (quem fala com quem), uma aresta por sentido.
  async orchestratorLinks(runs) {
    const pen = this.app.plugins.plugins["pen-notes"];
    if (!pen || typeof pen.agentLinksFor !== "function") return [];
    const edges = [];
    for (const r of runs) {
      let links = [];
      try { links = await pen.agentLinksFor(r.path); } catch (_) { links = []; }
      for (const l of links) if (l.outgoing) edges.push({ from: r.path, to: l.peer, filter: l.filter, gate: !!l.gate });
    }
    return edges;
  }

  copilot() {
    const plugin = this.copilotPlugin();
    const manager = plugin && plugin.agentSessionManager;
    if (!manager) throw new Error("Copilot's agent chat isn't running in Obsidian");
    return manager;
  }

  watch() {
    let sig;
    try {
      const m = this.copilot();
      sig = m.getSessions().map((s) => {
        const ui = m.getChatUIState(s.internalId);
        const msgs = ui ? ui.getMessages() : [];
        const last = msgs[msgs.length - 1];
        const lastLen = last ? (last.message || "").length + (last.parts || []).length : 0;
        return [s.internalId, s.getStatus(), s.getLabel && s.getLabel(), msgs.length, lastLen, s.getPendingToolPermissions().length, questions(s).length].join(":");
      }).join("|") + "#" + (m.activeSessionId || "");
    } catch (_) {
      sig = "unavailable";
    }
    sig += "@" + this.orchestratorSignature();
    if (sig !== this.signature) {
      this.signature = sig;
      this.version++;
      for (const w of this.waiters) w();
      this.waiters.clear();
    }
  }

  async handle(req, res) {
    const ok = req.headers.authorization === "Bearer " + this.token;
    if (!ok) return this.json(res, 401, { error: "unauthorized" });
    const url = new URL(req.url, "http://localhost");
    const body = req.method === "POST" ? await this.body(req) : {};
    if (url.pathname.startsWith("/orchestrator/")) return this.handleOrchestrator(req, res, url, body);
    const m = this.copilot();

    if (req.method === "GET" && url.pathname === "/state") {
      // Long-poll: answer as soon as something changes after `since`.
      const since = Number(url.searchParams.get("since") || -1);
      const wait = Math.min(Number(url.searchParams.get("wait") || 0), 50) * 1000;
      if (since >= this.version && wait > 0) {
        await new Promise((resolve) => {
          const done = () => { clearTimeout(t); resolve(); };
          const t = setTimeout(() => { this.waiters.delete(done); resolve(); }, wait);
          this.waiters.add(done);
        });
      }
      return this.json(res, 200, this.state(m, url.searchParams.get("session")));
    }
    if (req.method === "POST" && url.pathname === "/send") {
      const text = String(body.text || "").trim();
      // Screenshots from the phone: the same shape Copilot's own attach button sends.
      const images = (Array.isArray(body.images) ? body.images : [])
        .filter((i) => i && typeof i.data === "string" && /^image\//.test(String(i.mimeType)))
        .map((i) => ({ type: "image", mimeType: i.mimeType, data: i.data }));
      // Files the phone uploaded with /upload: vault paths, attached like the
      // Copilot "+" context button (the agent reads them from the vault).
      const notes = (Array.isArray(body.files) ? body.files : [])
        .map((p) => this.app.vault.getAbstractFileByPath(String(p)))
        .filter((f) => f && f.extension !== undefined);
      if (!text && !images.length && !notes.length) return this.json(res, 400, { error: "empty message" });
      let id = body.session;
      if (!id) {
        // A new chat from the phone; Copilot shows it on the Mac too. Existing
        // chats are sent to in place, without switching what the Mac shows.
        // In the project the phone picked ("__global__" = no project), without
        // switching the project the Mac is showing.
        const project = this.projectId(body.project);
        const session = await m.createSession(undefined, project === undefined ? m.activeProjectId : project);
        id = session.internalId;
        this.phoneChats.set(id, { close: false, sig: "", changed: Date.now() });
        if (session.ready) await session.ready;
      }
      let ui = m.getChatUIState(id);
      if (!ui && id) {
        // The chat is hibernated/closed on the Mac: wake the run behind it and send there.
        try {
          const run = this.orchestrator().listRuns().find((r) => r.sessionId === id);
          if (run) {
            const woken = await this.orchestrator().reopen(run.path);
            if (woken) { id = woken; ui = m.getChatUIState(id); }
          }
        } catch (e) { /* falls through to the 404 below */ }
      }
      if (!ui) return this.json(res, 404, { error: "Este chat não está mais aberto no Mac e não consegui reabri-lo. Abra-o pela aba Agentes." });
      ui.sendMessage(text || "(see the attached files)", { notes, urls: [], webTabs: [] }, images.length ? images : undefined);
      this.watch();
      return this.json(res, 200, { session: id });
    }
    if (req.method === "POST" && url.pathname === "/upload") {
      // A file from the phone, in base64 chunks (the command tunnel passes the
      // body as an argument, ~1 MB max): {upload, name, index, data, last}.
      // Saved under copilot/phone-uploads/<date>/; the last chunk returns its path.
      const upload = String(body.upload || "");
      if (!/^[A-Za-z0-9_-]{8,64}$/.test(upload)) return this.json(res, 400, { error: "bad upload id" });
      const tmp = path.join(os.tmpdir(), "idroid-upload-" + upload);
      const index = Number(body.index) || 0;
      const chunk = Buffer.from(String(body.data || ""), "base64");
      if (index === 0) fs.writeFileSync(tmp, chunk); else fs.appendFileSync(tmp, chunk);
      if (!body.last) return this.json(res, 200, { received: index });
      const safe = String(body.name || "file").replace(/[\\/:*?"<>|#^[\]]/g, "_").replace(/^\.+/, "").slice(-120) || "file";
      const day = new Date().toISOString().slice(0, 10);
      const dir = `copilot/phone-uploads/${day}`;
      if (!this.app.vault.getAbstractFileByPath(dir)) await this.app.vault.createFolder(dir).catch(() => {});
      let target = `${dir}/${safe}`;
      for (let n = 2; this.app.vault.getAbstractFileByPath(target); n++) {
        const dot = safe.lastIndexOf(".");
        target = `${dir}/${dot > 0 ? safe.slice(0, dot) : safe} ${n}${dot > 0 ? safe.slice(dot) : ""}`;
      }
      const bytes = fs.readFileSync(tmp);
      fs.rmSync(tmp, { force: true });
      await this.app.vault.createBinary(target, bytes.buffer.slice(bytes.byteOffset, bytes.byteOffset + bytes.byteLength));
      return this.json(res, 200, { path: target, size: bytes.length });
    }
    if (req.method === "POST" && url.pathname === "/permission") {
      const s = m.getSession(body.session);
      if (!s) return this.json(res, 404, { error: "conversation not found" });
      s.resolveToolPermission(body.toolCallId, body.optionId);
      this.watch();
      return this.json(res, 200, {});
    }
    if (req.method === "POST" && url.pathname === "/answer") {
      // AskUserQuestion: answers keyed like Copilot's own card (answerKey ?? question;
      // multi-select joined with ", "). {} = the user dismissed the questions.
      const ui = m.getChatUIState(body.session);
      if (!ui) return this.json(res, 404, { error: "conversation not found" });
      const answers = {};
      for (const [k, v] of Object.entries(body.answers || {})) if (typeof v === "string" && v.trim()) answers[k] = v.trim();
      ui.resolveAskUserQuestion(body.requestId, answers);
      this.watch();
      return this.json(res, 200, {});
    }
    if (req.method === "POST" && url.pathname === "/cancel") {
      const ui = m.getChatUIState(body.session);
      if (ui) await ui.cancel();
      return this.json(res, 200, {});
    }
    if (req.method === "GET" && url.pathname === "/history") {
      return this.json(res, 200, { chats: await this.history(url.searchParams.get("project")) });
    }
    if (req.method === "POST" && url.pathname === "/resume") {
      // Reopens a saved agent chat the way the Copilot Navigator does; Copilot
      // makes it the active chat on the Mac too.
      // The Mac's command runner hands the body over as an argument, which macOS
      // decomposes (NFD): "relações" no longer equals the vault's NFC path.
      const wanted = String(body.path || "").normalize("NFC");
      const chat = (await this.history()).find((c) => c.path.normalize("NFC") === wanted);
      if (!chat) return this.json(res, 404, { error: "saved chat not found" });
      await this.copilotPlugin().loadChatById(chat.path);
      this.watch();
      return this.json(res, 200, { session: m.activeSessionId });
    }
    if (req.method === "POST" && url.pathname === "/vscode") {
      return this.json(res, 200, await this.vscode(body.folder));
    }
    if (req.method === "POST" && url.pathname === "/close") {
      // The phone closed a tab: its chats close once their turn is over.
      const chat = this.phoneChats.get(body.session);
      if (chat) chat.close = true;
      this.cleanup();
      return this.json(res, 200, { closing: !!chat });
    }
    if (req.method === "POST" && url.pathname === "/open") {
      m.setActiveSession(body.session);
      return this.json(res, 200, {});
    }
    return this.json(res, 404, { error: "unknown endpoint" });
  }

  async readChannel() {
    const ad = this.app.vault.adapter;
    const now = Date.now();
    const STALE = 10 * 60000;
    const boards = [];
    if (await ad.exists("Agents/Channel/boards")) {
      const listing = await ad.list("Agents/Channel/boards");
      for (const f of listing.files.filter((x) => x.endsWith(".json"))) {
        try {
          const raw = JSON.parse(await ad.read(f));
          const b = raw && raw.data ? raw.data : raw;
          boards.push({ device: String(b.device || f.split("/").pop().replace(/\.json$/, "")), updatedAt: Number(b.updatedAt) || 0, agents: b.agents || [], tasks: b.tasks || [], locks: b.locks || [] });
        } catch {}
      }
    }
    let messages = [];
    if (await ad.exists("Agents/Channel/messages.jsonl")) {
      const seen = new Set();
      for (const line of (await ad.read("Agents/Channel/messages.jsonl")).split("\n")) {
        if (!line.trim()) continue;
        try {
          const m = JSON.parse(line);
          if (!m.id || seen.has(m.id) || !String(m.text || "").trim()) continue;
          seen.add(m.id);
          messages.push({ id: String(m.id), at: Number(m.at) || 0, device: String(m.device || ""), from: String(m.from || "?"), to: String(m.to || "all"), text: String(m.text).slice(0, 2000) });
        } catch {}
      }
      messages.sort((a, b) => a.at - b.at);
      messages = messages.slice(-100);
    }
    const devices = boards.map((b) => ({ device: b.device, updatedAt: b.updatedAt, online: now - b.updatedAt < STALE }));
    const online = new Map(devices.map((d) => [d.device, d.online]));
    return {
      devices,
      agents: boards.flatMap((b) => b.agents.map((a) => ({ ...a, device: b.device, online: !!online.get(b.device) }))),
      tasks: boards.flatMap((b) => b.tasks.map((t) => ({ ...t, device: b.device }))),
      locks: boards.flatMap((b) => b.locks.map((l) => ({ ...l, device: b.device }))),
      messages,
    };
  }

  async handleOrchestrator(req, res, url, body) {
    let api;
    try { api = this.orchestrator(); } catch (e) { return this.json(res, 503, { error: String(e.message || e) }); }
    const route = req.method + " " + url.pathname;
    try {
      switch (route) {
        case "GET /orchestrator/state": {
          const since = Number(url.searchParams.get("since") || -1);
          const wait = Math.min(Number(url.searchParams.get("wait") || 0), 50) * 1000;
          if (since >= this.version && wait > 0) {
            await new Promise((resolve) => {
              const done = () => { clearTimeout(t); resolve(); };
              const t = setTimeout(() => { this.waiters.delete(done); resolve(); }, wait);
              this.waiters.add(done);
            });
          }
          const state = this.orchestratorState();
          state.links = await this.orchestratorLinks(state.runs);
          return this.json(res, 200, state);
        }
        case "POST /orchestrator/answer": {
          if (typeof api.answerAsk !== "function") return this.json(res, 501, { error: "Atualize o Copilot Orchestrator (sem answerAsk)." });
          const answer = { decision: String(body.decision || "") };
          if (typeof body.value === "string") answer.value = body.value;
          if (typeof body.note === "string" && body.note.trim()) answer.note = body.note.trim();
          try {
            const result = await api.answerAsk(String(body.run), String(body.id), answer);
            return this.json(res, 200, { ok: true, answer: result });
          } catch (e) {
            return this.json(res, 409, { ok: false, error: String(e.message || e) });
          }
        }
        case "GET /orchestrator/digest": {
          if (typeof api.digest !== "function") return this.json(res, 501, { error: "Atualize o Copilot Orchestrator (sem digest)." });
          const since = url.searchParams.get("since");
          return this.json(res, 200, { entries: await api.digest(String(url.searchParams.get("floor") || ""), since || null) });
        }
        case "POST /orchestrator/routine": {
          if (typeof api.setRoutine !== "function") return this.json(res, 501, { error: "Atualize o Copilot Orchestrator (sem rotina)." });
          const every = body.every ? String(body.every) : "";
          const routine = every ? { every, message: String(body.message || "") } : null;
          try { await api.setRoutine(String(body.run), routine); return this.json(res, 200, { ok: true }); }
          catch (e) { return this.json(res, 409, { ok: false, error: String(e.message || e) }); }
        }
        case "GET /orchestrator/floor-repo": {
          if (typeof api.floorRepo !== "function") return this.json(res, 501, { error: "Atualize o Copilot Orchestrator (sem repo do floor)." });
          return this.json(res, 200, { repo: api.floorRepo(String(url.searchParams.get("floor") || "")) });
        }
        case "POST /orchestrator/floor-repo": {
          if (typeof api.setFloorRepo !== "function") return this.json(res, 501, { error: "Atualize o Copilot Orchestrator (sem repo do floor)." });
          const repo = body.path ? { path: String(body.path), worktree: !!body.worktree } : null;
          try { await api.setFloorRepo(String(body.floor), repo); return this.json(res, 200, { ok: true }); }
          catch (e) { return this.json(res, 409, { ok: false, error: String(e.message || e) }); }
        }
        case "POST /orchestrator/gate": {
          const ok = body.approve ? await api.approveGate(String(body.id)) : await api.rejectGate(String(body.id));
          return this.json(res, 200, { ok });
        }
        case "POST /orchestrator/reopen":
          return this.json(res, 200, { session: await api.reopen(String(body.run)) });
        case "POST /orchestrator/move-floor":
          // Orchestrator mais antigo (antes do Cmd+R) só tem setFloorProject.
          await (api.moveFloorToProject || api.setFloorProject)(String(body.floor), body.projectId ? String(body.projectId) : null);
          return this.json(res, 200, {});
        case "GET /orchestrator/config": {
          const floor = url.searchParams.get("floor") || "";
          return this.json(res, 200, {
            settings: api.getSettings ? api.getSettings() : null,
            floorInstructions: api.floorInstructions ? api.floorInstructions(floor) : null,
            canEditFloorInstructions: !!api.setFloorInstructions,
            teammates: (api.listAgents ? api.listAgents() : []).map((t) => ({ slug: t.slug, name: t.name })),
          });
        }
        case "POST /orchestrator/settings":
          if (!api.updateSettings) return this.json(res, 501, { error: "Recarregue o Obsidian do Mac (Cmd+R)." });
          return this.json(res, 200, { settings: await api.updateSettings(body.patch || {}) });
        case "POST /orchestrator/floor-instructions":
          if (!api.setFloorInstructions) return this.json(res, 501, { error: "Recarregue o Obsidian do Mac (Cmd+R) para editar instruções de floor." });
          await api.setFloorInstructions(String(body.floor), String(body.text || ""));
          return this.json(res, 200, {});
        case "POST /orchestrator/floor-rename": {
          if (!api.renameFloor) return this.json(res, 501, { error: "Recarregue o Obsidian do Mac (Cmd+R) para renomear floors." });
          const floor = String(body.floor || "");
          const name = String(body.name || "");
          if (!floor || !name) return this.json(res, 400, { error: "floor e name são obrigatórios." });
          return this.json(res, 200, { error: (await api.renameFloor(floor, name)) || null });
        }
        case "POST /orchestrator/floor-card": {
          if (!api.placeCard) return this.json(res, 501, { error: "Recarregue o Obsidian do Mac (Cmd+R) para pôr cards em floors." });
          const floor = String(body.floor || "");
          const title = String(body.title || "");
          const runPath = String(body.runPath || "");
          if (!floor || !title || !runPath) return this.json(res, 400, { error: "floor, title e runPath são obrigatórios." });
          try {
            return this.json(res, 200, { ok: true, via: await api.placeCard(floor, { title, runPath }) });
          } catch (e) {
            return this.json(res, 409, { error: String(e.message || e) });
          }
        }
        case "POST /orchestrator/floor-goal": {
          if (!api.setFloorGoal) return this.json(res, 501, { error: "Recarregue o Obsidian do Mac (Cmd+R) para editar o objetivo do floor." });
          const floor = String(body.floor || "");
          if (!floor) return this.json(res, 400, { error: "floor é obrigatório." });
          try {
            await api.setFloorGoal(floor, String(body.text || ""));
            return this.json(res, 200, { ok: true });
          } catch (e) {
            return this.json(res, 409, { error: String(e.message || e) });
          }
        }
        case "POST /orchestrator/floor": {
          if (!api.createFloor) return this.json(res, 501, { error: "Recarregue o Obsidian do Mac (Cmd+R) para criar floors." });
          const name = typeof body.name === "string" ? body.name.trim() : "";
          if (!name) return this.json(res, 400, { error: "name is required" });
          const projectId = body.projectId ? String(body.projectId) : null;
          if (projectId) {
            let known = [];
            try { known = this.projects(this.copilot()); } catch (_) { known = []; }
            if (!known.some((p) => p.id === projectId)) return this.json(res, 400, { error: `unknown projectId: ${projectId}` });
          }
          try {
            const floor = await api.createFloor({
              name,
              projectId,
              brief: typeof body.brief === "string" ? body.brief : undefined,
              reuse: body.reuse === true,
            });
            return this.json(res, 200, floor);
          } catch (e) {
            const message = String(e.message || e);
            const status = /already exists/i.test(message) ? 409 : /Pen Notes/i.test(message) ? 503 : /required|invalid/i.test(message) ? 400 : 500;
            return this.json(res, status, { error: message });
          }
        }
        case "POST /orchestrator/role":
          await api.setRole(String(body.run), body.role === "orchestrator" ? "orchestrator" : "worker");
          return this.json(res, 200, {});
        case "POST /orchestrator/pause":
          await api.setFloorPaused(String(body.floor), !!body.paused, { hibernate: !!body.hibernate });
          return this.json(res, 200, {});
        case "POST /orchestrator/hibernate": {
          if (!api.hibernate) return this.json(res, 501, { error: "501: recarregue o Obsidian do Mac (Cmd+R) para hibernar chats." });
          const run = String(body.run || "");
          const blocker = api.hibernateBlocker ? api.hibernateBlocker(run) : null;
          if (blocker) return this.json(res, 409, { error: `Não dá para hibernar: ${blocker}.` });
          try {
            await api.hibernate(run);
          } catch (e) {
            return this.json(res, 409, { error: String(e.message || e) });
          }
          return this.json(res, 200, { ok: true });
        }
        case "GET /orchestrator/channel": {
          try {
            return this.json(res, 200, await this.readChannel());
          } catch (e) {
            return this.json(res, 500, { error: "Falha ao ler o canal: " + String(e.message || e) });
          }
        }
        case "GET /orchestrator/tasks": {
          if (!api.allTasks) return this.json(res, 501, { error: "501: recarregue o Obsidian do Mac (Cmd+R)" });
          return this.json(res, 200, { tasks: api.allTasks() });
        }
        case "GET /orchestrator/planning": {
          if (!api.planning) return this.json(res, 501, { error: "501: recarregue o Obsidian do Mac (Cmd+R)" });
          const notes = api.planning();
          const runs = api.listRuns ? api.listRuns() : [];
          const stem = (v) => {
            const m = /^\[\[([^\]|#]+)/.exec(String(v || "").trim());
            return m ? m[1].split("/").pop().replace(/\.md$/, "") : null;
          };
          const agents = runs
            .filter((r) => !r.archived && !r.internal)
            .map((r) => ({ path: r.path, title: r.title, status: r.status, task: stem(r.task) }));
          return this.json(res, 200, { notes, agents });
        }
        case "POST /orchestrator/assign-task": {
          if (!api.assignTask) return this.json(res, 501, { error: "501: recarregue o Obsidian do Mac (Cmd+R)" });
          const task = String(body.task || "");
          const run = String(body.run || "");
          const priority = body.priority === undefined ? "normal" : body.priority;
          if (!task || !run) return this.json(res, 400, { error: "task e run são obrigatórios." });
          if (!["normal", "high"].includes(priority)) return this.json(res, 400, { error: 'priority deve ser "normal" ou "high".' });
          try {
            return this.json(res, 200, { ok: true, id: String((await api.assignTask(task, run, priority)) || "") });
          } catch (e) {
            return this.json(res, 409, { error: String(e.message || e) });
          }
        }
        case "POST /orchestrator/queue": {
          if (!api.queueTask) return this.json(res, 501, { error: "501: recarregue o Obsidian do Mac (Cmd+R)" });
          const target = String(body.target || "");
          const task = String(body.task || "").trim();
          const priority = body.priority === undefined ? "normal" : body.priority;
          if (!target || !task) return this.json(res, 400, { error: "target e task são obrigatórios." });
          if (!["high", "normal", "low"].includes(priority)) return this.json(res, 400, { error: 'priority deve ser "high", "normal" ou "low".' });
          const parent = typeof body.parent === "string" && body.parent.trim() ? body.parent.trim() : null;
          try {
            return this.json(res, 200, { ok: true, id: String(await api.queueTask(target, task, priority, parent) || "") });
          } catch (e) {
            return this.json(res, 409, { error: String(e.message || e) });
          }
        }
        case "POST /orchestrator/queue-cancel":
        case "POST /orchestrator/queue-move":
        case "POST /orchestrator/queue-jump": {
          const action = url.pathname.endsWith("cancel") ? "cancelQueued" : url.pathname.endsWith("move") ? "moveQueued" : "jumpQueue";
          if (!api[action]) return this.json(res, 501, { error: "501: recarregue o Obsidian do Mac (Cmd+R)" });
          const run = String(body.run || "");
          const id = String(body.id || "");
          if (!run || !id) return this.json(res, 400, { error: "run e id são obrigatórios." });
          try {
            let ok;
            if (action === "moveQueued") {
              if (body.direction !== "up" && body.direction !== "down") return this.json(res, 400, { error: 'direction deve ser "up" ou "down".' });
              ok = await api.moveQueued(run, id, body.direction);
            } else {
              ok = await api[action](run, id);
            }
            return ok ? this.json(res, 200, { ok: true }) : this.json(res, 409, { error: "A tarefa não está mais pendente." });
          } catch (e) {
            return this.json(res, 409, { error: String(e.message || e) });
          }
        }
        case "POST /orchestrator/task-close": {
          if (!api.closeTask) return this.json(res, 501, { error: "501: recarregue o Obsidian do Mac (Cmd+R)" });
          const run = String(body.run || "");
          const id = String(body.id || "");
          if (!run || !id) return this.json(res, 400, { error: "run e id são obrigatórios." });
          try {
            const r = await api.closeTask(run, id, { force: body.force === true });
            return r.closed ? this.json(res, 200, { ok: true, open: r.open }) : this.json(res, 409, { error: `Há ${r.open} tarefa(s) filha(s) em aberto; confirme para fechar mesmo assim.`, open: r.open });
          } catch (e) {
            return this.json(res, 409, { error: String(e.message || e) });
          }
        }
        case "POST /orchestrator/clean-floor-summary": {
          if (!api.cleanFloorWithSummary) return this.json(res, 501, { error: "501: recarregue o Obsidian do Mac (Cmd+R)" });
          const floor = String(body.floor || "");
          if (!floor) return this.json(res, 400, { error: "floor é obrigatório." });
          try {
            const r = await api.cleanFloorWithSummary(floor);
            return this.json(res, 200, { ok: true, summaryPath: String(r.summaryPath || ""), result: r });
          } catch (e) {
            return this.json(res, 409, { error: String(e.message || e) });
          }
        }
        case "POST /orchestrator/connect": {
          if (!api.connect) return this.json(res, 501, { error: "501: recarregue o Obsidian do Mac (Cmd+R)" });
          const run = String(body.run || "");
          const toRun = String(body.to_run || "");
          const reason = String(body.reason || "").trim();
          const direction = body.direction === undefined ? "to" : body.direction;
          const carries = body.carries === undefined ? "results" : body.carries;
          if (!run || !toRun || !reason) return this.json(res, 400, { error: "run, to_run e reason são obrigatórios." });
          if (!["to", "from", "both"].includes(direction)) return this.json(res, 400, { error: 'direction deve ser "to", "from" ou "both".' });
          if (!["results", "messages"].includes(carries)) return this.json(res, 400, { error: 'carries deve ser "results" ou "messages".' });
          try {
            return this.json(res, 200, { ok: true, result: await api.connect(run, { toRun, direction, carries, reason }) });
          } catch (e) {
            return this.json(res, 409, { error: String(e.message || e) });
          }
        }
        case "POST /orchestrator/disconnect": {
          if (!api.disconnect) return this.json(res, 501, { error: "501: recarregue o Obsidian do Mac (Cmd+R)" });
          const run = String(body.run || "");
          const toRun = String(body.to_run || "");
          const reason = String(body.reason || "").trim() || "pedido pelo celular";
          if (!run || !toRun) return this.json(res, 400, { error: "run e to_run são obrigatórios." });
          try {
            return this.json(res, 200, { ok: true, result: await api.disconnect(run, toRun, reason) });
          } catch (e) {
            return this.json(res, 409, { error: String(e.message || e) });
          }
        }
        case "POST /orchestrator/compact": {
          if (!api.compact) return this.json(res, 501, { error: "501: recarregue o Obsidian do Mac (Cmd+R)" });
          const run = String(body.run || "");
          if (!run) return this.json(res, 400, { error: "run é obrigatório." });
          try {
            await api.compact(run);
          } catch (e) {
            return this.json(res, 409, { error: String(e.message || e) });
          }
          return this.json(res, 200, { ok: true });
        }
        case "POST /orchestrator/new-session": {
          if (!api.newSession) return this.json(res, 501, { error: "501: recarregue o Obsidian do Mac (Cmd+R)" });
          const run = String(body.run || "");
          if (!run) return this.json(res, 400, { error: "run é obrigatório." });
          const mode = body.mode === undefined ? "handoff" : body.mode;
          if (mode !== "handoff" && mode !== "clean") return this.json(res, 400, { error: 'mode deve ser "handoff" ou "clean".' });
          const objective = typeof body.objective === "string" && body.objective.trim() ? body.objective : undefined;
          const blocker = api.rotationBlocker ? api.rotationBlocker(run) : null;
          if (blocker) return this.json(res, 409, { error: `Não dá para abrir uma nova sessão: ${blocker}.` });
          try {
            const session = await api.newSession(run, mode, { objective, reason: "pedido pelo celular" });
            return this.json(res, 200, { ok: true, session: String(session || "") });
          } catch (e) {
            return this.json(res, 409, { error: String(e.message || e) });
          }
        }
        case "GET /orchestrator/checkpoints": {
          if (!api.listCheckpoints) return this.json(res, 501, { error: "501: recarregue o Obsidian do Mac (Cmd+R)" });
          const run = url.searchParams.get("run") || "";
          if (!run) return this.json(res, 400, { error: "run é obrigatório." });
          try {
            const list = await api.listCheckpoints(run);
            return this.json(res, 200, {
              checkpoints: list
                .slice()
                .reverse()
                .map((c) => ({ id: c.id, at: c.at, trigger: c.trigger, status: c.status, summary: c.summary, cost_usd: c.cost_usd, chat_id: c.chat_id || null })),
            });
          } catch (e) {
            return this.json(res, 409, { error: String(e.message || e) });
          }
        }
        case "POST /orchestrator/resume": {
          if (!api.resumeAt) return this.json(res, 501, { error: "501: recarregue o Obsidian do Mac (Cmd+R)" });
          const run = String(body.run || "");
          const checkpoint = String(body.checkpoint || "");
          if (!run || !checkpoint) return this.json(res, 400, { error: "run e checkpoint são obrigatórios." });
          try {
            const result = await api.resumeAt(run, checkpoint);
            return this.json(res, 200, { ok: true, session: String(result.sessionId || ""), mode: result.mode });
          } catch (e) {
            return this.json(res, 409, { error: String(e.message || e) });
          }
        }
        case "POST /orchestrator/branch": {
          if (!api.branch) return this.json(res, 501, { error: "501: recarregue o Obsidian do Mac (Cmd+R)" });
          const run = String(body.run || "");
          const checkpoint = String(body.checkpoint || "");
          if (!run || !checkpoint) return this.json(res, 400, { error: "run e checkpoint são obrigatórios." });
          const prompt = typeof body.prompt === "string" && body.prompt.trim() ? body.prompt : undefined;
          try {
            return this.json(res, 200, { ok: true, run: await api.branch(run, checkpoint, prompt) });
          } catch (e) {
            return this.json(res, 409, { error: String(e.message || e) });
          }
        }
        case "POST /orchestrator/archive": {
          const reload = "501: recarregue o Obsidian do Mac (Cmd+R)";
          const reason = body.reason ? String(body.reason) : undefined;
          try {
            if (body.floor) {
              if (!api.archiveFloor) return this.json(res, 501, { error: reload });
              const count = await api.archiveFloor(String(body.floor), reason);
              return this.json(res, 200, { ok: true, count: Number(count) || 0 });
            } else if (body.olderThanDays !== undefined) {
              if (!api.archive) return this.json(res, 501, { error: reload });
              const result = await api.archive({
                olderThanDays: Number(body.olderThanDays) || 0,
                statuses: Array.isArray(body.statuses) ? body.statuses.map(String) : ["done", "cancelled"],
                removeWorktrees: !!body.removeWorktrees,
                floor: body.floor ? String(body.floor) : undefined,
              });
              return this.json(res, 200, { ok: true, result });
            } else if (body.run) {
              if (!api.archiveRun) return this.json(res, 501, { error: reload });
              const blocker = api.archiveBlocker ? api.archiveBlocker(String(body.run)) : null;
              if (blocker) return this.json(res, 409, { error: `Não dá para arquivar: ${blocker}.` });
              await api.archiveRun(String(body.run), reason);
            } else {
              return this.json(res, 400, { error: "Informe run ou floor." });
            }
          } catch (e) {
            return this.json(res, 409, { error: String(e.message || e) });
          }
          return this.json(res, 200, { ok: true });
        }
        case "POST /orchestrator/archive-preview": {
          if (!api.previewArchive) return this.json(res, 501, { error: "501: recarregue o Obsidian do Mac (Cmd+R)" });
          try {
            const runs = api.previewArchive({
              olderThanDays: Number(body.olderThanDays) || 0,
              statuses: Array.isArray(body.statuses) ? body.statuses.map(String) : ["done", "cancelled"],
              floor: body.floor ? String(body.floor) : undefined,
            });
            return this.json(res, 200, { ok: true, runs: runs.map((r) => ({ path: r.path, title: r.title })) });
          } catch (e) {
            return this.json(res, 409, { error: String(e.message || e) });
          }
        }
        case "POST /orchestrator/clean-floor": {
          if (!api.cleanFloor) return this.json(res, 501, { error: "501: recarregue o Obsidian do Mac (Cmd+R)" });
          if (!body.floor) return this.json(res, 400, { error: "floor é obrigatório." });
          try {
            return this.json(res, 200, { ok: true, result: await api.cleanFloor(String(body.floor), { newSessions: body.newSessions !== false }) });
          } catch (e) {
            return this.json(res, 409, { error: String(e.message || e) });
          }
        }
        case "POST /orchestrator/delete-floor": {
          if (!api.deleteFloor) return this.json(res, 501, { error: "501: recarregue o Obsidian do Mac (Cmd+R)" });
          if (!body.floor) return this.json(res, 400, { error: "floor é obrigatório." });
          try {
            return this.json(res, 200, { ok: true, count: Number(await api.deleteFloor(String(body.floor))) || 0 });
          } catch (e) {
            return this.json(res, 409, { error: String(e.message || e) });
          }
        }
        case "GET /orchestrator/archived": {
          if (!api.listArchived) return this.json(res, 501, { error: "501: recarregue o Obsidian do Mac (Cmd+R)" });
          const list = await api.listArchived();
          return this.json(res, 200, {
            runs: (list.runs || []).map((r) => ({ path: r.path, title: r.title, floor: r.floor, archivedAt: r.archivedAt || null })),
            floors: (list.floors || []).map((f) => ({ name: f.name, path: f.path, archivedAt: f.archivedAt || null })),
          });
        }
        case "POST /orchestrator/restore": {
          if (!api.restore) return this.json(res, 501, { error: "501: recarregue o Obsidian do Mac (Cmd+R)" });
          try {
            await api.restore(String(body.path || ""));
          } catch (e) {
            return this.json(res, 409, { error: String(e.message || e) });
          }
          return this.json(res, 200, { ok: true });
        }
        case "GET /orchestrator/library": {
          if (!api.listLibrary) return this.json(res, 501, { error: "Recarregue o Obsidian do Mac (Cmd+R) para usar a biblioteca." });
          const items = api.listLibrary(url.searchParams.get("projectId") || null).map((item) => ({
            kind: item.kind, name: item.name, version: item.version, description: item.description,
            instructions: item.instructions || [], scope: item.scope,
            tools: item.tools || [], canSpawn: !!item.canSpawn, teammate: item.teammate || null, model: item.model || null,
          }));
          return this.json(res, 200, { items });
        }
        case "GET /orchestrator/models": {
          if (!api.listModels) return this.json(res, 501, { error: "Recarregue o Obsidian do Mac (Cmd+R) para escolher o modelo." });
          return this.json(res, 200, { models: await api.listModels() });
        }
        case "POST /orchestrator/library/preview": {
          if (!api.previewPrompt) return this.json(res, 501, { error: "Recarregue o Obsidian do Mac (Cmd+R) para usar a biblioteca." });
          const library = libraryInput(body);
          if (library.error) return this.json(res, 400, { error: library.error });
          const { text, used } = await api.previewPrompt({
            prompt: String(body.prompt || ""), ...library.value,
            projectId: body.projectId ? String(body.projectId) : null,
          });
          return this.json(res, 200, { text, used });
        }
        case "POST /orchestrator/spawn": {
          const library = libraryInput(body);
          if (library.error) return this.json(res, 400, { error: library.error });
          for (const key of ["model", "agent"]) {
            if (body[key] !== undefined && body[key] !== null && typeof body[key] !== "string") {
              return this.json(res, 400, { error: `${key} must be a string` });
            }
          }
          if (body.model && !api.listModels) {
            return this.json(res, 501, { error: "Recarregue o Obsidian do Mac (Cmd+R) para escolher o modelo." });
          }
          if ((library.value.libraryRole || library.value.libraryInstructions) && !api.listLibrary) {
            return this.json(res, 501, { error: "Recarregue o Obsidian do Mac (Cmd+R) para usar a biblioteca." });
          }
          const run = await api.spawnChat({
            title: String(body.title || "Chat do celular"), prompt: body.prompt ? String(body.prompt) : undefined,
            floor: String(body.floor || "Geral"),
            projectId: body.projectId ? String(body.projectId) : undefined,
            role: body.role === "orchestrator" ? "orchestrator" : undefined,
            ...(body.model ? { model: body.model } : {}),
            ...(body.agent ? { agent: body.agent } : {}),
            ...library.value,
          });
          const pen = body.addCard === false ? null : this.app.plugins.plugins["pen-notes"]?.api;
          if (pen) await pen.addAgentToFloor(String(body.floor || "Geral"), { title: String(body.title || "Chat do celular"), runPath: run });
          return this.json(res, 200, { run, session: api.getRun(run)?.sessionId || null });
        }
        default:
          return this.json(res, 404, { error: "unknown endpoint" });
      }
    } catch (e) {
      const status = e && (e.code === "library-not-found" || e.name === "LibraryNotFoundError" || e.code === "unknown-model") ? 400 : 500;
      return this.json(res, status, { error: String(e.message || e) });
    }
  }

  /**
   * VS Code on the phone (ADR-0007): starts the vscode-pane server if needed
   * (its proxy only answers under a secret prefix and injects the connection
   * token) and publishes that proxy on the tailnet over HTTPS with
   * `tailscale serve`, which is idempotent. HTTPS matters: the proxy marks
   * cookies Secure and VS Code web needs a secure context.
   */
  async vscode(folder) {
    const pane = this.app.plugins.plugins["vscode-pane"];
    if (!pane || !pane.server) throw new Error("The VS Code Pane plugin isn't enabled in Obsidian");
    const base = new URL(await pane.server.ensure());
    await this.tailscale(["serve", "--bg", `--https=${VSCODE_TAILNET_PORT}`, `http://127.0.0.1:${base.port}`]);
    this.vscodeServing = true;
    this.lastPhoneWindow = Date.now();
    const status = JSON.parse(await this.tailscale(["status", "--json"]));
    const host = String(status.Self.DNSName || "").replace(/\.$/, "");
    // Opens a folder (the vault unless the phone picked another), like the pane does.
    const vault = this.app.vault.adapter.getBasePath();
    const target = folder && fs.existsSync(folder) ? folder : vault;
    const url = new URL(`https://${host}:${VSCODE_TAILNET_PORT}${base.pathname}/`);
    url.searchParams.set("folder", target);
    return { url: url.toString(), folder: target, vault, home: os.homedir() };
  }

  tailscale(args) {
    const cli = TAILSCALE_CLI.find((p) => fs.existsSync(p));
    if (!cli) return Promise.reject(new Error("Tailscale CLI not found on this Mac"));
    return new Promise((resolve, reject) => {
      require("child_process").execFile(cli, args, { timeout: 20000 }, (err, stdout, stderr) =>
        err ? reject(new Error((stderr || err.message).trim())) : resolve(stdout));
    });
  }

  /**
   * What the phone leaves behind on this Mac:
   * - chats it created: closed when the phone closed their tab (POST /close)
   *   or after PHONE_CHAT_IDLE_MS without changes, never mid-turn, never the
   *   chat open on the Mac (Copilot closes that one itself when it's left);
   * - VS Code: `tailscale serve` off once no phone window has been connected
   *   for VSCODE_SERVE_IDLE_MS (VS Code Pane drops a window 2 min after its
   *   last poll). POST /vscode turns it back on.
   */
  cleanup() {
    const now = Date.now();
    let m = null;
    try { m = this.copilot(); } catch (_) {}
    if (m) {
      for (const [id, chat] of this.phoneChats) {
        const s = m.getSession(id);
        if (!s || s.getStatus() === "closed") { this.phoneChats.delete(id); continue; }
        const ui = m.getChatUIState(id);
        const msgs = ui ? ui.getMessages() : [];
        const sig = [s.getStatus(), msgs.length, msgs.length ? (msgs[msgs.length - 1].message || "").length : 0].join(":");
        if (sig !== chat.sig) { chat.sig = sig; chat.changed = now; }
        if (id === m.activeSessionId || BUSY.has(s.getStatus()) || s.getPendingToolPermissions().length) continue;
        if (chat.close || now - chat.changed > PHONE_CHAT_IDLE_MS) {
          this.phoneChats.delete(id);
          m.closeSession(id).catch((e) => console.warn("Idroid Bridge: closing a phone chat failed", e));
        }
      }
    }
    if (this.vscodeServing && now - this.lastPhoneWindow > VSCODE_SERVE_IDLE_MS) {
      this.vscodeServing = false;
      this.tailscale(["serve", `--https=${VSCODE_TAILNET_PORT}`, "off"]).catch(() => {});
    }
  }

  /**
   * Phone VS Code windows: VS Code Pane's bridge reports each window's host
   * (vscode.env.remoteAuthority); Obsidian's own panes use 127.0.0.1, so any
   * other host is a remote client — the phone over the tailnet. Each gets the
   * phone settings once, whenever it connects.
   */
  tunePhoneWindows() {
    const pane = this.app.plugins.plugins["vscode-pane"];
    const server = pane && pane.server;
    if (!server || !server.clients) return;
    for (const id of this.tuned) if (!server.clients.has(id)) this.tuned.delete(id);
    for (const [id, client] of server.clients) {
      if (!client.authority || /^(127\.0\.0\.1|localhost)(:|$)/.test(client.authority)) continue;
      this.lastPhoneWindow = Date.now();
      if (this.tuned.has(id)) continue;
      this.tuned.add(id);
      client.queue.push({ type: "perf", settings: PHONE_VSCODE_SETTINGS });
      for (const cmd of PHONE_VSCODE_COMMANDS) client.queue.push({ type: "command", id: cmd });
      server.flush(client);
    }
  }

  /** Copilot's projects (not archived), as the Navigator lists them. */
  projects(m) {
    return (m.previousProjectRecords || [])
      .filter((r) => r && r.project && !r.project.archivedAt)
      .map((r) => ({ id: r.project.id, name: r.project.name || r.project.id }))
      .sort((a, b) => a.name.localeCompare(b.name));
  }

  /** A project id from the phone: "__global__", a known project, or undefined. */
  projectId(id) {
    if (!id) return undefined;
    if (id === GLOBAL) return GLOBAL;
    return this.projects(this.copilot()).some((p) => p.id === id) ? id : undefined;
  }

  /**
   * Saved agent chats, most recently used first. Uses the agent manager's own
   * listing (what the Navigator shows): it reads each chat's frontmatter from
   * disk and merges the backends' native sessions, so it doesn't depend on
   * Obsidian's metadata cache being warm (that made the list come and go).
   * `project` = a project id or "__global__" for chats outside projects;
   * none = every chat.
   */
  async history(project) {
    const m = this.copilot();
    const scope = this.projectId(project);
    let items = await m.getChatHistoryItems(scope === GLOBAL ? undefined : scope);
    if (scope === GLOBAL) items = items.filter((i) => !i.projectId || i.projectId === GLOBAL);
    const time = (d) => (d instanceof Date ? d.getTime() : Number(d) || 0);
    return items
      .filter((i) => !i.archivedAt)
      .map((i) => ({
        path: i.id,
        title: i.title || i.id,
        lastUsed: time(i.lastAccessedAt) || time(i.createdAt),
        backend: i.backendId || "",
        project: i.projectId || GLOBAL,
      }))
      .sort((a, b) => b.lastUsed - a.lastUsed)
      .slice(0, 200);
  }

  state(m, sessionId) {
    const sessions = m.getSessions().filter((s) => s.getStatus() !== "closed").map((s) => ({
      id: s.internalId,
      title: (s.getLabel && s.getLabel()) || "New chat",
      status: s.getStatus(),
      backend: s.backendId,
      active: s.internalId === m.activeSessionId,
      project: s.projectId || GLOBAL,
    }));
    // "new" = the phone is composing a new chat: no conversation yet.
    const id = sessionId === "new" ? null : sessionId || m.activeSessionId;
    const s = id ? m.getSession(id) : null;
    const ui = id ? m.getChatUIState(id) : null;
    let session = null;
    if (s && ui) {
      session = {
        id,
        status: s.getStatus(),
        messages: ui.getMessages().filter((x) => x.isVisible !== false).slice(-MAX_MESSAGES).map(summarize),
        permissions: s.getPendingToolPermissions().map((p) => ({
          toolCallId: p.toolCall.toolCallId,
          title: p.toolCall.title || "Tool",
          detail: clip(JSON.stringify(p.toolCall.rawInput || p.toolCall.input || ""), MAX_TOOL_TEXT),
          options: (p.options || []).map((o) => ({ id: o.optionId, name: o.name, kind: o.kind })),
        })),
        questions: questions(s).map((q) => ({
          requestId: q.requestId,
          questions: (q.questions || []).map((x) => ({
            key: x.answerKey || x.question,
            question: x.question || "",
            header: x.header || "",
            multiSelect: !!x.multiSelect,
            options: (x.options || []).map((o) => ({ label: o.label || "", description: o.description || "" })),
          })),
        })),
      };
    }
    return { version: this.version, sessions, session, projects: this.projects(m), project: m.activeProjectId || GLOBAL };
  }

  body(req) {
    return new Promise((resolve, reject) => {
      let data = "";
      req.on("data", (c) => (data += c));
      req.on("end", () => { try { resolve(data ? JSON.parse(data) : {}); } catch (e) { reject(e); } });
      req.on("error", reject);
    });
  }

  json(res, status, obj) {
    res.writeHead(status, { "Content-Type": "application/json" });
    res.end(JSON.stringify(obj));
  }
};

/** Pending AskUserQuestion requests (Copilot ≥ 4.0.18; [] on builds without them). */
function questions(s) {
  return (s.getPendingAskUserQuestions && s.getPendingAskUserQuestions()) || [];
}

function clip(s, n) {
  return s.length > n ? s.slice(0, n) + "…" : s;
}

/** A display message as the phone shows it: text, plus one line per tool call. */
function summarize(m) {
  const parts = m.parts || [];
  const text = parts.length
    ? parts.filter((p) => p.kind === "text").map((p) => p.text).join("\n\n")
    : String(m.message || "");
  const tools = parts.filter((p) => p.kind === "tool_call").map((p) => ({
    title: p.title || p.toolKind || "Tool",
    status: p.status || "",
    detail: clip(p.input ? (p.input.command || p.input.file_path || p.input.pattern || p.input.path || JSON.stringify(p.input)) : "", 160),
  }));
  // What the phone attached, so its bubble shows it: small JPEG thumbnails of
  // the images and the names of attached files.
  const images = (Array.isArray(m.content) ? m.content : [])
    .map((c) => c && c.type === "image_url" && c.image_url && c.image_url.url)
    .filter((u) => typeof u === "string" && u.startsWith("data:image/"))
    .map(thumbnail).filter(Boolean);
  const files = ((m.context && m.context.notes) || []).map((n) => n && n.path).filter(Boolean);
  return { id: m.id, sender: m.sender, text: m.sender === "user" ? String(m.message || "") : text, tools, error: !!m.isErrorMessage, images, files };
}

const thumbs = new Map();
/** data: URL → base64 JPEG, longest side 320 px (cached: /state runs every few seconds). */
function thumbnail(url) {
  const key = url.length + ":" + url.slice(-64);
  if (thumbs.has(key)) return thumbs.get(key);
  let out = null;
  try {
    const { nativeImage } = require("electron");
    let img = nativeImage.createFromDataURL(url);
    const { width, height } = img.getSize();
    if (width > 0) {
      if (Math.max(width, height) > 320) img = img.resize(width >= height ? { width: 320 } : { height: 320 });
      out = img.toJPEG(70).toString("base64");
    }
  } catch (_) { /* no thumbnail; the phone shows a placeholder */ }
  if (thumbs.size > 200) thumbs.clear();
  thumbs.set(key, out);
  return out;
}

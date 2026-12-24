import test from "node:test";
import assert from "node:assert/strict";
import Module, { createRequire } from "node:module";

const require = createRequire(import.meta.url);
const origLoad = Module._load;
Module._load = function (request, ...rest) {
  if (request === "obsidian") return { Plugin: class {} };
  return origLoad.call(this, request, ...rest);
};
const Bridge = require("../main.js");

function call(api, method, path, body) {
  const out = {};
  const self = Object.create(Bridge.prototype);
  self.orchestrator = () => api;
  self.json = (_res, status, obj) => Object.assign(out, { status, obj });
  return self.handleOrchestrator({ method }, {}, new URL("http://x" + path), body).then(() => out);
}

test("GET /orchestrator/tasks devolve a lista plana", async () => {
  const r = await call({ allTasks: () => [{ id: "a" }] }, "GET", "/orchestrator/tasks", {});
  assert.deepEqual(r.obj, { tasks: [{ id: "a" }] });
});

test("queue repassa parent e valida prioridade", async () => {
  const calls = [];
  const api = { queueTask: async (...a) => (calls.push(a), "t1") };
  const ok = await call(api, "POST", "/orchestrator/queue", { target: "r.md", task: " fazer ", priority: "high", parent: "p1" });
  assert.deepEqual(ok.obj, { ok: true, id: "t1" });
  assert.deepEqual(calls, [["r.md", "fazer", "high", "p1"]]);
  const bad = await call(api, "POST", "/orchestrator/queue", { target: "r.md", task: "x", priority: "urgente" });
  assert.equal(bad.status, 400);
});

test("queue-move exige direction e queue-cancel recusa tarefa não pendente", async () => {
  const api = { moveQueued: async () => true, cancelQueued: async () => false };
  assert.equal((await call(api, "POST", "/orchestrator/queue-move", { run: "r", id: "i", direction: "x" })).status, 400);
  assert.equal((await call(api, "POST", "/orchestrator/queue-move", { run: "r", id: "i", direction: "up" })).status, 200);
  assert.equal((await call(api, "POST", "/orchestrator/queue-cancel", { run: "r", id: "i" })).status, 409);
});

test("task-close avisa filhas abertas e aceita force", async () => {
  const api = { closeTask: async (_r, _i, o) => (o?.force ? { closed: true, open: 2 } : { closed: false, open: 2 }) };
  const no = await call(api, "POST", "/orchestrator/task-close", { run: "r", id: "i" });
  assert.equal(no.status, 409);
  assert.equal(no.obj.open, 2);
  assert.equal((await call(api, "POST", "/orchestrator/task-close", { run: "r", id: "i", force: true })).status, 200);
});

test("clean-floor-summary devolve o caminho do sumário", async () => {
  const api = { cleanFloorWithSummary: async () => ({ summaryPath: "Agents/Summaries/s.md" }) };
  const r = await call(api, "POST", "/orchestrator/clean-floor-summary", { floor: "F" });
  assert.equal(r.obj.summaryPath, "Agents/Summaries/s.md");
});

test("rotas novas dão 501 com plugin antigo", async () => {
  assert.equal((await call({}, "GET", "/orchestrator/tasks", {})).status, 501);
});

test("GET /orchestrator/planning liga agentes às tasks", async () => {
  const api = {
    planning: () => [{ name: "CO-09-01-x", kind: "Task" }],
    listRuns: () => [{ path: "r.md", title: "A", status: "running", task: "[[CO-09-01-x]]" }, { path: "z.md", title: "Z", archived: true }],
  };
  const r = await call(api, "GET", "/orchestrator/planning", {});
  assert.equal(r.obj.notes.length, 1);
  assert.deepEqual(r.obj.agents, [{ path: "r.md", title: "A", status: "running", task: "CO-09-01-x" }]);
  assert.equal((await call({}, "GET", "/orchestrator/planning", {})).status, 501);
});

test("POST /orchestrator/assign-task valida e repassa", async () => {
  const calls = [];
  const api = { assignTask: async (...a) => (calls.push(a), "ok") };
  assert.equal((await call(api, "POST", "/orchestrator/assign-task", { task: "t.md" })).status, 400);
  assert.equal((await call(api, "POST", "/orchestrator/assign-task", { task: "t.md", run: "r.md", priority: "low" })).status, 400);
  const ok = await call(api, "POST", "/orchestrator/assign-task", { task: "t.md", run: "r.md" });
  assert.equal(ok.status, 200);
  assert.deepEqual(calls, [["t.md", "r.md", "normal"]]);
});

test("GET /orchestrator/channel junta boards e mensagens", async () => {
  const files = {
    "Agents/Channel/boards/a.json": JSON.stringify({ $version: 1, data: { device: "a", updatedAt: Date.now(), agents: [{ run: "r", title: "T", status: "running", doing: "" }], tasks: [], locks: [] } }),
    "Agents/Channel/messages.jsonl": '{"id":"m1","at":2,"from":"x","to":"all","text":"oi"}\nlixo\n{"id":"m1","at":3,"text":"dup"}\n',
  };
  const adapter = {
    exists: async (p) => p === "Agents/Channel/boards" || p in files,
    list: async () => ({ files: ["Agents/Channel/boards/a.json"] }),
    read: async (p) => files[p],
  };
  const out = {};
  const self = Object.create(Bridge.prototype);
  self.app = { vault: { adapter } };
  self.orchestrator = () => ({});
  self.json = (_r, status, obj) => Object.assign(out, { status, obj });
  await self.handleOrchestrator({ method: "GET" }, {}, new URL("http://x/orchestrator/channel"), {});
  assert.equal(out.status, 200);
  assert.equal(out.obj.agents[0].online, true);
  assert.equal(out.obj.messages.length, 1);
});

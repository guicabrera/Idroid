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

test("coordination devolve travas, atividade e arquivos; plugin antigo → vazio", async () => {
  const api = {
    coordination: () => ({ locks: [{ resource: "a.md", owner: "r", ownerTitle: "R", reason: "x", since: 1, expires: 2, auto: true }], activity: [{ run: "r", title: "R", doing: "editando", at: 3 }] }),
    filesInUse: () => [{ path: "a.md", repo: "Vault", actor: { kind: "agent", run: "r", title: "R" }, op: "write", line: 4, at: 5, contested: true }],
  };
  const r = await call(api, "GET", "/orchestrator/coordination", {});
  assert.equal(r.obj.locks[0].resource, "a.md");
  assert.equal(r.obj.activity[0].doing, "editando");
  assert.equal(r.obj.files[0].contested, true);
  const old = await call({}, "GET", "/orchestrator/coordination", {});
  assert.deepEqual(old.obj, { locks: [], activity: [], files: [] });
});

test("clean-floor repassa rotate", async () => {
  const calls = [];
  const api = { cleanFloor: async (...a) => (calls.push(a), {}) };
  await call(api, "POST", "/orchestrator/clean-floor", { floor: "f", rotate: ["r.md"] });
  assert.deepEqual(calls[0][1].rotate, ["r.md"]);
});

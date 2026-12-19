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

function run(api, body) {
  const out = {};
  const self = Object.create(Bridge.prototype);
  self.orchestrator = () => api;
  self.json = (_res, status, obj) => Object.assign(out, { status, obj });
  return self
    .handleOrchestrator({ method: "POST" }, {}, new URL("http://x/orchestrator/floor-card"), body)
    .then(() => out);
}

test("floor-card chama placeCard e devolve a via", async () => {
  const calls = [];
  const r = await run({ placeCard: async (f, c) => (calls.push([f, c]), "local") }, { floor: "F", title: "T", runPath: "Agents/Runs/r.md" });
  assert.equal(r.status, 200);
  assert.deepEqual(r.obj, { ok: true, via: "local" });
  assert.deepEqual(calls, [["F", { title: "T", runPath: "Agents/Runs/r.md" }]]);
});

test("floor-card valida campos e versões antigas", async () => {
  assert.equal((await run({ placeCard: async () => "local" }, { floor: "F" })).status, 400);
  assert.equal((await run({}, { floor: "F", title: "T", runPath: "p" })).status, 501);
  assert.equal((await run({ placeCard: async () => { throw new Error("x"); } }, { floor: "F", title: "T", runPath: "p" })).status, 409);
});

"use strict";

const { readFileSync } = require("node:fs");
const { resolve } = require("node:path");
const vm = require("node:vm");
const test = require("node:test");
const assert = require("node:assert/strict");

const source = readFileSync(resolve(__dirname, "../../main/assets/site/static/app.js"), "utf8");
const maintenance = source.slice(source.indexOf("let sessionMaintenance = null;"), source.indexOf("setInterval(maintainSession,"));

function fixture({ warnings = [], feedback = "success", syncWeek, api } = {}) {
  const meta = { account: "test", year: 2026, term: 1, currentWeek: 1 };
  const calls = { sync: 0, load: 0 };
  const context = vm.createContext({
    state: { meta, week: 1, loading: false, serverData: { warnings, cacheRevision: 1 } },
    document: { visibilityState: "visible" },
    api: api || (async () => ({ meta: { ...meta }, cacheRevision: 1 })),
    activeSync: null,
    latestCacheRevision: 1,
    syncFeedbackWeek: 1,
    $: () => ({ dataset: { state: feedback } }),
    updateWeekOptions() {},
    loadWeek: async () => { calls.load++; },
    syncWeek: async () => { calls.sync++; if (syncWeek) await syncWeek(); },
  });
  vm.runInContext(maintenance, context);
  return { context, calls, run: () => vm.runInContext("maintainSession()", context) };
}

test("automatically retries cached courses with warnings", async () => {
  const fixture_ = fixture({ warnings: ["connection unavailable"] });
  await fixture_.run();
  assert.equal(fixture_.calls.sync, 1);
  assert.equal(fixture_.calls.load, 0);
  await fixture_.run();
  assert.equal(fixture_.calls.sync, 1);
});

test("automatically retries a failed manual sync even when cached courses have no warnings", async () => {
  const fixture_ = fixture({ feedback: "error" });
  await fixture_.run();
  assert.equal(fixture_.calls.sync, 1);
});

test("automatically retries a partial sync", async () => {
  const fixture_ = fixture({ feedback: "partial" });
  await fixture_.run();
  assert.equal(fixture_.calls.sync, 1);
});

test("automatically retries when the initial schedule could not be loaded", async () => {
  const fixture_ = fixture();
  fixture_.context.state.serverData = null;
  await fixture_.run();
  assert.equal(fixture_.calls.sync, 1);
});

test("does not sync healthy cached courses on each heartbeat", async () => {
  const fixture_ = fixture();
  await fixture_.run();
  assert.equal(fixture_.calls.sync, 0);
  assert.equal(fixture_.calls.load, 0);
});

test("does not overlap an active sync", async () => {
  const fixture_ = fixture({ feedback: "error" });
  fixture_.context.activeSync = { week: 1 };
  await fixture_.run();
  assert.equal(fixture_.calls.sync, 0);
});

test("does not overlap session maintenance", async () => {
  let finish;
  const fixture_ = fixture({
    feedback: "error",
    syncWeek: () => new Promise(resolve_ => { finish = resolve_; }),
  });
  const pending = fixture_.run();
  await new Promise(resolve_ => setImmediate(resolve_));
  await fixture_.run();
  assert.equal(fixture_.calls.sync, 1);
  finish();
  await pending;
});

test("preserves the displayed schedule while the school is unavailable", async () => {
  const fixture_ = fixture({ api: async () => { throw new Error("offline"); } });
  const displayed = fixture_.context.state.serverData;
  await fixture_.run();
  assert.equal(fixture_.context.state.serverData, displayed);
  assert.equal(fixture_.calls.sync, 0);
});

test("ignores a maintenance result after switching accounts", async () => {
  let finish;
  const fixture_ = fixture({ api: () => new Promise(resolve_ => { finish = resolve_; }) });
  const pending = fixture_.run();
  fixture_.context.state.meta = { account: "other" };
  finish({ meta: { account: "test" }, cacheRevision: 2 });
  await pending;
  assert.equal(fixture_.context.state.meta.account, "other");
  assert.equal(fixture_.calls.sync, 0);
});

// The bug-report relay (relay/worker.js): limits, labels and safety.  GitHub is faked.
import test from "node:test";
import assert from "node:assert/strict";
import worker, { check, defuse, labelsFor, LIMITS } from "./worker.js";

function kv() {
  const m = new Map();
  return { get: async (k) => m.get(k) ?? null, put: async (k, v) => { m.set(k, v); }, m };
}

function post(data, ip = "1.2.3.4") {
  return new Request("https://relay.example/", { method: "POST", headers: { "CF-Connecting-IP": ip, "Content-Type": "application/json" },
    body: JSON.stringify(data) });
}

function fakeGitHub() {
  const sent = [];
  globalThis.fetch = async (url, init) => { sent.push({ url, init, json: JSON.parse(init.body) });
    return new Response(JSON.stringify({ number: 77, html_url: "https://github.com/x/y/issues/77" }), { status: 201 }); };
  return sent;
}

test("a report becomes an issue with the right labels and no key in the reply", async () => {
  const sent = fakeGitHub();
  const env = { GITHUB_TOKEN: "secret", REPORT_LIMITS: kv() };
  const r = await worker.fetch(post({ title: "[Bug] Save does nothing", body: "cc @someone", kind: "bug", client: "abc" }), env);
  assert.equal(r.status, 200);
  assert.deepEqual(await r.json(), { number: 77, url: "https://github.com/x/y/issues/77" });
  assert.match(sent[0].url, /repos\/dannyspace21\/Ratchet-Wrench\/issues$/);
  assert.equal(sent[0].init.headers.Authorization, "Bearer secret");
  assert.deepEqual(sent[0].json.labels, ["bug", "user-report"]);
  assert.equal(sent[0].json.body, "cc @​someone");

  const f = await worker.fetch(post({ title: "[Feature] Dark mode", body: "", kind: "feature", client: "other" }, "5.6.7.8"), env);
  assert.equal(f.status, 200);
  assert.deepEqual(sent[1].json.labels, ["user-report"]);
});

test("one install: 1 a minute; a changed client id is still caught by address", async () => {
  const sent = fakeGitHub();
  const env = { GITHUB_TOKEN: "t", REPORT_LIMITS: kv() };
  assert.equal((await worker.fetch(post({ title: "[Bug] First one", client: "phone1" }), env)).status, 200);
  const again = await worker.fetch(post({ title: "[Bug] Second one", client: "phone1" }, "9.9.9.9"), env);
  assert.equal(again.status, 429);
  assert.match((await again.json()).error, /wait a minute/);
  // Same address, new ids each time: the address limit (3 a minute) stops the 4th.
  for (const c of ["a", "b"]) assert.equal((await worker.fetch(post({ title: "[Bug] Spam " + c, client: c }), env)).status, 200);
  assert.equal((await worker.fetch(post({ title: "[Bug] Spam c", client: "c" }), env)).status, 429);
  assert.equal(sent.length, 3); // nothing refused reached GitHub
});

test("limits count a day and forget older reports", () => {
  const now = 10 * 86_400_000;
  assert.equal(check([], LIMITS.client, now).reason, null);
  assert.match(check([now - 30_000], LIMITS.client, now).reason, /wait a minute/);
  const tenToday = Array.from({ length: 10 }, (_, i) => now - 3_600_000 * (i + 1));
  assert.match(check(tenToday, LIMITS.client, now).reason, /limit of reports/);
  assert.equal(check(tenToday.map((t) => t - 86_400_000), LIMITS.client, now).reason, null);
});

test("works without the KV binding (in-memory counts)", async () => {
  fakeGitHub();
  const env = { GITHUB_TOKEN: "t" };
  assert.equal((await worker.fetch(post({ title: "[Bug] No KV here", client: "nokv" }, "4.4.4.4"), env)).status, 200);
  assert.equal((await worker.fetch(post({ title: "[Bug] No KV again", client: "nokv" }, "4.4.4.4"), env)).status, 429);
});

test("bad input is refused before GitHub", async () => {
  const sent = fakeGitHub();
  const env = { GITHUB_TOKEN: "t", REPORT_LIMITS: kv() };
  assert.equal((await worker.fetch(new Request("https://relay.example/"), env)).status, 405);
  assert.equal((await worker.fetch(new Request("https://relay.example/", { method: "POST", body: "not json" }), env)).status, 400);
  assert.equal((await worker.fetch(post({ title: "abc" }, "8.8.8.8"), env)).status, 400);
  assert.equal(sent.length, 0);
});

test("defuse and labels", () => {
  assert.equal(defuse("@a and @​b <!-- x"), "@​a and @​b &lt;!-- x"); // already-defused text isn't doubled
  assert.deepEqual(labelsFor("", "[Feature] x"), ["user-report"]);
  assert.deepEqual(labelsFor("", "[Bug] x"), ["bug", "user-report"]);
  assert.deepEqual(labelsFor("bug", "[Feature] x"), ["bug", "user-report"]);
});

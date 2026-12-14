// relay/worker.js — the Cloudflare Worker that turns in-app bug reports and
// feature suggestions into GitHub issues (docs/BUG-REPORTS.md).
//
// The apps (phone, desktop, Docker) POST JSON here:
//   { "title": "[Bug] …" | "[Feature] …", "body": "…", "kind": "bug" | "feature", "client": "<random id>" }
// and get back { "number", "url" }.  The GitHub key lives ONLY here, as the
// Worker secret GITHUB_TOKEN.  No app carries a key any more.
//
// Limits, checked before anything is sent to GitHub:
//   * per app install ("client"): 1 a minute, 10 a day (the apps check the same);
//   * per network address: 3 a minute, 30 a day (a backstop for anyone who
//     leaves out or changes "client"; generous so a shared network still works).
// With a KV namespace bound as REPORT_LIMITS the counts hold across all of
// Cloudflare; without it they are kept in memory (best effort), so the Worker
// still runs before the binding is added.
//
// Deploy: paste this file into the Worker's code editor and click Deploy.

const REPO = "dannyspace21/Ratchet-Wrench";
const MINUTE = 60_000;
const DAY = 86_400_000;
export const LIMITS = {
  client: { perMinute: 1, perDay: 10 },
  ip: { perMinute: 3, perDay: 30 },
};

const memory = new Map(); // fallback store: key -> JSON string

async function readTimes(env, key) {
  const raw = env.REPORT_LIMITS ? await env.REPORT_LIMITS.get(key) : memory.get(key);
  try { return (JSON.parse(raw || "[]") || []).filter((t) => typeof t === "number"); } catch { return []; }
}

async function writeTimes(env, key, times) {
  const value = JSON.stringify(times);
  if (env.REPORT_LIMITS) await env.REPORT_LIMITS.put(key, value, { expirationTtl: 2 * 86_400 });
  else memory.set(key, value);
}

/** Times within the last day, and why a new one isn't allowed (or null). */
export function check(times, limit, now) {
  const day = times.filter((t) => now - t < DAY);
  const minute = day.filter((t) => now - t < MINUTE);
  if (minute.length >= limit.perMinute) return { day, reason: "Please wait a minute before sending another report." };
  if (day.length >= limit.perDay) return { day, reason: "That's the limit of reports for today. Thanks for all the help!" };
  return { day, reason: null };
}

/** No @mentions (they would notify GitHub users) and no hidden HTML comments. */
export function defuse(text) {
  return text.replace(/@(?!​)/g, "@​").replace(/<!--/g, "&lt;!--");
}

export function labelsFor(kind, title) {
  const feature = kind === "feature" || (kind !== "bug" && title.startsWith("[Feature]"));
  return feature ? ["user-report"] : ["bug", "user-report"];
}

function reply(status, data) {
  return new Response(JSON.stringify(data), { status, headers: { "Content-Type": "application/json" } });
}

export default {
  async fetch(request, env) {
    if (request.method !== "POST") return new Response("Send a POST request", { status: 405 });
    let data;
    try { data = await request.json(); } catch { return reply(400, { error: "Bad report" }); }
    if (!data || typeof data !== "object") return reply(400, { error: "Bad report" });

    const title = defuse(String(data.title || "").replace(/\s+/g, " ").trim()).slice(0, 200);
    const body = defuse(String(data.body || "")).slice(0, 60_000);
    if (title.length < 5) return reply(400, { error: "Title is required" });

    const now = Date.now();
    const ip = request.headers.get("CF-Connecting-IP") || "unknown";
    const client = String(data.client || "").replace(/[^A-Za-z0-9_-]/g, "").slice(0, 64);
    const keys = [["ip:" + ip, LIMITS.ip]];
    if (client) keys.push(["client:" + client, LIMITS.client]);
    const seen = [];
    for (const [key, limit] of keys) {
      const { day, reason } = check(await readTimes(env, key), limit, now);
      if (reason) return reply(429, { error: reason });
      seen.push([key, day]);
    }
    for (const [key, day] of seen) await writeTimes(env, key, [...day, now]);

    const res = await fetch(`https://api.github.com/repos/${REPO}/issues`, {
      method: "POST",
      headers: {
        Authorization: `Bearer ${env.GITHUB_TOKEN}`,
        Accept: "application/vnd.github+json",
        "X-GitHub-Api-Version": "2022-11-28",
        "Content-Type": "application/json",
        "User-Agent": "ratchet-wrench-relay",
      },
      body: JSON.stringify({ title, body, labels: labelsFor(String(data.kind || ""), title) }),
    });
    if (!res.ok) return reply(502, { error: "GitHub did not accept the report" });
    const issue = await res.json();
    return reply(200, { number: issue.number, url: issue.html_url });
  },
};

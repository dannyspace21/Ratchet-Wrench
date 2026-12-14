# In-app bug reports

People open **Settings → Feedback & Support** (phone, desktop app or web) and
pick one of two rows:

| Row | Form | Issue created |
|---|---|---|
| **Report a Bug** | what's wrong, steps, expected, technical details | title `[Bug] …`, labels `bug` + `user-report` |
| **Suggest a Feature** | Title, Description, optional “problem or improvement” | title `[Feature] …`, label `user-report` only |

Both show exactly what will be sent, then **Send**. Nobody needs a GitHub account.

## How it works (D151)

```
phone (release build) ─┐
                        ├─► relay (Cloudflare Worker) ─► GitHub issue
desktop / Docker server ┘     holds the GitHub key
```

* **The relay** is a Cloudflare Worker at
  `https://ratchet-wrench-reports.dsm-develops.workers.dev/`. Its code is
  `relay/worker.js` (tests: `node --test relay/worker.test.mjs`). It takes a
  POST with JSON `{title, body, kind, client}` and returns `{number, url}`.
  `kind` (`bug` / `feature`) picks the labels; the apps can't set labels.
* **The GitHub key** is only in the Worker, as the secret `GITHUB_TOKEN`
  (fine-grained, **Issues: Read and write** on this repository only). No app,
  build, workflow or `.env` carries a key any more.
* **Limits:** the apps allow 1 a minute and 10 a day per phone or user. The
  relay checks again: per install (`client`, a random id on the phone; a
  one-way hash of the server and user on the desktop/Docker) 1 a minute and
  10 a day, and per network address 3 a minute and 30 a day.
* **Safety:** `@` mentions are defused and HTML comments are stripped, in the
  apps and again in the relay. Text is capped (title 200, body 60,000).
* **Phone:** release builds send (`BuildConfig.REPORT_RELAY_URL`); debug/test
  builds open a pre-filled GitHub page instead, so testing never files issues.
* **Desktop / Docker:** the server sends to `RW_REPORT_RELAY_URL` (defaults to
  the relay). Set it empty to turn sending off; the form then opens GitHub.

## Updating the relay

1. Cloudflare dashboard → Workers & Pages → `ratchet-wrench-reports` → **Edit code**.
2. Replace everything with `relay/worker.js` and click **Deploy**.
3. Recommended, so the limits hold across all of Cloudflare: **Storage &
   Databases → KV → Create** a namespace (e.g. `report-limits`), then in the
   Worker **Settings → Bindings → Add → KV namespace**, variable name
   `REPORT_LIMITS`, and Deploy. Without it the Worker still runs and keeps
   the counts in memory (best effort).

## Old key

Releases before the relay carried a GitHub key inside the app. Once a release
with the relay is out, **revoke that old token** on GitHub (Settings →
Developer settings → Fine-grained tokens) and delete the repository secret
`RW_ISSUE_TOKEN`. Old installs then fall back to an error with "Open on
GitHub instead".

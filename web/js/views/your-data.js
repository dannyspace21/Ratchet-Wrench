// your-data.js — Settings → Your data on the computer / Docker app: Back up and Restore the whole server (D177), the same
// steps as the phone's (android ui/screens/DataScreens.kt).  Administrators only: a backup holds every account.
//
// Back up: the server makes the file in the background (wrench loader, progress, Cancel), then the browser downloads it.
// Restore: choose a .rwbackup → it is uploaded and checked (nothing changes yet) → the page shows what is in it, with a
// red warning and a box to tick → "Replace everything with this backup" → the server swaps its data and the page reloads.

import { api, forgetMe } from "../api.js";
import { h, mount, icon, showError } from "../ui.js";
import { wrenchLoader } from "../wrench-loader.js";
import { sizeText, summaryLines, filesLine, madeOn, hasData, nowLine } from "../backup.js";

function csrf() {
  const hit = document.cookie.split("; ").find((c) => c.startsWith("rw_csrf="));
  return hit ? decodeURIComponent(hit.slice(8)) : "";
}

function summaryCard(title, s, foot) {
  return h("section", { class: "card stack" }, h("h2", {}, title),
    h("div", { class: "data-sum" }, summaryLines(s).map(([k, v]) => h("div", { class: "data-sum-row" }, h("span", {}, k), h("b", {}, v)))),
    h("p", { class: "muted small" }, foot));
}

function working(title, line, bar, onCancel) {
  const spinner = wrenchLoader(title);
  return h("section", { class: "card stack data-working" },
    h("div", { class: "prog" }, spinner, h("div", { class: "grow" }, h("b", {}, title), line)),
    bar,
    onCancel ? h("div", {}, h("button", { class: "btn", type: "button", onclick: onCancel }, "Cancel")) : null);
}

export async function yourDataPage(main, back) {
  let now = null;
  const page = h("div", { class: "stack-lg data-page" });
  const show = (...children) => {
    // each step slides in from the right, like the phone's PageTransition
    page.replaceChildren(...children.filter(Boolean));
    page.classList.remove("slide-in");
    void page.offsetWidth;
    page.classList.add("slide-in");
  };
  mount(main,
    h("button", { class: "btn ghost settings-back", type: "button", onclick: back }, icon("u-chevron_left"), "Settings"),
    h("div", { class: "page-head" }, h("h1", {}, "Your data")),
    page);

  // ------------------------------------------------------------------ start
  const start = (error) => {
    const errorLine = error ? h("p", { class: "update-error", role: "alert" }, error) : null;
    show(
      h("section", { class: "card stack" }, h("h2", {}, "Your data"),
        h("p", {}, "Your vehicles, records and documents are kept on this computer or server. They are never sent to us or to any cloud."),
        now ? h("p", { class: "muted small" }, nowLine(now)) : null,
        h("div", { class: "btn-row" },
          h("button", { class: "btn primary", type: "button", onclick: backUp }, icon("u-download"), "Back up"),
          h("button", { class: "btn", type: "button", onclick: chooseRestore }, icon("u-upload"), "Restore")),
        h("p", { class: "muted small" }, "Back up saves one file with everything: every account, vehicles, history, parts, specs, " +
          "reminders, the schedule, photos and documents. Restore puts all of it back, on this server or a new one."),
        errorLine));
  };

  // ------------------------------------------------------------------ back up
  async function backUp() {
    let job;
    try { job = await api("/api/backup/jobs", { method: "POST" }); } catch (e) { start(e.message); return; }
    const line = h("span", { class: "muted small", role: "status", "aria-live": "polite" }, "Starting…");
    const bar = h("div", { class: "pbar" }, h("i"));
    let cancelled = false;
    show(working("Making your backup", line, bar, async () => {
      cancelled = true;
      try { await api(`/api/backup/jobs/${job.id}`, { method: "DELETE" }); } catch { /* it ends on its own */ }
    }));
    while (page.isConnected) {
      await new Promise((r) => setTimeout(r, 600));
      try { job = await api(`/api/backup/jobs/${job.id}`); }
      catch (e) { if (cancelled) { start("Cancelled. No backup was made."); return; } start(e.message); return; }
      line.textContent = job.message || "";
      bar.firstChild.style.width = `${Math.max(5, Math.round((job.progress || 0) * 100))}%`;
      if (job.state === "working") continue;
      if (job.state !== "done") { start(job.message); return; }
      const url = `/api/backup/jobs/${job.id}/file`;
      const download = () => { const a = h("a", { href: url, download: job.name }); document.body.append(a); a.click(); a.remove(); };
      download();
      show(
        summaryCard("Your backup is ready", job.summary, `${job.name} · ${sizeText(job.bytes)}. Keep a copy somewhere safe, ` +
          "away from this computer, like a USB drive or cloud storage. Restore reads it back."),
        h("div", { class: "btn-row" },
          h("button", { class: "btn", type: "button", onclick: download }, icon("u-download"), "Download again"),
          h("button", { class: "btn primary", type: "button", onclick: () => start() }, "Done")));
      return;
    }
  }

  // ------------------------------------------------------------------ restore
  function chooseRestore() {
    const input = h("input", { type: "file", accept: ".rwbackup", hidden: true });
    input.addEventListener("change", () => { if (input.files[0]) upload(input.files[0]); input.remove(); });
    document.body.append(input);
    input.click();
  }

  function upload(file) {
    const line = h("span", { class: "muted small", role: "status", "aria-live": "polite" }, `Sending ${file.name}…`);
    const bar = h("div", { class: "pbar" }, h("i"));
    const xhr = new XMLHttpRequest();
    show(working("Reading the backup", line, bar, () => xhr.abort()));
    xhr.open("POST", "/api/backup/restore");
    xhr.setRequestHeader("Content-Type", "application/octet-stream");
    xhr.setRequestHeader("X-CSRF-Token", csrf());
    xhr.upload.onprogress = (e) => {
      if (!e.lengthComputable) return;
      bar.firstChild.style.width = `${Math.max(5, Math.round((e.loaded / e.total) * 100))}%`;
      line.textContent = e.loaded >= e.total ? "Checking the backup…" : `Sending ${file.name}: ${sizeText(e.loaded)} of ${sizeText(e.total)}`;
    };
    xhr.onabort = () => start("Cancelled. Nothing was changed.");
    xhr.onerror = () => start("The backup couldn't be sent to the server. Nothing was changed.");
    xhr.onload = () => {
      let body = null;
      try { body = JSON.parse(xhr.responseText); } catch { /* not JSON */ }
      if (xhr.status === 401) { location.hash = "#/login"; return; }
      if (xhr.status !== 200) { start(body?.detail || `This backup couldn't be read (${xhr.status}). Nothing was changed.`); return; }
      confirmRestore(body);
    };
    xhr.send(file);
  }

  function confirmRestore(c) {
    const made = madeOn(c.created);
    const replacing = hasData(now);
    const tick = h("input", { type: "checkbox", id: "restore-ok" });
    const go = h("button", { class: "btn danger", type: "button", disabled: replacing, onclick: () => applyRestore(c) },
      icon("u-upload"), replacing ? "Replace everything with this backup" : "Restore this backup");
    tick.addEventListener("change", () => { go.disabled = !tick.checked; });
    show(
      summaryCard(`This backup${made ? ` from ${made}` : ""}`, c, filesLine(c) + (c.app_version ? ` Made with version ${c.app_version}.` : "")),
      h("section", { class: "card stack" },
        replacing ? h("p", { class: "update-error" }, h("b", {}, "Restoring replaces everything on this server with this backup. " +
          "Vehicles, records and documents here now that aren't in the backup will be gone.")) : null,
        h("p", { class: "muted small" }, "Accounts and passwords come back as they were in the backup, so you may need to sign in again. " +
          "A phone that was connected after the backup was made needs to connect again. The data from before the restore is " +
          "kept in the before-restore folder next to the database until the next restore."),
        replacing ? h("label", { class: "check-row", for: "restore-ok" }, tick, h("span", {}, "I understand that everything on this server now will be replaced.")) : null,
        h("div", { class: "btn-row" }, go,
          h("button", { class: "btn", type: "button", onclick: async () => {
            try { await api(`/api/backup/restore/${c.id}`, { method: "DELETE" }); } catch { /* gone already */ }
            start();
          } }, "Cancel"))));
  }

  async function applyRestore(c) {
    show(working("Restoring", h("span", { class: "muted small" }, "Putting the vehicles, records, photos and documents back…"), null, null));
    try {
      await api(`/api/backup/restore/${c.id}/apply`, { method: "POST" });
    } catch (e) {
      if (e.status === 401) return;   // the backup's accounts are in place and this browser's sign-in wasn't one of them
      start(e.message); return;
    }
    show(h("section", { class: "card stack center" }, icon("u-check", "lg"),
      h("h2", {}, "Restored"),
      h("p", {}, "Everything from the backup is back. Reload to open it."),
      h("div", {}, h("button", { class: "btn primary", type: "button", onclick: () => { forgetMe(); location.hash = "#/"; location.reload(); } },
        "Reload Ratchet Wrench"))));
  }

  try { now = await api("/api/backup"); } catch (e) { showError(e); }
  start();
}

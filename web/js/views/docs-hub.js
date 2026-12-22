// docs-hub.js — Owner's Manual, Service Schedule and Warranty (issues #115-#118):
//   #/v/<id>/manual     #/v/<id>/schedule     #/v/<id>/warranty
//
// One screen for all three.  Not imported yet: "1. Find it" (where the maker keeps it) and
// "2. Read it" (a saved PDF, a new PDF, links or pasted text).  Reading runs on the server in the
// background with progress and Cancel (server/app/read_jobs.py); then the owner checks what was
// found and saves it.  Imported: the manual opens as pages (manual-viewer.js), the schedule as a
// mileage grid or a next-due list, the warranty as a coverage table that keeps counting down.
// There is no Replace: to use another document, delete it in Documents and import again.  What was
// saved from a deleted document stays.

import { api, getCatalog } from "../api.js";
import { h, icon, mount, modal, toast, showError, dateText, miles, today, segmented, filePicker } from "../ui.js";
import { wrenchLoader } from "../wrench-loader.js";
import * as S from "../schedule.js";
import * as W from "../warranty.js";
import { docName, imported, uses } from "../documents.js";
import { showManualReview, MANUAL_SECTIONS } from "./scan.js";
import { scheduleNotices, itemSheet, ruleText, dueText, STATE, documentsSheet } from "./schedule-view.js";
import { manualViewer } from "./manual-viewer.js";

export const DOCS = {
  manual: { title: "Owner's Manual", icon: "u-book", read: "Read Manual", search: "owner's manual",
    finds: "fluid types and capacities, tire sizes and pressures, bulbs and wiper sizes. You check each one before it's saved.",
    where: "Sign in if asked, then download the PDF, or copy the link to it." },
  schedule: { title: "Service Schedule", icon: "u-calendar", read: "Read Schedule", search: "maintenance schedule",
    finds: "every service the maker lists, even ones done only once, with its mileage and time interval. You check them before they count.",
    where: "The schedule is in the owner's manual or in a separate maintenance guide." },
  warranty: { title: "Warranty", icon: "u-shield", read: "Read Warranty", search: "warranty booklet",
    finds: "each coverage (Basic, Powertrain, Corrosion, Emissions…) with its years and miles. You check them before they're saved.",
    where: "The warranty is in a separate booklet, or in the warranty pages of the owner's manual." },
};
// Back to the screen as it is now (and out of "Import a New One").
const refresh = () => {
  const base = location.hash.split("?")[0];
  if (location.hash !== base) location.hash = base; else window.dispatchEvent(new HashChangeEvent("hashchange"));
};
const num = (n) => Number(n).toLocaleString("en-US");
const live = (x) => !x.deleted_at;

async function load(id) {
  const [v, catalog, atts, links, docs, items, settings, history, warranty, vehicles] = await Promise.all([
    api(`/api/vehicles/${id}`), getCatalog(), api(`/api/attachments?vehicle_id=${id}`), api(`/api/vehicles/${id}/links`).catch(() => ({})),
    api(`/api/schedule_docs?vehicle_id=${id}`), api(`/api/schedule_items?vehicle_id=${id}`), api(`/api/schedule_settings?vehicle_id=${id}`),
    api(`/api/entries?vehicle_id=${id}`), api(`/api/warranty_items?vehicle_id=${id}`), api("/api/vehicles")]);
  const d = { v, catalog, atts: atts.filter(live), links, docs: docs.filter(live), items: items.filter(live), settings: settings.find(live) || null,
    history, warranty: warranty.filter(live).sort((a, b) => (a.sort || 0) - (b.sort || 0)), vehicles: vehicles.filter(live) };
  d.has = imported(d.atts, d.docs, d.items, d.warranty);
  return d;
}

/** The three small buttons (Specs and the top of each screen): a green dot = imported. */
export function docTiles(vehicleId, has, current = null) {
  return h("nav", { class: "dtiles", "aria-label": "Documents" }, Object.entries(DOCS).map(([k, x]) => {
    const on = k === "manual" ? !!has.manual : has[k];
    return h("a", { class: "dt" + (k === current ? " on" : ""), href: `#/v/${vehicleId}/${k}`, "aria-current": k === current ? "page" : null },
      icon(x.icon), x.title, h("span", { class: "st" + (on ? " ok" : ""), title: on ? "Imported" : "Not imported yet", "aria-label": on ? "Imported" : "Not imported yet" }));
  }));
}

export async function docHubView(main, { params, query }) {
  const [id, kind] = params;
  const d = await load(id);
  const x = DOCS[kind];
  const back = h("a", { class: "back", href: `#/v/${id}/specs` }, icon("u-chevron_left"), "Specs");
  const head = h("div", { class: "page-head" }, h("div", {}, h("h1", {}, x.title)));
  const body = h("div", { class: "stack" });
  mount(main, back, head, docTiles(id, d.has, kind), h("div", { class: "also-slot" }, alsoCard(d, kind)), body);
  const has = kind === "manual" ? !!d.has.manual : d.has[kind];
  const running = sessionStorage.getItem(jobKey(id, kind));
  if (!has || running || query?.get("import")) {
    showImport(body, d, kind, { importNew: has, from: query?.get("from") });
    // Lines from an earlier read still waiting to be checked, a guide the manual points to…
    if (kind === "schedule") body.prepend(...scheduleNotices(d));
    return;
  }
  if (kind === "manual") manualViewer(body, d.has.manual);
  else if (kind === "schedule") scheduleSaved(body, d);
  else warrantySaved(body, d);
}

// What else was in the document just read (server: also_found): kept until it is checked or put away, so saving the
// specs doesn't lose the maintenance schedule or the warranty found in the same book (D187).
const alsoKey = (id) => `rw-also-${id}`;
const readAlso = (id) => { try { return JSON.parse(sessionStorage.getItem(alsoKey(id)) || "null"); } catch { return null; } };

function keepAlso(id, kind, result) {
  const attachment = result.attachment?.id || result.doc?.attachment_id || null;
  const old = readAlso(id);
  const a = result.also;
  if (!a) return;
  // The second part of the same document: only what is still open stays.
  if (old && attachment && old.attachment === attachment) sessionStorage.setItem(alsoKey(id), JSON.stringify({ ...old, [kind]: 0 }));
  else sessionStorage.setItem(alsoKey(id), JSON.stringify({ attachment, from: kind, schedule: a.schedule, warranty: a.warranty, named: a.warranty_named }));
}

export function alsoCard(d, kind = null) {
  const id = d.v.id;
  const a = readAlso(id);
  if (!a) return null;
  const lines = [];
  const go = (k, label) => (a.attachment
    ? h("a", { class: "btn small", href: `#/v/${id}/${k}?import=1&from=${encodeURIComponent(a.attachment)}` }, label)
    : h("a", { class: "btn small", href: `#/v/${id}/${k}?import=1` }, `Open ${DOCS[k].title}`));
  if (a.schedule && kind !== "schedule") lines.push(["u-calendar", `${a.schedule} maintenance item${a.schedule === 1 ? "" : "s"}`, go("schedule", "Check Maintenance")]);
  if (a.warranty && kind !== "warranty") lines.push(["u-shield", `${a.warranty} warranty coverage${a.warranty === 1 ? "" : "s"}`, go("warranty", "Check Warranty")]);
  if (a.named?.page && !d.has.warranty) {
    lines.push(["u-shield", `${a.named.names.length ? `It names these warranties: ${a.named.names.join(", ")}.` : "It mentions a warranty booklet."} The years and miles are in the separate booklet (PDF page ${a.named.page}).`,
      kind === "warranty" ? null : h("a", { class: "btn small", href: `#/v/${id}/warranty?import=1` }, "Add the Booklet")]);
  }
  if (!lines.length) return null;
  const card = h("section", { class: "card stack also" }, h("h2", {}, "Also in this document"),
    lines.map(([i, text, btn]) => h("div", { class: "row wrap" }, icon(i), h("span", { class: "grow" }, text), btn)),
    h("div", {}, h("button", { class: "linkish", type: "button", onclick: () => { sessionStorage.removeItem(alsoKey(id)); card.remove(); } }, "Not now")));
  return card;
}

const jobKey = (id, kind) => `rw-read-${id}-${kind}`;

/** "1. Find it" and "2. Read it", then the progress, then the review. */
function showImport(body, d, kind, { importNew = false, from = null } = {}) {
  const { v, links } = d;
  const x = DOCS[kind];
  const review = h("div", {});
  const name = [v.year, v.make, v.model].filter(Boolean).join(" ");
  const searchUrl = `https://www.google.com/search?q=${encodeURIComponent(`${name} ${x.search}`)}`;
  const find = h("section", { class: "card stack step" }, h("h2", {}, h("i", {}, "1"), "Find it"),
    h("p", {}, `Search the web for “${name} ${x.search}” on the maker's website. ${x.where}`),
    h("div", { class: "btn-row" }, links.owners
      ? h("a", { class: "btn", href: links.owners, target: "_blank", rel: "noopener noreferrer" }, icon("u-external"), `Open ${v.make} owners website`)
      : h("a", { class: "btn", href: searchUrl, target: "_blank", rel: "noopener noreferrer" }, icon("u-search"), "Search the web")),
    kind === "manual" ? h("details", { class: "manual-tips" }, h("summary", {}, "Which parts of the manual have the specs?"),
      h("ul", { class: "small" }, MANUAL_SECTIONS.map((s) => h("li", {}, s)))) : null);

  const pdfs = d.atts.filter((a) => a.category === "manual" && a.has_file && a.content_type === "application/pdf");
  const used = uses(d.atts, d.docs, d.warranty);
  const radios = pdfs.map((a, i) => ({ a, r: h("input", { type: "radio", name: "read-saved", value: a.id, checked: i === 0 }) }));
  const picker = filePicker({ accept: "application/pdf", multiple: false, label: `${x.title} (PDF)` });
  const urls = h("textarea", { class: "input", rows: 3, maxlength: 8000, placeholder: "https://…/manual.pdf\nor several pages, one link per line", "aria-label": "Links" });
  const pastes = [];
  const pasteBox = h("div", { class: "stack" });
  const addPaste = () => {
    const t = h("textarea", { class: "input", rows: 6, maxlength: 200000, "aria-label": `Pasted section ${pastes.length + 1}`,
      placeholder: pastes.length ? "Paste another section" : `Copy the ${kind === "warranty" ? "warranty coverage" : kind === "schedule" ? "maintenance schedule" : "“Specifications”"} pages and paste them here` });
    pastes.push(t);
    pasteBox.append(t);
  };
  addPaste();
  const panes = {
    saved: pdfs.length ? h("div", { class: "stack tight" }, radios.map(({ a, r }) => h("label", { class: "check" }, r,
      h("span", {}, docName(a, used[a.id]), h("span", { class: "muted small" },
        [a.page_count ? ` · ${a.page_count} pages` : "", a.size_bytes ? ` · ${(a.size_bytes / 1048576).toFixed(1)} MB` : ""].join(""))))))
      : null,
    pdf: h("div", { class: "stack" }, picker.el, h("p", { class: "muted small" }, "Any size: a big manual just takes longer. Saved in Documents.")),
    links: h("div", { class: "stack" }, urls, h("p", { class: "muted small" }, "Some websites block apps from reading their manuals, even when the link opens in your browser. For the best results, download the PDF and upload it here.")),
    text: h("div", { class: "stack" }, pasteBox, h("div", {}, h("button", { class: "btn small", type: "button", onclick: addPaste }, icon("u-plus"), "Add Another Section")),
      h("p", { class: "muted small" }, "Works with any manual, including ones that only open in a browser: select the text, copy, paste.")),
  };
  const tabs = [["saved", "Saved PDF"], ["pdf", "Upload PDF"], ["links", "From links"], ["text", "Paste text"]].filter(([k]) => panes[k]);
  let mode = tabs[0][0];
  const paneBox = h("div", {});
  const show = (k) => { mode = k; mount(paneBox, panes[k]); };
  show(mode);
  const seg = segmented(tabs.map(([value, label]) => ({ value, label })), mode, show, "How to read it");

  const progress = h("div", {});
  const readBtn = h("button", { class: "btn primary", type: "button", onclick: () => start() }, icon(x.icon), x.read);
  const read = h("section", { class: "card stack step" }, h("h2", {}, h("i", {}, "2"), "Read it"), seg, paneBox,
    h("p", { class: "muted small" }, `Finds ${x.finds}`),
    h("div", { class: "btn-row" }, readBtn, importNew ? h("button", { class: "btn", type: "button", onclick: refresh }, "Cancel") : null));

  mount(body, h("div", { class: "g2" }, find, read), progress, review);

  async function start() {
    const fd = new FormData();
    if (mode === "saved") fd.append("attachment_id", radios.find((r) => r.r.checked)?.a.id || "");
    else if (mode === "pdf") { const [f] = picker.files(); if (!f) { toast("Choose the PDF first", "error"); return; } fd.append("file", f); }
    else if (mode === "links") { if (!urls.value.trim()) { toast("Paste the link first", "error"); return; } fd.append("urls", urls.value); }
    else {
      const texts = pastes.map((t) => t.value).filter((t) => t.trim());
      if (!texts.length) { toast("Paste the text first", "error"); return; }
      texts.forEach((t) => fd.append("text", t));
    }
    readBtn.disabled = true;
    mount(review);
    try {
      const job = await api(`/api/vehicles/${v.id}/read/${kind}`, { method: "POST", body: fd });
      sessionStorage.setItem(jobKey(v.id, kind), job.id);
      follow(job.id);
    } catch (e) { showError(e); readBtn.disabled = false; }
  }

  // Follow a reading (also one started before this screen was left).
  function follow(jobId) {
    readBtn.disabled = true;
    const label = h("strong", {}, "Starting…");
    const bar = h("i", {});
    const cancel = h("button", { class: "btn", type: "button", onclick: async () => {
      cancel.disabled = true;
      try { await api(`/api/read-jobs/${jobId}`, { method: "DELETE" }); } catch { /* finished meanwhile */ }
    } }, "Cancel");
    const loader = wrenchLoader("Reading");
    loader.classList.add("small");
    mount(progress, h("section", { class: "card prog", "aria-live": "polite" }, loader,
      h("div", { class: "grow" }, label, h("div", { class: "pbar" }, bar),
        h("span", { class: "muted small" }, "Runs on your server. You can leave this screen; it keeps going.")), cancel));
    let stopped = false;
    let misses = 0;
    const done = () => { stopped = true; sessionStorage.removeItem(jobKey(v.id, kind)); mount(progress); readBtn.disabled = false; };
    const tick = async () => {
      if (stopped || !progress.isConnected) return;
      let j;
      try { j = await api(`/api/read-jobs/${jobId}`); misses = 0; } catch (e) {
        if (e.status === 404) { done(); toast("That reading was lost (the server restarted). Please read it again.", "error"); return; }
        if (e.status === 401 || e.status === 403) { done(); showError(e); return; }
        // A missed check (Wi-Fi blip, the server busy) doesn't stop a long reading: it keeps going on the server,
        // so keep asking, a little less often each time (issue #115).
        misses += 1;
        label.textContent = "Still working… (reconnecting)";
        setTimeout(tick, Math.min(600 * 2 ** misses, 15000));
        return;
      }
      if (j.state === "running") {
        const pct = j.total ? Math.min(100, Math.round((j.done / j.total) * 100)) : null;
        if (j.stage === "download") label.textContent = j.total ? `Downloading… ${(j.done / 1048576).toFixed(1)} of ${(j.total / 1048576).toFixed(1)} MB` : `Downloading… ${(j.done / 1048576).toFixed(1)} MB`;
        else if (j.stage === "read") label.textContent = j.total ? `Reading page ${num(j.done)} of ${num(j.total)}` : "Opening the PDF…";
        else if (j.stage === "find") label.textContent = kind === "manual" ? "Looking for the specs…" : kind === "schedule" ? "Looking for the schedule…" : "Looking for the coverages…";
        else label.textContent = "Starting…";
        bar.style.width = `${j.stage === "find" ? 100 : pct ?? 5}%`;
        setTimeout(tick, 600);
        return;
      }
      done();
      if (j.state === "cancelled") { toast("Stopped"); return; }
      if (j.state === "error") { toast(j.error || "Reading failed", "error"); return; }
      showResult(j.result);
    };
    tick();
  }

  function showResult(result) {
    keepAlso(v.id, kind, result);
    const slot = body.previousElementSibling;
    if (slot) mount(slot, alsoCard(d, kind));
    if (kind === "manual") {
      const labels = Object.fromEntries(d.catalog.specs.map((s) => [s.key, s.label]));
      showManualReview(review, v, result, labels, { after: refresh });
      // The page moves down to the specs, past the card: say it here too.
      const more = [[result.also?.schedule, "maintenance item"], [result.also?.warranty, "warranty coverage"]].filter(([n]) => n)
        .map(([n, word]) => `${n} ${word}${n === 1 ? "" : "s"}`);
      if (more.length) review.prepend(h("p", { class: "card review-more" }, `This manual also has ${more.join(" and ")}. You can check them after you save the specs.`));
    } else if (kind === "schedule") scheduleReview(review, d, result);
    else warrantyReview(review, d, result);
  }

  const running = sessionStorage.getItem(jobKey(v.id, kind));
  if (running) follow(running);
  else if (from && pdfs.some((a) => a.id === from)) {
    // "Check Maintenance" after another part of the same document was read: read it at once.
    radios.forEach((x) => { x.r.checked = x.a.id === from; });
    history.replaceState(null, "", `${location.hash.split("?")[0]}?import=1`);
    start();
  }
}

// ---------------------------------------------------------------------------
// Service Schedule
// ---------------------------------------------------------------------------
function shownRows(d) {
  const inUse = d.docs.filter((x) => x.in_use);
  const items = d.items.filter((i) => inUse.some((x) => x.id === i.doc_id));
  return { inUse, items, rows: S.view({ items, history: d.history, settings: d.settings, vehicle: d.v, today: today() }) };
}

const colText = (p, unit) => (unit === "km" || p % 1000 ? num(p) : `${num(p / 1000)}k`);

/**
 * The grid: one row per line, one column per milestone.  `checks` adds a tick box per row (review).  A "Now" marker sits
 * where the vehicle's mileage falls, and the grid opens scrolled to it (D148).
 */
function gridTable(rows, unit, mileage, checks = null) {
  const g = S.grid(rows.map((r) => r.item), unit, mileage);
  const cls = (p) => (p === g.next ? "c now" : mileage != null && p <= mileage ? "c past" : "c");
  const here = mileage != null ? g.cols.findIndex((p) => p > mileage) : -1;   // the marker goes before this column
  const cells = (make) => g.cols.flatMap((p, i) => (i === here ? [make(null), make(p)] : [make(p)]));
  const marker = h("th", { class: "here", scope: "col", title: `${miles(mileage ?? 0, unit)} now` }, "Now", h("span", { class: "nx" }, colText(mileage ?? 0, unit)));
  const table = h("table", { class: "grid-t" },
    h("thead", {}, h("tr", {}, checks ? h("th", {}, "") : null, h("th", { class: "svc" }, "Service"),
      cells((p) => (p == null ? marker : h("th", { class: cls(p), scope: "col" }, colText(p, unit), p === g.next ? h("span", { class: "nx" }, "next") : null))))),
    h("tbody", {}, rows.map((r, i) => h("tr", {}, checks ? h("td", {}, checks[i]) : null,
      h("td", { class: "svc" }, h("strong", {}, r.item.name), h("span", { class: "muted small" }, ruleText(r.item.rule).first
        ? `First ${ruleText(r.item.rule).first}, then ${ruleText(r.item.rule).then.toLowerCase()}` : ruleText(r.item.rule).then)),
      cells((p) => (p == null ? h("td", { class: "here" }) : h("td", { class: cls(p) }, g.hits[r.item.id]?.includes(p) ? h("span", { class: "gdot", title: `At ${miles(p, unit)}` }) : null)))))));
  const wrap = h("div", { class: "grid-wrap" }, table);
  if (here >= 0) {
    // Once it's on screen: the marker just right of the service names, with one milestone behind it in view.
    requestAnimationFrame(() => requestAnimationFrame(() => {
      const svc = table.querySelector("th.svc");
      const col = marker.previousElementSibling;
      const left = (col && col.classList.contains("c") ? col.offsetLeft : marker.offsetLeft) - (svc ? svc.offsetWidth : 0);
      wrap.scrollLeft = Math.max(0, left);
    }));
  }
  return { g, el: wrap };
}

function scheduleSaved(body, d) {
  const { v } = d;
  const unit = v.mileage_unit || "mi";
  const { inUse, rows } = shownRows(d);
  let layout = sessionStorage.getItem("rw-sched-layout") || "grid";
  const notices = scheduleNotices(d);
  const pages = inUse.map((x) => x.state_page).filter(Boolean);
  const source = h("span", { class: "muted small" }, `From ${inUse.map((x) => x.title || "the document").join(", ")}${pages.length ? `, ${pages.join(", ")}` : ""} · `,
    h("button", { class: "linkish", type: "button", onclick: () => documentsSheet(d) }, "Source"));
  const view = h("div", {});
  const draw = () => {
    if (!rows.length) { mount(view, h("p", { class: "muted center" }, "No accepted items yet.")); return; }
    if (layout === "grid") {
      const { el } = gridTable(rows, unit, v.current_mileage);
      mount(view, h("section", { class: "card" }, el,
        h("p", { class: "muted small grid-key" }, h("span", { class: "gdot" }), " due at that mileage · “Now” marks where the vehicle is; the highlighted column is your next milestone; faded columns are behind you",
          v.current_mileage != null ? ` (${miles(v.current_mileage, unit)} now).` : ".")));
    } else mount(view, nextDueTable(d, rows, unit));
  };
  const seg = segmented([{ value: "grid", label: "Mileage grid" }, { value: "next", label: "Next due" }], layout,
    (x) => { layout = x; sessionStorage.setItem("rw-sched-layout", x); draw(); }, "Layout");
  draw();
  mount(body, goneLine(d, "schedule"), ...notices, h("div", { class: "bar2" }, seg, source), view);
}

function nextDueTable(d, rows, unit) {
  const [cls] = [(r) => STATE[r.due.state]];
  return h("section", { class: "card tbl" }, h("table", { class: "data-t" },
    h("thead", {}, h("tr", {}, h("th", {}, "Next due"), h("th", {}, "Service"), h("th", {}, "Interval"), h("th", {}, "Last done"), h("th", {}, "Status"), h("th", {}, ""))),
    h("tbody", {}, rows.map((r) => {
      const t = ruleText(r.item.rule);
      const [label, pill] = cls(r);
      const last = r.due.last;
      const at = [r.due.due_d != null ? miles(r.due.due_d, unit) : "", r.due.due_date ? dateText(r.due.due_date) : ""].filter(Boolean).join(" or ");
      return h("tr", { class: "hov", tabindex: "0", onclick: (e) => { if (!e.target.closest("a,button")) itemSheet(d, r, unit); },
        onkeydown: (e) => { if (e.key === "Enter") itemSheet(d, r, unit); } },
      h("td", {}, h("strong", {}, at || dueText(r, unit))), h("td", {}, r.item.name),
      h("td", { class: "muted" }, t.first ? `First ${t.first}, then ${t.then.toLowerCase()}` : t.then),
      h("td", {}, last ? `${dateText(last.date)}${last.mileage != null ? ` · ${miles(last.mileage, unit)}` : ""}` : "Never"),
      h("td", {}, h("span", { class: `pill ${pill}` }, label)),
      h("td", { class: "n" }, r.item.type_key ? h("a", { class: "btn small", href: `#/v/${d.v.id}/entry/new?type=${encodeURIComponent(r.item.type_key)}` }, "Log Service") : null));
    }))));
}

/** After reading: the lines found, as the grid, each with a tick box; Save accepts the ticked ones. */
function scheduleReview(box, d, result) {
  const { v } = d;
  const unit = v.mileage_unit || "mi";
  const doc = result.doc;
  const pending = result.items.filter((i) => i.review === "pending");
  if (doc.fit === "mismatch" || doc.state === "points_elsewhere" || doc.state === "none_found" || !pending.length) {
    const why = doc.fit === "mismatch" ? `${doc.title || "This document"} is for a different vehicle, so its items aren't used.`
      : doc.state === "points_elsewhere" ? `${doc.title || "This document"} puts the schedule in another document${doc.points_to ? `: ${doc.points_to}` : ""}. Read that one too.`
        : !pending.length && result.items.length ? "Everything in it was already checked." : "No maintenance schedule was found in it.";
    mount(box, h("section", { class: "card notice" }, icon("u-warning"), h("div", { class: "grow" }, h("p", {}, why),
      h("div", { class: "btn-row" }, h("button", { class: "btn", type: "button", onclick: refresh }, "OK")))));
    return;
  }
  const rows = pending.map((item) => ({ item }));
  const checks = pending.map((i) => h("input", { type: "checkbox", class: "chk", checked: i.confidence === "stated", "aria-label": `Keep ${i.name}` }));
  const { el } = gridTable(rows, unit, v.current_mileage, checks);
  const save = h("button", { class: "btn primary", type: "button", onclick: async () => {
    save.disabled = true;
    try {
      for (let n = 0; n < pending.length; n++) {
        await api(`/api/schedule_items/${pending[n].id}`, { method: "PATCH", body: { review: checks[n].checked ? "accepted" : "not_applicable" } });
      }
      // The new schedule takes over from an older one (what you logged stays; the older one stays in Source).
      if (doc.state === "included" || doc.state === "partial") {
        for (const old of d.docs.filter((x) => x.id !== doc.id && x.in_use && (x.state === "included" || x.state === "partial"))) {
          await api(`/api/schedule_docs/${old.id}`, { method: "PATCH", body: { in_use: false } });
        }
      }
      toast(`${checks.filter((c) => c.checked).length} services saved`);
      refresh();
    } catch (e) { showError(e); save.disabled = false; }
  } }, icon("u-check"), "Save Schedule");
  mount(box, h("section", { class: "card stack" }, h("h2", {}, `Found ${pending.length} services · check the grid, then save`),
    h("p", { class: "muted small" }, "Untick anything that doesn't apply to this vehicle. Lines read with less certainty start unticked: open the schedule's pages to check them."),
    el, h("div", { class: "btn-row" }, save, h("button", { class: "btn", type: "button", onclick: refresh }, "Cancel"))));
  box.scrollIntoView({ behavior: "smooth" });
}

// ---------------------------------------------------------------------------
// Warranty
// ---------------------------------------------------------------------------
function warrantyRows(list, ctx, checks = null) {
  const unit = ctx.unit;
  return h("table", { class: "data-t warr" },
    h("thead", {}, h("tr", {}, checks ? h("th", {}, "") : null, h("th", {}, "Coverage"), h("th", {}, "Term"), h("th", { class: "w-left" }, "Left"), h("th", {}, "Status"), h("th", {}, "Printed"))),
    h("tbody", {}, list.map((w, i) => {
      const s = W.status(w, { ...ctx, start_date: w.start_date ?? ctx.start_date, start_mileage: w.start_mileage ?? ctx.start_mileage });
      const bar = h("i", {});
      // Ended: a full red bar; near the end: orange; otherwise green (D148).
      bar.style.width = `${s.state === "ended" ? 100 : Math.round((s.left ?? 0) * 100)}%`;
      const tone = s.state === "ended" ? " end" : s.near ? " near" : s.state === "active" ? "" : " x";
      const ends = [s.ends_date ? dateText(s.ends_date) : "", s.ends_d != null ? `at ${miles(s.ends_d, unit)}` : ""].filter(Boolean);
      const text = s.state === "active" ? `Ends ${ends.join(" or ")}${ends.length > 1 ? ", whichever comes first" : ""}${s.needs_date ? " (by miles; set the in-service date to count the years)" : ""}`
        : s.state === "ended" ? `Ended ${s.ended_by === "distance" ? `at ${miles(s.ends_d, unit)}` : dateText(s.ends_date)}`
          : "Set the in-service date to count it";
      return h("tr", {}, checks ? h("td", {}, checks[i]) : null, h("td", {}, h("strong", {}, w.name)), h("td", {}, W.termText(w)),
        h("td", {}, h("div", { class: "wbar" + tone }, bar), h("span", { class: "muted small" }, text)),
        h("td", {}, h("span", { class: `pill ${s.state === "active" ? "ok" : s.state === "ended" ? "overdue" : ""}` }, s.state === "active" ? "Active" : s.state === "ended" ? "Ended" : "Unknown")),
        h("td", { class: "muted small" }, w.page ? `p. ${w.page}` : "", w.quote ? h("span", { class: "quote", title: w.quote }, ` · “${w.quote.length > 60 ? `${w.quote.slice(0, 60)}…` : w.quote}”`) : null));
    })));
}

function warrantyCtx(d) {
  const { v } = d;
  const first = d.warranty[0];
  return { today: today(), mileage: v.current_mileage ?? null, unit: v.mileage_unit || "mi",
    start_date: first?.start_date || W.inService(v), start_mileage: first?.start_mileage ?? (W.inService(v) ? (v.purchase_mileage ?? 0) : 0) };
}

function warrantySaved(body, d) {
  const { v } = d;
  const ctx = warrantyCtx(d);
  const change = h("button", { class: "linkish", type: "button", onclick: () => editStart(d, ctx) }, ctx.start_date ? "Change" : "Set the in-service date");
  // Without the in-service date the years can't be counted: ask for it up front (D148).
  const ask = !ctx.start_date && d.warranty.some((w) => w.months)
    ? h("section", { class: "card notice" }, icon("u-calendar"), h("div", { class: "grow" },
      h("strong", {}, "Set the in-service date"),
      h("p", { class: "small" }, "Warranties count from the day the vehicle was first sold (its in-service date). Until it's set, coverage is counted by the miles only, and a coverage with years only shows as Unknown."),
      h("div", { class: "btn-row" }, h("button", { class: "btn primary", type: "button", onclick: () => editStart(d, ctx) }, "Set In-Service Date"))))
    : null;
  mount(body, goneLine(d, "warranty"), ask,
    h("div", { class: "bar2" }, h("span", { class: "pill ok" }, "Imported"),
      h("span", { class: "muted small" }, [ctx.start_date ? `In service ${dateText(ctx.start_date)}` : "In-service date not set",
        v.current_mileage != null ? `${miles(v.current_mileage, ctx.unit)} now` : null, "booklet saved in Documents"].filter(Boolean).join(" · "), " · "), change),
    h("section", { class: "card tbl" }, warrantyRows(d.warranty, ctx)));
}

async function editStart(d, ctx) {
  const date = h("input", { class: "input", type: "date", value: ctx.start_date || "", "aria-label": "In-service date" });
  const mi = h("input", { class: "input", inputmode: "numeric", value: ctx.start_mileage ?? 0, "aria-label": "Mileage then" });
  const ok = await modal({ title: "In-Service Date", body: h("div", { class: "stack" },
    h("p", { class: "muted small" }, "Warranties count from the day the vehicle was first sold or put in service, and its mileage then."),
    h("label", { class: "field" }, h("span", {}, "In-service date"), date), h("label", { class: "field" }, h("span", {}, `Mileage then (${ctx.unit})`), mi)),
  actions: [{ label: "Cancel", value: false }, { label: "Save", primary: true, value: true }] });
  if (!ok) return;
  const start_mileage = parseInt(String(mi.value).replace(/\D/g, ""), 10) || 0;
  try {
    for (const w of d.warranty) await api(`/api/warranty_items/${w.id}`, { method: "PATCH", body: { start_date: date.value || null, start_mileage } });
    refresh();
  } catch (e) { showError(e); }
}

function warrantyReview(box, d, result) {
  const { v } = d;
  const items = result.items || [];
  if (!items.length) {
    mount(box, h("section", { class: "card notice" }, icon("u-warning"), h("div", { class: "grow" },
      h("p", {}, result.readable_pages === 0 ? "This PDF has no readable text (it may be a scan of paper pages)." : "No warranty coverages with years or miles were found in it. Try the warranty booklet's coverage pages, or paste them."),
      h("div", { class: "btn-row" }, h("button", { class: "btn", type: "button", onclick: refresh }, "OK")))));
    return;
  }
  const ctx = warrantyCtx(d);
  const checks = items.map((i) => h("input", { type: "checkbox", class: "chk", checked: true, "aria-label": `Keep ${i.name}` }));
  const date = h("input", { class: "input", type: "date", value: ctx.start_date || "", "aria-label": "In-service date" });
  const mi = h("input", { class: "input", inputmode: "numeric", value: ctx.start_mileage ?? 0, "aria-label": "Mileage then" });
  const save = h("button", { class: "btn primary", type: "button", onclick: async () => {
    const keep = items.filter((_, n) => checks[n].checked);
    if (!keep.length) { toast("Nothing selected to save", "error"); return; }
    save.disabled = true;
    const start_mileage = parseInt(String(mi.value).replace(/\D/g, ""), 10) || 0;
    try {
      for (const [n, it] of keep.entries()) {
        const body = { vehicle_id: v.id, attachment_id: result.attachment?.id || null, key: it.key, name: it.name, months: it.months, distance: it.distance,
          unit: it.unit || "", start_date: date.value || null, start_mileage, page: it.page, quote: it.quote, sort: n };
        // A newer booklet updates the coverage it shares with the old one; the rest stay.
        const old = d.warranty.find((w) => w.key === it.key);
        if (old) await api(`/api/warranty_items/${old.id}`, { method: "PATCH", body });
        else await api("/api/warranty_items", { method: "POST", body });
      }
      toast(`${keep.length} coverage${keep.length === 1 ? "" : "s"} saved`);
      refresh();
    } catch (e) { showError(e); save.disabled = false; }
  } }, icon("u-check"), "Save Warranty");
  mount(box, h("section", { class: "card stack" }, h("h2", {}, "Found in the warranty · untick anything that doesn't apply"),
    h("div", { class: "row wrap" }, h("label", { class: "field" }, h("span", {}, "In-service date"), date),
      h("label", { class: "field" }, h("span", {}, `Mileage then (${ctx.unit})`), mi)),
    h("p", { class: "muted small" }, "Coverages count from the day the vehicle was first sold or put in service."),
    h("div", { class: "tbl" }, warrantyRows(items.map((i) => ({ ...i, start_date: null, start_mileage: null })), ctx, checks)),
    h("div", { class: "btn-row" }, save, h("button", { class: "btn", type: "button", onclick: refresh }, "Cancel"))));
  box.scrollIntoView({ behavior: "smooth" });
}

/** Shown when the document a saved schedule or warranty came from was deleted. */
function goneLine(d, kind) {
  if (!d.has.gone[kind]) return null;
  return h("div", { class: "bar2 gone" }, h("span", { class: "muted small" }, "The document this came from was deleted. What you saved stays."),
    h("a", { class: "btn small", href: `#/v/${d.v.id}/${kind}?import=1` }, "Import a New One"));
}

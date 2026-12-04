// schedule-view.js — the Service Schedule (issue #82): #/v/<id>/schedule
//
// The maker's maintenance schedule for one vehicle, read from its owner's
// manual or separate guide (server/app/schedules.py).  What is due, and in
// which order, comes from ../schedule.js (the same rules as the phone).
// Nothing the reader found counts until the owner accepts it (Check Items).

import { api, getCatalog } from "../api.js";
import { h, icon, mount, modal, toast, showError, confirmBox, dateText, miles, today, vehicleName, segmented, filePicker, emptyState } from "../ui.js";
import * as S from "../schedule.js";

const STATE = {
  overdue: ["Overdue", "overdue"], soon: ["Due Soon", "due_soon"], car: ["Set by Car", "info"], oil: ["With Oil Change", "info"],
  ok: ["Upcoming", "ok"], unknown: ["Not Started", ""], manual: ["See Manual", ""], done: ["Complete", "ok"],
};
const DOC_STATE = { included: ["Schedule in It", "ok"], points_elsewhere: ["Points to Guide", "due_soon"], partial: ["Partly", "due_soon"], none_found: ["None Found", ""] };
const DOC_TYPE = { owners_manual: "Owner's Manual", maintenance_guide: "Maintenance Guide", service_book: "Service Book", supplement: "Supplement" };
const refresh = () => window.dispatchEvent(new HashChangeEvent("hashchange"));
const num = (n) => Number(n).toLocaleString();

async function load(id) {
  const [v, catalog, docs, items, settings, history, vehicles] = await Promise.all([
    api(`/api/vehicles/${id}`), getCatalog(), api(`/api/schedule_docs?vehicle_id=${id}`), api(`/api/schedule_items?vehicle_id=${id}`),
    api(`/api/schedule_settings?vehicle_id=${id}`), api(`/api/entries?vehicle_id=${id}`), api("/api/vehicles")]);
  const live = (x) => !x.deleted_at;
  return { v, catalog, docs: docs.filter(live), items: items.filter(live), settings: settings.find(live) || null, history, vehicles: vehicles.filter(live) };
}

/** A rule as the manual states it ("Every 5,000 mi or 6 months"). */
export function ruleText(rule) {
  const r = S.parseRule(rule);
  const u = r.u || "mi";
  const both = (d, m) => [d ? `${num(d)} ${u}` : "", m ? `${m} month${m === 1 ? "" : "s"}` : ""].filter(Boolean).join(" or ");
  if (r.t === "every") return { first: r.fd || r.fm ? both(r.fd, r.fm) : null, then: `Every ${both(r.d, r.m)}` };
  if (r.t === "points") return { first: null, then: `At ${(r.d || []).map(num).join(", ")} ${u}` };
  if (r.t === "with") return { first: null, then: "With every oil change" };
  if (r.t === "monitor") return { first: null, then: "When the car's maintenance reminder comes on" + (r.d || r.m ? `, at most every ${both(r.d, r.m)}` : "") };
  return { first: null, then: "As stated in the manual" };
}

/** When a line is due, in words. */
function dueText(row, unit) {
  const d = row.due;
  const at = [d.due_d != null ? `at ${miles(d.due_d, unit)}` : "", d.due_date ? `by ${dateText(d.due_date)}` : ""].filter(Boolean).join(" or ");
  if (d.state === "overdue") return d.left_d != null && d.left_d < 0 ? `Overdue by ${miles(-d.left_d, unit)}` : `Overdue since ${dateText(d.due_date)}`;
  if (d.state === "soon" || d.state === "ok") return `Due ${at}` + (d.left_d != null && d.left_d >= 0 ? ` · ${miles(d.left_d, unit)} left` : "");
  if (d.state === "car") return "When the car's maintenance reminder comes on" + (at ? `, at the latest ${at}` : "");
  if (d.state === "oil") return "With every oil change";
  if (d.state === "done") return "Every scheduled point is done";
  if (d.state === "manual") return "See the page in the manual";
  return "Log it once to start counting";
}

export async function scheduleView(main, { params }) {
  const [id] = params;
  const d = await load(id);
  const { v, docs, items } = d;
  const unit = v.mileage_unit || "mi";
  const back = h("a", { class: "back", href: `#/v/${id}/specs` }, icon("u-chevron_left"), vehicleName(v));
  const head = h("div", { class: "page-head" }, h("div", {}, h("h1", {}, "Service Schedule")));
  if (!docs.length) {
    mount(main, back, head, emptyState("u-book", "No Schedule Yet", "Add the owner's manual or the maintenance guide. Each item it lists is checked by you before it counts.",
      h("button", { class: "btn primary", type: "button", onclick: () => addDocument(d) }, icon("u-plus"), "Add Document")));
    return;
  }
  const inUse = docs.filter((x) => x.in_use);
  const useItems = items.filter((i) => inUse.some((x) => x.id === i.doc_id));
  const pending = useItems.filter((i) => i.review === "pending");
  const qs = S.questions(useItems, d.settings);
  const unanswered = qs.filter((q) => !q.answer);
  const hasSchedule = inUse.some((x) => x.state === "included" || x.state === "partial");
  const pointer = inUse.find((x) => x.state === "points_elsewhere" || (x.state === "partial" && x.points_to));
  const mismatch = docs.filter((x) => x.fit === "mismatch");

  const notices = [];
  for (const x of mismatch) notices.push(h("div", { class: "notice" }, icon("u-warning"),
    h("div", { class: "grow" }, h("p", {}, h("strong", {}, `${x.title || "A document"} doesn't match this vehicle.`), " Its items aren't used."),
      h("button", { class: "btn small", type: "button", onclick: () => fitSheet(d, x) }, "Review"))));
  if (pointer && !hasSchedule) notices.push(guideCard(d, pointer));
  if (pending.length) notices.push(h("div", { class: "notice info" }, icon("u-info"),
    h("div", { class: "grow" }, h("p", {}, `${pending.length} item${pending.length === 1 ? "" : "s"} to check against the ${pending.length === 1 ? "page" : "pages"} they came from.`),
      h("button", { class: "btn small primary", type: "button", onclick: () => checkItems(d, pending) }, "Check Items"))));
  else if (unanswered.length) notices.push(h("div", { class: "notice info" }, icon("u-info"),
    h("div", { class: "grow" }, h("p", {}, `${unanswered.length} question${unanswered.length === 1 ? "" : "s"} about this vehicle decide which items apply.`),
      h("button", { class: "btn small primary", type: "button", onclick: () => setUp(d, qs) }, "Set Up Schedule"))));

  const rows = S.view({ items: useItems, history: d.history, settings: d.settings, vehicle: v, today: today() });
  const conds = [...new Set(inUse.flatMap((x) => String(x.conditions || "").split(",").filter(Boolean)))];
  const on = String(d.settings?.conditions || "").split(",").filter(Boolean);
  const driving = conds.length ? h("button", { class: "btn small drive-chip", type: "button", "aria-haspopup": "dialog", onclick: () => drivingSheet(d, conds, useItems) },
    `Driving: ${on.length ? (on.length === 1 ? S.CONDITIONS.find(([k]) => k === on[0])?.[1] || on[0] : `${on.length} conditions`) : "Normal"}`, icon("u-chevron_down")) : null;

  // Next Up is shown once, above the list.
  const next = rows.find((r) => ["overdue", "soon", "ok"].includes(r.due.state));
  const list = h("div", { class: "sched-list" });
  const filters = { due: (r) => r.due.state === "overdue" || r.due.state === "soon", all: () => true, done: (r) => !!r.due.last || r.due.state === "done" };
  let filter = rows.some((r) => r !== next && filters.due(r)) ? "due" : "all";
  const draw = () => {
    const shown = rows.filter((r) => r !== next && filters[filter](r));
    mount(list, shown.length ? shown.map((r) => itemRow(d, r, unit))
      : h("p", { class: "muted center" }, filter === "due" ? (next ? "Nothing else is due." : "Nothing is due.") : filter === "done" ? "Nothing logged yet." : "No accepted items yet."));
  };
  const chips = segmented([{ value: "due", label: "Due" }, { value: "all", label: "All" }, { value: "done", label: "Done" }], filter, (x) => { filter = x; draw(); }, "Show");
  draw();

  const hero = heroCard(d, next, v, unit);
  const footer = h("p", { class: "muted small sched-source" }, `From ${inUse.map((x) => x.title || DOC_TYPE[x.doc_type] || "Document").join(", ") || "no document"} · `,
    h("button", { class: "linkish", type: "button", onclick: () => documentsSheet(d) }, "Source"));
  mount(main, back, head, h("div", { class: "stack" }, ...notices,
    rows.length ? h("div", { class: "row between wrap" }, chips, driving) : null,
    rows.length ? hero : null, rows.length ? h("div", { class: "card flat" }, list) : null, footer));
}

function heroCard(d, r, v, unit) {
  if (!r) return null;
  const last = r.due.last;
  let pct = null;
  if (last?.mileage != null && r.due.due_d != null && v.current_mileage != null && r.due.due_d > last.mileage)
    pct = Math.max(0, Math.min(1, (v.current_mileage - last.mileage) / (r.due.due_d - last.mileage)));
  const [label, cls] = STATE[r.due.state];
  return h("button", { class: `card sched-hero ${cls}`, type: "button", onclick: () => itemSheet(d, r, unit) }, h("p", { class: "muted small" }, "Next Up"),
    h("div", { class: "row between" }, h("h2", {}, r.item.name), h("span", { class: `pill ${cls}` }, label)),
    h("p", {}, dueText(r, unit)),
    pct != null ? h("div", { class: "meter", role: "meter", "aria-valuemin": "0", "aria-valuemax": "100", "aria-valuenow": String(Math.round(pct * 100)), "aria-label": "Distance used since last done" },
      h("span", { style: `width:${Math.round(pct * 100)}%` })) : null);
}

function itemRow(d, r, unit) {
  const [label, cls] = STATE[r.due.state];
  return h("button", { class: "sched-row", type: "button", onclick: () => itemSheet(d, r, unit) },
    h("span", { class: `dot ${cls}`, "aria-hidden": "true" }),
    h("span", { class: "grow" }, h("strong", {}, r.item.name), h("span", { class: "muted small" }, dueText(r, unit) + (r.check ? " · Check it applies" : ""))),
    h("span", { class: `pill ${cls}` }, label));
}

function docOf(d, item) { return d.docs.find((x) => x.id === item.doc_id); }

function quoteBlock(d, item) {
  const doc = docOf(d, item);
  return item.quote ? h("blockquote", { class: "sched-quote" }, `“${item.quote}”`,
    h("cite", {}, [doc?.title || "Manual", item.page].filter(Boolean).join(" · "))) : null;
}

async function itemSheet(d, r, unit) {
  const it = r.item;
  const t = ruleText(it.rule);
  const typeLabel = d.catalog.types.find((x) => x.key === it.type_key)?.label;
  const last = r.due.last;
  const dl = h("dl", { class: "sched-facts" },
    t.first ? [h("dt", {}, "First"), h("dd", {}, t.first)] : null,
    h("dt", {}, t.first ? "Then" : "When"), h("dd", {}, t.then),
    h("dt", {}, "Last Done"), h("dd", {}, last ? `${dateText(last.date)}${last.mileage != null ? ` · ${miles(last.mileage, unit)}` : ""}` : "Not logged"),
    h("dt", {}, "Linked To"), h("dd", {}, typeLabel || "Not linked"));
  const choice = await modal({ title: it.name, body: h("div", { class: "stack" }, h("p", {}, dueText(r, unit)), dl, quoteBlock(d, it)), actions: [
    { label: "Doesn't Apply", value: "na" }, { label: "Change Link", value: "link" },
    it.type_key ? { label: "Log Service", primary: true, value: "log" } : { label: "Close", primary: true, value: null }] });
  if (choice === "log") location.hash = `#/v/${d.v.id}/entry/new?type=${encodeURIComponent(it.type_key)}`;
  else if (choice === "link") await changeLink(d, it);
  else if (choice === "na") {
    if (await confirmBox("Doesn't Apply?", `“${it.name}” won't be shown for this vehicle. It stays in Source, where you can accept it again.`, "Doesn't Apply")) await save(it, { review: "not_applicable" });
  }
}

async function save(item, body, quiet = false) {
  try { await api(`/api/schedule_items/${item.id}`, { method: "PATCH", body }); if (!quiet) refresh(); return true; } catch (e) { showError(e); return false; }
}

async function changeLink(d, it) {
  const types = d.catalog.types.filter((x) => (x.kinds || ["maintenance"]).includes("maintenance") || x.key === it.type_key)
    .sort((a, b) => a.label.localeCompare(b.label));
  const sel = h("select", { class: "input", "aria-label": "Service type" }, h("option", { value: "" }, "Not linked"),
    types.map((x) => h("option", { value: x.key, selected: x.key === it.type_key }, x.label)));
  const ok = await modal({ title: "Change Link", body: h("div", { class: "stack" },
    h("p", { class: "muted small" }, "Records of this service count as doing the item."), sel),
  actions: [{ label: "Cancel", value: false }, { label: "Save", primary: true, value: true }] });
  if (ok) await save(it, { type_key: sel.value || null });
}

async function drivingSheet(d, conds, items) {
  const on = new Set(String(d.settings?.conditions || "").split(",").filter(Boolean));
  const boxes = S.CONDITIONS.filter(([k]) => conds.includes(k)).map(([k, label]) => {
    const n = items.filter((i) => i.review === "accepted" && (i.duty === k || (i.duty === "special" && k !== "severe"))).length;
    const box = h("input", { type: "checkbox", value: k, checked: on.has(k) });
    return { box, el: h("label", { class: "check between" }, h("span", { class: "row" }, box, h("span", {}, label)), n ? h("span", { class: "muted small" }, `+${n} item${n === 1 ? "" : "s"}`) : null) };
  });
  const ok = await modal({ title: "How You Drive", body: h("div", { class: "stack" },
    h("p", { class: "muted small" }, "Turn on what you primarily do. The manual's extra items for that driving are added."), boxes.map((b) => b.el)),
  actions: [{ label: "Done", primary: true, value: true }] });
  if (!ok || !d.settings) return;
  const conditions = boxes.filter((b) => b.box.checked).map((b) => b.box.value).join(",");
  try { await api(`/api/schedule_settings/${d.settings.id}`, { method: "PATCH", body: { conditions } }); refresh(); } catch (e) { showError(e); }
}

async function setUp(d, qs) {
  const specs = Object.fromEntries((await api(`/api/vehicles/${d.v.id}/specs-table`).catch(() => [])).map((r) => [r.key, r.value]));
  const markets = [...new Set(d.docs.filter((x) => x.in_use).flatMap((x) => String(x.markets || "").split("\n").filter(Boolean)))];
  const answers = S.parsePairs(d.settings?.answers);
  for (let i = 0; i < qs.length; i++) {
    const { key } = qs[i];
    const q = S.QUESTIONS[key];
    const options = key === "market" ? [...markets.map((m) => [S.slug(m), m]), ["unsure", "Not sure"]] : q.options;
    const hint = S.suggest(key, specs);
    const current = answers[key] || hint || "";
    const radios = options.map(([value, label]) => {
      const r = h("input", { type: "radio", name: "sched-q", value, checked: value === current });
      return h("label", { class: "check" }, r, h("span", {}, label, value === hint ? h("span", { class: "pill src-vin small-pill" }, "From Specs") : null));
    });
    const choice = await modal({ title: "Set Up Schedule", body: h("div", { class: "stack" },
      h("p", { class: "muted small" }, `Question ${i + 1} of ${qs.length}`), h("h3", {}, q.q), h("p", { class: "muted small" }, q.why),
      h("div", { class: "stack tight" }, radios), h("p", { class: "muted small" }, "Not sure keeps the items, marked to check.")),
    actions: [{ label: "Cancel", value: null }, { label: i === qs.length - 1 ? "Done" : "Next", primary: true,
      value: () => document.querySelector('input[name="sched-q"]:checked')?.value || "" }] });
    if (choice === null) break;
    if (choice) answers[key] = choice;
  }
  try { await api(`/api/schedule_settings/${d.settings.id}`, { method: "PATCH", body: { answers: S.pairsString(answers) } }); refresh(); } catch (e) { showError(e); }
}

function readAs(it) {
  const t = ruleText(it.rule);
  const cond = it.duty === "special" ? "Special driving conditions" : S.CONDITIONS.find(([k]) => k === it.duty)?.[1];
  const ap = Object.entries(S.parsePairs(it.applies)).map(([k, v]) => {
    const q = S.QUESTIONS[k];
    return q?.options.find(([x]) => x === v)?.[1] || v.replace(/_/g, " ");
  });
  return h("dl", { class: "sched-facts" }, h("dt", {}, "Item"), h("dd", {}, it.name),
    t.first ? [h("dt", {}, "First"), h("dd", {}, t.first)] : null, h("dt", {}, t.first ? "Then" : "When"), h("dd", {}, t.then),
    cond ? [h("dt", {}, "Only When"), h("dd", {}, cond)] : null, ap.length ? [h("dt", {}, "Only For"), h("dd", {}, ap.join(", "))] : null);
}

async function checkItems(d, pending) {
  const stated = pending.filter((i) => i.confidence === "stated");
  for (let n = 0; n < pending.length; n++) {
    const it = pending[n];
    const choice = await modal({ title: "Check Items", body: h("div", { class: "stack" },
      h("p", { class: "muted small" }, `${n + 1} of ${pending.length}${it.confidence === "review" ? " · Read with less certainty" : ""}`),
      quoteBlock(d, it), h("h3", {}, "Read As"), readAs(it)),
    actions: [
      n === 0 && stated.length > 1 ? { label: `Accept All Stated (${stated.length})`, value: "all" } : null,
      { label: "Doesn't Apply", value: "na" }, { label: "Edit", value: "edit" }, { label: "Accept", primary: true, value: "ok" }].filter(Boolean) });
    if (choice === null) break;
    if (choice === "all") {
      for (const s of stated) await save(s, { review: "accepted" }, true);
      pending = pending.filter((i) => i.confidence !== "stated"); n = -1;
      if (!pending.length) break;
      continue;
    }
    if (choice === "na") await save(it, { review: "not_applicable" }, true);
    else if (choice === "ok") await save(it, { review: "accepted" }, true);
    else if (choice === "edit") { const ok = await editItem(it); if (!ok) n--; }
  }
  refresh();
}

async function editItem(it) {
  const r = S.parseRule(it.rule);
  const name = h("input", { class: "input", value: it.name, maxlength: 255, "aria-label": "Item" });
  const every = r.t === "every";
  const dist = every ? h("input", { class: "input", inputmode: "numeric", value: r.d ?? "", "aria-label": `Every (${r.u || "mi"})` }) : null;
  const months = every ? h("input", { class: "input", inputmode: "numeric", value: r.m ?? "", "aria-label": "Every (months)" }) : null;
  const ok = await modal({ title: "Edit Item", body: h("div", { class: "stack" },
    h("label", { class: "field" }, h("span", {}, "Item"), name),
    every ? h("div", { class: "row" }, h("label", { class: "field grow" }, h("span", {}, `Every (${r.u || "mi"})`), dist),
      h("label", { class: "field grow" }, h("span", {}, "Every (Months)"), months)) : null),
  actions: [{ label: "Cancel", value: false }, { label: "Accept", primary: true, value: true }] });
  if (!ok) return false;
  const body = { name: name.value.trim() || it.name, review: "accepted", confidence: "stated" };
  if (every) {
    const nd = parseInt(dist.value.replace(/\D/g, ""), 10), nm = parseInt(months.value.replace(/\D/g, ""), 10);
    const rule = { ...r, d: nd || undefined, m: nm || undefined };
    if (!rule.d && !rule.m) { toast("Give a distance or a number of months", "error"); return false; }
    body.rule = JSON.stringify(rule);
  }
  return save(it, body, true);
}

function guideCard(d, doc) {
  const monitor = d.items.find((i) => i.doc_id === doc.id && S.parseRule(i.rule).t === "monitor");
  return h("section", { class: "card stack" },
    h("div", { class: "row between" }, h("h2", {}, "Maintenance Guide"), h("span", { class: "pill due_soon" }, "Guide Needed")),
    h("p", {}, `The ${doc.title || "manual"} puts the schedule in another document${doc.points_to ? `: ${doc.points_to}` : ""}.`),
    doc.state_quote ? h("blockquote", { class: "sched-quote" }, `“${doc.state_quote}”`, h("cite", {}, [doc.title, doc.state_page].filter(Boolean).join(" · "))) : null,
    monitor ? h("p", { class: "muted small" }, `Until then: ${monitor.name} — ${ruleText(monitor.rule).then}.`) : null,
    h("div", {}, h("button", { class: "btn primary", type: "button", onclick: () => addDocument(d, "Add Guide") }, icon("u-plus"), "Add Guide")));
}

async function documentsSheet(d) {
  const rows = d.docs.map((x) => {
    const [label, cls] = x.fit === "mismatch" ? ["Doesn't Fit", "overdue"] : DOC_STATE[x.state] || ["", ""];
    return h("div", { class: "doc-row" }, icon("u-book"),
      h("span", { class: "grow" }, h("strong", {}, x.title || DOC_TYPE[x.doc_type] || "Document"),
        h("span", { class: "muted small" }, [DOC_TYPE[x.doc_type], x.models, x.years, x.state_page].filter(Boolean).join(" · "))),
      x.fit === "mismatch" ? h("button", { class: `pill ${cls} pill-btn`, type: "button", onclick: () => fitSheet(d, x) }, label) : h("span", { class: `pill ${cls}` }, label),
      h("button", { class: "btn small ghost", type: "button", "aria-label": `Remove ${x.title || "document"}`, onclick: async () => {
        if (!await confirmBox("Remove Document?", "Its items leave the schedule. Your service records stay.", "Remove")) return;
        try { await api(`/api/schedule_docs/${x.id}`, { method: "DELETE" }); toast("Document removed"); refresh(); } catch (e) { showError(e); }
      } }, icon("u-trash")));
  });
  const legend = h("details", { class: "small" }, h("summary", {}, "What the labels mean"), h("ul", {},
    h("li", {}, "Schedule in It: the maintenance schedule is in this document."), h("li", {}, "Points to Guide: it names another document that has the schedule."),
    h("li", {}, "Partly: some items, and it points elsewhere for the rest."), h("li", {}, "None Found: no schedule was found in it."),
    h("li", {}, "Doesn't Fit: it is for a different model or year.")));
  const choice = await modal({ title: "Schedule Documents", body: h("div", { class: "stack" }, rows, legend),
    actions: [{ label: "Close", value: null }, { label: "Add Document", primary: true, value: "add" }] });
  if (choice === "add") addDocument(d);
}

async function fitSheet(d, doc) {
  let rows = [];
  try { rows = JSON.parse(doc.fit_note || "[]"); } catch { rows = []; }
  const table = h("table", { class: "fit-table" }, h("thead", {}, h("tr", {}, h("th", {}, ""), h("th", {}, "Guide"), h("th", {}, "Your Car"), h("th", {}, ""))),
    h("tbody", {}, rows.map((r) => h("tr", {}, h("th", {}, r.field), h("td", {}, r.doc), h("td", {}, r.car),
      h("td", { class: r.ok === false ? "bad" : "good" }, r.ok === false ? "✕" : r.ok ? "✓" : "–")))));
  const others = d.vehicles.filter((x) => x.id !== d.v.id);
  const choice = await modal({ title: "Guide Doesn't Match", body: h("div", { class: "stack" },
    h("p", {}, `${doc.title || "This document"} is for a different vehicle. Its items aren't used for this one.`), table),
  actions: [others.length ? { label: "Keep for Another Vehicle", value: "move" } : null, { label: "Add a Different Guide", primary: true, value: "add" }].filter(Boolean) });
  if (choice === "add") addDocument(d, "Add Guide");
  if (choice !== "move") return;
  const sel = h("select", { class: "input", "aria-label": "Vehicle" }, others.map((x) => h("option", { value: x.id }, vehicleName(x))));
  const ok = await modal({ title: "Keep for Another Vehicle", body: h("div", { class: "stack" }, h("p", { class: "muted small" }, "It is checked against that vehicle, and its items wait there for review."), sel),
    actions: [{ label: "Cancel", value: false }, { label: "Move", primary: true, value: true }] });
  if (!ok) return;
  const fd = new FormData(); fd.append("vehicle_id", sel.value);
  try { await api(`/api/schedule_docs/${doc.id}/move`, { method: "POST", body: fd }); toast("Document moved"); refresh(); } catch (e) { showError(e); }
}

async function addDocument(d, title = "Add Document") {
  const atts = await api(`/api/attachments?vehicle_id=${d.v.id}`).catch(() => []);
  const saved = atts.filter((a) => !a.deleted_at && a.category === "manual" && a.has_file);
  const picker = filePicker({ accept: "application/pdf", multiple: false, label: "Maintenance guide or owner's manual (PDF)" });
  const urls = h("textarea", { class: "input", rows: 3, maxlength: 8000, placeholder: "https://…/maintenance-guide.pdf", "aria-label": "Link to the document" });
  const radios = saved.map((a, i) => ({ a, r: h("input", { type: "radio", name: "sched-doc", value: a.id, checked: i === 0 }) }));
  const panes = {
    saved: saved.length ? h("div", { class: "stack tight" }, radios.map(({ a, r }) => h("label", { class: "check" }, r,
      h("span", {}, a.caption || a.original_name || "Manual", h("span", { class: "muted small" }, a.page_count ? ` · ${a.page_count} pages` : ""))))) : null,
    pdf: picker.el,
    link: h("div", { class: "stack" }, urls, h("p", { class: "muted small" }, "Public https links only. If the site needs you to sign in, download the PDF and upload it.")),
  };
  let mode = saved.length ? "saved" : "pdf";
  const box = h("div", {});
  const show = (k) => { mode = k; mount(box, panes[k]); };
  const seg = segmented([["saved", "Saved"], ["pdf", "Upload PDF"], ["link", "Link"]].filter(([k]) => panes[k]).map(([value, label]) => ({ value, label })), mode, show, "Where the document is");
  show(mode);
  const ok = await modal({ title, body: h("div", { class: "stack" },
    h("p", { class: "muted small" }, "The owner's manual, or the separate maintenance or warranty guide some makers use."), seg, box),
  actions: [{ label: "Cancel", value: false }, { label: "Read Document", primary: true, value: true }] });
  if (!ok) return;
  const fd = new FormData();
  if (mode === "saved") fd.append("attachment_id", radios.find((x) => x.r.checked)?.a.id || "");
  else if (mode === "pdf") { const [f] = picker.files(); if (!f) { toast("Choose the PDF first", "error"); return; } fd.append("file", f); }
  else { if (!urls.value.trim()) { toast("Paste the link first", "error"); return; } fd.append("urls", urls.value); }
  toast("Reading the document…");
  try {
    const res = await api(`/api/vehicles/${d.v.id}/schedule/read`, { method: "POST", body: fd });
    const doc = res.doc;
    const what = doc.fit === "mismatch" ? "It doesn't match this vehicle"
      : doc.state === "points_elsewhere" ? "It points to another guide for the schedule"
        : doc.state === "none_found" ? "No schedule found in it" : `${res.items.filter((i) => i.review === "pending").length} items to check`;
    toast(`${doc.title || "Document"} read · ${what}`);
    refresh();
  } catch (e) { showError(e); }
}

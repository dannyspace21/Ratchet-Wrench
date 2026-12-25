// alpha-tab.js — the "Alpha" tab on a vehicle (issue #16): an experimental analytics view beside the Metrics tab.
// Phase 1: Overview, Spending and Records.  It only READS the vehicle's own records; example data exists nowhere in the app.
// Every number comes from one filtered list (alpha/calc.js), so a figure and the records behind it can never disagree.
// Wording for gaps is the same everywhere: "no cost entered" · "not itemized" · "needs two mileages" · "based on N of M records".

import { api } from "../api.js";
import { h, mount, money, dateText, emptyState, vehicleName } from "../ui.js";
import { KIND_ORDER, KIND_LABELS, knownKind } from "../kinds.js";
import { sortRecalls } from "../recalls.js";
import { DEFAULT_FILTER, filterRecords, totals, bySystem, byKind, quarters, byYear, costPerMile, diyShop, providers, partsLabor, systemOf } from "../alpha/calc.js";
import { sparkline, stackedAreas, cssVar } from "../alpha/charts.js";
import { maintenanceSections } from "./alpha-maint.js";
import { timelineSection } from "./alpha-timeline.js";
import { partsSection } from "./alpha-parts.js";
import { graphSection } from "./alpha-graph.js";
import { ownershipSection } from "./alpha-ownership.js";
import { loadPulse, pulseReadingsSection, troubleCodesSection, diagMetricsCard } from "./pulse-view.js";
import { extendGraph } from "../frodo-graph.js";
import { trends, minutesBySystem, minutesByMonth, durText } from "../jobtime.js";

const KIND_COLOR = { maintenance: "--k-maint", repair: "--k-rep", inspection: "--k-insp", expense: "--k-exp" };
const RANGES = [["all", "All time"], ["5y", "5 years"], ["2y", "2 years"], ["1y", "12 months"]];
const filters = new Map();   // remembered per vehicle while the page re-draws
const tabMemory = new Map();   // the Alpha section you were on, per vehicle

// The app's content-security rules refuse style="…" attributes, so colours and widths are set from code (allowed), like the Metrics tab does.
const st = (el, props) => { for (const k in props) el.style.setProperty(k, props[k]); return el; };
const plain = (c) => money(c).replace(/[.,]00(?=\D*$)/, "");
const today = () => { const d = new Date(); return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}-${String(d.getDate()).padStart(2, "0")}`; };

/** Sauron, or (frodo) "Will It Work, Frodo?": Sauron's test copy with what Pulse read from the car added (D141, web since D142). */
export async function alphaTab(body, v, { catalog, label, frodo = false }) {
  const pulseP = frodo ? loadPulse(v.id) : Promise.resolve(null);
  const [entries, recalls, reminders, entryParts, savedParts, specs, pulse] = await Promise.all([api(`/api/entries?vehicle_id=${v.id}`), api(`/api/recalls?vehicle_id=${v.id}`).catch(() => []), api(`/api/reminders?vehicle_id=${v.id}`).catch(() => []),
    api(`/api/entry_parts?vehicle_id=${v.id}`).catch(() => []), api(`/api/parts?vehicle_id=${v.id}`).catch(() => []), api(`/api/specs?vehicle_id=${v.id}`).catch(() => []), pulseP]);
  const live = entries.filter((e) => !e.deleted_at);
  const root = h("div", { class: "alpha" });
  const head = frodo ? h("div", { class: "al-w frodo-head" }, h("h2", {}, "Will It Work, Frodo?"),
    h("p", { class: "al-cov" }, "Sauron's test copy: the same views, plus what Pulse on the phone read from the car (saved readings and trouble codes), in the charts and the knowledge graph. Sauron itself isn't changed.")) : null;
  if (frodo && !live.length) {
    // No records yet: the Pulse sections still have something to show.
    mount(body, h("div", { class: "alpha" }, head, h("section", { "aria-label": "Pulse Readings" }, h("h2", { class: "frodo-sub" }, "Pulse Readings"), pulseReadingsSection(v, pulse)),
      h("section", { "aria-label": "Trouble Codes" }, h("h2", { class: "frodo-sub" }, "Trouble Codes"), troubleCodesSection(v, pulse))));
    return;
  }
  if (!live.length) {
    mount(body, h("div", { class: "alpha" }, h("div", { class: "al-empty" }, h("h2", {}, "No history yet"),
      h("p", {}, "Sauron builds its charts from your records. Add a maintenance, repair, inspection or expense and it appears here."),
      h("a", { class: "btn primary", href: `#/v/${v.id}/entry/new` }, "Add Service"))));
    return;
  }
  const T = today();
  // Opening a record and coming back lands where you were, not at the top (issue #32): remember the scroll just before leaving.
  const scrollKey = `rw-alpha-scroll:${v.id}`;
  root.addEventListener("click", (ev) => {
    const a = ev.target.closest && ev.target.closest("a");
    if (a && /^#\/e\//.test(a.getAttribute("href") || "")) { try { sessionStorage.setItem(scrollKey, String(window.scrollY)); } catch (e) { /* private window: no memory, no harm */ } }
  });
  let F = filters.get(v.id) || DEFAULT_FILTER();
  const hiddenKinds = new Set();
  const nameOf = (e) => (e.type_key === "custom" && e.custom_type) || label[e.type_key] || "Custom / other";
  const openRecalls = sortRecalls(recalls, entries, T).filter((x) => x.s.status === "open").length;

  const filterBar = h("section", { class: "al-filters", "aria-label": "Filters" });
  const active = h("div", { class: "al-active", "aria-live": "polite" });
  const kpis = h("div", { class: "al-kpis" });
  const tip = h("div", { class: "al-tip" });
  const chartBox = h("div", { class: "al-chartbox" }, tip);
  const legend = h("div", { class: "al-legend" });
  const cov1 = h("p", { class: "al-cov" });
  const barsBox = h("div", { class: "al-bars" });
  const recsBox = h("div", { class: "al-recs" });
  const recCount = h("span", { class: "al-cov" });
  const moreBtn = h("button", { type: "button", class: "al-link al-more" });
  const kindBars = h("div", { class: "al-bars" }), whoBox = h("div", { class: "al-split" }), shopBars = h("div", { class: "al-bars" }), plBox = h("div", { class: "al-bars" });
  const plCov = h("span", { class: "al-cov" });
  let showAll = false;

  const section = (id, title, ...kids) => h("section", { id: `al-${id}`, "aria-label": title }, ...kids);
  const widget = (title, right, ...kids) => h("div", { class: "al-w" }, h("div", { class: "al-top" }, h("h2", {}, title), right), ...kids);

  const overview = section("overview", "Overview", frodo ? diagMetricsCard(v, pulse) : null, kpis,
    h("div", { class: "al-w" }, h("div", { class: "al-top" }, h("div", {}, h("h2", {}, "Spending over time"), cov1), legend), chartBox),
    h("div", { class: "al-row2" },
      widget("Spending by system", h("span", { class: "al-cov" }, "Click a system to filter everything"), barsBox),
      h("div", { class: "al-w" }, h("div", { class: "al-top" }, h("h2", {}, "Records behind these numbers"), recCount), recsBox, moreBtn)));
  const spending = section("spending", "Spending",
    h("div", { class: "al-row2" },
      widget("By kind of record", h("span", { class: "al-cov" }, "What is in view"), kindBars),
      widget("DIY & Shop", h("span", { class: "al-cov" }, "Records in view"), whoBox)),
    h("div", { class: "al-row2" },
      widget("Top service providers", h("span", { class: "al-cov" }, "Shop records in view"), shopBars),
      widget("Parts and labor", plCov, plBox)));

  // Workshop Time (D143): what the Service Board's timer recorded on DIY jobs.
  const workshop = section("workshop", "Workshop Time", workshopBody());
  function workshopBody() {
    const tr = trends(live, label), sys = minutesBySystem(live, catalog);
    if (!sys.length) return h("div", { class: "al-w" }, h("h2", {}, "Workshop Time"),
      h("p", { class: "al-dim" }, "No timed DIY jobs yet. Time a job on the Service Board, or enter \"Time to complete\" on a DIY record, and your hours appear here."));
    const year = Number(T.slice(0, 4)), months = minutesByMonth(live, year), top = Math.max(1, ...months);
    const sysMax = Math.max(1, ...sys.map((r) => r.minutes));
    const tbar = (name, minutes, max) => h("div", { class: "al-bar" }, h("span", { class: "al-name", title: name }, name),
      h("span", { class: "al-track" }, st(h("span", { class: "al-fill" }), { width: `${(minutes / max * 100).toFixed(1)}%` })), h("span", { class: "al-amt al-num" }, durText(minutes)));
    const faster = tr.map((t) => {
      const first = t.times[0].minutes, last = t.times[t.times.length - 1].minutes;
      const word = t.change < 0 ? `${durText(-t.change)} faster` : t.change > 0 ? `${durText(t.change)} slower` : "same time";
      return h("div", { class: "al-bar" }, h("span", { class: "al-name", title: t.name }, t.name),
        h("span", { class: "al-dim" }, `${t.times.length} times · first ${durText(first)} · last ${durText(last)}`),
        h("span", { class: `al-amt al-num${t.change < 0 ? " al-good" : ""}` }, word));
    });
    const bars = h("div", { class: "hours-bars", role: "img", "aria-label": `Hours worked each month of ${year}` }, months.map((m, i) => {
      const b = h("div", { class: "hb-col", title: `${new Date(year, i, 1).toLocaleString(undefined, { month: "long" })}: ${durText(m) || "none"}` }, h("i", {}), h("span", {}, "JFMAMJJASOND"[i]));
      b.firstChild.style.setProperty("height", `${Math.max(2, Math.round((m / top) * 100))}%`); return b;
    }));
    return h("div", {},
      widget("Getting faster", h("span", { class: "al-cov" }, "Jobs you have timed at least twice"),
        faster.length ? h("div", { class: "al-bars" }, faster) : h("p", { class: "al-dim" }, "Time the same job twice to see if you are getting faster.")),
      h("div", { class: "al-row2" },
        widget("Hours by system", h("span", { class: "al-cov" }, "All timed DIY jobs"), h("div", { class: "al-bars" }, sys.map((r) => tbar(r.system, r.minutes, sysMax)))),
        widget(`Hours by month, ${year}`, h("span", { class: "al-cov" }, durText(months.reduce((a, b) => a + b, 0)) || "none yet"), bars)));
  }

  const maint = maintenanceSections({ root, live, reminders, catalog, v, openHref: (id) => `#/e/${id}` });

  // a part with a health sign to watch but no record: its name and system, unless the System filter leaves it out
  const partOf = (k) => { const t = catalog.types.find((x) => x.key === k); return t && (!F.system || t.category === F.system) ? { label: t.label, system: t.category } : null; };
  const gr = graphSection({ catalog, v, openHref: (id) => `#/e/${id}`, extend: frodo ? (g) => extendGraph(g, pulse.codes, pulse.snaps, v.mileage_unit || "mi", partOf) : null });
  const ow = ownershipSection({ v, live, today: T });
  const pt = partsSection({ catalog, v, openHref: (id) => `#/e/${id}` });
  const tl = timelineSection({ root, live, catalog, label, v, openHref: (id) => `#/e/${id}` });

  // The filters stay on top for every section; each section is its own tab, so nothing is a very long scroll.
  const TABS = [["overview", "Overview", overview],
    ...(frodo ? [["pulse", "Pulse Readings", section("pulse", "Pulse Readings", pulseReadingsSection(v, pulse))],
      ["codes", "Trouble Codes", section("codes", "Trouble Codes", troubleCodesSection(v, pulse))]] : []),
    ["spending", "Spending", spending], ["workshop", "Workshop Time", workshop], ["ownership", "Ownership Cost", ow.el], ["maintenance", "Maintenance Intelligence", maint.maintenance], ["graph", "Knowledge Graph", gr.el],
    ["timeline", "Timeline", tl.el], ["components", "Components", maint.comps], ["parts", "Parts", pt.el]];
  const memKey = frodo ? `frodo:${v.id}` : v.id;
  let tab = tabMemory.get(memKey) || "overview";
  if (!TABS.some((t) => t[0] === tab)) tab = "overview";
  const tabBar = h("div", { class: "al-tabs", role: "tablist", "aria-label": frodo ? "Frodo sections" : "Sauron sections" });
  function showTab(k, focus = false) {
    tab = k; tabMemory.set(memKey, k);
    for (const [key, , sec] of TABS) { sec.hidden = key !== k; sec.setAttribute("role", "tabpanel"); sec.setAttribute("aria-labelledby", `al-tab-${key}`); }
    for (const b of tabBar.children) { const on = b.dataset.key === k; b.setAttribute("aria-selected", String(on)); b.tabIndex = on ? 0 : -1; if (on && focus) b.focus(); if (on) b.scrollIntoView?.({ inline: "nearest", block: "nearest" }); }
    render();   // the section that just appeared draws at its real width
  }
  for (const [k, name] of TABS) {
    const b = h("button", { type: "button", role: "tab", class: "al-tab", id: `al-tab-${k}`, "aria-selected": "false", onclick: () => showTab(k) }, name);
    b.dataset.key = k;
    b.addEventListener("keydown", (ev) => {
      const i = TABS.findIndex((t) => t[0] === k);
      if (ev.key === "ArrowRight") { ev.preventDefault(); showTab(TABS[(i + 1) % TABS.length][0], true); }
      if (ev.key === "ArrowLeft") { ev.preventDefault(); showTab(TABS[(i + TABS.length - 1) % TABS.length][0], true); }
    });
    tabBar.append(b);
  }

  mount(body, mount(root,
    h("div", { class: "al-main" }, head, tabBar, filterBar, active, ...TABS.map((t) => t[2]))));

  const set = (patch) => { F = { ...F, ...patch }; filters.set(v.id, F); render(); };
  const reset = () => { F = DEFAULT_FILTER(); filters.set(v.id, F); render(); };

  function drawFilters() {
    filterBar.replaceChildren();
    for (const [key, text] of RANGES) filterBar.append(h("button", { type: "button", class: "al-chip", "aria-pressed": String(F.range === key), onclick: () => set({ range: key }) }, text));
    filterBar.append(h("span", { class: "al-sep", "aria-hidden": "true" }));
    for (const k of KIND_ORDER) {
      filterBar.append(h("button", { type: "button", class: "al-chip", "aria-pressed": String(!!F.kinds[k]), title: k === "expense" ? "Counted only when you turn it on, like on the Metrics tab" : null,
        onclick: () => set({ kinds: { ...F.kinds, [k]: !F.kinds[k] } }) }, st(h("i"), { background: `var(${KIND_COLOR[k]})` }), KIND_LABELS[k]));
    }
    filterBar.append(h("span", { class: "al-sep", "aria-hidden": "true" }));
    const systems = [...new Set(live.map((e) => systemOf(e.type_key, catalog)))].sort();
    const sys = h("select", { "aria-label": "System" }, h("option", { value: "" }, "All systems"), ...systems.map((s) => h("option", { value: s }, s)));
    sys.value = F.system; sys.addEventListener("change", () => set({ system: sys.value }));
    const by = h("select", { "aria-label": "Who did the work" }, h("option", { value: "all" }, "DIY & Shop"), h("option", { value: "diy" }, "DIY only"), h("option", { value: "shop" }, "Shop only"));
    by.value = F.by; by.addEventListener("change", () => set({ by: by.value }));
    filterBar.append(sys, by);
    active.replaceChildren();
    const chips = [];
    if (F.range !== "all") chips.push([`Time: ${RANGES.find((r) => r[0] === F.range)[1]}`, () => set({ range: "all" })]);
    if (F.system) chips.push([`System: ${F.system}`, () => set({ system: "" })]);
    if (F.by !== "all") chips.push([F.by === "diy" ? "DIY only" : "Shop only", () => set({ by: "all" })]);
    if (F.kinds.expense) chips.push(["Including ownership expenses", () => set({ kinds: { ...F.kinds, expense: false } })]);
    for (const [text, undo] of chips) active.append(h("span", { class: "al-x" }, text, h("button", { type: "button", "aria-label": `Remove ${text}`, onclick: undo }, "×")));
    if (chips.length) active.append(h("button", { type: "button", class: "al-link", onclick: reset }, "Reset filters"));
  }

  function drawKpis(list) {
    kpis.replaceChildren();
    const t = totals(list), cpm = costPerMile(list), up = list.filter((e) => knownKind(e.kind) !== "expense");
    const years = byYear(list), upYears = byYear(up);
    const tiles = [
      ["Total spent", money(t.cents), `${t.count} record${t.count === 1 ? "" : "s"} in view`, years.map((y) => y.cents), "al-overview"],
      ["Cost per mile", cpm.perMile === null ? "—" : money(cpm.perMile), cpm.perMile === null ? "needs two mileages" : `upkeep over ${cpm.miles.toLocaleString()} ${v.mileage_unit || "mi"} (expenses not included)`, upYears.map((y) => y.cents), null],
      ["Records", String(t.count), `${t.withCost} with a cost · ${t.count - t.withCost} no cost entered`, years.map((y) => y.count), null],
      ["Open recalls", String(openRecalls), openRecalls ? "check with the dealer" : "none open", [], null],
    ];
    for (const [title, value, sub, spark] of tiles) {
      kpis.append(h("button", { type: "button", class: "al-kpi", "aria-label": `${title}: ${value}. Show the records`, onclick: () => recsBox.scrollIntoView({ behavior: "smooth", block: "center" }) },
        h("h3", {}, title), h("span", { class: "al-v al-num" }, value), h("span", { class: "al-s" }, sub), sparkline(root, spark)));
    }
  }

  function drawChart(list) {
    const series = KIND_ORDER.filter((k) => F.kinds[k] && !hiddenKinds.has(k)).map((k) => ({ key: k, label: KIND_LABELS[k], color: cssVar(root, KIND_COLOR[k]) }));
    stackedAreas(chartBox, tip, quarters(list, F.range, T), series, plain);
    legend.replaceChildren(...KIND_ORDER.filter((k) => F.kinds[k]).map((k) =>
      h("button", { type: "button", "aria-pressed": String(!hiddenKinds.has(k)), onclick: () => { hiddenKinds.has(k) ? hiddenKinds.delete(k) : hiddenKinds.add(k); drawChart(list); } },
        st(h("i"), { background: `var(${KIND_COLOR[k]})` }), KIND_LABELS[k])));
    cov1.textContent = `Per quarter · ${list.length} of ${live.length} records match the filters · a record with no cost is counted, and adds $0`;
  }

  const bar = (name, cents, max, extra = {}) => {
    const kids = [h("span", { class: "al-name", title: name }, name), h("span", { class: "al-track" }, st(h("span", { class: "al-fill" }), { width: `${(cents / max * 100).toFixed(1)}%` })), h("span", { class: "al-amt al-num" }, money(cents))];
    return extra.onclick ? h("button", { type: "button", class: `al-bar${extra.cls || ""}`, "aria-pressed": extra.pressed, "aria-label": extra.aria, onclick: extra.onclick }, ...kids) : h("div", { class: "al-bar" }, ...kids);
  };
  const emptyLine = (box, text) => box.append(h("p", { class: "al-dim" }, text));

  function drawSystems() {
    const rows = bySystem(filterRecords(live, F, catalog, T, ["system"]), catalog), max = Math.max(1, ...rows.map((r) => r.cents));
    barsBox.replaceChildren();
    if (!rows.length) return emptyLine(barsBox, "Nothing matches these filters.");
    for (const r of rows) {
      barsBox.append(bar(r.system, r.cents, max, { pressed: String(F.system === r.system), aria: `${r.system}: ${money(r.cents)}. Filter by this system`,
        cls: (F.system === r.system ? " al-sel" : "") + (F.system && F.system !== r.system ? " al-dimmed" : ""), onclick: () => set({ system: F.system === r.system ? "" : r.system }) }));
    }
  }

  function drawRecords(list) {
    recsBox.replaceChildren();
    const rows = list.slice().sort((a, b) => b.date.localeCompare(a.date) || (b.mileage ?? -1) - (a.mileage ?? -1));
    recCount.textContent = `${rows.length} record${rows.length === 1 ? "" : "s"}`;
    if (!rows.length) { emptyLine(recsBox, "Nothing matches these filters."); moreBtn.hidden = true; return; }
    for (const e of (showAll ? rows : rows.slice(0, 8))) {
      const k = knownKind(e.kind), col = `var(${KIND_COLOR[k]})`;
      recsBox.append(h("a", { class: "al-rec", href: `#/e/${e.id}` }, h("span", { class: "al-dim al-num" }, dateText(e.date)),
        h("span", { class: "al-t" }, `${nameOf(e)} · ${e.performed_by === "shop" ? (e.shop_name || "Shop") : "DIY"}`),
        st(h("span", { class: "al-k" }, KIND_LABELS[k]), { color: col, "border-color": col }), h("span", { class: "al-amt al-num" }, e.cost_cents == null ? "no cost" : money(e.cost_cents))));
    }
    moreBtn.hidden = rows.length <= 8; moreBtn.textContent = showAll ? "Show fewer" : `Show all ${rows.length}`;
    moreBtn.onclick = () => { showAll = !showAll; drawRecords(list); };
  }

  function drawSpending(list) {
    const kinds = byKind(list), kmax = Math.max(1, ...kinds.map((k) => k.cents));
    kindBars.replaceChildren(); if (!kinds.length) emptyLine(kindBars, "Nothing matches these filters.");
    for (const k of kinds) kindBars.append(bar(`${KIND_LABELS[k.kind]} (${k.count})`, k.cents, kmax));
    const d = diyShop(list); whoBox.replaceChildren(
      h("div", {}, h("span", {}, `DIY · ${d.diy.count} record${d.diy.count === 1 ? "" : "s"}`), h("b", { class: "al-num" }, money(d.diy.cents))),
      h("div", {}, h("span", {}, `Shop · ${d.shop.count} record${d.shop.count === 1 ? "" : "s"}`), h("b", { class: "al-num" }, money(d.shop.cents))));
    const pv = providers(list).slice(0, 5), pmax = Math.max(1, ...pv.map((p) => p.cents));
    shopBars.replaceChildren(); if (!pv.length) emptyLine(shopBars, "No shop records in view.");
    for (const p of pv) shopBars.append(bar(`${p.name} (${p.count})`, p.cents, pmax));
    const pl = partsLabor(list); plBox.replaceChildren();
    plCov.textContent = pl.itemized ? `based on ${pl.itemized} of ${pl.of} records (only itemized ones)` : "";
    if (!pl.itemized) emptyLine(plBox, "None of these records has its cost broken down. Fill in Parts, Labor and Other when you add or edit a record and they appear here.");
    else { const pm = Math.max(1, pl.parts, pl.labor, pl.other); for (const [n, c] of [["Parts", pl.parts], ["Labor", pl.labor], ["Other", pl.other]]) plBox.append(bar(n, c, pm)); }
  }

  function render() {
    const list = filterRecords(live, F, catalog, T);
    drawFilters(); drawKpis(list); drawChart(list); drawSystems(); drawRecords(list); drawSpending(list); maint.draw(list); tl.draw(list, F.range, T); pt.draw(list, entryParts, savedParts, specs, F.system); gr.draw(list, entryParts, savedParts, specs, F.system, vehicleName(v), F.by); ow.draw();
  }
  for (const [key, , sec] of TABS) { sec.hidden = key !== tab; sec.setAttribute("role", "tabpanel"); sec.setAttribute("aria-labelledby", `al-tab-${key}`); }
  for (const b of tabBar.children) { const on = b.dataset.key === tab; b.setAttribute("aria-selected", String(on)); b.tabIndex = on ? 0 : -1; }
  render();
  try {
    const y = Number(sessionStorage.getItem(scrollKey)); sessionStorage.removeItem(scrollKey);
    if (y > 0) requestAnimationFrame(() => window.scrollTo(0, y));
  } catch (e) { /* no memory, no harm */ }
  let rt; const onResize = () => { clearTimeout(rt); rt = setTimeout(() => { const l = filterRecords(live, F, catalog, T); drawChart(l); tl.draw(l, F.range, T); }, 120); };
  window.addEventListener("resize", onResize);
  window.addEventListener("hashchange", () => window.removeEventListener("resize", onResize), { once: true });
}

// ledger-view.js — the Ledger page (issue #99, D143): every record from every vehicle in one table, for costs, paperwork and fixing
// mistakes.  Desktop: the top-bar link is hidden on a phone-sized screen.  Opens filtered from a vehicle's More tab (?v=<id>) and from
// the Garage's "Spent this year" card (?year=<year>).  Every total comes from the rows shown (ledger.js), so they always agree.

import { api, getCatalog } from "../api.js";
import { KIND_LABELS, KIND_PLURAL } from "../kinds.js";
import { h, mount, icon, money, dateText, vehicleName, segmented, kindPill, emptyState, toast } from "../ui.js";
import { ledgerRows, sortRows, ledgerTotals, ledgerYears, ledgerCsv } from "../ledger.js";
import { durText } from "../jobtime.js";

const COLS = [["date", "Date"], ["vehicle", "Vehicle"], ["kind", "Type"], ["job", "Job"], ["mileage", "Mileage", "n"], ["where", "Where"],
  ["partNumbers", "Part #"], ["parts", "Parts", "n"], ["labor", "Labor", "n"], ["total", "Total", "n"]];

export async function ledgerView(main, { query }) {
  const [vehicles, entries, parts, catalog] = await Promise.all([api("/api/vehicles"), api("/api/entries"), api("/api/entry_parts").catch(() => []), getCatalog()]);
  const label = Object.fromEntries(catalog.types.map((t) => [t.key, t.label]));
  const byId = Object.fromEntries(vehicles.map((v) => [v.id, v]));
  const partsByEntry = {};
  for (const p of parts) if (!p.deleted_at) (partsByEntry[p.entry_id] ||= []).push(p);
  const ctx = { label, partsByEntry, vehicleName: (id) => (byId[id] ? vehicleName(byId[id]) : "") };
  const years = ledgerYears(entries);
  const thisYear = String(new Date().getFullYear());
  const f = {
    vehicle: byId[query.get("v")] ? query.get("v") : "all",
    year: query.get("year") && (years.includes(query.get("year")) || query.get("year") === thisYear) ? query.get("year") : (query.get("v") ? "all" : (years.includes(thisYear) ? thisYear : "all")),
    kind: "all", q: "", by: "date", dir: "desc",
  };

  const select = (aria, value, options, on) => {
    const s = h("select", { class: "input ledger-pick", "aria-label": aria, onchange: () => on(s.value) }, options.map(([v, t]) => h("option", { value: v }, t)));
    s.value = value; return s;
  };
  const vPick = select("Vehicle", f.vehicle, [["all", "All vehicles"], ...vehicles.map((v) => [v.id, vehicleName(v)])], (x) => { f.vehicle = x; draw(); });
  const yPick = select("Year", f.year, [["all", "All time"], ...[...new Set([thisYear, ...years])].sort().reverse().map((y) => [y, y])], (x) => { f.year = x; draw(); });
  const exportBtn = h("button", { class: "btn", type: "button", onclick: () => exportCsv() }, icon("u-download"), "Export CSV");
  const kinds = segmented([{ value: "all", label: "All" }, ...["maintenance", "repair", "inspection", "expense"].map((k) => ({ value: k, label: KIND_PLURAL[k] }))],
    "all", (x) => { f.kind = x; draw(); }, "Type of record");
  const search = h("input", { class: "input ledger-search", type: "search", placeholder: "Search jobs, part numbers, shops…", "aria-label": "Search the ledger",
    oninput: () => { f.q = search.value; draw(); } });
  const stats = h("div", { class: "stats ledger-stats" });
  const table = h("div", { class: "ledger-wrap card flat" });
  const note = h("p", { class: "muted small" });

  let rows = [];
  function exportCsv() {
    const blob = new Blob([ledgerCsv(rows, (k) => KIND_LABELS[k] || k)], { type: "text/csv" });
    const a = h("a", { href: URL.createObjectURL(blob), download: `ratchet-wrench-ledger-${f.year === "all" ? "all-time" : f.year}.csv` });
    document.body.append(a); a.click(); a.remove(); setTimeout(() => URL.revokeObjectURL(a.href), 1000);
    toast(`Exported ${rows.length} record${rows.length === 1 ? "" : "s"}`);
  }
  const amount = (c) => (c === null ? h("span", { class: "muted small", title: "No cost entered" }, "—") : money(c));

  function draw() {
    rows = sortRows(ledgerRows(entries, f, ctx), f.by, f.dir);
    const t = ledgerTotals(rows);
    const stat = (l, v) => h("div", { class: "stat" }, h("div", { class: "label" }, l), h("div", { class: "value" }, v));
    stats.replaceChildren(stat("Total", money(t.total)), stat("Maintenance", money(t.maintenance)), stat("Repairs", money(t.repair)),
      stat("Parts", money(t.parts)), stat("Labor", money(t.labor)));
    const head = h("tr", {}, COLS.map(([k, text, n]) => {
      const on = f.by === k;
      return h("th", { class: n ? "n" : "", "aria-sort": on ? (f.dir === "asc" ? "ascending" : "descending") : null },
        h("button", { type: "button", class: "th-sort" + (on ? " on" : ""), onclick: () => { f.dir = on && f.dir === "desc" ? "asc" : "desc"; f.by = k; draw(); } },
          text, on ? (f.dir === "asc" ? " ↑" : " ↓") : ""));
    }));
    const body = rows.map((r) => h("tr", { tabindex: "0", role: "link", "aria-label": `${r.job}, ${dateText(r.date)}`,
      onclick: () => { location.hash = `#/e/${r.id}`; }, onkeydown: (e) => { if (e.key === "Enter") location.hash = `#/e/${r.id}`; } },
      h("td", {}, dateText(r.date)), h("td", { class: "b" }, r.vehicle), h("td", {}, kindPill(r.kind)),
      h("td", {}, r.job, r.minutes ? h("span", { class: "muted small ledger-took" }, ` · ${durText(r.minutes)}`) : null),
      h("td", { class: "n" }, r.mileage === null ? "" : r.mileage.toLocaleString()), h("td", {}, r.where), h("td", { class: "muted small" }, r.partNumbers),
      h("td", { class: "n" }, amount(r.parts)), h("td", { class: "n" }, amount(r.labor)), h("td", { class: "n b" }, amount(r.total))));
    table.replaceChildren(rows.length ? h("table", { class: "ledger" }, h("thead", {}, head), h("tbody", {}, body),
      h("tfoot", {}, h("tr", {}, h("td", { colspan: "7" }, `${t.count} record${t.count === 1 ? "" : "s"}`),
        h("td", { class: "n" }, money(t.parts)), h("td", { class: "n" }, money(t.labor)), h("td", { class: "n" }, money(t.total)))))
      : emptyState("u-ledger", "No records match", "Change the vehicle, year or type above."));
    note.textContent = (t.noCost ? `${t.noCost} record${t.noCost === 1 ? " has" : "s have"} no cost entered (shown as —). ` : "")
      + "Parts and Labor count only records where the cost was split. Click a column to sort; click a row to open the record.";
    exportBtn.disabled = !rows.length;
  }

  mount(main, h("div", { class: "page-head" },
    h("div", {}, h("h1", {}, "Ledger"), h("p", { class: "sub muted" }, "Every record from every vehicle, in one table")),
    h("div", { class: "ledger-tools" }, vPick, yPick, exportBtn)),
  stats, h("div", { class: "row between ledger-bar" }, kinds, search), table, note);
  draw();
}

// alpha-parts.js — Alpha phase 3a (issue #16): Parts intelligence, in four levels of certainty.  Figures come from alpha/calc3.js (tested
// against catalog/alpha_phase3_tests.json).  It only reads what you have saved and never turns a guess into a fact: a saved part number or
// a spec is "compatible or reference", never "installed".  Wording for gaps: "cost not entered" · "mileage not recorded" · "brand not entered".

import { h, money, dateText } from "../ui.js";
import { partsView } from "../alpha/calc3.js";

const LEVELS = { 1: ["ok", "confirmed installed"], 2: ["na", "mentioned in a record"], 3: ["na", "compatible or reference"], 4: ["late", "unknown"] };
const ORIGIN = { oem: "OEM", aftermarket: "aftermarket", unknown: "not sure" };

export function partsSection({ catalog, v, openHref }) {
  const unit = v.mileage_unit || "mi";
  const box = h("div", { class: "al-cards al-pcards" });
  const cov = h("span", { class: "al-cov" });
  const more = h("button", { type: "button", class: "al-link al-more" });
  const el = h("section", { id: "al-parts", "aria-label": "Parts intelligence" },
    h("div", { class: "al-w" },
      h("div", { class: "al-top" }, h("div", {}, h("h2", {}, "Parts intelligence"), cov), h("span", { class: "al-cov" }, "What your records say about each part, from sure to unknown")),
      box, more));
  let showAll = false, last = null;
  const sourceName = (s) => (s === "saved" ? "saved on the Parts tab" : catalog.spec_sources?.[s] || s);

  /** One stacked row per installed part (no table, so it fits any width): what it is, its origin/quantity/cost, and where it was installed. */
  function installedRows(rows) {
    const wrap = h("div", { class: "al-prows" });
    for (const p of rows) {
      const cost = p.unitCents == null ? h("span", { class: "al-dim" }, "cost not entered") : money(p.unitCents * p.quantity);
      wrap.append(h("div", { class: "al-prow" },
        h("div", {}, h("b", {}, p.name || "Part"), p.partNumber ? h("div", { class: "al-mono al-sm al-dim" }, p.partNumber) : h("div", { class: "al-sm al-dim" }, "no part number"), p.brand ? h("div", { class: "al-sm al-dim" }, p.brand) : null),
        h("div", { class: "al-sm" }, `${ORIGIN[p.origin] || "not sure"} · qty ${p.quantity} · `, cost),
        h("div", { class: "al-sm" }, h("a", { href: openHref(p.entryId) }, dateText(p.date)), h("span", { class: "al-dim" }, ` · ${p.mileage == null ? "mileage not recorded" : `${p.mileage.toLocaleString()} ${unit}`}`))));
    }
    return wrap;
  }

  function card(r, installedById) {
    const [cls, text] = LEVELS[r.level];
    const kids = [
      h("div", { class: "al-top" }, h("h3", { class: "al-ct" }, r.label), h("span", { class: `al-pill al-${cls}` }, text)),
      h("div", { class: "al-dim al-sm" }, r.n ? `${r.n} record${r.n === 1 ? "" : "s"} in view` : "no records in view")];
    if (r.installed.length) kids.push(h("div", { class: "al-sub" }, h("b", {}, "Confirmed installed"), installedRows(r.installed)));
    if (r.mentioned.length) {
      kids.push(h("div", { class: "al-sub" }, h("b", {}, "Mentioned in a record"),
        ...r.mentioned.map((m) => h("div", { class: "al-sm" }, h("a", { href: openHref(m.entryId) }, dateText(m.date)), h("span", { class: "al-quote" }, ` “${m.text}” `), h("span", { class: "al-dim" }, "(as written)")))));
    }
    if (r.reference.length) {
      kids.push(h("div", { class: "al-sub" }, h("b", {}, "Compatible or reference"), h("span", { class: "al-dim al-sm" }, "not proof anything was installed"),
        ...r.reference.map((x) => {
          const inst = x.matchesInstalled ? installedById.get(x.matchesInstalled) : null;
          return h("div", { class: "al-sm" }, h("span", { class: "al-mono" }, x.value || "no part number yet"), ` · ${x.label}${x.brand ? `, ${x.brand}` : ""} · `, h("span", { class: "al-dim" }, sourceName(x.source)),
            inst ? h("span", { class: "al-ok" }, ` · matches the part installed ${dateText(inst.date)}`) : null);
        })));
    }
    if (r.level === 4) kids.push(h("div", { class: "al-sm al-dim" }, `No part information for these ${r.n} record${r.n === 1 ? "" : "s"}. List the parts the next time you log it.`));
    return h("div", { class: "al-card" }, ...kids);
  }

  function draw(list, entryParts, savedParts, specs, system) {
    last = [list, entryParts, savedParts, specs, system];
    const view = partsView(list, entryParts, savedParts, specs, catalog, system);
    box.replaceChildren();
    cov.textContent = view.rows.length ? `${view.rows.length} component${view.rows.length === 1 ? "" : "s"} · parts listed on ${view.coverage.withParts} of ${view.coverage.records} records in view` : "";
    if (!view.rows.length) { box.append(h("p", { class: "al-dim" }, "Nothing here yet. Parts you list on a record, and part numbers you save, appear here.")); more.hidden = true; return; }
    const installedById = new Map(view.rows.flatMap((r) => r.installed.map((p) => [p.id, p])));
    for (const r of (showAll ? view.rows : view.rows.slice(0, 6))) box.append(card(r, installedById));
    more.hidden = view.rows.length <= 6; more.textContent = showAll ? "Show fewer" : `Show all ${view.rows.length}`;
    more.onclick = () => { showAll = !showAll; draw(...last); };
  }
  return { el, draw };
}

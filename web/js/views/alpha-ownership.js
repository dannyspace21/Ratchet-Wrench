// alpha-ownership.js — the "Ownership Cost" section of the Alpha/Sauron tab (issue #17): what the vehicle has cost since it was bought.
// Everything shown is RECORDED (a price you entered, costs on records you saved): nothing is estimated.  Figures that need information
// that is not there say what is missing instead of showing zero.  The sums come from alpha/calc5.js (checked against
// catalog/alpha_phase5_tests.json, shared with the phone).  This section always covers the whole ownership period, whatever the filters say.
import { h, money, dateText } from "../ui.js";
import { ownership, REASONS } from "../alpha/calc5.js";

const TYPES = { new: "New", used: "Used", leased: "Leased", gifted: "Gifted", other: "Other" };
const st = (el, props) => { for (const k in props) el.style.setProperty(k, props[k]); return el; };
const pct = (bp) => `${Math.floor(bp / 100)}.${String(bp % 100).padStart(2, "0")}%`;

export function ownershipSection({ v, live, today }) {
  const unit = v.mileage_unit || "mi";
  const box = h("div", { class: "al-own" });
  const el = h("section", { id: "al-ownership", "aria-label": "Ownership cost" }, box);

  function draw() {
    const r = ownership({ purchase_price_cents: v.purchase_price_cents ?? null, purchase_date: v.purchase_date || null, purchase_mileage: v.purchase_mileage ?? null,
      current_mileage: v.current_mileage ?? null }, live.map((e) => ({ id: e.id, date: e.date, kind: e.kind, cost_cents: e.cost_cents ?? null })), today);
    const missing = r.price === null || !r.purchase_date || v.purchase_mileage === null || v.purchase_mileage === undefined;
    const why = (code) => REASONS[code] || "cannot be worked out";
    const tile = (title, value, sub, tone) => h("div", { class: `al-own-tile${tone ? " " + tone : ""}`, role: "group", "aria-label": `${title}: ${value}` },
      h("h3", {}, title), h("span", { class: "al-v al-num" }, value), h("span", { class: "al-s" }, sub));
    const n = (b) => `${b.n_costed} of ${b.n_total} record${b.n_total === 1 ? " has" : "s have"} a cost`;
    const tiles = [
      tile("Original acquisition cost", r.price === null ? "—" : money(r.price), r.price === null ? "purchase price not entered" : `${TYPES[v.purchase_type] ? TYPES[v.purchase_type] + ", " : ""}${r.purchase_date ? "bought " + dateText(r.purchase_date) : "purchase date not entered"}`),
      tile("Lifetime maintenance expenditure", money(r.maintenance.cents), `${n(r.maintenance)} · maintenance, repairs and inspections`),
      tile("Ownership expenses recorded", money(r.expenses.cents), r.expenses.n_total ? `${n(r.expenses)} · insurance, registration and the like` : "none recorded"),
      tile("Total recorded ownership expenditure", r.total === null ? "—" : money(r.total), r.total === null ? `${money(r.recorded_spend)} recorded without the price — needs the purchase price` : "purchase price + maintenance + expenses", "al-own-main"),
      tile("Maintenance-to-purchase price ratio", r.ratio_bp === null ? "—" : pct(r.ratio_bp), r.ratio_bp === null ? why(r.ratio_reason) : "maintenance as a share of the price"),
      tile("Average annual ownership expenditure", r.annual === null ? "—" : `${money(r.annual)} / yr`, r.annual === null ? why(r.annual_reason) : `over ${(r.days_owned / 365.25).toFixed(1)} years of ownership`),
      tile(`Maintenance cost per 1,000 ${unit}`, r.per_1000 === null ? "—" : money(r.per_1000), r.per_1000 === null ? why(r.miles_reason) : `over ${r.miles_since.toLocaleString()} ${unit} since purchase`),
    ];
    // spending trend: one bar per ownership year (or calendar year when there is no purchase date)
    const max = Math.max(1, ...r.trend.map((t) => t.cents));
    const trend = r.trend.length ? r.trend.map((t) => h("div", { class: "al-bar", title: `${money(t.maintenance_cents)} maintenance + ${money(t.expense_cents)} expenses` },
      h("span", { class: "al-name" }, r.by_calendar_year ? String(t.year) : `Year ${t.year}`),
      h("span", { class: "al-track" }, st(h("span", { class: "al-fill" }), { width: `${(t.cents / max * 100).toFixed(1)}%` })),
      h("span", { class: "al-amt al-num" }, money(t.cents)))) : [h("p", { class: "al-dim" }, "No records yet.")];
    box.replaceChildren(
      h("p", { class: "al-cov" }, "Recorded figures only: nothing on this page is estimated. It covers every record since the purchase date, whatever the filters above say."),
      missing ? h("div", { class: "al-w al-own-prompt" }, h("b", {}, "Add what you paid to see all of this."),
        h("span", {}, ` ${r.price === null ? "Purchase price" : ""}${r.price === null && (!r.purchase_date) ? ", " : ""}${!r.purchase_date ? "purchase date" : ""}${(r.price === null || !r.purchase_date) && (v.purchase_mileage === null || v.purchase_mileage === undefined) ? " and " : ""}${v.purchase_mileage === null || v.purchase_mileage === undefined ? "mileage when bought" : ""} not entered yet. `),
        h("a", { class: "al-link", href: `#/v/${v.id}/edit` }, "Edit the vehicle")) : null,
      h("div", { class: "al-own-tiles" }, ...tiles),
      r.before_purchase ? h("p", { class: "al-cov" }, `${r.before_purchase} record${r.before_purchase === 1 ? "" : "s"} dated before the purchase date ${r.before_purchase === 1 ? "is" : "are"} not counted (they belong to a previous owner).`) : null,
      h("div", { class: "al-w" }, h("div", { class: "al-top" }, h("h2", {}, "Spending over the ownership period"),
        h("span", { class: "al-cov" }, r.by_calendar_year ? "Per calendar year (no purchase date entered)" : "Per year of ownership · maintenance and expenses")), ...trend),
      h("div", { class: "al-w" }, h("div", { class: "al-top" }, h("h2", {}, "Estimates")),
        h("p", { class: "al-dim" }, "Estimated market value: not tracked yet. Every figure above is something you entered.")));
  }
  return { el, draw };
}

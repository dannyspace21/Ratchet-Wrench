# Proposal for issue #16 — Alpha Metrics (with #17, purchase price and ownership cost)

**Status: proposal — nothing is built yet.** The issue asks for an assessment and a plan first; code starts only after the owner
approves the decisions in §7. Everything below was read from the current code (server, web, Android, catalog), not assumed.

## 1. Architecture assessment

* **One data model, three apps.** The server (FastAPI + SQLite) stores everything; the web app (plain JS, no build step) and the
  desktop app (the same web app in a window) read it through the API; the phone keeps its own copy (Room) and syncs. Anything Alpha
  Metrics computes must give the same answer on the web and the phone — the project already does this for the Metrics tab with one
  rule set in two languages (`web/js/metrics.js`, `android/.../domain/Metrics.kt`) checked against shared hand-worked cases
  (`catalog/metrics_tests.json`). Alpha Metrics should follow the same pattern with its **own** files.
* **The existing Metrics tab stays untouched.** It is ~1,000 lines (web `metrics.js` + `views/metrics-tab.js`, phone `Metrics.kt` +
  `MetricsTab.kt`). Alpha Metrics gets new files only (web `js/alpha/*.js` + `views/alpha-*.js`, phone `domain/alpha/*` +
  `ui/screens/alpha/*`) and a new tab/route. It may *call* existing helpers read-only (e.g. `groupOf`), never edit them. A test
  pins the Metrics tab's numbers so any accidental change fails.
* **No new libraries are needed.** Charts on the Metrics tab are hand-drawn SVG (web) and Compose `Canvas` (phone); Alpha Metrics can
  do the same — curved lines (cubic Bézier through the points), area gradients, a dark professional theme. A graph library (e.g.
  d3-force) would be the first dependency in the web app; a deterministic layout (§4) avoids it.
* **Where it lives:** web/desktop first (a knowledge graph and wide dashboards need room); the phone gets Overview, Spending and
  Timeline in a later phase, and a simplified graph only if it proves useful.

## 2. Data availability (what can be calculated reliably today)

| Data | Where | Reliable for |
|---|---|---|
| History entries: kind, type, date, mileage, total cost, DIY/shop, shop name | `entries` | spending, timeline, frequency, intervals, service providers |
| Itemized costs (parts / labor / other) | `entries` (since 1.0.63) | parts-vs-labor split — **only for entries that were itemized**; others are "not itemized", never 0 |
| Parts installed (name, brand, part #, OEM/aftermarket, qty, unit cost) | `entry_parts` (since 1.0.63) | **confirmed installed parts**, OEM vs aftermarket — only from 1.0.63 on |
| Free-text "Parts used" | `entries.parts_used` | shown as written ("mentioned in a record"); never parsed into claimed parts |
| Saved part numbers per vehicle | `parts` | **compatible / reference** part numbers — not proof of installation |
| Specs (oil type, filter part numbers, tire size…) with source (VIN, sticker, manual, user) | `vehicle_specs` + catalog `spec_parts` (30 spec → type links) | fluids & specifications per component, with where each value came from |
| Odometer readings | `odometer` + entry mileages | cost per mile, miles between services |
| Reminders (intervals) | `reminders` | planned service intervals vs actual |
| Recalls | `vehicle_recalls` | safety history (open / done) |
| Systems and components | catalog `types` (99, each with a system) + `metric_groups` | the graph's hierarchy, spending by system |
| Purchase price / date / mileage / type | **not stored yet** (issue #17) | ownership cost — needs a small, optional data addition |

**The four levels of part certainty the issue asks for map onto existing data with no guessing:**
1. *Confirmed installed* — `entry_parts` rows (the owner entered them on a record).
2. *Identified in historical records* — `parts_used` text of a record (shown verbatim, linked to that record).
3. *Compatible replacement* — `parts` rows and part-number specs (VIN / sticker / manual / typed), labelled with their source.
4. *Unknown / unverified* — any component with records but none of the above.

**Honest limits:** most existing history has no itemized costs and no installed-part rows (both are new), so "OEM vs aftermarket
spending" and "parts intelligence" start nearly empty and grow as the owner records parts; every view says how much of the history it
is based on ("based on 4 of 37 records"). Component lifetime needs at least two replacements of the same component with mileage.

**One observation (not changed here):** the existing Metrics tab's groups put the *Interior* system under "Engine", so the new seat /
dashboard / headliner records count as engine spending on the Metrics tab. Alpha Metrics will use the catalog systems directly; fixing
the Metrics tab's grouping is the owner's call (§7, question 6), since that tab must not change without approval.

## 3. Proposed Alpha Metrics structure (sections)

1. **Overview** — total spent (by kind), cost per mile, records per year, open recalls, what's due; each figure links to its records.
2. **Spending** — by system and by kind over time (curved area chart), parts vs labor (itemized records only), DIY vs shop, top
   service providers.
3. **Maintenance intelligence** — service intervals actually achieved vs the reminder's interval (miles and months), overdue patterns.
4. **Component analytics** — replacement frequency and lifetime per component (median miles / months between replacements), recurring
   repairs (same component repaired again within N miles / months — N chosen by the owner).
5. **Parts intelligence** — per component: confirmed installed parts (with record, date, mileage, cost), parts mentioned in records,
   compatible part numbers (with source), and an "unknown" state; OEM vs aftermarket counts and spend for confirmed parts.
6. **Vehicle knowledge graph** — §4.
7. **Maintenance timeline** — every record on one zoomable time axis, coloured by kind, with mileage.
8. **Detailed records** — the filtered list behind whatever is selected (the same "number and records always agree" rule as Metrics).
9. **Ownership cost** (#17) — purchase price + recorded expenses, ratios, cost per mile since purchase; "can't calculate" when the
   purchase price is missing (never treated as 0).

## 4. Knowledge graph feasibility

Feasible with existing data and no fabricated links. Every edge comes from a stored field:

| Edge | From |
|---|---|
| Vehicle → system | catalog: the systems of components that have records, parts or specs |
| System → component | catalog type → system |
| Component → record ("serviced by" / "repaired by") | `entries.type_key` (+ kind) |
| Record → installed part ("installed") | `entry_parts.entry_id` |
| Part → manufacturer | `entry_parts.brand` / `parts.brand` (as typed) |
| Component → compatible part number | `parts.type_key`, part-number specs via `spec_parts` |
| Component → specification / fluid | `spec_parts` (spec → type), with the spec's source |
| Record → service provider | `entries.shop_name` (DIY records link to "You") |

* **Layout:** a deterministic radial tree (vehicle in the centre, systems on the first ring, components on the second, records / parts
  expanding outward on demand) — stable between visits, easy to test, no physics library. Select a node to see its details, expand /
  collapse its children, jump to a record.
* **Scale:** a typical vehicle has 10–15 systems with data, 20–60 components and up to a few hundred records; records are collapsed
  by default so the first view stays readable.
* **Never shown as installed:** compatible part numbers and specs are drawn as dashed "compatible" edges, never "installed".

## 5. Implementation plan (each phase independently testable and releasable)

| Phase | What | Tests |
|---|---|---|
| A0 | Separate route/tab, dark visual foundation (tokens, curved chart + area gradient primitives), empty states; a test that pins the existing Metrics numbers | the Metrics tab unchanged; layout at phone & desktop widths |
| A1 | Overview + Spending (web) on a shared `alpha` calculation module + shared cases file | hand-worked cases, same answers server-side check |
| A2 | #17 purchase fields (vehicle form, history header) + Ownership cost section | migration on a real old database; "can't calculate" cases |
| A3 | Maintenance intelligence + Component analytics + Timeline | interval / lifetime / recurrence cases from real-shaped histories |
| A4 | Parts intelligence (four certainty levels) | never-claims-installed cases |
| A5 | Knowledge graph (web) | every edge traceable to a stored field; layout determinism |
| A6 | Phone: Overview, Spending, Timeline (then graph if wanted) | same shared cases on Kotlin; emulator check |

## 6. Risks

* **Sparse new data** — parts and itemized-cost views will look thin at first; each view states its coverage.
* **Two implementations** (JS + Kotlin) — kept equal by shared test cases, as with Metrics.
* **Purchase data (#17) is a database change** — additive and optional (migration step on the server, Room 4 → 5 on the phone), synced
  like other vehicle fields, safe with older apps (the same "features" handshake used for itemized costs).

## 7. Decisions needed from the owner

1. Web/desktop first, phone later (recommended) — or both at once?
2. Where it lives: a new **Alpha Metrics** tab on each vehicle (recommended), or one garage-wide page across all vehicles, or both?
3. Build #17 (purchase price & ownership cost) as part of this (phase A2), or separately?
4. Knowledge graph layout: the deterministic radial tree (recommended), or a free "force" layout that moves (needs a graph library)?
5. "Recurring repair" means the same component repaired again within how many miles / months? (e.g. 12,000 mi or 12 months)
6. Should the existing Metrics tab's grouping of *Interior* under *Engine* be fixed? (It changes that tab's numbers, so it needs your OK.)

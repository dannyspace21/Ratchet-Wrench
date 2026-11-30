# Proposal for issue #16 — Alpha Metrics

**Status: approved. Built so far: A0 (prototype, shared catalog/alpha_tests.json) and A1 (Overview, Spending, Records on web and phone, beside Metrics), A2a (Maintenance intelligence, Components, Recurring repairs), A2b (Timeline) and A3a (Parts intelligence, four levels) and A3b (OEM vs aftermarket, merged brands) and A4 (the knowledge graph). Validation against the owner's own vehicle records is the remaining step.** Original note: proposal — The issue asks for an assessment and a plan first; code starts only after the owner
approves the decisions in §8. Everything below was read from the current code (server, web, Android, catalog), not assumed.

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
  do the same — the curved lines, gradient areas and graph of §2 are drawn with plain SVG / Canvas. A graph library (d3-force) would be the
  first dependency in the web app; §5 proposes a small built-in force layout instead (owner's choice, §8).
* **Look:** a new visual language modelled on OpenCTI (§2), not the Metrics tab recoloured.
* **Experimental and independent (issue: core requirement):** the tab is labelled **Alpha** and sits **next to the existing Metrics
  tab — both always on**, so you can switch between them while version 2.0 is built (owner's decision). It has its own code, tests and release notes entries, so it can be changed or rolled back
  without touching anything else.
* **Read-only:** Alpha Metrics only *reads* data the app already has. The one new piece of data is #17's purchase information
  (§4a). It never writes records, so it cannot damage history, and it needs no change to how syncing works.
* **Where it lives (owner's decision):** **web/desktop and phone at the same time** — every phase ships on both. Each vehicle has its
  own **Alpha** tab, next to its existing Metrics tab.
* **Not in this work (owner's decision):** issue #17 (purchase price, ownership cost) is **its own, later release**. §4a keeps the notes
  for it; nothing from #17 is built here.

## 2. Visual direction — OpenCTI as the reference (issue §2)

The goal is the feel of an **automotive intelligence platform**: a professional dark interface, smooth curved charts with subtle area
gradients, connected entities in an interactive graph, a clear dashboard hierarchy, and filters and drill-downs everywhere. It must
**not** be the Metrics tab with new colours: Alpha Metrics gets its own design tokens, its own chart and widget components and its own
navigation.

**What OpenCTI actually does** (read from its source: `opencti-front/src/components/ThemeDark.ts` and `package.json`):
* **Surfaces:** layered dark navy, not flat black. Its token file wasn't readable, so the exact base colours are unknown, but the literal values in the theme are `#0C1524` (secondary background), `#0F1D34` (drawer and dialog), `#253348` (hover and selected), with borders `#252A35` / `#424751` and a faint
  `linear-gradient(100deg, …)` across the page background. Elevation comes from lighter layers and 1px borders, **not drop shadows**.
* **Text:** near-white `#F2F2F3`, secondary greys `#AFB0B6` / `#95969D` / `#848592`.
* **Accent:** a bright green-teal (`#00F18D`) used as a gradient; cyan (`#00BCD4`, translucent `rgba(1,226,255,.1)` bands) for time
  ranges; a pale focus ring (`#BDFFED`).
* **Type:** **IBM Plex Sans** for text, **Geologica** for headings; compact sizes (body 0.9rem, small 0.8rem; h1 22px/400, h2 16px/500);
  buttons 36px high, 14px/600.
* **Shape:** a small radius (4px) everywhere; tooltips dark and translucent (`rgba(0,0,0,0.7)`); thin scrollbars.
* **Charts:** ApexCharts (smooth curves with gradient area fills are its typical style) and Recharts; **knowledge graph: a
  force-directed graph** (`react-force-graph-2d` / `-3d`) plus React Flow for diagrams.

**How Ratchet Wrench takes it over (without their libraries or brand):** the app is plain JS + Compose with no build step, so the look is
rebuilt with our own SVG / Canvas components — no React, MUI or ApexCharts. Nothing is copied from OpenCTI (code, assets or logo), and the
palette is our own in the same family rather than their exact brand colours.

| Element | Alpha Metrics design (proposed) |
|---|---|
| Surfaces | layer 0 `#070E1A` (page, with a faint 100° gradient), layer 1 `#0C1524` (widgets), layer 2 `#0F1D34` (panels, dialogs), highlight `#253348` |
| Borders | `#252A35` default, `#424751` strong; 1px, no shadows |
| Text | `#F2F2F3` / `#AFB0B6` / `#848592` |
| Accent | teal-green `#00E5A0` → cyan `#00BCD4` gradient for the primary series, the selection and focus |
| Series palette | 8 colours that stay distinct on navy and for colour-blind readers (checked by the same validator the project uses), one per vehicle system |
| Meaning | good / watch / critical kept separate from the accent (never the same hue) |
| Fonts | IBM Plex Sans (text, tabular numbers), Geologica (headings), IBM Plex Mono (part numbers, VINs) — all free (SIL OFL), **bundled with the app** (the web app's security policy loads fonts only from itself; the phone ships them in `res/font`, about 400 KB) |
| Radius / density | 4px; compact like OpenCTI (0.9rem text, 36px controls) — on the phone controls stay at least 48dp for touch |
| Spacing | a 4px grid (4 · 8 · 12 · 16 · 24 · 32); 16px gutters between widgets, 24px between dashboard rows |
| Light mode | the issue requires light and dark: dark is the primary design; a light variant uses the same tokens (pale grey surfaces, the same accent darkened for contrast) |

**Components**
* **Widgets** in a responsive grid: a title row with the widget's filter chips and an expand button, then the chart; every number in a widget
  opens the records behind it (the "number and records always agree" rule).
* **KPI tiles** in the top row (total spent, cost per mile, records, open recalls) with a small sparkline each.
* **Curved line / area charts:** smooth curves through the data points (monotone, so a curve never invents a dip or a peak that isn't in the
  data), gradient fill fading from about 45% to 5% opacity, a faint dotted grid, hover crosshair with a translucent tooltip.
* **Stacked areas** for spending by system over time, **horizontal bars** for top components and service providers, a **ring chart** for OEM
  vs aftermarket, **timeline lanes** for the maintenance timeline (one lane per system, dots coloured by kind).
* **Filter bar** (time range, kind, system, DIY/shop) with removable chips and a reset, plus **cross-highlighting**: hovering a system in one
  widget highlights it in every widget; clicking drills into it.
* **Motion:** charts draw in once on first load, the graph settles and then stops moving; nothing animates for people who turn motion off.

**Layout hierarchy:** a left section navigation (Overview, Spending, Maintenance, Components, Parts, Graph, Timeline, Records, Ownership
cost — added with #17's own release), with the KPI row on top, then one full-width primary chart, then two-column widgets. On a phone: one column, sections as tabs.

**Knowledge graph look:** nodes are circles carrying the app's own type icons and coloured by entity (vehicle, system, component, record by
kind, part by certainty level, manufacturer, shop, specification); edges are thin and curved, labelled on hover, **dashed for "compatible"**
(never drawn like "installed"); the selected node gets a glow ring and opens a details side panel; zoom and pan, double-click to expand or
collapse a node.

**Design approval before code:** phase A0 delivers a **clickable visual prototype** (a static page with realistic example data, clearly
marked as an example) — Overview, one chart widget, the filter bar and the graph — for you to approve or change before anything is built
into the app.

## 3. Data availability (what can be calculated reliably today)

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

**Answers to the issue's investigation questions (§1):**
* *Are actual part numbers stored?* **Yes, in three places with different certainty**: parts installed on a record (`entry_parts`, since
  1.0.63), saved part numbers per vehicle (`parts`), and part-number specs from the VIN, the door sticker, the owner's manual or typed
  in (`vehicle_specs`, e.g. `oil_filter_part`). Older records may also mention part numbers in their free-text "Parts used".
* *Is manufacturer information stored?* **Partly.** A part's brand is stored as typed (`entry_parts.brand`, `parts.brand`); there is no
  separate "manufacturer" list, so brand = manufacturer as the owner wrote it (spelling variants are shown as written, never merged
  silently). The vehicle's own maker comes from the VIN decode.
* *OEM vs aftermarket?* Only parts installed on a record carry it (`entry_parts.origin`: OEM / aftermarket / not sure). Saved part
  numbers and specs have no origin, so they are shown as "origin not recorded" — never guessed from the number's shape.
* *External catalog integrations?* **Not needed and not proposed.** Everything in this plan comes from the owner's own records and the
  sources the app already uses (NHTSA VIN data). No parts catalog is queried, so nothing is suggested as "installed" or "fits" that the
  owner didn't record.

**The four levels of part certainty the issue asks for map onto existing data with no guessing:**
1. *Confirmed installed* — `entry_parts` rows (the owner entered them on a record).
2. *Identified in historical records* — `parts_used` text of a record (shown verbatim, linked to that record).
3. *Compatible replacement* — `parts` rows and part-number specs (VIN / sticker / manual / typed), labelled with their source.
4. *Unknown / unverified* — any component with records but none of the above.

**Honest limits:** most existing history has no itemized costs and no installed-part rows (both are new), so "OEM vs aftermarket
spending" and "parts intelligence" start nearly empty and grow as the owner records parts; every view says how much of the history it
is based on ("based on 4 of 37 records"). Component lifetime needs at least two replacements of the same component with mileage.

**Each analytic the issue lists (§5), and whether today's data supports it:**

| Analytic | Reliable today? | How it is worked out (every figure opens the records behind it) |
|---|---|---|
| Total maintenance expenditure | **Yes** | sum of record totals, by kind; records with no cost are counted as "no cost entered", never $0 spent |
| Cost per mile | **Yes**, when at least two mileages exist | spend ÷ miles between the first and latest known mileage (odometer readings and record mileages); with #17, also "since purchase" |
| Spending by vehicle system | **Yes** | catalog system of each record's type (Brakes, Interior, …) — the catalog systems directly, not the Metrics tab's groups |
| Component replacement frequency | **Yes** | records of the same component per year / per 10,000 mi |
| Component lifetime | **Partly** | median miles and months between two records of the same component; needs at least two with mileage, otherwise "not enough history" |
| Repair frequency | **Yes** | Repair-kind records per year / per 10,000 mi, by system |
| Recurring repairs | **Yes**, once you set the window | the same component repaired again within the window you choose (§8 question 6) |
| Maintenance timeline | **Yes** | every record by date and mileage |
| OEM vs aftermarket spending | **Partly (new data)** | installed parts with a unit cost and an origin; "not sure" and uncosted parts shown separately; coverage stated ("based on 4 of 37 records") |
| Service intervals | **Yes** where a reminder exists | interval actually achieved between records vs the reminder's interval |

**Interior on the Metrics tab (fixed, owner-approved):** the Metrics tab used to put the *Interior* system under "Engine". It is now its
own group, separate from Engine and from Body (§8, question 7). Alpha Metrics uses the catalog systems directly.

## 4. Proposed Alpha Metrics structure (sections)

1. **Overview** — total spent (by kind), cost per mile, records per year, open recalls, what's due; each figure links to its records.
2. **Spending** — by system and by kind over time (curved area chart), parts vs labor (itemized records only), DIY vs shop, top
   service providers.
3. **Maintenance intelligence** — service intervals actually achieved vs the reminder's interval (miles and months), overdue patterns.
4. **Component analytics** — replacement frequency and lifetime per component (median miles / months between replacements), recurring
   repairs (same component repaired again within N miles / months — N chosen by the owner).
5. **Parts intelligence** — per component: confirmed installed parts (with record, date, mileage, cost), parts mentioned in records,
   compatible part numbers (with source), and an "unknown" state; OEM vs aftermarket counts and spend for confirmed parts.
   Where each field the issue asks for comes from:

   | Field | Source | When it's missing |
   |---|---|---|
   | Part name, brand / manufacturer, quantity | `entry_parts` (or `parts` for compatible numbers) | blank, not filled from elsewhere |
   | OEM part number / aftermarket part number | `entry_parts.part_number` + `origin`; `parts` / specs as "compatible", origin not recorded | "origin not recorded" |
   | Installation date and mileage | the record the part was installed on | "mileage not recorded" |
   | Associated service record | `entry_parts.entry_id` (opens it) | — |
   | Purchase cost | `entry_parts.unit_cost_cents` × quantity | "cost not entered" |
   | Installation cost | the record's itemized labor (when itemized); otherwise "not itemized" | never estimated |
   | Related components | the record's component, plus other components on the same record | — |
6. **Vehicle knowledge graph** — §5.
7. **Maintenance timeline** — every record on one zoomable time axis, coloured by kind, with mileage.
8. **Detailed records** — the filtered list behind whatever is selected (the same "number and records always agree" rule as Metrics).
### 4a. Issue #17 — notes for its own, later release (not part of this work)

* **New optional vehicle fields:** purchase price, purchase date, purchase mileage, purchase type (new, used, leased, gifted, other) — in
  Add Vehicle and editable later; none required. Room for a future *estimated market value* is reserved in the design (not built).
* **History tab** (an existing screen, so this is the one place #17 touches existing UI): the purchase price shown above the
  maintenance totals, styled differently so purchase and maintenance spending are never mixed up. The Metrics tab is not changed.
* **Calculations** (all labelled "recorded"; estimates, if ever added, are labelled "estimate"):
  acquisition cost · lifetime maintenance expenditure · total recorded ownership expenditure = purchase price + recorded ownership
  expenses (every kind of record) · maintenance-to-purchase-price ratio · average annual ownership expenditure (over the years owned) ·
  maintenance cost per mile since purchase (from purchase mileage) · spending trend over the ownership period.
* **Data integrity:** a missing price is "unknown", not 0; each vehicle is calculated on its own; editing records never changes the
  purchase information; old vehicles without purchase data keep working everywhere.

## 5. Knowledge graph feasibility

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

* **Layout:** **force-directed, like OpenCTI**: connected nodes pull together and others push apart, so clusters such as
  Brakes → pads → records form on their own. To keep it stable and testable it starts from a radial seed (vehicle in the centre, systems
  on the first ring), uses a fixed random seed, settles and then stops — the same picture on every visit. It is a small built-in
  simulation (about 150 lines, no library); the alternative is the well-known `d3-force` (owner's choice, §8). Select a node to see its
  details, expand / collapse its children, jump to a record.
* **Scale:** a typical vehicle has 10–15 systems with data, 20–60 components and up to a few hundred records; records are collapsed
  by default so the first view stays readable.
* **Never shown as installed:** compatible part numbers and specs are drawn as dashed "compatible" edges, never "installed".
* **Entities the issue lists, all present:** vehicle, systems, components, installed parts, **OEM part numbers and aftermarket part
  numbers as two node kinds** (from the installed part's origin; numbers with no recorded origin are a third, neutral kind), maintenance
  records, repairs, service providers, fluids and specifications.
* **Relationships the issue lists:** vehicle contains system · system contains component · component *has installed part* (a part
  installed on a record of that component) · component serviced by record · **record replaced component — only when that record has an
  installed part for the component**; otherwise the edge says "serviced" or "repaired", because a record alone can't prove a replacement ·
  part made by manufacturer · **part compatible with vehicle = "saved for this vehicle", and fitment is never claimed as verified** ·
  component associated with specification.
* **Accessible:** the same graph is available as a list (keyboard and screen-reader friendly), and every node's details are text.

## 5a. Technical requirements from the issue (§7), and how each is met

| Requirement | How |
|---|---|
| Isolated from the existing Metrics | own files, own tab, a test that pins the Metrics numbers (§1) |
| Preserve all existing functionality | read-only; the full existing test suites (server, web, phone, browser, emulator) run on every release |
| Reuse existing data models | no new tables; #17 adds optional vehicle fields only |
| Avoid unnecessary dependencies | none added (§1, §5) |
| Dark and light themes | dark first, light variant from the same tokens (§2) |
| Responsive | desktop grid, one column on a phone (§2) |
| Data accuracy and consistency | one rule set, two languages, shared hand-worked cases; numbers always open their records |
| **No mock data in production views** | the app only ever shows your records; empty sections say what is missing and how to add it. Example data exists only in the A0 prototype, which is a separate page clearly marked "example" |
| Clearly identify unavailable or unverified information | one vocabulary everywhere: *from your records* · *not itemized* · *origin not recorded* · *compatible (not verified)* · *not enough history* · *can't calculate (needs purchase price)* · *based on N of M records* |

## 6. Implementation plan (each phase independently testable and releasable)

| Phase | What | Tests |
|---|---|---|
| A0 | **Visual prototype for your approval** (§2, desktop and phone layouts), then the foundation (web and phone): separate route/tab, Alpha design tokens + bundled fonts, widget grid, curved chart / gradient area / tooltip primitives, filter bar, empty states; a test that pins the existing Metrics numbers | prototype reviewed by you; the Metrics tab unchanged; layout at phone & desktop widths, dark and light |
| A1 | Overview + Spending (web and phone) on a shared `alpha` calculation module (JS and Kotlin) + shared cases file | hand-worked cases, both languages |
| A2 | Maintenance intelligence + Component analytics + Timeline (web and phone) | interval / lifetime / recurrence cases from real-shaped histories |
| A3 | Parts intelligence (four certainty levels; web and phone) | never-claims-installed cases; **validated against your actual vehicle records** |
| A4 | Knowledge graph (web and phone) | every edge traceable to a stored field; layout determinism; **validated against your actual vehicle records** (see below) |

**Validation against actual vehicle records (issue §8):** the Knowledge Graph and Parts Intelligence ship marked *experimental* and are
checked against real histories, not only made-up ones — a real-shaped test history (several years of records, Carfax-style imports,
itemized and non-itemized costs, installed parts) in the automated tests, and then **your own vehicles' records**, viewed on your own
server or a copy you export, with you confirming that every connection and every part shown is right. Nothing leaves your devices for
this.

## 7. Risks

* **Sparse new data** — parts and itemized-cost views will look thin at first; each view states its coverage.
* **Two implementations** (JS + Kotlin) — kept equal by shared test cases, as with Metrics.
* **Two screens at once** — building web and phone together doubles each phase's UI work; the shared calculation cases keep the numbers
  equal, and each phase is checked on both before release.
* **#17 later** — when its release adds purchase data (a database change), cost per mile "since purchase" and the ownership section join
  Alpha then.

## 8. Decisions needed from the owner

**Answered (Nov 30):** Alpha and the current Metrics tab are **both on**, side by side, so you can switch between them while version 2.0
is built (question 8; no Settings switch needed for now) · validating against your real vehicle data is **approved — that is the goal**
(question 9) · cost per mile is **included**, from the first recorded mileage now and from purchase mileage once #17 exists (question 10).
**Answered (Nov 30, second round):** 1 — **web and phone at the same time** · 2 — **an Alpha tab on each vehicle, next to its Metrics
tab** · 3 — **#17 is not included; it gets its own release** · 4 — **the built-in force-directed graph** (no library) · 5 — **visual brief
approved** for the prototype. 6 — **recurring repair = the same component repaired again within 12 months or 12,000 mi, whichever comes first**
(adjustable in the tab) · 7 — **Interior is its own group on the Metrics tab** (not Engine, not Body; done in release 1.0.68 with a
validated 9th chart colour). **All decisions are made.** Next: the A0 prototype for approval.


1. Web/desktop first, phone later (recommended) — or both at once?
2. Where it lives: a new **Alpha Metrics** tab on each vehicle (recommended), or one garage-wide page across all vehicles, or both?
3. Build #17 (purchase price & ownership cost) as part of this (phase A2), or separately?
4. Knowledge graph: the force-directed look of OpenCTI with a small built-in simulation that settles and stays put (recommended), or the
   `d3-force` library (a first dependency in the web app)?
5. Visual direction (§2): approve the palette, fonts (IBM Plex Sans + Geologica, bundled) and component list as the brief for the
   phase A0 prototype — or tell me what to change (e.g. keep OpenCTI's lowercase headings, a different accent).
6. "Recurring repair" means the same component repaired again within how many miles / months? (e.g. 12,000 mi or 12 months)
7. Should the existing Metrics tab's grouping of *Interior* under *Engine* be fixed? (It changes that tab's numbers, so it needs your OK.)
8. The Alpha tab: on by default with a Settings switch to hide it (recommended), or hidden until you turn it on?
9. Validation on your real data: OK to check the graph and parts views against your own vehicles' records on your server (nothing leaves
   your devices), with you confirming the results?
10. Cost per mile: count from the first recorded mileage (works today), and from purchase mileage once #17 exists (recommended)?

**Answered (Nov 30, phase 2 plan):** wear items for "Lifetime" = battery, brake pads, rotors, tire replacement, wiper blades, serpentine/drive
belt, timing belt, spark plugs, and the air, cabin and fuel filters (kept in `catalog/build_catalog.py` as `WEAR_ITEMS`; the owner can edit it) ·
"on schedule" = within ±10% of the reminder's interval · phase 2 ships as **two releases**: A2a (Maintenance intelligence + Components + Recurring
repairs) then A2b (Timeline) · Timeline lanes are **by system**.

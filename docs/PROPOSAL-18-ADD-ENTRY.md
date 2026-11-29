# Proposal for issue #18 — Add Entry form and data model

**Status: approved and being built.** Owner's decisions (§8): Inspection is its own class; registration / insurance / detailing are
**Ownership expense** (that name); no parking / tolls / storage types (out of scope); scheduled service = Maintenance, recall = Repair;
build the migration system first. **Done:** Phase 0 (migrations), 1 (catalog classes), 2 (data + sync compatibility), 3 (Add Entry form),
4 (Metrics, history, PDF report), 5 (itemized costs), 6 (parts per entry), 7 (review-my-old-entries assistant — a proposal list; see DECISIONS D83).
One change from the plan below: a separate "subtype" column wasn't needed — the existing System -> Type structure (Brakes -> pads / rotors /
calipers / lines; Fluids -> oil / transmission / coolant …) already is that hierarchy, so Phases 1-4 needed no database change.
Everything below was read from the current code (server, web, Android, catalog), not assumed.

## 1. How it works today

**One record type.** Every piece of work is an `entries` row (`server/app/models.py`):
`kind` (`maintenance` | `repair` — nothing else is allowed), `type_key` (one of 80), `custom_type`, `date`, `mileage`,
`description`, `parts_used` (one free-text box), `cost_cents` (one total), `performed_by` (`diy` | `shop`), `shop_name`,
`notes`, `source` (`manual` | `carfax`). Photos and receipts are separate `attachments` linked by `entry_id`.

**The form** (web `entry.js`, phone `EntryScreens.kt`): Kind (2 buttons) → one **Type** picker with all 80 types (filtered only by
car/motorcycle, grouped by a `category` label) → date, mileage, one **Total cost** → description → DIY/shop → "Parts used" text →
notes → photos.

**The 80 types** (`catalog/build_catalog.py`) already carry a `category` (Engine, Brakes, Fluids, Tires & wheels, Electrical, …, plus
**Paperwork**: scheduled_service, inspection, emissions, registration, insurance, recall; **Repairs**: accident_damage, general_repair;
**Body & glass**: detailing, locks_keys; **Other**: custom). There is no sub-type and no link between a type and a kind: you can pick
"Insurance" with Kind = Maintenance, and "Oil change" with Kind = Repair.

**Where `kind` is used:** the API validation (`schemas.py`: `Literal["maintenance","repair"]` — unknown values are rejected),
the vehicle History filter and cost totals (web + phone), the PDF report (`report.py`) and its phone twin (`LocalReport.kt`),
Metrics (counts and cost split by kind), Carfax import (it guesses the kind from words), the seed data, and the sync payload.

**Existing data problem this exposes:** because registration / insurance / detailing can only be saved as "maintenance", they are
currently *counted as maintenance cost* in Metrics and in the report. That is wrong for an ownership-expense view and is the
strongest reason for the "Other expense" class.

**Database:** SQLite through SQLAlchemy `create_all()` only (`server/app/database.py`). There is **no migration system**:
`create_all` never adds a column to a table that already exists, so a new column would be silently missing on every existing
install. The phone's Room database is version 3 with exported schemas (a `DatabaseUpgradeTest` exists).
The API models reject unknown fields (`Strict`), which matters for old/new app combinations (§5).

## 2. Recommended form layout

Keep the simple path as short as today. Everything new is optional and folded away.

1. **What kind of record?** four choices: **Maintenance · Repair · Inspection · Other expense**.
2. **System** (only the systems that make sense for that kind): Engine, Fluids, Brakes, Tires & wheels, Electrical, Suspension & steering,
   Drivetrain, Exhaust, Climate, Body & glass, … (this is the existing `category`).
3. **Type**, then an optional **Subtype** when there is one (Brakes → Pads / Rotors / Calipers / Lines; Fluids → Engine oil /
   Transmission / Differential / Coolant / Brake fluid …).
4. Date, mileage, **Total cost**. A link "Itemize cost" opens Parts / Labor / Other; if you don't use it nothing changes.
5. Description, DIY/shop (+ shop name).
6. **Parts** — "Add a part" rows (name, brand, part number, OEM / aftermarket / unknown, quantity, unit cost, notes). The old
   free-text box stays for anyone who just wants to type.
7. Notes, photos & receipts.

"Other expense" shows only ownership items (registration, insurance, detailing, parking, tolls …) and hides mileage-based fields that
make no sense for them.

## 3. Recommended classification

| Class | Meaning | Examples (from the current 80 types) |
|---|---|---|
| **Maintenance** | routine, scheduled, preventative | oil change, filters, fluids, rotation, belts, wipers, battery service |
| **Repair** | corrective: failure, damage | brake pads/rotors/calipers, water pump, alternator, starter, accident_damage, general_repair, wheel_repair |
| **Inspection** | checks and tests | inspection, emissions, diagnostics, tire_tread_depth, tire_pressure, scheduled_service (dealer multi-point), recall |
| **Other expense** | ownership costs, not work on the car | registration, insurance, detailing, locks_keys, (new) parking/tolls/storage |

Most mechanical types are valid as **both** Maintenance and Repair (a brake-pad job can be either). So the catalog gains, per type,
the list of classes it is valid for (`kinds`) and an optional `parent` for subtypes. Nothing is removed or renamed; every one of
today's 80 keys keeps working with its current meaning.

## 4. Data-model changes (all additive; nothing is dropped)

* `entries.kind` accepts two more values: `inspection`, `expense`. **No column change** — only validation, the UI and the catalog.
* `entries.subtype_key` — nullable text.
* Itemized costs — nullable `parts_cost_cents`, `labor_cost_cents`, `other_cost_cents`; **`cost_cents` stays the total** and is what
  every existing screen, report and Metric keeps using. If someone itemizes, the app fills the total (and says so); a manually typed
  total with no breakdown is always allowed.
* New table **`entry_parts`**: `id`, `entry_id`, `name`, `brand`, `part_number`, `origin` (oem/aftermarket/unknown), `quantity`,
  `unit_cost_cents`, `notes`, optional `part_id` (link to a saved part) + the usual sync fields. It records **what the person says
  was installed** — it is never filled from "compatible" or "recommended" data (the issue's rule), and never auto-created.
* `parts_used` (text) is kept as is, shown as is, and still exported. A part list can later be *offered* as a conversion — never done silently.

## 5. Migration and compatibility risks (and how each is handled)

1. **No migration framework (the big one).** Fix first, as its own phase: a tiny versioned migrator (`PRAGMA user_version` +
   guarded `ALTER TABLE ADD COLUMN`, one numbered step per change, run at start-up, tested against a copy of a real v1.0.x database)
   — or Alembic if you prefer the standard tool (it's on the ideas list). Without this, existing users would crash or lose the feature.
2. **Phone database.** Room 3 → 4 with a real `Migration`, tested by `DatabaseUpgradeTest` (old data in, new schema out, nothing lost).
3. **Old phone ↔ new server (and the reverse).** The API rejects unknown fields and unknown `kind` values. Plan: the server accepts
   old payloads unchanged; new values appear only after both sides are updated; the phone treats an unknown `kind` as "Maintenance"
   for display (never drops the row); sync carries the new fields only for clients that announce support. Release order: server /
   desktop / Docker first, phone in the same release (the phone auto-updates; the in-app updater exists).
4. **History must not change on its own.** No automatic reclassification. Existing insurance/registration rows stay "maintenance"
   until the owner reviews a proposed list (Phase 7) and confirms it one by one or in bulk.
5. **Carfax import** keeps producing maintenance/repair; it gains `inspection` for obvious "inspection / emissions" lines only when
   its wording is unambiguous.
6. **Reports and CSV/PDF** must show the new classes; the phone's `LocalReport.kt` is a port of `report.py` and both change together
   with shared test data.

## 6. Effects on Metrics (and the future Alpha Metrics / Ownership Cost Analysis, #17)

* Today's charts split **Maintenance vs Repair**. With four classes: Maintenance, Repair and Inspection are *service work* and stay
  in the existing charts/filters (the Kind filter gains the new classes); **Other expense** is shown separately and is **not** added
  to "maintenance cost" or "cost per mile of upkeep".
* Because historical insurance/registration are currently counted as maintenance, totals for existing users will **drop** once they
  reclassify. That is correct but must be explained in the app, which is another reason to make reclassification explicit.
* Ownership Cost Analysis (#17): *total recorded ownership expenditure = purchase price + maintenance + repair + inspection +
  other expenses* falls out directly; itemized costs enable parts-vs-labor splits; entries with no breakdown are counted by their
  total and clearly labelled "not itemized" (never treated as zero).
* Nothing in Metrics breaks if the new fields are empty — every new field is optional.

## 7. Phased plan (each phase independently testable and releasable)

| Phase | What | Tests |
|---|---|---|
| 0 | Migration framework (server) + Room migration plumbing | upgrade a real old DB; downgrade-safe |
| 1 | Catalog: per-type `kinds` + `subtype` data, shared test file used by server, web and phone | same-answer tests like the shopping ones |
| 2 | Server + phone data model for new kinds / `subtype_key`; API + sync compatibility | old-client/new-server matrix |
| 3 | Add Entry UI (context-sensitive System → Type → Subtype), web + phone | UI + emulator system test |
| 4 | Metrics, History filters, PDF/CSV for four classes | real-data Metrics cases |
| 5 | Itemized costs | total/itemized consistency |
| 6 | `entry_parts` rows (add/edit/display/sync) | sync + report |
| 7 | "Review my old entries" assistant (propose, never auto-apply) | no silent change |

## 8. Decisions I need from you

1. Is **Inspection** its own class (as in your issue), or should it stay a *type* under Maintenance? (I recommend its own class.)
2. Are registration / insurance / detailing **Other expense** (my recommendation), with new types for parking, tolls, storage?
3. Name for the fourth class: "Other expense" or "Ownership expense"?
4. Do you want the Paperwork items `scheduled_service` and `recall` as Inspection, or left under Maintenance?
5. Priorities: do Phases 0–4 first (classification + form + Metrics) and Phases 5–6 (costs, parts) after, or all together?
6. OK to build Phase 0 (migrations) first, since every later phase depends on it?

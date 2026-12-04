# Proposal for issue #82: manufacturer maintenance schedules

Status: investigation and design only. No app code is written. Waiting for approval of the model and the screens.

## 1. What the sources actually look like

Read on 2026-12-04. Only what was readable is reported.

| Maker | Document | Form | Structure found |
|---|---|---|---|
| Honda | 2023 Accord owner's manual, "To Use Maintenance Minder" (techinfo.honda.com, path `A30A2323IOM`) | Web page (HTML), one page per topic | Not a fixed interval table. The car calculates engine oil life (100% down to 0%) and shows a message: Due Soon at 15 to 6%, Due Now at 5 to 1%, Past Due after 10 miles or km beyond. A code shows what is due: main items A and B, sub items 1, 2, 3, 4, 5, 7 (code 9 on Canadian cars). U.S. and Canadian models have different tables and different units. Footnotes add rules: oil change every year if no message appears within 12 months, brake fluid every 3 years if no message within 36 months, air cleaner every 15,000 miles in dusty conditions, transmission fluid every 25,000 miles in mountain driving. The page shows no revision number or date. |
| Toyota | Warranty and Maintenance Guide per model (for example `T-MMS-23RAV4`) | PDF per model and model year | Exists for every model and year (search results list 2019 to 2026 guides, Lexus too). **Could not be read**: both toyota.com and Toyota's asset host answered HTTP 403 to an automated request. No Toyota interval was read, so none is used anywhere in this proposal. |
| Ford | Owner's manual, "Scheduled Maintenance" | Owner's manual and an owner.ford.com lookup | Ford's support page says there is a Normal Duty schedule and a Special Operating Conditions schedule, and sends owners to the owner's manual for the intervals. The 2023 intervals were not found in a Ford document in this search, so none is used. |

What this tells us:

1. There is no single shape. Honda is condition-based with codes and a separate calculation. Toyota and Ford publish tables with normal and special schedules. A model with "miles or months, whichever comes first" only fits some of it.
2. Some makers block automated downloads. The app cannot promise to fetch every manual by itself. The owner supplies the document (a pasted link, or the PDF), which the app already supports for owner's manuals.
3. The same maintenance work has different names and groupings (Honda "Replace dust and pollen filter" is the app's Cabin air filter).
4. Market splits are real (Honda U.S. and Canada differ).
5. Not everything can become a due date. Honda's oil change depends on the car's own calculation; the app must show "set by the car", not an invented date.

## 2. Model (additive; nothing existing changes)

New tables, server and phone, with a migration and sync like the other tables:

- **schedule_sources**: one row per document. Publisher, document title, document type, URL, the retained copy (an attachment), revision or publication date if shown, date retrieved, market, model-year range, who or what it applies to (make, model, trims, engines, drivetrains, configuration identifiers: each may be "all"), and a status: `extracted`, `reviewed`, `verified`.
- **schedule_items**: one row per line of a schedule. The item name and group exactly as written; the action (replace, inspect, rotate, adjust, service); the rule (see below); normal, severe or both; the page and section; a short verbatim quote; confidence (`stated`, `ambiguous`, `needs review`); its own applicability when narrower than the document; and the owner's mapping (`unmapped`, an app category, a custom name, or `not applicable`).
- **vehicle_schedules**: which source a vehicle follows, which duty (normal or severe) the owner chose, and the configuration details the owner confirmed. Unresolved details stay listed as unresolved.

The rule is stored as data, not code, so one structure covers different makers:

- `every`: N miles and/or M months, first or both (whichever comes first by default), optional start and stop;
- `points`: a list of mileage or time points (a table that lists services at 30,000, 60,000 and so on), with an optional repeat;
- `initial`: a one-time service;
- `code`: a code system (Honda A, B, 1 to 9) with each code's contents;
- `monitor`: the car decides (oil life); no due date is computed;
- `inspect`: check on a condition, with the condition text.

Due dates are shown only for `every`, `points` and `initial` items with a stated confidence. `ambiguous` and `monitor` items show the manual's words and a page reference.

Existing reminders and history are untouched. A reminder gets an optional link to the schedule item it came from; matching an existing reminder or record to an item is a suggestion the owner confirms. No duplicate reminder is created when a link or an owner-confirmed match exists.

## 3. Getting information in (source-grounded)

1. The owner opens a vehicle's Schedule and adds a document: a pasted link, an uploaded PDF or an existing manual in Documents (the same readers as owner's manuals).
2. The server's sandboxed reader returns text with page numbers. Candidate items are proposed with page, quote and confidence. Nothing is saved as a schedule until the owner reviews it.
3. The owner confirms the vehicle details the document needs (trim, engine, market, duty). Anything the VIN does not settle is asked, never guessed.
4. Third-party schedules are not supported. If a secondary source is ever added, it is labelled and kept apart from OEM-verified items.

## 4. Testing against real documents

Fixtures are real documents with a stable reference, not invented intervals. Needed: one real, readable OEM document per case. Available now: the Honda 2023 Accord page above (HTML, readable). Needed from the owner: the Toyota or Lexus guide for the vehicles in the garage, saved by the owner (the site refuses automated download), and any other maker. VINs are never generated; only the owner's real vehicles are used.

## 5. Plan

1. Data model, migration, sync, tests against the Honda page (code, conditions, U.S. and Canada).
2. Review screen and vehicle Schedule screen (phone and web).
3. Table-style documents (Toyota-like) from owner-supplied PDFs.
4. Matching to existing reminders and history; the coverage document.

## 6. Known gaps

- Toyota and Ford intervals were not read; no coverage is claimed for them until documents are supplied and checked.
- Extraction from PDF tables will need manual review; every item stays marked `needs review` until the owner confirms it.
- The Honda calculation (oil life) cannot be reproduced; the app shows the car's own message state only when the owner records it.

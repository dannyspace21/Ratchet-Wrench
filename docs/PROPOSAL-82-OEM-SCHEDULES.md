# Proposal for issue #82: manufacturer maintenance schedules

Status: investigation and design only. No app code is written. Waiting for approval of the model and the screens.
Revision 2 (2026-12-04): re-done against the issue's criteria, using the owner's manuals linked in the issue.
Revision 3 (2026-12-04): adds S7, the Lexus 2022 IS Warranty and Services Guide supplied by the owner.
Revision 4 (2026-12-04): how a document is identified and classified (section 3a); the schedule lives in Specs beside Owner's Manual (phone redesign).

## 1. The documents, as read

Every fact below was read from the document itself (PDF text, or the HTML page) on 2026-12-04. "PDF p." is the page in the PDF file; "printed p." is the number printed on the page. Each source is kept by URL plus a SHA-256 of the file, so a test fixture can be checked against the same bytes.

| # | Document (as titled) | Vehicle / market | Form | Retrieved | Identity |
|---|---|---|---|---|---|
| S1 | Ford "2017 F-150 Owner's Manual", "Edition date: 201607, Second Printing", printed "December 2016", "F-150 (TFC) Canada/United States of America, enUSA" | 2017 F-150, US and Canada, gasoline engines | PDF, 593 pages | 2026-12-04 | sha256 `660c2196…f4dc2f7` |
| S2 | Ford "2017 F-150 Owner's Manual", web edition (bookcode O33840, variant 4241, US). States: "This view of the Owner's Manual contains the very latest information, which may vary slightly from the printed Owner's Manual". No revision date shown (only "Copyright © 2026") | 2017 F-150, US | HTML, one page per topic | 2026-12-04 | URL per page (3 pages) |
| S3 | Honda "2016 Civic 4dr Petrol Owners Manual" (honda.co.uk); page header "17 CIVIC 4D HTR (TR KG KY KY-E) -32TEZ6000" | Civic 4-door petrol, UK-published, several markets | PDF, 745 pages | 2026-12-04 | sha256 `c12dec3f…53218b9` |
| S4 | Lexus owner's manual, code "LC500_LC500h_OM_OM11533U_(U)" | LC 500 and LC 500h (hybrid), U.S. | PDF, 456 pages | 2026-12-04 | sha256 `9a046349…4f12e` |
| S5 | Kia "2014 YD OM2" (kiatechinfo.com) | — | — | 2026-12-04 | **Not readable: the link answers 404 with an empty body.** |
| S6 | Honda "2023 Accord" owner's manual, Maintenance Minder page (from revision 1) | 2023 Accord, U.S. and Canada | HTML | 2026-12-04 | URL |
| S7 | Lexus "2022 IS 300 AWD IS 350 Warranty and Services Guide", code 21-TCS-15650, "Printed 7/21" (assets.sipb.toyota.com, L-MMS-22IS300350) | 2022 IS 300 AWD and IS 350, U.S. | PDF, 82 pages | 2026-12-04 | sha256 `ae91083b…8cfa92` |

### What each one actually says

**S1 Ford, printed 2016 (printed pp. 533–541, PDF pp. 536–544)**
- Oil is decided by the Intelligent Oil-Life Monitor: "This interval may be up to one year or 10000 miles (16000 kilometers)." (printed p. 533). "Make sure you perform the oil change within two weeks or 500 miles (800 kilometers) of the message appearing." "If your information display resets prematurely or becomes inoperative, you should perform the oil change interval at six months or 5000 miles (8000 kilometers) from your last oil change. Never exceed one year or 10000 miles (16000 kilometers)" (printed p. 534).
- A guideline table of when to expect the message: Normal "7500-10000 miles (12000-16000 km)", Severe "5000-7499 miles (8000-11999 km)", Extreme "3000-4999 miles (4800-7999 km)", each with Ford's own description of the use (printed p. 537). "It is a guideline only."
- "At every oil change interval as indicated by the information display": change oil and filter, rotate tires, and nine inspections (printed p. 537–538).
- Other items: cabin air filter every 20000 mi; engine air filter every 30000 mi; coolant "At 100000 miles" with footnote "Initial replacement at six years or 100000 miles (160000 kilometers), then every three years or 50000 miles (80000 kilometers)"; spark plugs every 100000 mi; accessory belts inspected at 100000 mi then "After initial inspection, inspect every other oil change until replaced"; transmission fluid, axle fluids, transfer case fluid and belts every 150000 mi; all "within 3000 miles (4800 kilometers) of the last engine oil and filter change" (printed p. 538).
- Special Operating Conditions (printed pp. 539–540): towing, extensive idling or low-speed driving, dusty or sandy, off-road, exclusive E85. Applies only "If you operate your vehicle primarily in any of the following conditions … If you operate your vehicle occasionally under any of these conditions, it is not necessary". Example rules worked out in the manual itself (the 28,751 mi and 30,000 mi examples).
- Exceptions (printed p. 541): axle fluid "not required unless a leak is suspected or the assembly has been submerged in water"; rear axle every 30000 mi under long hot towing "if the rear axle is filled with non-synthetic fluid"; a California fuel filter note; hot-climate regions (Middle East, North Africa, Sub-Saharan Africa) oil every 3,000 mi, or 1,800 mi without API SM or SN oil.

**S2 Ford web edition (same vehicle)**
- Same structure, but it differs from S1: the Severe band reads "5,000–7,500 mi (8,000–12,000 km)" and Extreme "3,000–5,000 mi (5,000–8,000 km)"; it adds diesel items ("Fuel and water separator. Drain if necessary", "Refill the diesel exhaust fluid tank", "Inspect the air filter restriction gauge", "Replace the engine-mounted and frame-mounted fuel filters" every 30,000 mi); the general page adds "hybrid vehicles may exceed" the 10,000 mi limit.
- Special conditions mark each line "(Gasoline Engine)" or "(Diesel Engine)", and the diesel table uses **engine hours**: for example fuel filters "30,000 mi (48,000 km), six months or 600 engine hours"; coolant "60,000 mi (96,000 km) or 2400 engine hours, flush and fill every 45,000 mi (72,000 km) or 1800 engine hours thereafter".
- Shown "vFilteringEnabled=False": the page is not filtered to one truck's engine.

**S3 Honda Civic 4-door petrol (UK-published)**
- European cars: "If your vehicle comes with the service book, the maintenance schedule for your vehicle is available in the book. For vehicles without the service book, refer to the following maintenance schedule." (printed p. 610). The tables that follow are headed "GCC country models" (printed p. 611) and "Except European and GCC country models" (printed p. 613). **There is no table for European cars in this manual.**
- Service Reminder System, "Not available on all models": it counts **days**, not miles. "SERVICE DUE SOON: One or more of the service items are required in less than 30 days", "SERVICE DUE NOW … less than 10 days", "SERVICE OVER DUE" (printed p. 603). "The remaining days are estimated based on your driving conditions." Codes are explained only "in the service book that came with your vehicle" (printed p. 604). "This system is not available in some countries" (printed p. 604).
- Tables are in km and months, "whichever comes first", with columns at 20,000 km steps to 200,000 km and 12-month steps to 120 months. Some lines are intervals ("Replace engine oil … Normal Every 10,000 km or 1 year / Severe Every 5,000 km or 6 months"), some are dots in columns ("Replace fuel filter • •", "Inspect drive belts • • • • •"), and one line splits by engine: "Turbo: When indicator comes on or 1 year" (printed p. 613).
- Coolant: "At 200,000 km or 10 years, thereafter every 100,000 km or 5 years". Brake fluid: "Every 3 years". Valve clearance: "Every 120,000 km", footnote "Sensory Method. Adjust the valves during service 120,000 km if they are noisy".
- Severe conditions with letter codes A–E, and which items they apply to: "Engine oil and filter A, B, C, D and E; Transmission fluid B, D" (printed p. 615).
- Footnote: "Only severe schedule is required in some countries: refer to local warranty booklet."

**S4 Lexus LC 500 / LC 500h**
- The owner's manual has no interval table: "For details about maintenance items and schedules, refer to the 'Warranty and Service Guide', 'Owner's Manual Supplement' or 'Scheduled Maintenance'." (PDF p. 293).
- "Maintenance Required Soon … The message is shown approximately 4500 miles (7200 km) after the message has been reset." (PDF p. 357). "Oil Maintenance Required Soon" only on the LC500h (PDF p. 357).
- Break-in: "For the first 621 miles (1000 km): Do not drive at extremely high speeds…" and "For the first 186 miles (300 km): Avoid sudden stops." (PDF p. 139). Hybrid only: "Maintenance Required for Traction battery Cooling Parts" (PDF p. 357).

**S7 Lexus 2022 IS Warranty and Services Guide (printed page numbers)**
- Base rule: "Your vehicle requires maintenance every six months or 5,000 miles, whichever comes first." (p. 1). "Lexus recommends obtaining scheduled maintenance for your vehicle every six months or 5,000 miles, whichever occurs first", with the manual's own two examples (less than 5,000 mi at six months; 5,000 mi in less than six months) (p. 44).
- Special operating conditions (p. 44): dirt or dusty roads; "Repeated trips of less than five miles in temperatures below 32° F or 0° C"; extensive idling or low-speed driving "such as police, taxi or door-to-door delivery use"; towing ("Not all vehicles are designed for towing"). "If you drive primarily under any of the conditions noted, you should replace the engine oil and oil filter every six months or 5,000 miles — even when the oil maintenance reminder does not appear." "If you drive only occasionally … it is not necessary" (p. 45).
- Structure is a **chart per point**, every 6 months / 5,000 mi up to "180 Months or 150,000 Miles" (pp. 46–66), each a checklist with a date and mileage line. The 6 mo / 5,000 mi and 12 mo / 10,000 mi services are complimentary at a dealer (p. 48 footnotes).
- Oil: "Replace engine oil with 0W-20 oil; replace oil filter" appears on the 10,000 mi charts. The 5,000 mi charts make it conditional: "If 0W-20 oil was not used at last oil change, or if you drive primarily under [special conditions]". Explanation: "If SAE 0W-20 is not available, SAE 5W-20 may be used; however, it must be replaced with SAE 0W-20 at the next oil change" (p. 70).
- Dusty-roads extra items are listed per chart and differ between charts (e.g. p. 48: inspect axle shaft boots, ball joints, engine air filter, steering linkage; tighten nuts and bolts on chassis).
- 30,000 mi / 36 mo (p. 51): replace cabin air filter, brake fluid, engine air filter, Smart Key battery (Smart Key battery also at 15,000 mi), plus an inspection list.
- 60,000 mi / 72 mo (p. 55): "Replace spark plugs" with footnote 1 "Required under the terms of the Emission Control Warranty"; again at 120,000 mi.
- Coolant: "Replace engine coolant (see page 69)" at 100,000 mi / 120 mo (p. 60) and 150,000 mi / 180 mo (p. 66); "Inspect engine coolant" on other charts. Explanation: "Initial replacement is at 120 months/100,000 miles. Replace every 60 months/50,000 miles thereafter." (p. 69).
- Applicability inside one chart: "Rotate tires (Applies to models with same size front and rear tires and wheels.)" (equipment); "Add EFI fuel tank additive (Hawaii and Puerto Rico only)" (region); "Front differential oil (AWD)", "Transfer case … (AWD)" (drivetrain).
- This is the kind of document S4 points to ("Warranty and Service Guide"). It is for the IS, not the LC, so S4 stays `see_other` until the LC guide is added.

### What the documents tell us

1. **Four different schedule structures** were read, not one: (a) a monitor decides with a time/distance cap and fixed items keyed to it (Ford, Honda turbo); (b) fixed intervals and dotted columns (Honda non-turbo); (c) a code system with a separate calculation (Honda Accord Maintenance Minder; Honda UK day counter); (d) a manual that only points to another document (Lexus LC); (e) a separate guide with one checklist per 5,000 mi / 6 month point (Lexus IS).
2. **Three measures, not two:** distance, time, and **engine hours** (Ford diesel). "Whichever comes first" can join any two or three.
3. **Severity is maker-defined:** Ford has Normal / Severe / Extreme bands (guideline only) and a separate list of special conditions that apply only when "primarily" driven that way; Honda has severe codes A–E mapped to particular items.
4. **Applicability below the model:** engine (turbo / non-turbo, gasoline / diesel), drivetrain (4WD lines), fuel (flex fuel E85), equipment ("if equipped with dipstick", "(If equipped)"), fluid fill ("if the rear axle is filled with non-synthetic fluid"), region ("GCC", "Except European and GCC", California, hot-climate regions, "Hawaii and Puerto Rico only"), wheel and tire setup ("same size front and rear tires and wheels").
5. **Revisions differ:** the Ford printed 2016 edition and the current web edition give different numbers for the same truck. Both must be kept as separate sources with their own dates.
6. **Some documents cannot be used alone:** European Honda and Lexus point to a service book or guide we do not have. The app must say so, not fill the gap.
7. **Not every line is machine-readable:** dotted columns lose their positions in text extraction. Those lines must stay "Needs review" until a person checks them against the page.

## 2. Model (additive; nothing existing changes)

New tables on the server and phone, with a migration and sync like the others.

**schedule_sources** (one per document edition): publisher, title as printed, edition or revision text as printed, publication date if printed, document type (owner's manual, maintenance guide, web edition), market text as printed, URL, retained copy (an attachment) and its SHA-256, date retrieved, status (`extracted`, `reviewed`, `verified`), the schedule state (`included`, `points_elsewhere`, `partial`, `none_found`; section 3a) with the page and sentence that decided it, the models, years and market printed on it, and a `points_to` note naming the other document in the manual's words (Lexus LC, European Honda).

**schedule_sections** (a table or block inside a source): heading as printed, page or section reference, and applicability: market/region, model years, engine, fuel, drivetrain, transmission, equipment, as free conditions each holding the printed words ("Except European and GCC country models", "Turbo", "Four-wheel drive vehicles").

**schedule_items** (one per line): the operation exactly as written ("Replace dust and pollen filter"), the action (replace, inspect, rotate, drain, refill, check), the rule, the duty it belongs to (maker's own labels: "Normal", "Severe", "Extreme", "Special Operating Conditions: Towing", Honda code "A–E"), its own narrower applicability, footnotes and exceptions as text, page reference, a short verbatim quote, confidence (`stated`, `ambiguous`, `needs review`), and the owner's mapping (unmapped, an app service, a custom name, or not applicable).

**Rule types** (stored as data; one schema for every maker):
- `every`: any of N distance, M months, H engine hours; joined by "whichever comes first"; optional first occurrence that differs (`first`: "at 6 years or 100,000 mi, then every 3 years or 50,000 mi"); optional start/stop.
- `points`: listed points (a dotted column) with an optional repeat. Imported as `needs review` until someone checks the dot positions on the page.
- `with`: tied to another event ("At every oil change interval as indicated by the information display", "within 3000 miles of the last engine oil and filter change", "inspect every other oil change until replaced").
- `monitor`: the car decides (oil life, Honda days counter, Lexus message), with any printed cap ("Never exceed one year or 10000 miles") and grace ("within two weeks or 500 miles").
- `condition`: only when something holds ("if a leak is suspected", "if they are noisy", "if the rear axle is filled with non-synthetic fluid").
- `periodic_check`: owner checks ("Check every month", "Check every six months").
- `see_other`: the document defers to another one; nothing is computed.

A due date or mileage is shown only for `every`, a reviewed `points`, and `with` items whose anchor is known. Everything else shows the manual's words and page, and its status.

**vehicle_schedules**: which source and section a vehicle follows; the duty the owner chose (and the special conditions that apply "primarily"); the configuration answers the owner confirmed (engine, drivetrain, fuel, market, equipment); and the questions still open.

Existing reminders and history do not change. A reminder can be linked to a schedule item; a history record can be marked as satisfying one. Matching is suggested and the owner confirms. When a link exists, no second reminder is made.

## 3. Getting information in (source-grounded)

1. The owner adds a document to a vehicle's Schedule: a link, a PDF, or a manual already in Documents. The server keeps the file and its SHA-256.
2. The server's reader finds the maintenance pages and proposes sections and items with page, quote and confidence. Dotted tables, footnotes that change a rule, and anything the reader cannot tie to a line are marked `needs review`.
3. The owner reviews every proposed item against the page shown beside it. Nothing becomes part of the schedule without that.
4. The owner answers the configuration questions the chosen sections need. What the VIN decodes is offered as a suggestion; the owner confirms it.
5. No third-party schedules. If a manual points to another document (Lexus, European Honda), the app says which one is needed and computes nothing until it is added.

## 3a. Identifying a document and whether it holds the schedule

Some makers print the schedule in the owner's manual (Ford, Honda outside Europe); others keep it in a separate guide (Lexus, European Honda). The app must tell these apart for every document and say so.

**Document type**, read from the cover and title page, kept as printed: "Owner's Manual", "Warranty and Services Guide", "Service Book", "Supplement", "Scheduled Maintenance". Model years, models and market printed on it are kept too (S7: "2022 IS 300 AWD IS 350 Warranty and Services Guide", U.S.).

**Schedule state**, one per document (and per market section where a document splits by market):

| State | Recognised by | Real example |
|---|---|---|
| `included` | Interval tables or charts with distance or time ("Every 20000 miles", "6 Months or 5,000 Miles") | S1 printed pp. 533–541; S7 pp. 44–66 |
| `points_elsewhere` | A reference to another document ("refer to the 'Warranty and Service Guide'", "available in the book") and no interval table | S4 PDF p. 293 |
| `partial` | Tables for some markets or models and a reference elsewhere for others | S3: GCC and "Except European and GCC" tables; European cars to the service book (printed p. 610) |
| `none_found` | Neither | Shown as such; nothing is guessed |

Each state is stored with the page and the sentence that decided it, and the owner confirms it. The named document is stored in the manual's own words.

**Guide needed.** When the vehicle's documents are `points_elsewhere` (or `partial` for the vehicle's market), the Service Schedule button in Specs shows "Guide needed" and the schedule names the document with an Add Guide action (link or PDF). Rules the manual itself gives (S4: the message about 4,500 mi after reset) are kept and shown.

**Fit check.** A new document is compared with the vehicle's year, model, market and confirmed configuration. A mismatch is shown with both sides ("This guide is for the 2022 IS 300 AWD / IS 350, not the LC 500") and the document is not used for that vehicle. A model list that covers the vehicle is accepted; one that is silent on a field is marked for the owner to confirm.

**Several documents for one vehicle.** Every item keeps its document and page ("Owner's Manual p. 538", "Warranty and Services Guide p. 51"). If two documents give the same item different rules, both are shown and the owner chooses; they are never merged.

Tests: S1 → `included`; S2 → `included`; S3 → `partial` (European market → guide needed); S4 → `points_elsewhere`; S7 → `included`; S7 added to an LC → fit-check mismatch; S7 added to a 2022 IS 350 → accepted.

## 4. Test matrix (real documents only)

| Case | Source | What it tests |
|---|---|---|
| Ford monitor + cap + grace | S1 printed p. 533–534 | `monitor` with cap 1 yr / 10,000 mi and 2 weeks / 500 mi grace; fallback 6 months / 5,000 mi when the monitor fails |
| Ford items tied to oil changes | S1 printed p. 537–538 | `with` rules; "within 3000 miles of the last oil change"; every-other-oil-change belt inspection |
| Ford coolant first then repeat | S1 printed p. 538 footnote 2 | `every` with a different first occurrence (time or distance) |
| Ford special conditions | S1 printed p. 539–540 | duty sections that apply only when "primarily"; the manual's own worked examples (28,751 mi; reset at 25,000 mi) as test cases |
| Ford exceptions | S1 printed p. 541 | `condition` rules; region-only rules (hot climate, California) not applied to a U.S. truck elsewhere |
| Ford revision change | S1 vs S2 | the same item with different numbers in two editions; both kept, each traced |
| Ford diesel engine hours | S2 special conditions | `every` with distance, months and engine hours; lines marked "(Diesel Engine)" not shown for a gasoline truck |
| Honda market split | S3 printed p. 610–615 | European → "see the service book" (`see_other`); GCC and "Except European and GCC" tables differ |
| Honda engine split | S3 printed p. 613 | Turbo uses the indicator, non-turbo uses fixed km/months |
| Honda dotted columns | S3 printed p. 611–614 | `points` imported as `needs review` |
| Honda severe codes | S3 printed p. 615 | severe conditions A–E mapped to items |
| Honda day-based reminder | S3 printed p. 603 | `monitor` measured in days |
| Lexus manual defers | S4 PDF p. 293, 357 | `see_other`; the 4,500 mi message; hybrid-only items |
| Lexus chart per point | S7 pp. 46–66 | `points` every 5,000 mi / 6 months to 150,000 mi / 180 months; each chart's items imported and checked against its page |
| Lexus first then repeat | S7 p. 60, 66, 69 | coolant at 120 months / 100,000 mi, then every 60 months / 50,000 mi; the charts and the explanation page must agree |
| Lexus oil condition | S7 p. 48, 70 | `condition` on the 5,000 mi oil change: only if 0W-20 was not used last time, or under special conditions "primarily" |
| Lexus special conditions | S7 pp. 44–45 | four conditions; dusty-roads extra items that differ per chart; "occasionally" means no extra items |
| Lexus applicability | S7 charts | tire rotation only with same-size tires; EFI additive only Hawaii and Puerto Rico; AWD-only inspections hidden on a RWD IS 350 |
| Lexus footnotes | S7 p. 55 | "Required under the terms of the Emission Control Warranty" kept with the spark plug item |
| Honda Accord codes | S6 | `monitor` with code system (A, B, 1–7), U.S. vs Canada |

Each fixture keeps the URL, the SHA-256, the page, and the quote, so anyone can check the result against the same document.

Regression: the existing vehicles, reminders and history in the test databases are loaded before and after, and must be unchanged.

## 5. Still needed from the owner

- A working Kia link: the one in the issue answers 404 (empty). Any Kia maintenance chapter would add the classic inspect/replace (I/R) grid.
- The Lexus "Warranty and Service Guide" for the LC, if S4 should have intervals too. S7 covers the 2022 IS.
- A European Honda service book, if European coverage matters.
- Real VINs for the vehicles in the garage, to test configuration matching. No VIN is generated.

## 6. Coverage in 2.1.0 (the first build)

Read and tested against the real documents above (`server/tests/real_schedule_excerpts.json`):

- Lexus Warranty and Services Guide charts (2022 IS, S7): 39 items, including first-then intervals (coolant), the special oil item with its 0W-20 note, footnotes (spark plugs) and dusty-roads lines.
- Ford owner's manual (2017 F-150): 54 items. Normal schedule, "At every oil change" (with the oil change), the Intelligent Oil-Life Monitor (set by the car, with its cap), the monthly checks, and the special operating conditions (towing, idling, dusty, off-road, E85). Table rows whose interval pairing isn't certain are marked "review".
- Honda owner's manual outside Europe (Honda UK Civic 2016): partial, with its market tables (GCC and other markets) and normal/severe lines. Dotted columns are read as "see the manual" and marked "review"; the "Visually inspect the following items" page is not read yet.
- Lexus owner's manual that points to a separate guide (LC 500 / LC 500h, S4): "Points to Guide", with the sentence and page, and the maintenance message as the only item until the guide is added.

Known limits:
- Reading a document is done by the computer (server or desktop app). The phone shows, checks and syncs the schedule offline, but cannot read a new document in phone-only mode.
- Not supported: third-party schedules, scanned pages without text, European Honda service books, the Kia I/R grid (no working document yet).

## 7. Plan

1. Data model, migration, sync; fixtures and tests from the matrix above.
2. Review screen and vehicle Schedule screen (phone and web), per the approved mock-up.
3. Reader for owner-supplied PDFs, starting with the Ford, Honda and Lexus guide layouts above.
4. Linking to existing reminders and history; coverage document.

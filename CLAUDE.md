# CLAUDE.md — how to work on Ratchet Wrench

This file is the working agreement between Daniel and Claude. Read it first, then work from it. It exists to keep sessions short and token use low.

## What the app is
Ratchet Wrench tracks vehicles: service history, specs, reminders, recalls, schedules and costs. It runs as a desktop/web app (`server/`, `web/`, `desktop/`) and an Android app (`android/`). It is Daniel's business tool and his basis for sales, so **quality and user experience come first**.

## Working rules
- **Be efficient.** Make the change, test it, deploy it. Don't narrate options you won't pursue. Don't re-read files you already have in context.
- **Finish the task in one turn.** Don't stop to ask permission for work the request already covers. Ask only when the answer changes what gets built, or when an action is hard to reverse.
- **Ask when a decision is his.** Example: a conflict between two sources of data. Put the question in one message with the options listed.
- **Say what you verified.** Report test results with numbers. If something could not be run (for example on a real phone), say so plainly. Never claim a fix works on a device it hasn't run on.
- **Be direct when something is wrong.** If a previous claim was wrong, say so first, then fix it.
- **Don't claim success you haven't confirmed.** Check the release and the branch before saying it is deployed.

## Quality bar (non-negotiable)
- **Money:** every cost field shows the `$` sign, commas as you type (`21,500`), and cents when you leave the box (`21,500.00`). Apply this to every new cost field on the phone *and* the web.
- **Transitions:** screens and in-screen pages move the same way: forward slides in from the right, back slides out. Use `ui/Motion.kt` (Android) and the shared styles (web). No hard cuts.
- **Camera:** let the user pick any lens the phone exposes, with zoom stops. Never fix the camera to the default lens.
- **Scanning:** the VIN scanner must read printed text as well as barcodes, and show what it is reading.
- **Offline:** the phone works without the computer, and syncs when they are connected. Nothing on the phone may require the server to read, add or move a document.
- **Never freeze the screen:** long work (reading a manual, hashing a file) runs in the background, can be cancelled, and reports errors as messages. An error must never close the app.
- **Working animation:** for long work, use the wrench-tightening-a-bolt loader (`ui/WrenchLoader.kt`, `web/js/wrench-loader.js`, `brand/wrench-loader.svg`). Show it only while the work runs.

## Platform gotchas (already burned us)
- **Android regex:** never write `(?U)` or `Pattern.UNICODE_CHARACTER_CLASS`. Use `uRegex()` (`domain/UnicodeRegex.kt`). Desktop unit tests accept these flags and Android does not, so unit tests cannot catch it. `AndroidRegexTest` guards the source.
- **Android PDF text:** Android's own reader only works on Android 15 (SDK 35) and newer; older phones get a link or pasted text, and the app must say so. Carfax uses PdfBox instead (`data/PdfLayoutReader.kt`), which works on every version.
- **Locale:** never format amounts with the device locale (`"%.2f"` can write `12,50`). Use `moneyInputText()`.

## Testing
Run what applies before you commit. Report the counts.
- Server: `cd server && python -m pytest -q` (Windows CI runs this too).
- Web unit: `node --test web/tests/*.test.mjs relay/worker.test.mjs` (the second is the bug-report relay).
- Web browser checks: `tools/ui_test.cjs` against a locally running app (see `.github/workflows/system-test.yml`). Known pre-existing failure: the Recalls "Check for New" check (Loading… stuck); it fails on `main` too.
- Android unit: `cd android && ./gradlew -I /tmp/s/mirror.gradle --offline :app:testDirectDebugUnitTest` (the mirror file lets Gradle run offline here; recreate it if `/tmp` was cleared).
- Shared JVM logic: `tools/kotlin_logic_tests.sh`.
- Any rule with a shared case file (`catalog/*.json`) must pass on **both** web and phone. Add the case to the shared file, not just one platform.

## Deploying
- Work on the designated dev branch `claude/ratchet-wrench-tracker-q1olt9`, commit, and push it.
- **Deploy = fast-forward `main` to the dev branch and push `main`.** There are two release pipelines (D168), each started by a push to `main` that touches its files:
  - **Phone** (`.github/workflows/android.yml`, files under `android/`, `catalog/`, `icons/`, `brand/`): publishes the APK as a GitHub Release, version `2.5.N` (`.github/version-base` holds the series and the run that was `.0`; see D122, D142, D143, D146). Needs release notes (below).
  - **Docker** (`.github/workflows/docker.yml`, files under `server/`, `web/`, `catalog/`, `icons/`, `brand/`): publishes the image for amd64 and arm64 as `2.5.N` and `latest`, no GitHub Release (phones read the newest release). Its own counter: `.github/docker-version-base` (series and base; N = run number - base).
  - **Release only the pipeline the problem is in** (Daniel). A Docker/server problem gets a Docker-only release: don't touch `android/` for it, not even for a helpful extra. Change the phone only when the fix can't work without it, and say why before doing it.
  - Windows desktop releases are **paused** (Daniel, D168): the `desktop` job is `if: false`.
  - A change to only the workflow files, docs or `CLAUDE.md` can go to `main` with `[skip ci]` in the commit message so nothing is released.
- **Test build without releasing:** start a release workflow by hand on the dev branch (`gh api -X POST repos/dannyspace21/ratchet-wrench/actions/workflows/android.yml/dispatches -f ref=<branch>`, or `docker.yml`). Off `main` it builds and tests everything and publishes nothing. Use it when this machine can't build the phone app (Google's Android downloads are blocked here). Each run uses a run number, so set `.github/version-base` (or `.github/docker-version-base`) right before the real release.
- Before a phone release: add release notes at the **top** of `android/app/src/main/assets/release_notes.json` for the exact version, then run `python3 android/release_notes.py check <version>`. CI refuses to publish without it. Keep them high level: one or two plain sentences for each change, manufacturers named when a change covers specific ones, no testing details (Daniel, D188).
- Record each user-visible decision in `DECISIONS.md` (next number after the last one).
- After the release run finishes, verify it succeeded and that `main` and the dev branch point at the same commit (`git ls-remote origin main claude/ratchet-wrench-tracker-q1olt9`).
- Pushing to `main` is approved for deploys Daniel asks for. Don't push to `main` for anything else.

## Issues (GitHub)
- Use `gh api` (REST). `gh pr` / `gh issue` / GraphQL are refused here.
- Bugs and features: one issue each. Give the severity and steps to reproduce for bugs, and acceptance criteria for features.
- **Don't close an issue on your own.** Close it only after Daniel confirms, and comment "Done and deployed in release X." with the footer.
- Don't create a PR unless Daniel asks.

## Commits
- Write the subject as the user-visible change. Put the issue number and release in it when there is one.
- Use the attribution lines from the session's system reminder (Co-Authored-By and Claude-Session).

## Communication
- Keep replies short. Lead with what changed, what was verified, and what is still open.
- Use plain language. Avoid jargon when a plain word works.
- When something was missed or wrong, say so directly, then fix it.
- Don't add long status summaries mid-work. Report at the end.

## Open items to remember
- Issue #86 (report choices) is complete: all four stages released (last in 2.1.10) and closed.
- Issue #99 (2.3.0), #100–#114 (2.4.0) and #115–#119 (2.5.0) are closed (Daniel asked, 2026-12-13).
- The Honda manual link from #115 couldn't be reached from the build machine; confirm it on Daniel's setup.
- 2.5.1 (D147): documents have no size, page or time limit anywhere, and link downloads resume after a stall. Don't add limits back to document intake.
- 2.5.2 (D148): the schedule grid's columns follow the book and carry on past its last page; warranty bars are red when ended, orange when near; the phone opens the manual in its PDF app.
- 2.5.3 (D149): Carfax dealer report (format 3); Brake inspection item; a "N mile service" record is filled in History from the service schedule (`service_fill.py`); schedule lines read "Every X mi or N months"; documents are named for where they were added.
- 2.5.4 (D150): Carfax is read and saved on the phone with no computer (PdfBox; `CarfaxReader.kt` copies `carfax.py`: change both and rebuild `catalog/carfax_reads.json`). No "service is coming up" card on the Service Schedule; its reminders are still added by themselves. Don't add it back.
- 2.5.5 (D151): bug reports and suggestions go through the Cloudflare relay (`relay/worker.js`, pasted into Cloudflare by hand); no GitHub key in any app. Revoke the old token and delete the `RW_ISSUE_TOKEN` secret once 2.5.5 is out. The self-updater comes out last, before Play (Daniel).
- 2.5.6 (D152): Docker has Settings → Updates → "Check for updates". The `ratchet-wrench-updater` container (`server/app/updater.py`) holds the Docker socket and replaces the app container; the app never gets the socket. Keep the Android self-updater until Daniel says to remove it from the Play build (last step).
- 2.5.7 (D153): photos and Carfax reports open from Documents (FileProvider paths `photos/`, `carfax/`); job photos are named "Job Date Mileage unit"; Door sticker is on Edit vehicle under the VIN, not in More (phone only; web still has it in More).
- 2.5.9 (D158): Settings > Your data has Back up and Restore (one `.rwbackup` file with the whole database, every saved file and the settings; `data/Backup.kt`, `BackupTest`), and Danger zone > Erase everything with the breaker-bar confirm. No CSV on the phone (Daniel). The Play build (D155-D157) ships in the same code; Pro gating is not built yet.
- 2.5.10 (D159): the shop rate is written to disk at once and all settings are flushed before an in-app update installs; Door sticker works on Add vehicle before anything is typed (`sticker/new`). Confirm with Daniel after the next update that the rate stayed.
- 2.5.11 (D160): walkthrough words carry Pro marks (`{PRO}`, `{FREE}`, `[[...]]`), shown only in the Play build without Pro; Pro page in the tour and route `pro`. Unlock Pro waits for Play Billing (next step); then set `SecureStore.proUnlocked`.
- 2.5.12 (D161): a new install shows a one-time "in active development" note at the top of the Garage after the walkthrough (`SecureStore.devNotePending`); Sounds Good or Open Settings closes it for good; no title, Daniel's wording (2.5.13). Updating phones don't see it.
- 2.5.14 (D162, D163): proprietary license (all rights reserved, DSM Labs); About ends with "© 2026 DSM Labs. All rights reserved." on phone and web; no "open source" on the phone.
- 2.5.16 (D167): the Docker image is published for amd64 and arm64 (native ARM runner, joined by the `docker-manifest` job). Keep both when changing the docker job.
- 2.5.17 (D169-D173): phone sync sends everything at sign-in; QR sign-in fixed; Settings > Connected devices (web); lower Docker memory; phone release jobs run side by side.
- 2.5.18 (D174, D175): a connected phone sends everything once after updating (`full_send_v1`); Disconnect is a filled button; phone Gradle steps retry once on a refused download.
- 2.5.19 phone / 2.5.20 Docker (D176, D178): the server logs each sync ("Sync from ...: received / refused"); the phone keeps refused records queued and says why; a vehicle's photo link is accepted before the photo arrives (a new server refused every car with a photo); the phone sends everything once more (`full_send_v2`).
- Docker 2.5.21 (D177): Settings > Your data on the web (admins only) has Back up and Restore of the whole server (`server/app/backup.py`, `routers/backup.py`, `web/js/views/your-data.js`). A phone `.rwbackup` is refused there. The data from before a restore stays in `before-restore/` in the data folder (one copy).
- Docker 2.5.22/2.5.23 (D179, D180): filled red buttons (confirm boxes) use `--on-brand` words; an open web page reloads itself onto a new version (`X-RW-Web` header vs its `/w/<tag>/`).
- D181 (Docker 2.5.24, no phone change): password reset: admin in Settings > Account > Users; own admin password with `python -m app.reset_password <username>` in the container; "Forgot password?" on web sign-in.
- 2.5.20 phone / Docker 2.5.25 (D182): Find Products stores by vehicle (`kinds` in the catalog) with logos; no Rocky Mountain ATV/MC (Daniel). NAPA's link needs `&referer=v2`.
- 2.5.21 phone / Docker 2.5.26 (D183): motorcycle manuals have their own reader (`server/app/bike_specs.py` = `BikeSpecs.kt`; change both, rebuild `catalog/manual_tests.json`). No KTM or Harley-Davidson manual has been read yet; ask Daniel for the PDF. Motorcycle maintenance schedules are read since D187.
- 2.5.21 phone / Docker 2.5.26 (D184): cars have their own manual reader (`server/app/car_specs.py` = `CarSpecs.kt`; change both, rebuild `catalog/manual_tests.json`). The owner's model and engine (`vehicle` words) decide which values come first. `schedules.py` = `ScheduleReader.kt` and `warranty.py` = `Warranty.kt` changed with it.
- 2.5.22 phone (D185, D186): Google Play build without Pro locks a second vehicle, manual/schedule reading, Generate Report, Sauron, Documents, record photos and the advanced Metrics (`domain/ProLocks.kt`, `ProGate`, `ProLockedCard`; `ProLocksTest`). Pulse is "coming soon" in the Play build for everyone (`Pro.pulseSoon`); the direct build keeps Pulse for Daniel's testing.
- D187 (2.5.23 phone / Docker 2.5.27): motorcycle maintenance tables are read by layout (`server/app/bike_schedule.py` = `BikeSchedule.kt`; change both, rebuild `catalog/bike_schedule_reads.json` with `tools/make_bike_schedule_tests.py`, run from `server/`). Never add a maker's name to it. Every import also looks for specs, maintenance and warranty ("Also in this document"); don't drop one of them.
- D188 (2.5.24 phone / Docker 2.5.28): shorter Settings wording ("Backup and restore", was "Your data"); leftovers of a deleted vehicle are removed and never sent (`removeLeftovers`; add new vehicle tables to `VEHICLE_TABLES`); every screen in `Navigation.kt` uses `page(nav, ...)` so Android's Back slides like the arrow; no PRO/FREE marks in the walkthrough words.
- D189 (2.5.25 phone / Docker 2.5.29): Pulse readings are one list, `Pids` (Obd.kt) = `PIDS` (web/js/pulse.js) = `pids` in `catalog/pulse_tests.json`; change all three. Manufacturer sensors for every make come from OBDb through `tools/make_obd_makers.py` (never edit `obd/*.tsv` by hand; CC BY-SA 4.0, credited in README and LICENSE; no About screen change until Daniel asks). They may only read (services 21 and 22), are looked for only while the car stands still, and an unconfirmed one never moves the mileage or raises a warning. Frodo is Sauron's test area for Pulse data on the phone: put anything new that uses Pulse data there only, until Daniel moves it to Sauron.
- D190 (same release): readings are tied to parts by `HealthSigns.kt` = `web/js/health.js` (cases in `catalog/health_tests.json`) and Frodo's graph by `FrodoGraph.kt` = `web/js/frodo-graph.js`; change each pair together. Raw readings never go in the graph.
- D191 (same release): Pulse pages, trips, Clear Codes and widgets. `Trips.kt` = `web/js/trips.js` (cases in `catalog/trip_tests.json`): change both. Pulse's service, permissions and widgets go in `android/app/src/direct/AndroidManifest.xml` only, never the Play build. By-hand test builds keep the Pulse test pictures (`pulse-shots`).
- D192 (same release): the computer's Pulse tab (`web/js/views/pulse-dash.js`) is built from Metrics' parts; Pulse data is in Sauron there, with no Frodo on the web. Nothing from Pulse goes in Metrics, on either side (Daniel).
- D193 (2.5.26 phone / Docker 2.5.30): models are built in (`catalog/vehicle_models.json` and the phone's copy, made by `tools/make_vehicle_models.py` in GitHub, never by hand); the rule is `VehicleModels.kt` = `built_in_models` (`server/app/catalog.py`), cases in `catalog/vehicle_models_tests.json`. Run the tool again after adding a make. No trim list (Daniel).
- D194 (same release): no Pulse, Clear Codes or Frodo on motorcycles, phone and web (Daniel).
- D196 (2.5.28 phone): Pulse reconnects by itself inside `Pulse.connect` (not in the service); one quiet round is never "ignition off". `StreamLink.kt` lines answers up again after a late one. After a drop in a drive: no looking for new sensors, no special addresses. `SecureStore.logObd` keeps the connection log (adapter screen, bug reports): ask Daniel for it before guessing at another drop. Never log the VIN.
- D197 (2.5.29 phone): the mileage follows the car's own count first; `SpeedMiles` (LiveMileage.kt) works it out from the speed when that count is missing or hasn't moved for 5 km. A failed mileage save never ends the connection. How it is followed is in the connection log.
- D198 (2.5.30 phone): Connection details page (`ConnectionDetails.kt`, route `obd-connection`) with one copy button; `MeteredLink` counts the answers. When Daniel reports a Pulse problem, ask for this copy. Never put the VIN or the adapter's address in it.
- D199 (2.5.31 phone): `VinCheck.kt` decides whether the adapter is in the right car; only a clear, valid, different VIN stops the mileage, and the owner can confirm the car (`SecureStore.obdVinOk`, `Pulse.thisIsTheCar`).
- D200 (2.5.32 phone): the car's odometer replaces the mileage, up or down (`Odometer.kt`: `OdometerFinder`; `MakerBook.odometers` for Toyota/Lexus/Scion). Not the standard reading: used at once only when within 2% (or 200) of the app's number, otherwise the owner is asked. No odometer: count, then speed (D197).
- D201 (2.5.33 phone): a clear from before Pulse is added to History once (`Trip.firstClear`, `SecureStore.obdFirstClear`), at the vehicle's mileage less the car's count, and follows corrections of the mileage.
- D202 (2.5.34 phone): every screen is one selection area (`page` in Navigation.kt). Import AlertDialog, ModalBottomSheet, DropdownMenu, DatePickerDialog, buttons and chips from `ui/CopyText.kt`, never from Material: selecting text across two windows closes the app (`SignDetailTest` checks). A health sign's history: `SignDetail.kt`, and `SwingRecorder` for the rear O2 sensors.
- D203 (2.5.35 phone): Frodo's readings open on their own page (`FrodoReading.kt`, route `frodo-reading`, `ReadingHistory.kt`): each drive, every saved value, the whole car at one moment, another reading beside it, all drives. Every graph added to Frodo must open to its data (Daniel).
- D204 (same release): Pulse Readings in Frodo is search, pins and folding groups (`pulseReadingsItems`, Daniel's choice A). Every Pulse graph is a `TrendChart`: it names its sides (`axes`) and shows a bubble while held.
- D205 (2.5.36 phone): `drive_stats` (phone only, not synced) keeps a summary of each drive for good; `DriveStats.kt` sums up and compares, `summarizeDrives` runs when Pulse connects, before old snapshots are trimmed. Database version 12.
- D206 (2.6.0 phone): Pulse > Live is All readings, Engine map and Tires behind a switch (`PulseLive.kt`, `EngineMap.kt`, `PulseTires.kt`, drawings in `PulseDrawing.kt`), with the rules in `EngineShape`, `LiveRange`, `Tires`, `Misfires`, `FuelSplit`, `LeakTest` (phone only, `PulseRulesTest`). Unconfirmed tire sensors are never called low before the owner's gauge check. `trip_mfN` in a snapshot is cylinder N's misfires. Trips, Health and Codes keep everything they had (Daniel). Ask Daniel for the connection log if misfires or tires don't show.
- D207 (2.6.1 phone / Docker 2.5.31): Kia's books. `read_lists`, `read_letters` (`schedules.py` = `ScheduleReader.kt`), `_read_sections` (`warranty.py` = `Warranty.kt`) and `_kia` (`car_specs.py` = `CarSpecs.kt`): change each pair together and rebuild the shared cases. Never make up an interval for "more frequently".
- D208 (2.6.2 phone): button labels on the phone are in title case ("Open Connection Logs", "Mark as Done"); articles and short joining words stay lower case. Use it for every new button. The demo adapter is for tests only, and the code check while the car is on has no switch: don't add either back. "Connection details" is now "Connection Logs".
- D168: phone and Docker release separately (`android.yml`, `docker.yml`); Windows releases paused until Daniel says otherwise. The first Docker-only release is 2.5.17.
- Issue #91: service schedule reads should also fill specs. Owner's manual wins over a service guide; ask Daniel on a real conflict.
- The spec reader misses some values from owner's manuals. Ask Daniel for the vehicle, manual and missing values before changing it.
- D162: the code is proprietary, all rights reserved (© 2026 DSM Labs, `LICENSE`). Never add an open-source license or license field. The repo and the ghcr.io image are still public; making them private is Daniel's call.

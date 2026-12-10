# OBD-II health monitoring: implementation plan (issue #21)

Status: **proposal, waiting for Daniel's approval. No code has been written.**
Written 2026-12-10 after inspecting the repository at release 2.1.12.

## 1. What exists today

| Area | What's there | Can OBD-II reuse it? |
|---|---|---|
| Bluetooth | Nothing. The manifest has no Bluetooth permissions. It deliberately **removes** `FOREGROUND_SERVICE` ("we never run a foreground service"). | No. Everything is new. Adding a foreground service reverses a privacy and permission decision, so the change has to be stated in the release notes. |
| Diagnostic trouble codes | Nothing: no tables, no code list, no screens. | No. Everything is new. |
| Mileage | `Vehicle.current_mileage` (one number). `OdometerReading` (vehicle, **date**, mileage, note) syncs between phone and server. `bumpMileage` / `_bump_vehicle_mileage` only ever raise the current mileage, never lower it. | **Yes.** An OBD reading becomes an `OdometerReading`. Its existing "only raise" rule already stops an older reading from overwriting a newer one. It can't yet record **where** a reading came from or the **exact time**: that needs two new columns (below). |
| Phone database | Room, schema version 7. Tables sync using `dirty` flags and the shared sync columns (`id`, `updated_at`, `deleted_at`, `server_modified_at`). | **Yes** for the small, important records: sessions, codes, clear events, mileage. **No** for raw readings (see section 3). |
| Background work | WorkManager runs sync (`sync/Workers.kt`). | Sync only. Live collection needs a foreground service. WorkManager can't hold a Bluetooth connection open. |
| Metrics | Built from service records (`report_metrics`, with shared cases in `catalog/`), on the phone and the web. Sauron charts (`alpha/`) use a curve that never invents peaks. | **Yes.** Telemetry adds new sections. The chart code and the shared-case-file rule carry over. |
| Web app | Shows what has synced. It has no Bluetooth. | It shows synced summaries, codes and mileage only. Collection is Android only, as the issue says. |
| Phone requirements | minSdk 29 (Android 10), targetSdk 37. | Android 10 and 11 use the old Bluetooth permissions and need location permission to scan. Android 12+ uses `BLUETOOTH_SCAN` / `BLUETOOTH_CONNECT`. Both paths must be built and tested. |

## 2. Hard facts that limit what we can promise

- **Odometer.** Standard OBD-II has an odometer value: Mode 01, PID `A6`. It was added recently, and mostly **2019+ vehicles** report it (EU vehicles from 2021 on, and some US ones). Older vehicles usually don't. Manufacturer-specific odometer commands (Mode 22) differ by make, and there's no reliable public source to verify them.
  - **Plan:** update mileage automatically only when the vehicle reports PID `A6` in its supported-PID list and the value passes validation. Otherwise, do nothing and show nothing.
  - **Example:** Daniel's 2015 RC 350 will most likely **not** report it.
- **Battery.** PID `42` is control module voltage, so it is labelled "Electrical system voltage" and never "battery health". PID `5B` exists on hybrids and EVs. The standard calls it "hybrid battery pack remaining life", but on many vehicles it acts like a **charge level**, so it would be shown with that caveat. Battery state of health needs manufacturer-specific commands.
  - **Plan:** leave state of health out of the early phases. Show "Not available from this vehicle" instead.
- **Adapters.** Cheap ELM327 clones often get things wrong: they claim protocols they don't support, cut responses short, or send odd line endings. Every response is checked, and an adapter that fails the checks is reported as unsupported rather than guessed at.
- **Background running.** Android may stop collection (battery savers, OEM task killers, the user revoking permissions). The app will say when it can't run in the background. It will not claim to monitor continuously.
- **Code descriptions.** Generic codes (P0xxx, P2xxx, C0xxx, B0xxx, U0xxx) have standard meanings. Manufacturer codes (P1xxx and similar) don't. An unknown code is shown as "Manufacturer-specific code, no description available" and never guessed.

## 3. Architecture

```
Bluetooth transport ──► ELM327 session ──► OBD service (modes 01/02/03/04/07/0A)
 (BLE or Classic)        (init, checks,        │
                          timeouts)            ▼
                                      Collector (foreground service, "connectedDevice")
                                               │  small batches, every ~1 s
                                               ▼
                         telemetry.db (separate Room database, on the phone only)
                                               │  summaries / events
                                               ▼
                         main database (synced): sessions, codes, mileage, clears, anomalies
```

- **Transport layer** (`obd/transport/`): one interface with two implementations, BLE (GATT) and Classic (RFCOMM). A fake transport plays back scripted responses for tests.
- **Adapter layer** (`obd/elm/`): sets up the adapter, picks the protocol, and checks every response. Its timeouts adapt to how fast the adapter is.
- **OBD layer** (`obd/`):
  - Reads the supported-PID lists (`00`, `20`, `40` …) and caches them per vehicle and adapter, so unsupported values are never requested.
  - Decodes values using SAE J1979 formulas, keeping the raw bytes and the unit.
- **Collector:** a foreground service of type `connectedDevice`. It is started by the user, or by Companion Device Manager when the paired adapter comes into range, where Android allows that.
  - Drive detection uses RPM and speed, never the Bluetooth connection alone.
  - A session stays open through stops and dropouts for 3 minutes (configurable).
- **Two databases on the phone:**
  - `telemetry.db` holds raw readings. It is high-volume, kept on the phone, and pruned by a retention setting (default 90 days), so it can never bloat the main database or the sync.
  - The main database gets the small records that matter for history and sync.
- **What syncs to the computer:**
  - drive sessions (start, end, duration, gaps, summary statistics)
  - trouble-code events with freeze frames
  - code-clear events
  - verified mileage
  - anomalies

  Raw readings stay on the phone unless Daniel decides otherwise (question 3).

### New data

| Record | Where | Key fields |
|---|---|---|
| `obd_adapters` | phone | name, address, transport, firmware string, reliability notes |
| `obd_vehicle_pids` | phone | vehicle, adapter, supported PID bitmap, checked at |
| `telemetry_readings` | telemetry.db | session id, **sequence number** (unique with the session id, so recovery can't duplicate), UTC time, PID, raw bytes, value, unit, quality (`ok` / `invalid` / `timeout` / `implausible`) |
| `drive_sessions` | synced | id (UUID), vehicle, start/end UTC, status (`open` / `closed` / `incomplete`), summary |
| `session_gaps` | synced | session, from/to UTC, reason (`bluetooth_lost`, `app_killed`, `adapter_timeout`) |
| `dtc_events` | synced | vehicle, code, type (`stored` / `pending` / `permanent`), first and last seen, still present, description source |
| `freeze_frames` | synced | dtc event, PID values at the time |
| `dtc_clears` | synced | vehicle, UTC time, codes present before, result (`accepted` / `rejected` / `no_response`), codes still present after |
| `anomalies` | synced | vehicle, session, kind, sensors, severity, confidence, ongoing/resolved, explanation, suggested next step |
| `odometer_readings` (existing) | synced | **new columns:** `source` (`manual`, `obd_a6`, …) and `recorded_at` (UTC). Server migration 8, phone Room version 8. |

### Interruption and recovery

- Readings are written in small batches (about one second each) and acknowledged in order. A crash loses at most the batch in flight.
- A dropout is written as a gap with its start time. When the adapter reconnects inside the grace period, the same session continues and the gap gets its end time. If it reconnects later, the session closes as `incomplete`.
- No reading is ever made up to fill a gap, and missing values are never treated as zero.
- If the process is killed, the session is still marked `open` when the app starts again. The collector closes the gap, or closes the session as `incomplete`.
- Sync is idempotent (the same UUID always means the same record), as it is today.

### Clearing codes (Mode 04)

1. The user taps **Clear codes**. Collection never triggers it.
2. The app reads and saves stored codes, pending codes and freeze frames first.
3. A confirmation explains:
   - clearing doesn't fix anything
   - it erases the freeze frames
   - it resets the emissions-readiness monitors (the car can fail an inspection until they're ready again)
   - permanent codes can't be cleared this way
4. The clear command is sent. The app then reads the codes again and records exactly what happened. It reports success only when the ECU accepted the command and the codes are gone.

No other command that writes to the vehicle will exist anywhere in the code. A test checks the source for forbidden commands.

## 4. Phases (each can be tested and released on its own)

| # | Phase | What Daniel gets | Physical test needed |
|---|---|---|---|
| 1 | This plan | — | — |
| 2 | Adapter connection (BLE + Classic), pairing, status | "Connect adapter" in vehicle settings, with clear errors | **Yes** |
| 3 | Supported-PID discovery, live data screen (prioritised, more on demand) | Live RPM, speed, coolant, voltage … only what the car supports | **Yes** |
| 4 | Durable storage, drive sessions, gaps, recovery | Drives listed with gaps shown | Yes (drive, unplug, replug) |
| 5 | Codes: read stored/pending/permanent, freeze frame, confirmed clear | **Codes on the Android app** (the issue's required baseline) | **Yes** |
| 6 | Verified odometer (PID `A6` only) | Automatic mileage on cars that report it | Yes, on a 2019+ car |
| 7 | Electrical voltage patterns; hybrid PID `5B` where present | Voltage trends, labelled honestly | Yes |
| 8 | Anomaly detection and colour levels | Green/yellow/orange/red/grey with reasons and confidence | Yes, over weeks of drives |
| 9 | Metrics and app-wide integration (web shows synced data) | Telemetry in Metrics, History and Reminders | No |
| 10 | Before/after repair comparison | Compare drives before and after a service record | No |

**Recommendation:** release phases 2 to 5 first as "OBD-II basics": connect, live data, drives, and reading and clearing codes. Anomaly detection (phase 8) needs real recorded drives to tune against, so starting it before there's data would mean guessing at thresholds. The issue asks for exactly that not to happen.

## 5. Testing

- **Automated (here):**
  - a fake adapter that replays scripted ELM327 sessions: good responses, malformed ones, timeouts, `NO DATA`, `?`, and cut-off multi-frame responses
  - BLE and Classic transport fakes
  - Room tests for batching, process death, restart recovery and no-duplicate inserts
  - odometer validation cases (decrease, jump, wrong unit, unsupported)
  - code decoding and the clear flow (accepted, rejected, permanent code still present)
  - a source check that no command other than modes 01/02/03/04/07/0A/09 is ever sent
  - shared case files in `catalog/` for decoding and validation, so the web and phone agree
- **Only on real hardware (Daniel):** pairing, how reliable each adapter is, how fast it responds, reconnecting in the background on his phone model, real PID support on each vehicle, and Mode 04 on a real ECU. **I can't run any of these here, and I won't claim they work until they've run on a phone in a car.**

## 6. Privacy and safety

- Raw telemetry stays on the phone by default. The foreground-service notification shows whenever collection is running.
- Nothing is sent to anyone but Daniel's own Ratchet Wrench server.
- The app will say plainly that it doesn't replace a professional scan tool.

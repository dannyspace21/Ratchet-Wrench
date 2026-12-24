<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="brand/logo-dark.svg">
    <img src="brand/logo-light.svg" alt="Ratchet Wrench" width="360">
  </picture>
</p>

<p align="center"><strong>A private maintenance and repair log for your cars and motorcycles.</strong></p>

<p align="center">Everything about your vehicles stays on your own devices. No accounts, no ads, no tracking — I don't want your information, and you don't want anyone else wanting it either.</p>

---

## What it does

Ratchet Wrench keeps the full story of every vehicle you own: what's been done, what's coming due, what it cost, and the exact parts and specs that go with it. Run it on your phone, on your computer, or on a home server for the whole family. It works offline and syncs when it can.

- **Scan instead of typing.** Point the camera at the VIN barcode or the door-jamb sticker and it reads the year, make, model, tire sizes and pressures, paint and trim codes, and weight ratings. You confirm every value before it's saved — nothing is guessed.
- **Specs that fill themselves in.** Decode the VIN, read the door sticker, or pull straight from the owner's manual — a PDF, a link, or text you paste. Fluids, filters, bulbs, spark plugs, torques, capacities. Every value is labeled with where it came from, and the phone can read a manual on its own.
- **Never miss a service.** Set reminders by mileage, by date, or whichever comes first. A vehicle opens with the overdue jobs on top. Mark one done and it writes itself into the history.
- **Safety recalls, built in.** The current NHTSA recalls for your exact year, make and model — the problem, the risk, the fix — marked open or done.
- **A real service history.** Maintenance, repairs, inspections and ownership costs, each with photos, receipts, itemized costs and the parts installed. Import a Carfax PDF and every visit becomes an entry you review before it's saved.
- **See where the money goes.** Charts break your spending down by service, system and year — and every number, slice and bar is clickable, with the actual records behind it.
- **Parts and shopping.** OEM part numbers with links to buy, and a shopping list you build from your reminders and parts.
- **A clean PDF report** of the whole history — dates, costs, totals and photos — ready to hand to a buyer.

Start on the phone alone and connect a computer later; everything you've added comes across.

## A look at it

| | |
|:--:|:--:|
| ![Your garage](docs/screenshots/dashboard-light.png) | ![Specs labeled by source](docs/screenshots/vehicle-specs-light.png) |
| Your garage | Specs, each labeled by where it came from |
| ![Service history](docs/screenshots/vehicle-history-light.png) | ![Spending you can click into](docs/screenshots/metrics-light.png) |
| A full service history | Spending you can click into |
| ![Door-jamb sticker scan](docs/screenshots/sticker-review-light.png) |
| Reading the door-jamb sticker |

<p align="center"><a href="docs/screenshots/sample-history-report.pdf">See a sample history report (PDF)</a></p>

---

## Getting started

### On your phone (Android 10 or newer)

Open <https://github.com/dannyspace21/Ratchet-Wrench/releases/latest> on your phone, tap the **`.apk`** under *Assets*, and install it. After that it updates itself.

On first launch, pick **"Use on this phone only"** to work fully offline, or **"Connect to my computer or home server"** to sync. Full details: **[docs/ANDROID-UPDATES.md](docs/ANDROID-UPDATES.md)**.

### On a Windows computer

Download the desktop app from the **[Releases](https://github.com/dannyspace21/Ratchet-Wrench/releases/latest)** page, unzip it, and open it. Nothing else to install. Step-by-step setup, including syncing your phone, is in **[docs/DESKTOP.md](docs/DESKTOP.md)**.

### On a home server (Linux, Mac, NAS)

You need a machine that stays on, with **Docker** installed. Open a terminal and paste:

```bash
curl -fsSL https://raw.githubusercontent.com/dannyspace21/Ratchet-Wrench/main/install.sh | bash
```

That's the whole install. It downloads Ratchet Wrench, starts it, and prints a link like `http://192.168.1.20:8000/#/setup?code=…`. Open it, pick a username and password, and you're in. Run the same command again any time to update — your data is kept.

For HTTPS and remote access (worth doing — the easiest is Tailscale), see **[docs/HTTPS.md](docs/HTTPS.md)**. Never forward port 8000 on your router. Everyday commands and settings are in **[docs/DOCKER.md](docs/DOCKER.md)**.

---

## Private and secure

Security came first, and nothing about your vehicles ever leaves your devices.

- **No telemetry, no tracking.** The only outbound connections are documented and mostly optional: NHTSA for VIN decoding and recalls (year/make/model only), owner's-manual links you paste, GitHub for app updates, and your own notification server.
- **Strong by default:** Argon2id password hashing, account lockout, HTTPS enforced on the phone, photos stripped of location data, untrusted PDFs read in a sandbox, and the server running as a non-root, read-only container.
- **Checked every build** with pip-audit, npm audit, OSV-Scanner, Trivy, Semgrep, Gitleaks, Android lint and CodeQL.

Full details and scan results are in **[SECURITY.md](SECURITY.md)**.

---

## Under the hood

| Folder | What's inside |
|---|---|
| `server/` | The API server (Python, FastAPI, SQLite) and its tests |
| `web/` | The web app (plain HTML/CSS/JavaScript, no third-party libraries) |
| `android/` | The Android app (Kotlin, Jetpack Compose) |
| `desktop/` | The desktop launcher and packaging script |
| `catalog/` | The shared catalog and the test cases both apps must pass |
| `docs/` | Setup guides and screenshots |

Design decisions are recorded in **[DECISIONS.md](DECISIONS.md)**. Every file opens with a plain-English note on what it does and why.

## License

Copyright © 2026 DSM Labs. All rights reserved.

Ratchet Wrench is **not open source**. The code is shown here, but no one may copy, change, share, host or reuse any of it (phone, web, server, desktop or Docker) without written permission. You may install and run the released apps for your own use. See [LICENSE](LICENSE) for the full terms. Vehicle signal definitions adapted from the [OBDb](https://github.com/OBDb), by OBDb contributors, licensed under [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/). Third-party parts (PDF.js, Swagger UI, the fonts and three Lucide icons) keep their own licenses, listed there.

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="brand/logo-dark.svg">
    <img src="brand/logo-light.svg" alt="Ratchet Wrench" width="360">
  </picture>
</p>

<p align="center"><strong>A private maintenance and repair log for your cars and motorcycles.</strong></p>

<p align="center">Your records stay on your own devices. No accounts with us, no ads, no tracking.</p>

---

## What it does

Ratchet Wrench keeps the full story of every vehicle you own: what's been done, what's coming due, what it cost, and the exact parts and specs that go with it. Use it on your Android phone, on your own home server, or both. The phone works offline and syncs with your server when they're connected.

- **Scan instead of typing.** Point the camera at the VIN (barcode or printed text) or the door sticker. You check every value before it's saved.
- **Import your manual.** Give it the owner's manual for your car or motorcycle and it finds the specs, the maintenance schedule and the warranty terms. You choose what to keep.
- **Never miss a service.** Set reminders by mileage, by date, or whichever comes first. The Service Board shows what's coming up, what needs parts, what's in progress and what's done.
- **Time your own work.** Start a job, stop when it's done, and see what you saved compared with a shop.
- **Keep a real service history.** Maintenance, repairs and costs, with photos, receipts and parts. Import a Carfax report to bring in past visits.
- **Read your car with OBD2.** Pair a Bluetooth OBD2 adapter with the phone to see live readings, trips and trouble codes, and to clear the check engine light. See [Pulse](#pulse-your-cars-obd2-port) below.
- **Check safety recalls.** See the NHTSA recalls for your year, make and model, and mark them open or done.
- **Shop for the right part.** Smart Shopping searches stores that fit your vehicle, such as RockAuto and AutoZone for cars or RevZilla and Partzilla for motorcycles, using your part numbers and specs.
- **See where the money goes.** Charts break down your spending, and you can open the records behind the numbers.
- **Hand over a clean report.** Make a PDF of the vehicle's history for a buyer.
- **Back up and restore.** Save everything to one file, on the phone or on the server, and bring it back when you need it.

## A look at it

These are from the web app on a home server, with made-up sample vehicles.

| | |
|:--:|:--:|
| ![Garage](docs/screenshots/dashboard-light.png) | ![Service Board](docs/screenshots/service-board-light.png) |
| Your garage | The Service Board, with a job timer |
| ![Owner's manual review](docs/screenshots/manual-review-light.png) | ![Door sticker review](docs/screenshots/sticker-review-light.png) |
| Specs found in an owner's manual | Values read from the door sticker |
| ![Pulse](docs/screenshots/pulse-light.png) | ![Service history](docs/screenshots/vehicle-history-light.png) |
| Pulse: health, trips and codes from the car | A full service history |
| ![Metrics](docs/screenshots/metrics-light.png) | ![Find Products](docs/screenshots/find-products-light.png) |
| Where the time and money go | Stores that fit your vehicle |

<p align="center"><a href="docs/screenshots/sample-history-report.pdf">See a sample history report (PDF)</a></p>

---

## Pulse: your car's OBD2 port

Pulse reads your car through a Bluetooth OBD2 (OBD-II) adapter plugged into its diagnostic port. Pair the adapter once in Android's Bluetooth settings, then choose it in **Settings → OBD-II Settings**.

- **Live:** temperatures, battery voltage, fuel trims and more, with a warning when something looks wrong, such as overheating. What shows depends on what your car reports.
- **Health:** signs to keep an eye on, such as a weak battery or a rising fuel trim, tied to your service history.
- **Trips:** miles, time, idling and fuel economy, recorded on their own while the adapter is connected.
- **Codes:** what each trouble code means and its common causes. You can clear codes when the engine is off and the ignition is on.

The vehicle's mileage can follow the car too. The phone does the connecting, and everything it reads syncs to your server, where the Pulse tab shows it on a bigger screen.

You need an ELM327-type adapter that uses Bluetooth Classic, such as OBDLink, Veepeak or vLinker. Adapters that only use Bluetooth LE aren't supported yet. Pulse is for cars, not motorcycles, and is coming soon to the Google Play version.

---

## Getting started

### On your phone (Android 10 or newer)

Open <https://github.com/dannyspace21/Ratchet-Wrench/releases/latest> on your phone, tap the **`.apk`** under *Assets*, and install it. After that it updates itself.

On first launch, pick **"Use on this phone only"**, or **"Connect to my computer or home server"** to sync. You can start on the phone alone and connect later; what you've added comes across.

Reading a manual as a PDF on the phone needs Android 15 or newer. On older phones, use a link, paste the text, or import it on your server.

### On Google Play (in testing)

A Google Play version is being tested and isn't public yet. It's free for one vehicle. **Ratchet Wrench Pro** is a one-time $4.99 purchase, with no subscription. It adds more vehicles, manual and schedule reading, photos and receipts on service records, documents, advanced metrics and the PDF report. Pulse and syncing with a server are coming later to the Google Play version.

### On a home server with Docker (Linux, Mac, NAS)

This gives you the web app, and a place for your phone to sync. You need a machine that stays on, with **Docker** installed. Open a terminal and paste:

```bash
curl -fsSL https://raw.githubusercontent.com/dannyspace21/Ratchet-Wrench/main/install.sh | bash
```

It downloads Ratchet Wrench, starts it, and prints a link like `http://192.168.1.20:8000/#/setup?code=…`. Open it, pick a username and password, and you're in. To update later, use **Settings → Updates**, or run the same command again. Your data is kept.

For HTTPS and remote access (the easiest way is Tailscale), see **[docs/HTTPS.md](docs/HTTPS.md)**. Never forward port 8000 on your router. Everyday commands and settings are in **[docs/DOCKER.md](docs/DOCKER.md)**.

---

## Private and secure

- **Your records stay with you.** They live on your phone and, if you run one, your own server. There are no ads and no tracking.
- **Few outside connections.** Mainly NHTSA for VIN decoding and recalls, GitHub for updates, manual links you paste, stores you choose to open, and bug reports you choose to send. The Google Play version can also send crash reports, but only if you agree.
- **Strong by default.** Argon2id password hashing, account lockout, photos stripped of location data, PDFs read in a sandbox on the server, and a server container that is read-only and doesn't run as root.
- **Scanned for problems.** CodeQL runs on the code automatically, alongside other security scans listed in the security page.

Full details and scan results are in **[SECURITY.md](SECURITY.md)**.

---

## Under the hood

| Folder | What's inside |
|---|---|
| `server/` | The API server (Python, FastAPI, SQLite) and its tests |
| `web/` | The web app (plain HTML/CSS/JavaScript, no third-party libraries) |
| `android/` | The Android app (Kotlin, Jetpack Compose) |
| `catalog/` | The shared catalog and the test cases both apps must pass |
| `docs/` | Setup guides and screenshots |

Design decisions are recorded in **[DECISIONS.md](DECISIONS.md)**. Every file opens with a plain-English note on what it does and why.

## License

Copyright © 2026 DSM Labs. All rights reserved.

Ratchet Wrench is **not open source**. The code is shown here, but no one may copy, change, share, host or reuse any of it (phone, web, server or Docker) without written permission. You may install and run the released apps for your own use. See [LICENSE](LICENSE) for the full terms. Vehicle signal definitions adapted from the [OBDb](https://github.com/OBDb), by OBDb contributors, licensed under [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/). Third-party parts (PDF.js, Swagger UI, the fonts and three Lucide icons) keep their own licenses, listed there.

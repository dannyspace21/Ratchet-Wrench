// capture.cjs — takes the README screenshots automatically.
//
// It drives the REAL web app (with the sample data) in a headless Chromium browser via Playwright, in light mode, and saves
// the pictures the README shows to docs/screenshots/.  Run tools/screenshots/run.sh (it starts a temporary server with sample
// data first).  Nothing needs the internet.
//
// Set RW_MANUAL to a 2025 Toyota Corolla owner's manual (PDF) to retake the manual picture too; without it that one is kept.
const { chromium } = require("playwright");
const { mkdirSync } = require("node:fs");
const { join } = require("node:path");
const crypto = require("node:crypto");

const here = __dirname;
const out = join(here, "..", "..", "docs", "screenshots");
mkdirSync(out, { recursive: true });
const BASE = process.env.RW_URL || "http://127.0.0.1:8099";
const USER = process.env.RW_USER || "admin";
const PASS = process.env.RW_PASS || "screenshot-password";

async function login(page) {
  await page.goto(BASE + "/#/login");
  await page.fill("input[name=username]", USER);
  await page.fill("input[name=password]", PASS);
  await page.click("button[type=submit]");
  await page.waitForSelector(".vcard");
}

async function shot(page, name) {
  await page.waitForTimeout(700);
  await page.screenshot({ path: join(out, `${name}-light.png`) });
  console.log("saved", `${name}-light.png`);
}

/** Calls the app's own API from the page, with the CSRF header every change needs. */
async function send(page, path, body, method = "POST") {
  const r = await page.evaluate(async ([p, b, m]) => {
    const csrf = document.cookie.split("; ").find((c) => c.startsWith("rw_csrf="))?.split("=")[1] || "";
    const res = await fetch(p, { method: m, headers: { "content-type": "application/json", "X-CSRF-Token": csrf }, body: JSON.stringify(b) });
    return { status: res.status, body: await res.text() };
  }, [path, body, method]);
  if (r.status >= 300) throw new Error(`${method} ${path}: ${r.status} ${r.body.slice(0, 300)}`);
  return r.body ? JSON.parse(r.body) : null;
}

// Everything below is made up, and only ever goes to the throw-away screenshot server.
const DAY = 86400000;
let seed = 7;
const rnd = () => (seed = (seed * 16807) % 2147483647) / 2147483647;
const around = (x, spread) => x + (rnd() - 0.5) * 2 * spread;
const isoDay = (ms) => new Date(ms).toISOString().slice(0, 10);

/** About 10 years of service for the sample Kia Forte, so History and Metrics have something to show. */
async function addSampleHistory(page, vid) {
  const types = { oil_change: [5000, 6, 49], tire_rotation: [6000, 6, 20], air_filter: [15000, 18, 30], cabin_filter: [15000, 12, 28],
    brake_pads: [35000, 0, 260], wheel_alignment: [30000, 0, 95], tire_replacement: [45000, 0, 640], coolant: [60000, 0, 140],
    spark_plugs: [60000, 0, 180], wipers: [0, 12, 36], inspection: [0, 12, 35], transmission_fluid: [60000, 0, 190] };
  const took = { oil_change: 40, tire_rotation: 35, air_filter: 10, cabin_filter: 15, brake_pads: 110, coolant: 75, spark_plugs: 65, wipers: 5, transmission_fluid: 90 };
  const start = Date.UTC(2016, 4, 1), end = Date.now() - 20 * DAY, perDay = 115000 / ((end - start) / DAY);
  for (const [key, [mi, months, cost]] of Object.entries(types)) {
    for (let d = start; ;) {
      d += (mi ? (mi / perDay) * (0.9 + rnd() * 0.25) : months * 30.4 * (0.95 + rnd() * 0.15)) * DAY;
      if (d > end) break;
      const shop = rnd() < 0.4;
      await send(page, "/api/entries", { vehicle_id: vid, type_key: key, kind: ["brake_pads", "tire_replacement"].includes(key) ? "repair" : key === "inspection" ? "inspection" : "maintenance",
        date: isoDay(d), mileage: Math.round(((d - start) / DAY) * perDay / 10) * 10, cost_cents: Math.round(cost * (0.9 + rnd() * 0.3)) * 100,
        performed_by: shop ? "shop" : "diy", shop_name: shop ? "Corner Garage" : "", kind_confirmed: true, ...(shop || !took[key] ? {} : { minutes: Math.round(took[key] * around(1, 0.2)) }) });
    }
  }
}

/** Accepts the categories of the seeded records, so History doesn't open with its "Review" card. */
async function confirmKinds(page, vid) {
  const entries = await page.evaluate(async (v) => (await fetch(`/api/entries?vehicle_id=${v}`)).json(), vid);
  for (const e of entries) await send(page, `/api/entries/${e.id}`, { kind_confirmed: true }, "PATCH");
}

/** Service Board jobs: one waiting for parts, one being worked on, one finished. */
async function addSampleJobs(page, forte, rcf) {
  const id = () => crypto.randomUUID(), now = Date.now(), brakes = id();
  await send(page, "/api/sync", { jobs: [
    { id: brakes, vehicle_id: forte, title: "Front brake pads", type_key: "brake_pads", status: "parts" },
    { id: id(), vehicle_id: rcf, title: "Cabin air filter", type_key: "cabin_filter", status: "in_progress", started_at: new Date(now - 23 * 60000).toISOString() },
    { id: id(), vehicle_id: forte, title: "Oil change", type_key: "oil_change", status: "done", done_at: new Date(now - 2 * DAY).toISOString() }] });
  for (const [description, purchased] of [["Front brake pads", true], ["Brake cleaner", false], ["Caliper grease", false]]) {
    await send(page, "/api/shopping", { vehicle_id: forte, type_key: "brake_pads", job_id: brakes, description, purchased });
  }
}

/** Ten weeks of what the phone's OBD-II adapter saves: a reading a minute on each trip.  The engine slowly runs leaner. */
async function addSamplePulse(page, vid) {
  const id = () => crypto.randomUUID(), WEEKS = 10, first = Date.now() - WEEKS * 7 * DAY, snaps = [];
  const row = (at, r) => snaps.push({ id: id(), vehicle_id: vid, at: new Date(at).toISOString(), readings: Object.entries(r).map(([k, x]) => `${k}=${x.toFixed(2)}`).join(";") });
  const evening = (ms) => Math.floor(ms / DAY) * DAY + 22 * 3600000;   // about 5 PM in New York, the pictures' time zone
  for (let day = 0; day < WEEKS * 7 - 1; day += rnd() < 0.5 ? 1 : 2) {
    const start = evening(first + day * DAY) + around(0, 1) * 3600000, minutes = Math.round(around(24, 10)), trim = 3 + 8.5 * (day / (WEEKS * 7)), hot = around(92, 3);
    let km = 0, idle = 0, top = 0;
    row(start - 60000, { rpm: 0, voltage: around(12.6, 0.1), coolant: 20 });
    for (let m = 0; m <= minutes; m++) {
      const stop = m === 0 || m === minutes || rnd() < 0.12, speed = stop ? 0 : around(m > 6 && m < minutes - 5 ? 88 : 48, 12);
      km += speed / 60; idle += stop ? 60 : 0; top = Math.max(top, speed);
      row(start + m * 60000, { rpm: stop ? around(720, 30) : around(1900, 300), coolant: Math.min(hot, 20 + m * 11), voltage: around(14.2, 0.15), speed, load: stop ? 20 : around(42, 12),
        ltft1: around(trim, 1.2), stft1: around(1, 3), intake: around(28, 4), runtime: m * 60, trip_km: km, trip_l: Math.max(0.05, km * around(0.079, 0.002)), trip_idle: idle, trip_top: top });
    }
  }
  while (snaps.length) await send(page, "/api/sync", { obd_snapshots: snaps.splice(0, 400) });
  const ago = (d) => new Date(Date.now() - d * DAY).toISOString();
  await send(page, "/api/sync", { diag_codes: [
    { id: id(), vehicle_id: vid, code: "P0171", status: "pending", description: "System too lean (bank 1)", first_seen: ago(4), last_seen: ago(1), mileage: 118260, freeze: "rpm=1850.0;coolant=91.0;ltft1=11.7;speed=86.0" },
    { id: id(), vehicle_id: vid, code: "P0442", status: "stored", description: "EVAP system small leak", first_seen: ago(52), last_seen: ago(47), mileage: 116900, cleared_at: ago(46), cleared_by: "you" }],
  diag_events: [{ id: id(), vehicle_id: vid, at: ago(46), kind: "cleared", codes: "P0442", mileage: 117010 }] });
}

(async () => {
  const browser = await chromium.launch();
  const ctx = await browser.newContext({ viewport: { width: 1280, height: 860 }, deviceScaleFactor: 2, colorScheme: "light", timezoneId: "America/New_York" });
  const page = await ctx.newPage();
  await login(page);
  const vehicles = await page.evaluate(async () => (await fetch("/api/vehicles")).json());
  const of = (model) => vehicles.find((v) => v.model === model).id, forte = of("Forte");
  const open = async (path, ready) => { await page.goto(BASE + path); await page.reload(); await page.waitForSelector(ready); };

  await addSampleHistory(page, forte);
  await confirmKinds(page, forte);
  await addSampleJobs(page, forte, of("RC F"));
  await addSamplePulse(page, forte);

  await open("/#/", ".vcard"); await shot(page, "dashboard");
  await open("/#/board", ".time-strip"); await shot(page, "service-board");
  await open(`/#/v/${forte}/history`, ".list .item"); await shot(page, "vehicle-history");
  await open(`/#/v/${forte}/metrics`, ".mx-kpi"); await shot(page, "metrics");
  // Pulse: the health signs and trips, then the table of trips behind them.
  await open(`/#/v/${forte}/pulse`, ".pd .mx-kpi"); await shot(page, "pulse");
  // Find Products, opened from a reminder.
  await open(`/#/v/${of("RC 350")}`, ".shop-btn");
  await page.locator(".shop-btn").first().click(); await page.waitForSelector(".modal");
  await shot(page, "find-products");
  // Door sticker: read the sample and show the values to check.
  await open(`/#/v/${of("RC 350")}/sticker`, "main button");
  await page.setInputFiles("input[type=file]", join(here, "sample-sticker.png"));
  await page.getByRole("button", { name: /Read stickers?/i }).click();
  await page.waitForSelector(".review-row", { timeout: 60000 });
  await page.evaluate(() => document.querySelector(".review-row").scrollIntoView({ block: "center" }));
  await shot(page, "sticker-review");

  // Reading an owner's manual (last, so its vehicle isn't in the other pictures).
  if (process.env.RW_MANUAL) {
    const car = await send(page, "/api/vehicles", { kind: "car", year: 2025, make: "Toyota", model: "Corolla", current_mileage: 9850 });
    await open(`/#/v/${car.id}/manual`, "main button");
    await page.setInputFiles("input[type=file]", process.env.RW_MANUAL);
    await page.getByRole("button", { name: "Read Manual" }).click();
    const found = page.getByRole("heading", { name: "Review what was found" });
    await found.waitFor({ timeout: 180000 });
    await page.waitForTimeout(1000);   // the page finishes laying out the "Also in this document" card above it
    await found.evaluate((el) => window.scrollTo(0, el.getBoundingClientRect().top + window.scrollY - 90));
    await shot(page, "manual-review");
  }
  await browser.close();
})().catch((e) => { console.error(e); process.exit(1); });

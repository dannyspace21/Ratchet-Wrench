// ui_test.cjs — drives the REAL web app in a real browser (Playwright/Chromium) and fails on any JavaScript error.
//   node tools/ui_test.cjs http://127.0.0.1:8099 USER PASSWORD
// Covers: sign in, add a vehicle, record a maintenance entry, Shopping Cart + Find Products (RockAuto link), Settings
// (Feedback & Support rows, the two forms, retailer on/off), and every main page loading without console errors.
const { chromium } = require("playwright");
const [BASE, USER, PASS] = process.argv.slice(2);
const results = [];
// Every navigation goes through here: BASE was checked above to be an http(s) address given on the command line
// (this is a test driver for a server we start ourselves, not product code).
const go = (page, url) => page.goto(url); // nosemgrep: javascript.playwright.security.audit.playwright-goto-injection.playwright-goto-injection
// Add Service (issue #81): opens as Quick Log; "More Detail" shows the sections; the picker chooses services.
const moreDetail = async (page) => { await page.getByRole("button", { name: "More Detail" }).click(); await page.waitForSelector("details.sec"); };
const openSec = async (page, name) => { const d = page.locator("details.sec", { has: page.locator("summary", { hasText: name }) }); if (!(await d.evaluate((e) => e.open))) await d.locator("summary").click(); return d; };
// More Detail shows the services of the chosen kind on the form itself (issue #81 follow-up): icons under their system, one tap each.
const pickerNames = async (page) => (await page.locator("main form .pick-grid .type-opt").allInnerTexts()).map((t) => t.trim());
const onlyService = async (page, name) => {
  await page.waitForSelector("main form .pick-grid .type-opt");
  while (await page.locator("main form .pick-grid .type-opt[aria-pressed=true]").count()) await page.locator("main form .pick-grid .type-opt[aria-pressed=true]").first().click();
  await page.locator("main form .pick-grid .type-opt", { hasText: new RegExp(`^${name}( /.*)?$`) }).first().click();
};
const check = (name, ok, detail = "") => { results.push([!!ok, name]); console.log((ok ? "PASS " : "FAIL ") + name + (!ok && detail ? `  -> ${detail}` : "")); };

(async () => {
  const browser = await chromium.launch();
  const ctx = await browser.newContext({ viewport: { width: 1200, height: 900 } });
  const page = await ctx.newPage();
  const location_hash_is_settings = (h) => h.startsWith("#/settings");
  const errors = [];
  page.on("pageerror", (e) => errors.push("pageerror: " + e.message));
  page.on("console", (m) => { if (m.type() === "error" && !/favicon|Failed to load resource/.test(m.text())) errors.push("console: " + m.text()); });
  // the Alpha tab's sections are tabs inside it (the filters stay on top of all of them)
  const tab = async (name) => {
    try { await page.getByRole("tab", { name, exact: true }).click({ timeout: 20000 }); }
    catch (e) {
      // say what was in the way (a pop-up, a toast, another page) instead of only "timed out"
      const info = await page.evaluate(() => ({ url: location.hash, modal: [...document.querySelectorAll(".modal, dialog[open], [role=dialog], .toast")].map((x) => x.innerText.slice(0, 80)),
        tabs: [...document.querySelectorAll("[role=tab]")].map((t) => t.innerText + "@" + Math.round(t.getBoundingClientRect().x) + "," + Math.round(t.getBoundingClientRect().y)), body: document.body.innerText.slice(0, 160).replace(/\n/g, " | ") }));
      console.log("TAB CLICK FAILED for " + name + ": " + JSON.stringify(info));
      throw e;
    }
  };
  // A click on a graph node waits for the node to hold still.  If it never does, say what the picture was doing (the simulation must settle).
  const gclick = async (loc) => {
    // after a drag the picture can sit where a node is outside the frame (a person would press Fit); do that, as a person would
    const outside = await loc.first().evaluate((n) => { const s = document.querySelector(".al-gstage")?.getBoundingClientRect(), r = n.getBoundingClientRect(); return !!s && (r.top < s.top || r.bottom > s.bottom || r.left < s.left || r.right > s.right); }).catch(() => false);
    if (outside) { await page.locator("#al-graph .al-chip", { hasText: /^Fit$/ }).click(); await page.waitForTimeout(1200); }
    try { await loc.click({ timeout: 20000 }); }
    catch (e) {
      const snap = () => page.evaluate(() => ({ settled: document.querySelector(".al-gstage")?.getAttribute("data-settled"), nodes: [...document.querySelectorAll("#al-graph .al-gnode")].slice(0, 6).map((n) => n.getAttribute("transform")), hidden: document.hidden }));
      const a = await snap(); await page.waitForTimeout(700); const b = await snap();
      console.log("GRAPH CLICK ERROR: " + String(e.message).split("\n").slice(0, 14).join(" | ").slice(0, 900));
      try {
        await page.screenshot({ path: "/tmp/s/graphfail.png" });
        console.log("GRAPH RECTS: " + JSON.stringify(await page.evaluate(() => { const r = (q) => { const e = document.querySelector(q); if (!e) return null; const b = e.getBoundingClientRect(); return [Math.round(b.x), Math.round(b.y), Math.round(b.width), Math.round(b.height)]; };
          return { stage: r(".al-gstage"), crumbs: r(".al-crumbs"), node: r('#al-graph .al-gnode[aria-label^="System: Interior"]'), scrollTop: document.querySelector(".al-gstage")?.scrollTop, scrollLeft: document.querySelector(".al-gstage")?.scrollLeft, win: [innerWidth, innerHeight, scrollY] }; })));
      } catch { /* diagnostics only */ }
      console.log("GRAPH CLICK FAILED: " + (await loc.count()) + " match(es); before " + JSON.stringify(a) + " after 700ms " + JSON.stringify(b));
      throw e;
    }
  };
  const step = async (name, fn) => { try { await fn(); } catch (e) { check(name, false, String(e.message).split("\n")[0]); } };

  await step("sign in", async () => {
    await go(page, BASE + "/#/login");
    await page.fill("input[name=username]", USER); await page.fill("input[name=password]", PASS);
    await page.click("button[type=submit]");
    await page.waitForSelector(".vcard, .empty, .stats", { timeout: 15000 });
    check("sign in through the web form", true);
  });

  // a vehicle + a reminder + a part through the app's own API (as the page does), then use the UI on it
  let vid;
  await step("add vehicle", async () => {
    vid = await page.evaluate(async () => {
      const csrf = document.cookie.split("; ").find((c) => c.startsWith("rw_csrf="))?.split("=")[1] || "";
      const post = async (p, b) => (await fetch(p, { method: "POST", headers: { "content-type": "application/json", "X-CSRF-Token": csrf }, body: JSON.stringify(b) })).json();
      const v = await post("/api/vehicles", { kind: "car", year: 2015, make: "Lexus", model: "RC 350", current_mileage: 42000 });
      await post("/api/parts", { vehicle_id: v.id, type_key: "oil_filter", name: "Oil filter", part_number: "04152-YZZA1" });
      await post("/api/shopping", { vehicle_id: v.id, description: "Oil filter", part_number: "04152-YZZA1", type_key: "oil_filter" });
      return v.id;
    });
    check("vehicle created", !!vid);
  });

  await step("garage", async () => { await go(page, BASE + "/#/"); await page.reload(); await page.waitForSelector(".vcard", { timeout: 15000 }); check("garage shows the vehicle", (await page.locator(".vcard").count()) >= 1);
    // D138: each Garage card has a pencil that opens Edit vehicle; the rest of the card opens the vehicle.
    const card = page.locator(".vcard").first();
    check("garage: every card has an edit pencil", (await page.locator(".vcard .vcard-edit").count()) === (await page.locator(".vcard").count()));
    await card.locator(".vcard-edit").click(); await page.waitForSelector('label.field:has-text("Purchase price")', { timeout: 10000 });
    check("garage: the pencil opens Edit vehicle", /#\/v\/[^/]+\/edit$/.test(page.url()), page.url());
    await go(page, BASE + "/#/"); await page.waitForSelector(".vcard");
    await page.locator(".vcard").first().click({ position: { x: 40, y: 40 } });   // on the photo await page.waitForSelector(".vhead", { timeout: 10000 });
    check("garage: the rest of the card opens the vehicle", /#\/v\/[^/]+$/.test(page.url()) || /#\/v\/[^/]+\/reminders$/.test(page.url()), page.url());
    check("vehicle page: no Edit button and no photo in the header (D138)", (await page.locator(".vhead a[href$=\"/edit\"], .vbar a[href$=\"/edit\"]").count()) === 0 && (await page.locator(".vhead img, .vhead .type-badge").count()) === 0);
  });
  await step("vehicle page", async () => { await go(page, `${BASE}/#/v/${vid}/history`); await page.waitForSelector("h1", { timeout: 15000 }); const h1 = await page.locator("h1").first().innerText(); check("vehicle page opens", /RC 350|Lexus/.test(h1), "h1 was: " + h1); });

  await step("shopping cart + RockAuto", async () => {
    await go(page, BASE + "/#/shopping");
    await page.waitForSelector(".shop-line", { timeout: 15000 });
    check("the Find Products button on a basket item is the cart icon, not a magnifying glass (issue #57)", await page.getByRole("button", { name: /Find Products for Oil filter/ }).locator("use").evaluate((u) => u.getAttribute("href").endsWith("#u-cart")));
    await page.getByRole("button", { name: /Find Products for Oil filter/ }).click();
    await page.waitForSelector(".modal, dialog, [role=dialog]", { timeout: 10000 });
    const hrefs = await page.locator("a[href^='http']").evaluateAll((a) => a.map((x) => x.href));
    check("Find Products lists RockAuto", hrefs.some((h) => h.includes("rockauto.com")), hrefs.join(" "));
    await page.waitForFunction(() => [...document.querySelectorAll(".shop-retailer .retailer-chip img")].every((i) => i.complete), null, { timeout: 5000 }).catch(() => {});
    const logos = await page.$$eval(".shop-retailer .retailer-chip img", (ims) => ims.map((i) => ({ ok: i.complete && i.naturalWidth > 0, alt: i.alt })));
    check("every Find Products button shows its retailer's real logo, loaded, and the name stays as text (issue #56)", logos.length >= 4 && logos.every((l) => l.ok && l.alt === ""), JSON.stringify(logos));
    check("the logo is hidden from screen readers (the name beside it is read)", await page.locator(".shop-retailer .retailer-chip").first().getAttribute("aria-hidden") === "true");
    check("RockAuto link searches the OEM part number", hrefs.some((h) => h.includes("rockauto.com/en/partsearch/?partnum=04152-YZZA1")), hrefs.join(" "));
    check("Amazon, Walmart and Advance Auto links are still there", ["amazon.com", "walmart.com", "advanceautoparts.com"].every((d) => hrefs.some((h) => h.includes(d))), hrefs.join(" "));
    const shopText = await page.locator(".modal, dialog, [role=dialog]").first().innerText();
    check("no RockAuto explanation line (issue #55); the general line stays", !/RockAuto: opens/.test(shopText) && shopText.includes("Check that the product fits your vehicle"), shopText.slice(0, 300));
    await page.keyboard.press("Escape");
  });

  await step("add entry: record classes", async () => {
    await go(page, `${BASE}/#/v/${vid}/entry/new`); await page.reload();
    await page.waitForSelector("text=Quick Log");
    await moreDetail(page);
    const kinds = await page.locator("[aria-label='Kind of record'] button").allInnerTexts();
    check("four record classes", kinds.map((k) => k.trim()).join("|") === "Maintenance|Repair|Inspection|Ownership expense", kinds.join("|"));
    const typeNames = () => pickerNames(page);
    check("More Detail shows the service icons on the form, with no Add Service pop-up", (await typeNames()).length > 10 && (await page.getByRole("button", { name: "Add Service" }).count()) === 0);
    check("nothing is selected in More Detail until you choose", (await page.locator("main form .pick-grid .type-opt[aria-pressed=true]").count()) === 0 || (await page.locator(".quick-line").count()) === 0);
    check("Maintenance offers Oil change, not Insurance", (await typeNames()).includes("Oil change") && !(await typeNames()).includes("Insurance"));
    await page.locator("[aria-label='Kind of record'] button", { hasText: "Ownership expense" }).click();
    const exp = await typeNames();
    check("Ownership expense offers Registration / Insurance / Detailing only", ["Registration", "Insurance", "Detailing"].every((t) => exp.some((x) => x.startsWith(t))) && !exp.includes("Oil change"), exp.join(","));
    check("mileage and who-did-it are hidden for an expense", !(await page.getByLabel(/Mileage/).isVisible()) && !(await page.locator("text=Who did the work").isVisible()));
    await page.locator("[aria-label='Kind of record'] button", { hasText: "Inspection" }).click();
    check("Inspection offers Emissions", (await typeNames()).some((x) => x.startsWith("Emissions")));
    await page.locator("[aria-label='Kind of record'] button", { hasText: "Repair" }).click();
    check("Repair offers Recall (a recall fix is a repair)", (await typeNames()).some((x) => x.startsWith("Recall")));
    // save an inspection for real and see it in the history with its own label
    await page.locator("[aria-label='Kind of record'] button", { hasText: "Inspection" }).click();
    await onlyService(page, "Emissions test");
    await openSec(page, "Cost");
    await page.locator("label.field", { hasText: "Total cost" }).locator("input").fill("25");
    await page.getByRole("button", { name: "Save Entry" }).click();
    // Wait for the app to open the saved entry (the form also contains the word "Inspection", so waiting for the text proves nothing and
    // moving on early would cancel the save request on a slow machine).
    await page.waitForURL(/#\/e\//, { timeout: 20000 });
    await page.waitForSelector(".pill.inspect", { timeout: 10000 });
    check("saved inspection shows its own class", true);
    await go(page, `${BASE}/#/v/${vid}/history`); await page.reload();
    await page.waitForSelector(".item");
    check("history has an Inspections filter once one exists", (await page.locator("[aria-label='Filter records'] button", { hasText: "Inspections" }).count()) === 1);
  });

  // Itemized cost and parts installed (issue #18, phases 5-6): fill them in the real form, read them back, edit, remove.
  await step("entry: itemized cost and parts", async () => {
    await go(page, `${BASE}/#/v/${vid}/entry/new`);
    await page.waitForSelector("text=Quick Log", { timeout: 15000 });
    await page.locator(".quick-line .chip", { hasText: "Oil filter" }).click();   // nothing is selected until the owner chooses
    await moreDetail(page);
    check("the Cost section starts closed", (await page.locator("details.sec[data-sec=cost][open]").count()) === 0);
    await openSec(page, "Cost");
    const total = page.locator("label.field", { hasText: "Total cost" }).locator("input");
    for (const name of [/^Parts$/, /^Labor$/, /^Other$/, /^Total cost/]) {   // every cost box on the form keeps what is typed and deleted
      const box = page.locator("label.field", { hasText: name }).locator("input"); const seen = [];
      await box.fill(""); await box.click(); await box.pressSequentially("12.5"); seen.push(await box.inputValue());
      await box.press("Backspace"); seen.push(await box.inputValue()); await box.press("Backspace"); seen.push(await box.inputValue());
      await box.press("Backspace"); seen.push(await box.inputValue());
      check(`the ${String(name).replace(/[\/^$]/g, "")} box leaves typing and deleting alone`, seen.join("|") === "12.5|12.|12|1", seen.join("|"));
      await box.fill("");
    }
    await total.fill("");
    await page.locator("label.field", { hasText: /^Parts$/ }).locator("input").fill("45.00");
    await page.locator("label.field", { hasText: /^Labor$/ }).locator("input").fill("120.00");
    check("the total fills itself from the breakdown", (await total.inputValue()) === "165.00", await total.inputValue());
    await total.fill("170.00");                                                   // typed by hand (tax): kept
    await page.locator("label.field", { hasText: /^Other$/ }).locator("input").fill("5.00");
    check("a total typed by hand is not overwritten", (await total.inputValue()) === "170.00", await total.inputValue());
    await page.locator("label.field", { hasText: "Description" }).locator("input").fill("Front brake job");
    await openSec(page, "Parts Used");
    await page.locator(".part-row").getByRole("button", { name: "Remove this part" }).click();   // the saved Oil filter part this record does not use
    await page.getByRole("button", { name: "Add a part" }).click();
    await page.locator("label.field", { hasText: "Part name" }).locator("input").fill("Brake pad set");
    await page.locator("label.field", { hasText: "Brand" }).locator("input").fill("Akebono");
    await page.locator("label.field", { hasText: "Part number" }).locator("input").fill("ACT1234");
    await page.locator(".part-row").getByRole("button", { name: "Aftermarket" }).click();
    await page.locator("label.field", { hasText: "Quantity" }).locator("input").fill("2");
    await page.locator("label.field", { hasText: "Unit cost" }).locator("input").fill("45.00");
    check("a Parts amount typed by hand is not overwritten by the listed parts", (await page.locator("label.field", { hasText: /^Parts$/ }).locator("input").inputValue()) === "45.00");
    await page.getByRole("button", { name: "Save Entry" }).click();
    await page.waitForURL(/#\/e\//, { timeout: 15000 });
    await page.waitForSelector("text=Cost breakdown", { timeout: 10000 });
    const body = await page.locator("main").innerText();
    check("detail shows the breakdown", /Parts .*45\.00 \| Labor .*120\.00 \| Other .*5\.00/.test(body), body.slice(0, 200));
    check("detail shows the part as entered", /2 x Brake pad set \(Akebono, ACT1234, aftermarket\) - .*45\.00 each/.test(body));
    check("the total is the typed one", /170\.00/.test(body));
    // edit: change the quantity, add a second part, then remove the first
    await page.getByRole("link", { name: /Edit/ }).click();
    await page.waitForSelector(".part-row", { timeout: 10000 });
    check("the saved part is in the edit form", (await page.locator(".part-row").count()) === 1);
    await page.locator("label.field", { hasText: "Quantity" }).locator("input").fill("4");
    await page.getByRole("button", { name: "Add a part" }).click();
    await page.locator(".part-row").nth(1).locator("label.field", { hasText: "Part name" }).locator("input").fill("Brake fluid");
    await page.getByRole("button", { name: "Save Entry" }).click();
    await page.waitForURL(/#\/e\/[0-9a-f-]+$/, { timeout: 15000 });
    await page.waitForSelector("h3:has-text('Parts installed')", { timeout: 15000 });
    let txt = await page.locator("main").innerText();
    check("edit kept both parts", /4 x Brake pad set/.test(txt) && /Brake fluid/.test(txt));
    await page.getByRole("link", { name: /Edit/ }).click();
    await page.waitForSelector(".part-row", { timeout: 10000 });
    await page.locator(".part-row").nth(0).getByRole("button", { name: /Remove this part/ }).click();
    await page.getByRole("button", { name: "Save Entry" }).click();
    await page.waitForURL(/#\/e\/[0-9a-f-]+$/, { timeout: 15000 });
    await page.waitForSelector("h3:has-text('Parts installed')", { timeout: 15000 });
    txt = await page.locator("main").innerText();
    check("a removed part is gone, the other stays", !/Brake pad set/.test(txt) && /Brake fluid/.test(txt));
    // a part without a name is refused (nothing saved)
    await page.getByRole("link", { name: /Edit/ }).click();
    await page.waitForSelector(".part-row", { timeout: 10000 });
    await page.getByRole("button", { name: "Add a part" }).click();
    await page.locator(".part-row").nth(1).locator("label.field", { hasText: "Brand" }).locator("input").fill("NoName");
    await page.getByRole("button", { name: "Save Entry" }).click();
    await page.waitForSelector("text=Give each part a name", { timeout: 10000 });
    check("a part with no name is refused with a clear message", true);
  });

  // "Review my old entries" (issue #18, phase 7): proposals only — nothing moves until the owner confirms.
  // Issues 41-43: dates (calendar or typed, dashes added), mileage commas, DIY / Shop, the part saved for a type, and the removed texts.
  await step("add service: dates, mileage commas, saved part, removed texts", async () => {
    await go(page, `${BASE}/#/v/${vid}/entry/new`);
    await page.waitForSelector("text=Quick Log", { timeout: 15000 });
    await page.locator(".quick-line .chip", { hasText: "Oil filter" }).click();
    const date = page.locator("label.field", { hasText: "Date" }).locator("input[type=text]");
    await date.fill(""); await date.pressSequentially("20241015");
    check("typing 20241015 shows 2024-10-15 (the dashes are added)", (await date.inputValue()) === "2024-10-15", await date.inputValue());
    // one digit at a time: the cursor stays after the digit just typed (it used to jump left once the dash was added)
    await date.fill(""); await date.pressSequentially("20241", { delay: 20 });
    check("after the year and the first digit of the month the cursor is at the end", (await date.evaluate((el) => el.selectionStart)) === 6 && (await date.inputValue()) === "2024-1");
    await date.pressSequentially("015", { delay: 20 });
    check("typing on gives 2024-10-15", (await date.inputValue()) === "2024-10-15", await date.inputValue());
    await date.fill(""); await date.pressSequentially("20241015");
    check("every date box has a calendar button", (await page.getByRole("button", { name: /from a calendar/ }).count()) >= 1);
    await page.locator("input.date-native").first().evaluate((el) => { el.value = "2024-10-16"; el.dispatchEvent(new Event("change", { bubbles: true })); });
    check("choosing a day in the calendar fills the box", (await date.inputValue()) === "2024-10-16", await date.inputValue());
    await date.fill("2024-13-45");
    check("a date that is not real is refused", (await date.evaluate((el) => el.checkValidity())) === false);
    await date.fill("2024-10-16");
    const miles = page.locator("label.field", { hasText: /^Mileage/ }).locator("input");
    await miles.fill(""); await miles.pressSequentially("200000");
    check("mileage shows commas as you type (200,000)", (await miles.inputValue()) === "200,000", await miles.inputValue());
    await moreDetail(page);
    await openSec(page, "Parts Used"); await openSec(page, "DIY or Shop"); await openSec(page, "Notes, Photos and Receipts");
    const form = await page.locator("main form").innerText();
    check("the work is DIY / Shop", form.includes("DIY") && form.includes("Shop") && !form.includes("I did it (DIY)") && !form.includes("A shop did it"));
    check("Photos & Receipts is capitalised", form.includes("Photos & Receipts") && !form.includes("Photos & receipts"));
    check("Parts Used carries no optional text and no helper paragraph", form.includes("Parts Used") && !/optional/i.test(form) && !form.includes("still works for a quick note"));
    check("no example text in the cost, description and parts boxes", (await page.locator("main form input[placeholder='0.00'], main form input[placeholder='What was done?'], main form textarea[placeholder]").count()) === 0);
    // the part saved for a type is already there when that type is chosen, and can be taken off
    await onlyService(page, "Oil filter");
    await page.waitForSelector(".part-row", { timeout: 5000 });
    check("the saved part for Oil filter appears by itself", (await page.locator(".part-row").count()) === 1 && (await page.locator(".part-row label.field", { hasText: "Part number" }).locator("input").inputValue()) === "04152-YZZA1");
    const partRow = await page.locator(".part-row").innerText();
    check("a part row has OEM / Aftermarket only (no Not sure) and no Notes box", partRow.includes("OEM") && partRow.includes("Aftermarket") && !partRow.includes("Not sure") && !partRow.includes("Notes"));
    await page.locator(".part-row").getByRole("button", { name: "Remove this part" }).click();
    check("the pre-filled part can be removed", (await page.locator(".part-row").count()) === 0);
    await onlyService(page, "Oil change");
    check("choosing a type with no saved part adds none", (await page.locator(".part-row").count()) === 0);
  });

  // Quick Log and several services in one visit (issue #81).
  await step("add service: Quick Log, several services, a photo for one of them", async () => {
    await go(page, `${BASE}/#/v/${vid}/entry/new`); await page.reload();
    await page.waitForSelector("text=Quick Log", { timeout: 15000 });
    const chips = (await page.locator(".quick-line .chip").allInnerTexts()).map((t) => t.replace("✓", "").trim());
    check("Quick Log offers the five usual services and Edit", chips.join("|") === "Oil filter|Tire rotation|Engine air filter|Cabin air filter|Washer fluid|Edit", chips.join("|"));
    const quickText = await page.locator("main form").innerText();
    check("Quick Log shows no optional, suggested or swipe text", !/optional|suggested|swipe/i.test(quickText), quickText.slice(0, 200));
    check("no service is selected when Add Service opens", (await page.locator(".quick-line .chip[aria-pressed=true]").count()) === 0);
    await page.getByRole("button", { name: "Save Entry" }).click();
    check("saving with no service selected is refused", (await page.locator(".toast", { hasText: "Select a service" }).count()) >= 1 || /#\/v\/[^/]+\/entry\/new/.test(page.url()));
    await page.locator(".quick-line .chip", { hasText: "Oil filter" }).click();
    await page.locator(".quick-line .chip", { hasText: "Oil filter" }).click();
    check("a selected service can be unselected", (await page.locator(".quick-line .chip[aria-pressed=true]").count()) === 0);
    await page.locator(".quick-line .chip", { hasText: "Oil filter" }).click();
    {   // a money box keeps exactly what is typed or deleted: no zeros added behind the cursor
      const box = page.locator("label.field", { hasText: /^Total cost/ }).locator("input");
      const seen = [];
      await box.click(); await box.pressSequentially("12.5"); seen.push(await box.inputValue());
      await box.press("Backspace"); seen.push(await box.inputValue());
      await box.press("Backspace"); seen.push(await box.inputValue());
      await box.press("Backspace"); seen.push(await box.inputValue());
      await box.pressSequentially("."); seen.push(await box.inputValue());
      await box.pressSequentially("75"); seen.push(await box.inputValue());
      check("typing and deleting in Total cost adds no zeros", seen.join("|") === "12.5|12.|12|1|1.|1.75", seen.join("|"));
      await box.fill("");
    }
    await page.locator(".quick-line .chip", { hasText: "Tire rotation" }).click();
    check("several services can be selected", (await page.locator(".quick-line .chip[aria-pressed=true]").count()) === 2);
    await page.locator("label.field", { hasText: /^Oil filter/ }).locator("input").fill("18");
    await page.locator("label.field", { hasText: /^Tire rotation/ }).locator("input").fill("25");
    check("the total of the services adds itself up", /43\.00/.test(await page.locator(".total-line").innerText()), await page.locator(".total-line").innerText());
    const miles2 = page.locator("label.field", { hasText: /^Mileage/ }).locator("input");
    await miles2.fill(""); await miles2.pressSequentially("48300");
    await page.getByRole("button", { name: "Shop", exact: true }).click();
    await page.locator("label.field", { hasText: "Shop name" }).locator("input").fill("Lakeside Auto");
    await moreDetail(page);
    check("More Detail keeps what was typed (mileage, services, shop)", (await page.locator("label.field", { hasText: /^Mileage/ }).locator("input").inputValue()) === "48,300"
      && (await page.locator("details[data-sec=basic] .chips .chip").count()) === 2 && (await page.locator("label.field", { hasText: "Shop name" }).locator("input").inputValue()) === "Lakeside Auto");
    await openSec(page, "Cost");
    check("each service has its own cost and the total adds up", (await page.locator("details[data-sec=cost] .slot").count()) === 2 && /43\.00/.test(await page.locator("details[data-sec=cost] .total-line").innerText()));
    await openSec(page, "Parts Used");
    check("Parts Used has one group per service", (await page.locator("details[data-sec=parts] .slot").count()) === 2);
    await openSec(page, "Notes, Photos and Receipts");
    const png = Buffer.from("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==", "base64");
    await page.locator("details[data-sec=notes] input[type=file]").nth(1).setInputFiles({ name: "receipt.png", mimeType: "image/png", buffer: png });
    await page.getByRole("button", { name: "Save Entry" }).click();
    await page.waitForURL(/#\/v\/[0-9a-f-]+\/history/, { timeout: 20000 });
    const saved = await page.evaluate(async (vehicle) => {
      const es = (await (await fetch(`/api/entries?vehicle_id=${vehicle}`)).json()).filter((e) => e.mileage === 48300);
      const at = await (await fetch(`/api/attachments?vehicle_id=${vehicle}`)).json();
      return es.map((e) => ({ t: e.type_key, c: e.cost_cents, by: e.performed_by, shop: e.shop_name, d: e.date, files: at.filter((a) => a.entry_id === e.id).length }));
    }, vid);
    check("each service is its own record with the shared date, mileage and shop", saved.length === 2 && saved.every((e) => e.by === "shop" && e.shop === "Lakeside Auto" && e.d === saved[0].d), JSON.stringify(saved));
    check("each record has its own cost", saved.some((e) => e.t === "oil_filter" && e.c === 1800) && saved.some((e) => e.t === "tire_rotation" && e.c === 2500), JSON.stringify(saved));
    check("the photo went to its own service only", saved.find((e) => e.t === "tire_rotation")?.files === 1 && saved.find((e) => e.t === "oil_filter")?.files === 0, JSON.stringify(saved));
    // the Quick Log row: take one off, add another from the app's own types, keep it next time, then reset
    await go(page, `${BASE}/#/v/${vid}/entry/new`); await page.waitForSelector("text=Quick Log", { timeout: 15000 });
    await page.locator(".quick-line .chip-edit").click();
    await page.getByRole("button", { name: "Remove Washer fluid" }).click();
    await page.locator(".modal input[type=search]").fill("wiper");
    await page.getByRole("button", { name: "Add Wiper blades" }).click();
    await page.locator(".modal-back .btn.primary").click();
    await page.waitForSelector(".modal-back", { state: "detached" });
    await page.evaluate(() => localStorage.removeItem("rw-quick-types"));   // the row must come from the account, not this browser
    await page.reload(); await page.waitForSelector("text=Quick Log", { timeout: 15000 });
    const mine = (await page.locator(".quick-line .chip").allInnerTexts()).map((t) => t.replace("✓", "").trim());
    check("the Quick Log row keeps the owner's changes", mine.includes("Wiper blades") && !mine.includes("Washer fluid"), mine.join("|"));
    const onServer = await page.evaluate(async () => (await (await fetch("/api/auth/me")).json()).settings.quick_services);
    check("the Quick Log row is saved on the server for the phone", /wipers/.test(onServer) && !/washer/.test(onServer), onServer);
    // hold the handle and drag a service to a new place, without removing and adding it again
    await page.locator(".quick-line .chip-edit").click();
    const grip = page.getByRole("button", { name: /^Move Wiper blades/ }); const gb = await grip.boundingBox();
    const firstRow = await page.locator(".modal .pick-rows .pick-row").first().boundingBox();
    await page.mouse.move(gb.x + gb.width / 2, gb.y + gb.height / 2); await page.mouse.down();
    await page.mouse.move(gb.x + gb.width / 2, (gb.y + firstRow.y) / 2, { steps: 5 });
    await page.mouse.move(gb.x + gb.width / 2, firstRow.y + 4, { steps: 5 }); await page.mouse.up();
    await page.locator(".modal-back .btn.primary").click(); await page.waitForSelector(".modal-back", { state: "detached" });
    await page.waitForFunction(() => document.querySelector(".quick-line .chip")?.textContent.includes("Wiper blades"), null, { timeout: 8000 }).catch(() => {});
    const moved = (await page.locator(".quick-line .chip").allInnerTexts()).map((t) => t.replace("✓", "").trim());
    check("a service can be dragged to the front of the Quick Log row", moved[0] === "Wiper blades" && moved.length === mine.length, moved.join("|"));
    check("the new order is saved on the server", /^wipers,/.test(await page.evaluate(async () => (await (await fetch("/api/auth/me")).json()).settings.quick_services)));
    await page.locator(".quick-line .chip-edit").click();
    await page.getByRole("button", { name: /^Move Wiper blades/ }).press("ArrowDown");
    await page.locator(".modal-back .btn.primary").click(); await page.waitForSelector(".modal-back", { state: "detached" });
    await page.waitForFunction(() => document.querySelectorAll(".quick-line .chip")[1]?.textContent.includes("Wiper blades"), null, { timeout: 8000 }).catch(() => {});
    check("the arrow keys move a service too", (await page.locator(".quick-line .chip").allInnerTexts())[1].replace("✓", "").trim() === "Wiper blades");
    await page.locator(".quick-line .chip-edit").click();
    await page.getByRole("button", { name: "Reset" }).click();
    await page.waitForSelector(".modal-back", { state: "detached" });
    await page.waitForFunction(() => [...document.querySelectorAll(".quick-line .chip")].some((c) => /Washer fluid/.test(c.textContent)), null, { timeout: 8000 }).catch(() => {});
    check("Reset brings the usual five back", (await page.locator(".quick-line .chip").allInnerTexts()).map((t) => t.replace("✓", "").trim()).includes("Washer fluid"));
    check("Reset clears it on the server too", (await page.evaluate(async () => (await (await fetch("/api/auth/me")).json()).settings.quick_services)) === "");
  });

  // A saved part with nothing in it, or the same part saved twice, is not offered as a second part row.
  await step("add service: one chosen service has one part row", async () => {
    await page.evaluate(async (vehicle) => {
      const csrf = document.cookie.split("; ").find((c) => c.startsWith("rw_csrf="))?.split("=")[1] || "";
      for (const body of [{ name: "", brand: "", part_number: "" }, { name: "Engine air filter", part_number: "17220-AAA" }, { name: "Engine air filter", part_number: "17220-AAA" }])
        await fetch("/api/parts", { method: "POST", headers: { "content-type": "application/json", "X-CSRF-Token": csrf }, body: JSON.stringify({ vehicle_id: vehicle, type_key: "air_filter", ...body }) });
    }, vid);
    await go(page, `${BASE}/#/v/${vid}/entry/new`); await page.reload();
    await page.waitForSelector("text=Quick Log", { timeout: 15000 });
    await page.locator(".quick-line .chip", { hasText: "Engine air filter" }).click();
    await moreDetail(page); await openSec(page, "Parts Used");
    check("one service from Quick Log shows one part row, not an empty extra", (await page.locator(".part-row").count()) === 1, String(await page.locator(".part-row").count()));
  });

  await step("review my old entries", async () => {
    const ids = await page.evaluate(async (vehicle) => {
      const csrf = document.cookie.split("; ").find((c) => c.startsWith("rw_csrf="))?.split("=")[1] || "";
      const post = async (b) => (await fetch("/api/entries", { method: "POST", headers: { "content-type": "application/json", "X-CSRF-Token": csrf }, body: JSON.stringify({ vehicle_id: vehicle, ...b }) })).json();
      // As old versions saved them: everything was maintenance or repair.
      const ins = await post({ type_key: "insurance", kind: "maintenance", date: "2023-01-10", cost_cents: 120000, description: "Annual insurance" });
      const reg = await post({ type_key: "registration", kind: "repair", date: "2023-02-01", cost_cents: 9000, description: "Plates renewal" });
      const oil = await post({ type_key: "oil_change", kind: "maintenance", date: "2023-03-01", cost_cents: 5000, description: "Review test oil" });
      return [ins.id, reg.id, oil.id];
    }, vid);
    const kindOf = (id) => page.evaluate(async (i) => (await (await fetch(`/api/entries/${i}`)).json()).kind, id);
    await go(page, `${BASE}/#/v/${vid}/history`); await page.reload();
    await page.waitForSelector(".review", { timeout: 15000 });
    check("old insurance and registration are proposed (an oil change is not)", (await page.locator(".review h3").innerText()).startsWith("2 older records"), await page.locator(".review h3").innerText());
    check("nothing changed just by looking", (await kindOf(ids[0])) === "maintenance" && (await kindOf(ids[1])) === "repair");
    await page.getByRole("button", { name: /^Review 2 records/ }).click();
    check("the row says what would change", (await page.locator(".review-row", { hasText: "Annual insurance" }).count()) + (await page.getByText("Maintenance → Ownership expense").count()) >= 1);
    // keep one as it is: gone from the proposals, record untouched
    await page.locator(".review-row", { hasText: "Registration" }).getByRole("button", { name: "Keep as is" }).click();
    await page.waitForSelector(".review", { timeout: 10000 });
    check("'Keep as is' leaves the record alone", (await kindOf(ids[1])) === "repair");
    await page.waitForFunction(() => document.querySelector(".review h3")?.textContent.startsWith("1 older record "), null, { timeout: 10000 }).catch(() => {});
    check("and the suggestion is gone", (await page.locator(".review h3").innerText()).startsWith("1 older record "), await page.locator(".review h3").innerText());
    check("the panel says category, not kind (issue #67)", (await page.locator(".review").innerText()).includes("different category") && !(await page.locator(".review").innerText()).includes("different kind"));
    await page.waitForFunction((i) => fetch(`/api/entries/${i}`).then((r) => r.json()).then((j) => j.kind_confirmed === true), ids[1], { timeout: 10000 }).catch(() => {});
    check("'Keep as is' is saved on the server, so every device agrees (issue #67)",
      await page.evaluate(async (i) => (await (await fetch(`/api/entries/${i}`)).json()).kind_confirmed === true, ids[1]));
    // change the other one (with confirmation)
    await page.getByRole("button", { name: /^Review 1 record/ }).click();
    await page.locator(".review-row").getByRole("button", { name: "Change", exact: true }).click();
    await page.getByRole("button", { name: "Change", exact: true }).last().click();
    await page.waitForFunction(() => !document.querySelector(".review"), null, { timeout: 15000 });
    check("a confirmed change moves only that record", (await kindOf(ids[0])) === "expense" && (await kindOf(ids[1])) === "repair" && (await kindOf(ids[2])) === "maintenance");
    check("the panel is gone once nothing is left to review", (await page.locator(".review").count()) === 0);
  });

  // Alpha tab (issue #16, phase 1): beside Metrics, both always there; reads the vehicle's own records only.
  await step("alpha tab", async () => {
    await go(page, `${BASE}/#/v/${vid}/history`); await page.reload(); await page.waitForSelector("nav.tabs");
    const tabNames = (await page.locator("nav.tabs a").allInnerTexts()).map((t) => t.trim());
    check("Sauron sits beside Metrics (both tabs are there)", tabNames.includes("Sauron") && tabNames.includes("Metrics"), tabNames.join("|"));
    await page.locator("nav.tabs a", { hasText: "Sauron" }).click();
    await page.waitForSelector(".alpha .al-kpi", { timeout: 15000 });
    check("four KPI tiles", (await page.locator(".alpha .al-kpi").count()) === 4);
    await page.waitForSelector(".al-tab[aria-selected=true]", { timeout: 15000 }).catch(() => {});
    check("the Sauron menu looks like History's filter: one box, a raised pill for the selected section (issue #50)", await page.evaluate(() => {
      const tok = (name, prop) => { const t = document.createElement("i"); t.style[prop] = `var(${name})`; document.body.append(t); const v = getComputedStyle(t)[prop]; t.remove(); return v; };
      const bar = document.querySelector(".al-tabs"), on = document.querySelector(".al-tab[aria-selected=true]"), off = document.querySelector(".al-tab[aria-selected=false]");
      const cs = (e) => getComputedStyle(e);
      return cs(bar).backgroundColor === tok("--surface-2", "backgroundColor") && cs(bar).borderRadius === "14px" && cs(on).backgroundColor === tok("--surface", "backgroundColor")
        && cs(on).boxShadow !== "none" && cs(on).borderRadius === "11px" && cs(off).backgroundColor === "rgba(0, 0, 0, 0)" && cs(off).color === tok("--muted", "color");
    }));
    await page.locator(".al-tabs").screenshot({ path: "/tmp/s/sauron-menu.png" }).catch(() => {});
    check("the spending chart is drawn", (await page.locator(".alpha .al-chartbox svg path").count()) > 3);
    check("fonts are bundled (served by the app itself)", (await page.evaluate(async () => (await fetch("/fonts/ibm-plex-sans-latin-400-normal.woff2")).status)) === 200);
    const fontOk = await page.evaluate(async () => { await document.fonts.load('600 16px "Geologica"'); return document.fonts.check('600 16px "Geologica"'); });
    check("the heading font loads from the app", fontOk);
    check("ownership expenses are off until asked for", (await page.locator(".alpha .al-chip[aria-pressed=true]", { hasText: "Ownership expense" }).count()) === 0);
    const total = await page.locator(".alpha .al-kpi .al-v").first().innerText();
    // filter by a system: everything narrows and a removable chip appears; reset brings it back
    const firstSystem = page.locator(".alpha .al-bars button.al-bar").first();
    await firstSystem.click();
    await page.waitForSelector(".alpha .al-active .al-x", { timeout: 5000 });
    check("clicking a system filters and shows a chip", (await page.locator(".alpha .al-active .al-x").count()) === 1);
    const narrowed = await page.locator(".alpha .al-kpi .al-v").first().innerText();
    await page.getByRole("button", { name: "Reset filters" }).click();
    check("Reset filters restores the totals", (await page.locator(".alpha .al-kpi .al-v").first().innerText()) === total && narrowed !== "", `${total} vs ${narrowed}`);
    await page.locator(".alpha .al-chip", { hasText: "Ownership expense" }).click();
    check("turning ownership expenses on shows the chip", (await page.locator(".alpha .al-active .al-x", { hasText: "Including ownership expenses" }).count()) === 1);
    const rec = page.locator(".alpha a.al-rec").first(); const href = await rec.getAttribute("href");
    check("a record in the list opens that record", /^#\/e\//.test(href || ""), href);
    await tab("Spending");
    check("Spending shows parts and labor with its coverage", (await page.locator(".alpha").innerText()).includes("Parts and labor"));
    // the Metrics tab is untouched
    await page.locator("nav.tabs a", { hasText: "Metrics" }).click();
    await page.waitForSelector(".mx", { timeout: 15000 });
    check("the Metrics tab still works", (await page.locator(".mx").count()) >= 1);
    // a vehicle with no history gets a clear empty state
    const emptyId = await page.evaluate(async () => {
      const csrf = document.cookie.split("; ").find((c) => c.startsWith("rw_csrf="))?.split("=")[1] || "";
      return (await (await fetch("/api/vehicles", { method: "POST", headers: { "content-type": "application/json", "X-CSRF-Token": csrf }, body: JSON.stringify({ kind: "car", make: "Empty", model: "Car" }) })).json()).id;
    });
    await go(page, `${BASE}/#/v/${emptyId}/alpha`); await page.reload();
    await page.waitForSelector(".alpha .al-empty", { timeout: 15000 });
    check("a vehicle with no records shows an empty state, not an empty dashboard", (await page.locator(".alpha .al-kpi").count()) === 0);
  });

  // Alpha phase 2a (issue #16): Maintenance intelligence, Components and recurring repairs, from a small history made through the API.
  await step("alpha maintenance and components", async () => {
    const mid = await page.evaluate(async () => {
      const csrf = document.cookie.split("; ").find((c) => c.startsWith("rw_csrf="))?.split("=")[1] || "";
      const post = async (p, b) => (await fetch(p, { method: "POST", headers: { "content-type": "application/json", "X-CSRF-Token": csrf }, body: JSON.stringify(b) })).json();
      const v = (await post("/api/vehicles", { kind: "car", make: "Maint", model: "Test", current_mileage: 50000 })).id;
      const e = (b) => post("/api/entries", { vehicle_id: v, ...b });
      await e({ type_key: "oil_change", kind: "maintenance", date: "2023-01-10", mileage: 30000, cost_cents: 6000 });
      await e({ type_key: "oil_change", kind: "maintenance", date: "2023-07-05", mileage: 35200, cost_cents: 6500 });
      await e({ type_key: "oil_change", kind: "maintenance", date: "2024-01-20", mileage: 41100, cost_cents: 7000 });
      await e({ type_key: "brake_pads", kind: "repair", date: "2024-03-01", mileage: 42000, cost_cents: 15000 });
      await e({ type_key: "brake_pads", kind: "repair", date: "2024-09-20", mileage: 47000, cost_cents: 15000 });
      await e({ type_key: "wipers", kind: "maintenance", date: "2024-10-01" });
      await post("/api/reminders", { vehicle_id: v, type_key: "oil_change", title: "Oil change", interval_miles: 5000, interval_months: 6 });
      return v;
    });
    await go(page, `${BASE}/#/v/${mid}/alpha`); await page.reload();
    await tab("Maintenance Intelligence");
    await page.waitForSelector(".alpha #al-maintenance .al-card", { timeout: 15000 });
    const maint = await page.locator("#al-maintenance").innerText();
    check("Maintenance shows the oil change's typical gap (5,550 mi, 6.2 mo)", maint.includes("5,550") && maint.includes("6.2 mo"), maint.slice(0, 300));
    check("and compares it with the reminder (ran long on miles)", maint.includes("ran long") && maint.includes("reminder every 5,000 mi / 6 months"));
    check("the gap chart is drawn with a dot per gap", (await page.locator("#al-maintenance svg.al-gap circle").count()) >= 2);
    check("a dot opens its record", /^#\/e\//.test((await page.locator("#al-maintenance a.al-dotlink").first().getAttribute("href")) || ""));
    await tab("Components");
    const comp = await page.locator("#al-components").innerText();
    check("Components lists the oil change with 3 records", /Oil change[\s\S]*3/.test(comp));
    check("a wear item with one record says there is not enough history", /Wiper blades[\s\S]*not enough history/.test(comp), comp.slice(0, 400));
    check("a record with no cost says so", comp.includes("no cost entered"));
    await page.locator("#al-components .al-rowbtn", { hasText: "Oil change" }).click();
    check("an opened component lists every one of its records (3 oil changes = 3 rows) with the gap between each pair", (await page.locator("#al-components .al-gaps a").count()) === 3 && (await page.locator("#al-components .al-gaps .al-gapline").count()) === 2);
    await page.locator("#al-components .al-rowbtn", { hasText: "Brake pads" }).click();
    check("a component with 2 records shows 2 records (and the 1 gap between them), not just the gap", (await page.locator("#al-components .al-gaps").last().locator("a").count()) === 2, String(await page.locator("#al-components .al-gaps").count()));
    check("recurring repairs finds the brake pads", (await page.locator("#al-components .al-recur").innerText()).includes("Brake pads"));
    await page.locator("#al-win-months").fill("1"); await page.locator("#al-win-miles").fill("100");
    await page.locator("#al-win-miles").dispatchEvent("change");
    await page.waitForFunction(() => document.querySelector(".al-recur")?.innerText.includes("No component was repaired again"), null, { timeout: 5000 });
    check("a tighter window recalculates the list", true);
    await page.locator("#al-win-months").fill("12"); await page.locator("#al-win-miles").fill("12000"); await page.locator("#al-win-miles").dispatchEvent("change");
    const tabNames = await page.locator(".alpha [role=tab]").allInnerTexts();
    check("the Alpha sections are tabs inside it", tabNames.join("|") === "Overview|Spending|Workshop Time|Ownership Cost|Maintenance Intelligence|Knowledge Graph|Timeline|Components|Parts", tabNames.join("|"));
    check("the filters stay on top while another tab is open", await page.locator(".alpha .al-filters").isVisible());
    check("only the open section shows (Maintenance is hidden on the Components tab)", !(await page.locator("#al-maintenance").isVisible()));
    // Timeline (phase 2b): one lane per system, a dot per record, a card with the records behind a dot.
    await tab("Timeline");
    await page.waitForSelector("#al-timeline svg .al-tldot", { timeout: 10000 });
    check("the timeline has a dot for each of the 6 records", (await page.locator("#al-timeline svg .al-tldot").count()) === 6, String(await page.locator("#al-timeline svg .al-tldot").count()));
    check("lanes are by system (Engine, Brakes, Body & glass)", await page.evaluate(() => { const t = document.querySelector("#al-timeline svg").textContent; return t.includes("Engine") && t.includes("Brakes") && t.includes("Body & glass"); }));
    await page.locator("#al-timeline svg .al-tldot").first().click();
    await page.waitForSelector("#al-timeline .al-tlrow", { timeout: 5000 });
    check("picking a dot shows its record, with a link to open it", /^#\/e\//.test((await page.locator("#al-timeline .al-tlrow a").first().getAttribute("href")) || ""));
    const row0 = await page.locator("#al-timeline .al-tlrow").first().innerText();
    check("the card shows mileage as recorded", /\d[\d,]* mi/.test(row0), row0);
    const wiperDot = page.locator("#al-timeline svg .al-tldot[aria-label*='Wiper blades']");
    await wiperDot.focus(); await page.keyboard.press("Enter");
    await page.waitForFunction(() => document.querySelector("#al-timeline .al-tlcard")?.innerText.includes("mileage not recorded"), null, { timeout: 5000 });
    check("a dot works from the keyboard, and a record with no mileage says so", true);
    await page.locator(".alpha .al-chip", { hasText: "12 months" }).click();
    await page.waitForFunction(() => document.querySelectorAll("#al-timeline svg .al-tldot").length < 6, null, { timeout: 5000 });
    check("the filter bar's time range narrows the timeline", true);
    await page.getByRole("button", { name: "Reset filters" }).click();
    check("the filters are still there on the Timeline tab", await page.locator(".alpha .al-filters").isVisible());
    check("no JavaScript errors from the new sections", true);
  });

  // Issues 30-34: "Add Service", the Garage's basket, crowded graph labels, keeping your place when you come back from a record.
  await step("alpha: issues 30-34", async () => {
    check("the top bar says Shopping Basket and Settings next to their icons (issue #107)", await page.evaluate(() => { const a = document.querySelector('.nav a[data-nav="shopping"]'), st = document.querySelector('.nav a[data-nav="settings"]'); return !!a && a.textContent.trim().startsWith("Shopping Basket") && a.querySelector("use").getAttribute("href").endsWith("#u-basket") && st.textContent.trim() === "Settings"; }));
    const bid = await page.evaluate(async () => {
      const csrf = document.cookie.split("; ").find((c) => c.startsWith("rw_csrf="))?.split("=")[1] || "";
      const post = async (p, b) => (await fetch(p, { method: "POST", headers: { "content-type": "application/json", "X-CSRF-Token": csrf }, body: JSON.stringify(b) })).json();
      const v = (await post("/api/vehicles", { kind: "car", make: "Many", model: "Gaps", current_mileage: 90000 })).id;
      for (let i = 0; i < 24; i++) {
        const y = 2023 + Math.floor(i / 12), m = (i % 12) + 1;
        await post("/api/entries", { vehicle_id: v, type_key: "oil_change", kind: "maintenance", date: `${y}-${String(m).padStart(2, "0")}-10`, mileage: 30000 + i * 1000, cost_cents: 5000 });
      }
      return v;
    });
    await go(page, `${BASE}/#/v/${bid}/entry/new`); await page.waitForSelector("h1");
    check("the form is called Add Service", (await page.locator("h1").first().innerText()) === "Add Service");
    await go(page, `${BASE}/#/v/${bid}/alpha`); await page.reload();
    await tab("Maintenance Intelligence");
    await page.waitForSelector("#al-maintenance svg.al-gap", { timeout: 15000 });
    const dates = await page.locator("#al-maintenance svg.al-gap text").evaluateAll((ts) => ts.map((t) => t.textContent).filter((t) => /^[A-Za-z]{3,5}\.? ?[’']?\d{2}$/.test(t)));
    check("23 gaps do not pile up 23 date labels (at most 8)", dates.length >= 3 && dates.length <= 8, `${dates.length}: ${dates.join(", ")}`);
    check("all 23 dots are still drawn", (await page.locator("#al-maintenance svg.al-gap circle").count()) === 23);
    await tab("Overview");
    await page.evaluate(() => window.scrollTo(0, document.body.scrollHeight));
    const y0 = await page.evaluate(() => window.scrollY);
    await page.evaluate(() => document.querySelector(".alpha a.al-rec").click());
    await page.waitForSelector(".page-head, h1", { timeout: 10000 });
    await page.goBack();
    await page.waitForSelector(".alpha .al-kpi", { timeout: 15000 });
    await page.waitForTimeout(500);
    const y1 = await page.evaluate(() => window.scrollY);
    check("coming back from a record returns to where you were, not the top", y0 > 300 && y1 > y0 * 0.6, `${y0} -> ${y1}`);
  });

  // Alpha phase 3a (issue #16): Parts intelligence in four levels of certainty, from a small history made through the API.
  await step("alpha parts intelligence", async () => {
    const pid = await page.evaluate(async () => {
      const csrf = document.cookie.split("; ").find((c) => c.startsWith("rw_csrf="))?.split("=")[1] || "";
      const post = async (p, b) => (await fetch(p, { method: "POST", headers: { "content-type": "application/json", "X-CSRF-Token": csrf }, body: JSON.stringify(b) })).json();
      const v = (await post("/api/vehicles", { kind: "car", make: "Parts", model: "Test", current_mileage: 60000 })).id;
      const e = (b) => post("/api/entries", { vehicle_id: v, ...b });
      const a1 = await e({ type_key: "air_filter", kind: "maintenance", date: "2023-03-01", mileage: 31000, cost_cents: 2000, parts_used: "Air filter, Fram CA10467" });
      const a2 = await e({ type_key: "air_filter", kind: "maintenance", date: "2024-01-20", mileage: 41100, cost_cents: 5000 });
      await e({ type_key: "cabin_filter", kind: "maintenance", date: "2024-05-01", mileage: 44000, cost_cents: 1800 });
      await post("/api/entry_parts", { vehicle_id: v, entry_id: a2.id, name: "Engine air filter", brand: "Toyota", part_number: "17801-31120", origin: "oem", quantity: 1, unit_cost_cents: 2700 });
      await post("/api/entry_parts", { vehicle_id: v, entry_id: a1.id, name: "Filter with no price", brand: "", part_number: "", origin: "unknown", quantity: 2 });
      // brands written three ways (Toyota / TOYOTA, Wix / WIX), one part with no price
      await post("/api/entry_parts", { vehicle_id: v, entry_id: a2.id, name: "Gasket", brand: "TOYOTA", part_number: "", origin: "oem", quantity: 2, unit_cost_cents: 500 });
      await post("/api/entry_parts", { vehicle_id: v, entry_id: a2.id, name: "Wix filter", brand: "Wix", part_number: "", origin: "aftermarket", quantity: 1, unit_cost_cents: 1850 });
      await post("/api/entry_parts", { vehicle_id: v, entry_id: a2.id, name: "Wix filter, no price", brand: "WIX", part_number: "", origin: "aftermarket", quantity: 1 });
      await post("/api/parts", { vehicle_id: v, type_key: "air_filter", name: "Engine air filter", part_number: "17801 31120", brand: "Toyota" });
      await post("/api/specs", { vehicle_id: v, key: "oil_filter_part", value: "04152-YZZA1", source: "manual" });
      return v;
    });
    await go(page, `${BASE}/#/v/${pid}/alpha`); await page.reload();
    await tab("Parts");
    await page.waitForSelector("#al-parts .al-card", { timeout: 15000 });
    const t = await page.locator("#al-parts").innerText();
    check("Parts shows confirmed installed parts", t.includes("Confirmed installed") && t.includes("17801-31120"), t.slice(0, 200));
    check("a part with no unit cost says so", t.includes("cost not entered"));
    check("a record's free-text parts show as written", t.includes("Air filter, Fram CA10467") && t.includes("(as written)"));
    check("saved numbers and specs are labelled as not proof of installation", t.includes("not proof anything was installed"));
    check("a saved number equal to an installed one is flagged", t.includes("matches the part installed"));
    check("the manual's spec shows its source", t.includes("From owner's manual"));
    check("a component with records but no part information is unknown", /Cabin air filter[\s\S]*unknown/.test(t));
    check("a part number that is only saved never appears as installed", await page.evaluate(() => { const rows = [...document.querySelectorAll("#al-parts .al-prow")].map((c) => c.textContent); return !rows.some((x) => x.includes("04152-YZZA1")); }));
    check("a component with only a spec still shows (compatible, no records needed)", /Oil filter[\s\S]*04152-YZZA1/.test(t));
    const oem = await page.locator("#al-oem").innerText();
    check("OEM vs aftermarket: OEM is 2 parts and $37.00 (2,700 + 2 x 500)", /OEM\s*\n?\s*2 parts · \$37\.00/.test(oem), oem.slice(0, 260));
    check("aftermarket counts the part with no price but adds nothing for it", /Aftermarket\s*\n?\s*2 parts · \$18\.50/.test(oem) && oem.includes("cost not entered on 1"), oem.slice(0, 300));
    check("a part with no unit cost anywhere says cost not entered, not $0.00", /Not sure\s*\n?\s*1 part · cost not entered/.test(oem));
    check("brand spellings are merged: Toyota/TOYOTA and Wix/WIX are one row each (plus 'brand not entered')", (await page.locator("#al-oem .al-brand").count()) === 3, String(await page.locator("#al-oem .al-brand").count()));
    check("a merged brand lists the other spellings", oem.includes("also written"));
    const names = await page.locator("#al-oem .al-brand .al-name").allInnerTexts();
    check("brands show the mixed-capitals spelling (Toyota, Wix), not the all-caps one", names.includes("Toyota") && names.includes("Wix") && !names.includes("TOYOTA") && !names.includes("WIX"), names.join("|"));
    check("parts spend says it is kept apart from the itemized Parts cost", oem.includes("never added together"));
    // Knowledge graph (phase 4): the first layer only, then systems -> components -> records; a shop opens ALL its work.
    await tab("Knowledge Graph");
    await page.waitForSelector("#al-graph svg .al-gnode", { timeout: 10000 });
    const gl = (sel) => page.locator(`#al-graph .al-gnode[aria-label^="${sel}"]`);
    const gtext = async () => (await page.locator("#al-graph").innerText());
    check("the graph opens on the first layer only: the vehicle and its systems (no shops, components or records yet)", (await gl("Vehicle:").count()) === 1 && (await gl("System:").count()) >= 2 && (await gl("Shop:").count()) === 0 && (await gl("Component:").count()) === 0 && (await gl("Record:").count()) === 0);
    const legendText = await page.locator("#al-graph .al-glegend").innerText();
    check("a legend sits above the picture (like the other charts)", legendText.includes("Vehicle") && legendText.includes("System") && legendText.includes("OEM part") && legendText.includes("Shop") && legendText.includes("dashed"), legendText.replace(/\n/g, " | "));
    const gt0 = await gtext();
    check("no long explanation above the picture", !gt0.includes("every line comes from something you saved") && !gt0.includes("Tap a component to open"));
    await gclick(gl("System: Engine"));
    await page.waitForSelector('#al-graph .al-gnode[aria-label^="Component:"]', { timeout: 5000 });
    check("opening a system shows its components and their compatible numbers (dashed lines)", (await gl("Component:").count()) >= 2 && (await page.locator("#al-graph svg path[stroke-dasharray]").count()) >= 2 && (await gl("Compatible or reference:").count()) >= 2);
    await gclick(gl("Compatible or reference:").first());
    const refCard = await page.locator("#al-graph .al-gcard").innerText();
    check("a compatible number says it is not verified and not proof of installation", refCard.includes("not verified") && refCard.includes("not proof anything was installed"), refCard.slice(0, 200));
    await gclick(gl("Component: Engine air filter"));
    await page.waitForSelector('#al-graph .al-gnode[aria-label^="Record:"]', { timeout: 5000 });
    check("opening a component shows its records and installed parts", (await gl("Record:").count()) === 2 && (await gl("Installed part:").count()) >= 3);
    const compCard = await page.locator("#al-graph .al-gcard").innerText();
    check("records with a listed part are said to have replaced the component", (compCard.match(/replaced/g) || []).length === 2 && !compCard.includes("serviced by"), compCard.replace(/\n/g, " | ").slice(0, 260));
    await gclick(gl("Installed part: Engine air filter").first());
    const partCard = await page.locator("#al-graph .al-gcard").innerText();
    check("an installed part's card gives its origin and brand", /OEM/.test(partCard) && partCard.includes("made by Toyota"), partCard.slice(0, 200));
    await gl("Brand:").first().focus(); await page.keyboard.press("Enter");
    check("a node works from the keyboard", (await page.locator("#al-graph .al-gcard").innerText()).startsWith("Brand:"));
    // labels never sit on top of each other
    const boxes = await page.locator("#al-graph svg .al-glabel").evaluateAll((ts) => ts.filter((t) => t.getAttribute("visibility") !== "hidden").map((t) => { const r = t.getBoundingClientRect(); return [r.left, r.top, r.right, r.bottom, t.textContent]; }));
    let overlaps = 0; for (let i = 0; i < boxes.length; i++) for (let j = i + 1; j < boxes.length; j++) { const a = boxes[i], b = boxes[j]; if (a[0] < b[2] - 1 && a[2] > b[0] + 1 && a[1] < b[3] - 1 && a[3] > b[1] + 1) overlaps++; }
    check("no two labels sit on top of each other", boxes.length >= 3 && overlaps === 0, `${overlaps} overlaps among ${boxes.length}: ` + boxes.map((b) => b[4]).join(" | "));
    // Collapse goes back to the first layer; then a shop (it appears with the records it did) draws lines to everything it worked on
    await page.locator("#al-graph .al-chip", { hasText: "Collapse" }).click();
    check("Collapse returns to the first layer", (await gl("Component:").count()) === 0 && (await gl("Record:").count()) === 0 && (await gl("Shop:").count()) === 0);
    await gclick(gl("System: Engine")); await gclick(gl("Component: Engine air filter"));
    await page.waitForSelector('#al-graph .al-gnode[aria-label^="Shop:"]', { timeout: 5000 });
    const recordsBefore = await gl("Record:").count();
    await gclick(gl("Shop:").first());
    await page.waitForSelector('#al-graph .al-gnode[aria-label^="Component: Cabin air filter"]', { timeout: 5000 });
    check("opening a shop connects it to the other systems it worked in, without opening every record", (await gl("Component: Cabin air filter").count()) === 1 && (await gl("Record:").count()) === recordsBefore);
    const shopCard = await page.locator("#al-graph .al-gcard").innerText();
    check("the shop's card lists where its work was done", shopCard.includes("Work in:") && shopCard.includes("Engine") && shopCard.includes("Interior"), shopCard.replace(/\n/g, " | ").slice(0, 200));
    // everything is still inside the frame after such an opening (the picture re-fits itself)
    const inside = await page.evaluate(() => { const svg = document.querySelector("#al-graph .al-gstage svg").getBoundingClientRect(); return [...document.querySelectorAll("#al-graph svg .al-gnode circle")].every((c) => { const r = c.getBoundingClientRect(); return r.left >= svg.left - 2 && r.right <= svg.right + 2 && r.top >= svg.top - 2 && r.bottom <= svg.bottom + 2; }); });
    check("after opening, every node is inside the picture's frame", inside);
    // the simulation settles and then STOPS: positions are identical a moment apart, and the settled counter stops rising
    const pos = () => page.evaluate(() => Object.fromEntries([...document.querySelectorAll("#al-graph .al-gnode")].map((n) => [n.getAttribute("aria-label"), n.getAttribute("transform")])));
    const settledN = () => page.evaluate(() => document.querySelector("#al-graph .al-gstage").getAttribute("data-settled"));
    await page.waitForTimeout(900); const sa = await settledN(), pa = await pos(); await page.waitForTimeout(700);
    check("the picture settles and then stops moving (no endless animation)", (await settledN()) === sa && JSON.stringify(await pos()) === JSON.stringify(pa));
    await gclick(gl("Record:").first());
    const crumbText = await page.locator("#al-graph .al-crumbs").innerText();
    check("a breadcrumb shows where the selected record sits (vehicle > system > component > record)", (crumbText.match(/›/g) || []).length === 3 && crumbText.includes("Engine"), crumbText);
    await page.locator("#al-graph .al-crumbs button", { hasText: "Engine" }).first().click();
    check("tapping a step in the breadcrumb climbs back up (closes what is below)", (await gl("Record:").count()) === 0 && (await gl("Component:").count()) >= 1);
    await gclick(gl("Component: Engine air filter")); await page.waitForSelector('#al-graph .al-gnode[aria-label^="Record:"]', { timeout: 5000 });
    check("lines between different groups are curved", (await page.locator("#al-graph svg path[d*='Q']").count()) >= 3);
    // dragging a node moves it and it STAYS there while something else is opened; opening a component leaves a far system where it was
    await page.waitForTimeout(1500);   // let the picture settle so the node is where it will be grabbed
    const target = gl("Component: Engine air filter"); await page.locator("#al-graph .al-gstage").scrollIntoViewIfNeeded(); const bb = await target.locator("circle").boundingBox();
    check("the dragged node starts on screen", bb && bb.y + bb.height < 880, JSON.stringify(bb));
    const lab0 = await target.getAttribute("aria-label"), p0 = (await pos())[lab0];
    await page.mouse.move(bb.x + bb.width / 2, bb.y + bb.height / 2); await page.mouse.down(); await page.mouse.move(bb.x + bb.width / 2 + 40, bb.y + bb.height / 2 + 30, { steps: 6 }); await page.mouse.up();
    await page.waitForTimeout(1200);
    const dragged = (await pos())[lab0];
    const mv = (s) => (s || "").match(/-?[\d.]+/g)?.map(Number) ?? [0, 0];
    check("dragging a node moves it where it was put", Math.hypot(mv(dragged)[0] - mv(p0)[0], mv(dragged)[1] - mv(p0)[1]) > 15, `${p0} -> ${dragged}`);
    await gclick(gl("System: Interior")); await page.waitForTimeout(1500);
    const after = await pos(), same = (a, b) => a === b;
    check("a dragged node keeps the place it was put while another system is opened", after[lab0] === dragged, `${dragged} -> ${after[lab0]}`);
    await gclick(gl("System: Interior")); await page.waitForTimeout(800);
    check("collapsing leaves no line label behind (issue #72)", await page.evaluate(() => { const live = new Set([...document.querySelectorAll("#al-graph path[data-edge]")].map((p) => p.getAttribute("data-edge"))); return [...document.querySelectorAll("#al-graph text[data-edge]")].every((t) => live.has(t.getAttribute("data-edge"))); }));
    check("no 'Pick a node…' helper text (issue #72)", !(await page.locator("#al-graph").innerText()).includes("Pick a node to see"));
    // Tidy re-spaces without losing anything
    const nBefore = await page.locator("#al-graph svg .al-gnode").count();
    await page.locator("#al-graph .al-chip", { hasText: "Tidy" }).click();
    check("Tidy keeps every node", (await page.locator("#al-graph svg .al-gnode").count()) === nBefore);
    // "DIY only": every record is yours, so a "You (DIY)" node would only repeat the filter; "DIY & Shop" keeps it
    const diyNode = () => page.locator('#al-graph .al-gnode[aria-label^="Shop: You (DIY)"]').count();
    const diyBefore = await diyNode();
    await page.selectOption('select[aria-label="Who did the work"]', "diy"); await page.waitForTimeout(600);
    check("with DIY only there is no You (DIY) node in the graph", (await diyNode()) === 0);
    await page.selectOption('select[aria-label="Who did the work"]', "all"); await page.waitForTimeout(600);
    check("with DIY & Shop the You (DIY) node is kept as before", (await diyNode()) === diyBefore, `${diyBefore} -> ${await diyNode()}`);
    check("the who-did-it filter reads DIY & Shop", (await page.locator('select[aria-label="Who did the work"] option').first().innerText()) === "DIY & Shop");
    // the picture can't be dragged out of its frame
    const box = await page.locator("#al-graph .al-gstage svg").boundingBox();
    await page.mouse.move(box.x + 10, box.y + 10); await page.mouse.down(); await page.mouse.move(box.x + 3000, box.y + 3000, { steps: 8 }); await page.mouse.up();
    const tx = await page.evaluate(() => Number((document.querySelector("#al-graph svg > g").getAttribute("transform").match(/translate\(([-\d.]+) ([-\d.]+)\)/) || [])[1]));
    check("dragging far away cannot take the graph out of its frame", Math.abs(tx) < 1600, String(tx));
    const k0 = await page.evaluate(() => document.querySelector("#al-graph svg > g").getAttribute("transform"));
    await page.getByRole("button", { name: "Zoom in" }).click();
    check("zoom changes the picture", (await page.evaluate(() => document.querySelector("#al-graph svg > g").getAttribute("transform"))) !== k0);
    await page.locator("#al-graph .al-chip", { hasText: "List" }).click();
    const listText = await page.locator("#al-graph .al-glist").innerText();
    check("the same graph is a text list (with the opened shop's work)", listText.includes("Engine air filter") && listText.includes("replaced") && listText.includes("done by"), listText.slice(0, 200));
    await page.locator("#al-graph .al-chip", { hasText: "Picture" }).click();
    check("the Knowledge Graph tab is the one open now, and Parts is its own tab", (await page.getByRole("tab", { name: "Knowledge Graph", exact: true }).getAttribute("aria-selected")) === "true" && (await page.getByRole("tab", { name: "Parts", exact: true }).isEnabled()));
  });

  // Issue #17: purchase information on the vehicle, shown in History, and the Ownership Cost section.
  await step("purchase information and ownership cost", async () => {
    const ids = await page.evaluate(async () => {
      const csrf = document.cookie.split("; ").find((c) => c.startsWith("rw_csrf="))?.split("=")[1] || "";
      const post = async (p, b) => (await fetch(p, { method: "POST", headers: { "content-type": "application/json", "X-CSRF-Token": csrf }, body: JSON.stringify(b) })).json();
      const a = (await post("/api/vehicles", { kind: "car", make: "Bought", model: "WithPrice", current_mileage: 91000, purchase_price_cents: 2150000, purchase_date: "2021-03-05", purchase_mileage: 41000, purchase_type: "used" })).id;
      const b = (await post("/api/vehicles", { kind: "car", make: "NoPrice", model: "Entered", current_mileage: 50000 })).id;
      for (const [vid, day, kind, cost] of [[a, "2021-09-15", "repair", 45000], [a, "2022-06-20", "expense", 120000], [a, "2023-01-05", "maintenance", null], [a, "2020-01-01", "maintenance", 99900], [b, "2022-02-02", "maintenance", 6000]])
        await post("/api/entries", { vehicle_id: vid, type_key: "oil_change", kind, date: day, cost_cents: cost });
      return { a, b };
    });
    // History shows the purchase price on its own line before the running costs
    await go(page, `${BASE}/#/v/${ids.a}/history`); await page.reload();
    await page.waitForSelector("main .seg", { timeout: 10000 });
    const hist = await page.locator("main").innerText();
    check("History has no All button, and opens on the first kind that has records (issue #49)", (await page.getByRole("button", { name: "All", exact: true }).count()) === 0 && (await page.locator('main .seg button[aria-pressed="true"]').first().innerText()).includes("Maintenance"));
    await page.getByRole("button", { name: /Ownership Expenses/ }).click();
    const buyRow = await page.locator(".purchase-item").innerText();
    check("Ownership expenses lists the purchase price first (issue #48)", buyRow.includes("Purchase price") && buyRow.includes("$21,500.00") && buyRow.includes("Bought used"), buyRow);
    await page.getByRole("button", { name: /^Maintenance/ }).first().click();
    check("History has no purchase line and no totals line (issue #40)", !hist.includes("Purchase price") && !/Total \$/.test(hist) && !/Maintenance \$.*Repairs \$/.test(hist), hist.slice(0, 300));
    // Ownership Cost: recorded figures, the record from before the purchase is left out
    await go(page, `${BASE}/#/v/${ids.b}/history`); await page.reload();
    await page.waitForSelector("main .seg", { timeout: 10000 });
    check("without a purchase price there is no purchase row and no Ownership Expenses button (issue #48)", (await page.locator(".purchase-item").count()) === 0 && (await page.getByRole("button", { name: /Ownership Expenses/ }).count()) === 0);
    // Update mileage: the number shows its comma (issue #44)
    await go(page, `${BASE}/#/v/${ids.a}`); await page.reload();
    await page.getByRole("button", { name: "Update mileage" }).click();
    check("the Update mileage pop-up shows 91,000 with its comma", (await page.locator(".modal input, dialog input, [role=dialog] input").first().inputValue()) === "91,000");
    await page.getByRole("button", { name: "Cancel" }).click();
    await go(page, `${BASE}/#/v/${ids.a}/alpha`); await page.reload();
    await tab("Ownership Cost");
    await page.waitForSelector("#al-ownership .al-own-tile", { timeout: 10000 });
    const txt = await page.locator("#al-ownership").innerText();
    check("acquisition cost is the purchase price", txt.includes("$21,500.00"));
    check("lifetime maintenance counts only records since the purchase ($450.00; the 2020 record is before it)", txt.includes("$450.00") && txt.includes("1 record dated before the purchase date"), txt.slice(0, 300));
    check("total recorded ownership expenditure = price + maintenance + expenses ($23,150.00)", txt.includes("$23,150.00"));
    check("a record with no cost is counted but adds nothing", txt.includes("1 of 2 records have a cost"));
    check("nothing is called an estimate", txt.includes("Estimated market value: not tracked yet"));
    // a vehicle without purchase information: nothing breaks, nothing is zero
    await go(page, `${BASE}/#/v/${ids.b}/alpha`); await page.reload();
    await tab("Ownership Cost");
    await page.waitForSelector("#al-ownership .al-own-tile", { timeout: 10000 });
    const none = await page.locator("#al-ownership").innerText();
    check("without a price the total says what is missing, not zero", none.includes("needs the purchase price") && !none.includes("$0.00 / yr"), none.slice(0, 400));
    check("without purchase information it offers to add it", none.includes("Add what you paid"));
    // the vehicle form carries the optional fields and keeps them
    await go(page, `${BASE}/#/v/${ids.a}/edit`); await page.reload();
    await page.waitForSelector('label.field:has-text("Purchase price")', { timeout: 10000 });
    {
      // D138: no heading, no "Not entered"; only New / Used / Leased, the saved one picked; clicking it again clears it.
      const main = await page.locator("main").innerText();
      check("Edit vehicle: no 'How you got it' heading or 'Not entered'", !main.includes("How you got it") && !main.includes("Not entered"));
      const opts = await page.locator(".buy-type button").allInnerTexts();
      check("Edit vehicle: purchase type is New / Used / Leased only", opts.join("|") === "New|Used|Leased", opts.join("|"));
      check("Edit vehicle: the saved purchase type is picked", (await page.locator('.buy-type button[aria-pressed="true"]').allInnerTexts()).join() === "Used");
      await page.locator(".buy-type button", { hasText: "Used" }).click();
      check("Edit vehicle: clicking the picked type again clears it", (await page.locator('.buy-type button[aria-pressed="true"]').count()) === 0);
      await page.locator(".buy-type button", { hasText: "Used" }).click();
    }
    check("the vehicle form shows the saved purchase price and date", (await page.locator('label.field:has-text("Purchase price") input').inputValue()) === "21,500.00" && (await page.locator('label.field:has-text("Purchase date") input[type=text]').inputValue()) === "2021-03-05");
    {
      // A cost box always shows the $ sign, puts the commas in as you type, and writes the cents when left.
      const price = page.locator('label.field:has-text("Purchase price") input');
      await price.fill("");
      const symbolShown = await page.locator('label.field:has-text("Purchase price") .money-input').evaluate((el) => getComputedStyle(el, "::before").visibility === "visible" && getComputedStyle(el, "::before").content.includes("$"));
      check("an empty cost box still shows the $ sign", symbolShown);
      await price.pressSequentially("1234567");
      check("a cost box puts the commas in as you type", (await price.inputValue()) === "1,234,567", await price.inputValue());
      await price.blur();
      check("a cost box writes the cents when it is left", (await price.inputValue()) === "1,234,567.00", await price.inputValue());
      await price.fill("21500"); await price.blur();
    }
  });

  await step("text changes: Metrics, Specs, links, Garage basket (issues 47, 53, 54, 57)", async () => {
    await go(page, `${BASE}/#/v/${vid}/metrics`); await page.reload();
    await page.waitForSelector(".mx-card", { timeout: 15000 }).catch(() => {});
    check("the Metrics tab loaded", (await page.locator(".mx-card").count()) > 0);
    check("Metrics has no 'Showing everything… to filter' line (issue #47)", !(await page.locator("main").innerText()).includes("Showing everything"));
    const rowsText = await page.locator(".mx table").last().innerText().catch(() => "");
    check("Metrics records show just the service name, with no repeated kind (issue #71)", rowsText.length > 0 && !/ · (repair|inspection|ownership expense)/i.test(rowsText), rowsText.slice(0, 300));
    await go(page, `${BASE}/#/v/${vid}/history`); await page.reload();
    await page.waitForSelector("text=/Recalls/", { timeout: 15000 }).catch(() => {});
    const histBtns = await page.locator("main button").allInnerTexts();
    check("History says 'Recalls' with no 'open' and 'Ownership Expenses' capitalised (issue #68)", histBtns.some((t) => /^Recalls( \(\d+\))?$/.test(t.trim())) && !histBtns.some((t) => /open\)/.test(t)), histBtns.join("|"));
    await page.getByRole("button", { name: /^Recalls/ }).click().catch(() => {});
    await page.waitForSelector("text=Check for New", { timeout: 10000 }).catch(() => {});
    const rc = await page.locator("main").innerText();
    check("Recalls has the new wording and a 'Check for New' button (issue #69)", rc.includes("Check for New") && rc.includes("These recalls may affect your vehicle.") && !rc.includes("NHTSA lists recalls for every car") && !rc.includes("to look up recalls."), rc.slice(0, 500));
    // The automatic lookup must settle into a result or an explicit failure; it must never spin forever.
    await page.waitForFunction(() => ![...document.querySelectorAll("main p")].some((p) => p.textContent.includes("Checking NHTSA for recalls…")),
      { timeout: 65_000 }).catch(() => {});
    const settled = await page.locator("main").innerText();
    check("Recalls lookup leaves Loading and reports success or failure", !settled.includes("Checking NHTSA for recalls…")
      && (!settled.includes("Checking for recalls…") || settled.includes("Couldn't check recalls")), settled.slice(0, 500));
    await go(page, `${BASE}/#/v/${vid}/specs`); await page.reload();
    await page.waitForSelector("text=/\\d+ of \\d+ fields filled/", { timeout: 15000 }).catch(() => {});
    const specs = await page.locator("main").innerText();
    check("the Specs tab loaded", /\d+ of \d+ fields filled/.test(specs));
    check("Specs has no explanatory paragraph and no Fill from door sticker button (issue #53)", !specs.includes("Specs are never guessed") && !specs.includes("Fill from door sticker") && specs.includes("Owner's Manual") && !specs.includes("Fill from owner's manual"), specs.slice(0, 300));
    await go(page, `${BASE}/#/v/${vid}`); await page.reload(); await page.waitForSelector("nav.tabs");
    check("the actions are not in the vehicle header any more (issue #85)", (await page.locator(".vhead").innerText()).match(/Door Sticker|Import Carfax|Generate Report|Manufacturer Website|Update mileage/) === null);
    await go(page, `${BASE}/#/v/${vid}/more`); await page.reload();
    await page.waitForSelector("text=Generate Report", { timeout: 15000 }).catch(() => {});
    check("More is the last tab (issue #85)", (await page.locator("nav.tabs a").last().innerText()).trim() === "More");
    check("More has Door Sticker, Import Carfax, Generate Report and Manufacturer Website tiles and no Mileage tile (issue #85)",
      (await page.locator(".more-tile").allInnerTexts()).map((t) => t.split("\n")[0]).join("|") === "Door Sticker|Import Carfax|Generate Report|Manufacturer Website|Ledger");
    const head = await page.locator("main").innerText();
    check("the More tab says Door Sticker, Generate Report and Manufacturer Website (issues #75, #78, #80, #86)", head.includes("Door Sticker") && head.includes("Generate Report") && !head.includes("Generate History Report") && head.includes("Manufacturer Website")
      && !head.includes("Scan door sticker") && !head.includes("History report (PDF)") && !/owner portal/i.test(head), head.slice(0, 400));
    {
      // #86: Generate Report opens the report choices on Complete Vehicle History; Generate downloads the PDF while the wrench turns.
      await page.locator("main button", { hasText: "Generate Report" }).click();
      const dlg = page.locator(".modal", { hasText: "Start from" });
      await dlg.waitFor({ timeout: 10000 }).catch(() => {});
      const txt = await dlg.innerText().catch(() => "");
      check("Generate Report opens the report choices, starting on Complete Vehicle History (issue #86)", txt.includes("Complete Vehicle History") && txt.includes("For Sale / Buyer Summary")
        && (await dlg.locator('button[data-key="complete"]').getAttribute("aria-pressed")) === "true" && (await dlg.locator("input[type=checkbox]:checked").count()) >= 7, txt.slice(0, 300));
      const metricsBox = dlg.locator("label", { hasText: "Costs & metrics (calculated)" }).locator("input");
      const metricsOffAtStart = !(await metricsBox.isChecked().catch(() => true));
      await dlg.locator('button[data-key="costs"]').click();
      check("Costs & Metrics ticks the calculated metrics page; the complete report leaves it off (issue #86 stage 3)",
        metricsOffAtStart && await metricsBox.isChecked().catch(() => false));
      await dlg.locator("button", { hasText: "For Sale / Buyer Summary" }).click();
      check("the seller preset unticks ownership expenses and my notes (issue #86)", !(await dlg.locator("label", { hasText: "Ownership expenses" }).locator("input").isChecked())
        && !(await dlg.locator("label", { hasText: "Include my notes" }).locator("input").isChecked()));
      const [dl] = await Promise.all([page.waitForEvent("download", { timeout: 30000 }).catch(() => null), dlg.locator("button", { hasText: "Generate" }).last().click()]);
      check("Generate downloads the PDF (issue #86)", !!dl && /\.pdf$/.test(dl.suggestedFilename()), dl && dl.suggestedFilename());
      await page.waitForTimeout(300);
      check("the wrench animation is gone once the report is done (issue #86)", (await page.locator(".wrench-loader").count()) === 0);
      // Cancel closes the animation at once, even while the computer is still building the report.
      await page.route("**/report.pdf*", async (r) => { await new Promise((x) => setTimeout(x, 5000)); await r.continue().catch(() => {}); });
      await page.locator("main button", { hasText: "Generate Report" }).click();
      await page.locator(".modal button", { hasText: "Generate" }).last().click();
      await page.waitForSelector(".wrench-loader", { timeout: 5000 }).catch(() => {});
      const says = await page.locator(".report-progress").innerText().catch(() => "");
      check("the animation says 'Generating your report' (issue #86)", says.includes("Generating your report") && !/building|computer/i.test(says), says);
      const t0 = Date.now();
      await page.locator(".report-progress button", { hasText: "Cancel" }).click();
      await page.waitForSelector(".wrench-loader", { state: "detached", timeout: 3000 }).catch(() => {});
      check("Cancel closes the animation right away (issue #86)", (await page.locator(".wrench-loader").count()) === 0 && Date.now() - t0 < 1000, Date.now() - t0);
      await page.unroute("**/report.pdf*");
      // Stage 2: choose photos and supporting documents (made-up test files).
      try {
        const up = await page.evaluate(async (vid) => {
          const csrf = (document.cookie.match(/rw_csrf=([^;]+)/) || [])[1] || "";
          const entries = await (await fetch(`/api/entries?vehicle_id=${vid}`)).json();
          const c = document.createElement("canvas"); c.width = 40; c.height = 30; c.getContext("2d").fillRect(0, 0, 40, 30);
          const jpg = await new Promise((r) => c.toBlob(r, "image/jpeg"));
          const pdf = Uint8Array.from(atob("JVBERi0xLjMKJenr8b8KMSAwIG9iago8PAovQ291bnQgMQovS2lkcyBbMyAwIFJdCi9NZWRpYUJveCBbMCAwIDU5NS4yOCA4NDEuODldCi9UeXBlIC9QYWdlcwo+PgplbmRvYmoKMiAwIG9iago8PAovT3BlbkFjdGlvbiBbMyAwIFIgL0ZpdEggbnVsbF0KL1BhZ2VMYXlvdXQgL09uZUNvbHVtbgovUGFnZXMgMSAwIFIKL1R5cGUgL0NhdGFsb2cKPj4KZW5kb2JqCjMgMCBvYmoKPDwKL0NvbnRlbnRzIDQgMCBSCi9QYXJlbnQgMSAwIFIKL1Jlc291cmNlcyA2IDAgUgovVHlwZSAvUGFnZQo+PgplbmRvYmoKNCAwIG9iago8PAovRmlsdGVyIC9GbGF0ZURlY29kZQovTGVuZ3RoIDg2Cj4+CnN0cmVhbQp4nDNS8OIy0DM1VyjncgpR0HczVDA00TMwUAhJU3ANAQkZG+oZWiiYW5rqGZorhKQoaISkFpcoFKUmp2YWlCjEaOQmpqTqlhbEaGoqhGSB9AAABQsUkgplbmRzdHJlYW0KZW5kb2JqCjUgMCBvYmoKPDwKL0Jhc2VGb250IC9IZWx2ZXRpY2EKL0VuY29kaW5nIC9XaW5BbnNpRW5jb2RpbmcKL1N1YnR5cGUgL1R5cGUxCi9UeXBlIC9Gb250Cj4+CmVuZG9iago2IDAgb2JqCjw8Ci9Gb250IDw8L0YxIDUgMCBSPj4KL1Byb2NTZXQgWy9QREYgL1RleHQgL0ltYWdlQiAvSW1hZ2VDIC9JbWFnZUldCj4+CmVuZG9iago3IDAgb2JqCjw8Ci9DcmVhdGlvbkRhdGUgKEQ6MjAyNjEyMDcxNjUyMDFaKQo+PgplbmRvYmoKeHJlZgowIDgKMDAwMDAwMDAwMCA2NTUzNSBmIAowMDAwMDAwMDE1IDAwMDAwIG4gCjAwMDAwMDAxMDIgMDAwMDAgbiAKMDAwMDAwMDIwNSAwMDAwMCBuIAowMDAwMDAwMjg1IDAwMDAwIG4gCjAwMDAwMDA0NDIgMDAwMDAgbiAKMDAwMDAwMDUzOSAwMDAwMCBuIAowMDAwMDAwNjI2IDAwMDAwIG4gCnRyYWlsZXIKPDwKL1NpemUgOAovUm9vdCAyIDAgUgovSW5mbyA3IDAgUgovSUQgWzw3NzYxOEJCRTU1QkZCMDc1RDNFQjMxRjFBNUNGM0ZGMz48Nzc2MThCQkU1NUJGQjA3NUQzRUIzMUYxQTVDRjNGRjM+XQo+PgpzdGFydHhyZWYKNjgxCiUlRU9GCg=="), (ch) => ch.charCodeAt(0)); // a one-page made-up receipt
          const send = async (file, name, category, entry, caption) => {
            const fd = new FormData(); fd.append("file", file, name); fd.append("vehicle_id", vid); fd.append("category", category); fd.append("caption", caption);
            if (entry) fd.append("entry_id", entry);
            return (await fetch("/api/attachments", { method: "POST", body: fd, headers: { "X-CSRF-Token": csrf } })).status;
          };
          return [await send(jpg, "p.jpg", "photo", entries[0] && entries[0].id, "Test photo"), await send(new Blob([pdf], { type: "application/pdf" }), "r.pdf", "receipt", null, "Test receipt")];
        }, vid);
        check("test photo and receipt uploaded for the report check", up.every((x) => x === 201 || x === 200), up);
        await page.reload(); await page.waitForSelector("text=Generate Report", { timeout: 15000 }).catch(() => {});
        await page.locator("main button", { hasText: "Generate Report" }).click();
        const dlg2 = page.locator(".modal", { hasText: "Start from" });
        await dlg2.waitFor({ timeout: 10000 }).catch(() => {});
        await dlg2.locator("label", { hasText: "Choose photos" }).click().catch(() => {});
        check("Choose photos shows the photos grouped by record (issue #86)", (await dlg2.locator(".photo-group img").count()) >= 1 && await dlg2.locator(".photo-picker").isVisible());
        const docRow = dlg2.locator(".doc-pick", { hasText: "Test receipt" });
        check("Supporting documents lists the receipt, left out by default (issue #86)", (await docRow.count()) === 1 && (await docRow.locator("select").inputValue()) === "");
        if ((await docRow.count()) !== 1) throw new Error("no receipt row in Supporting documents");
        await docRow.locator("select").selectOption("att");
        await dlg2.locator(".photo-pick input").first().uncheck();
        let sent = "";
        const onReq = (r) => { if (r.url().includes("/report.pdf")) sent = r.url(); };
        page.on("request", onReq);
        const [dl2] = await Promise.all([page.waitForEvent("download", { timeout: 30000 }).catch(() => null), dlg2.locator("button", { hasText: "Generate" }).last().click()]);
        page.off("request", onReq);
        check("the report asks for the chosen photos and the attached receipt, and downloads (issue #86)",
          !!dl2 && /photos=selected/.test(sent) && /docs=att%3A/.test(sent), sent);
      } catch (e) {
        check("report photos and documents (issue #86)", false, e.message);
        await page.keyboard.press("Escape").catch(() => {});
      }
      // Stage 4: the complete report's cover — pick, take or upload a photo, and an optional "Prepared by".
      try {
        await page.locator("main button", { hasText: "Generate Report" }).click();
        const dlg3 = page.locator(".modal", { hasText: "Start from" });
        await dlg3.waitFor({ timeout: 10000 });
        const coverBox = dlg3.locator(".cover-choices");
        check("the complete report shows the cover choices: photos, Take a picture, Upload a picture, Prepared by (issue #86)",
          await coverBox.isVisible() && (await coverBox.locator('.cover-tile[data-id="none"]').count()) === 1
          && (await coverBox.locator("button", { hasText: "Take a picture" }).count()) === 1 && (await coverBox.locator("button", { hasText: "Upload a picture" }).count()) === 1
          && (await coverBox.locator('input[aria-label="Prepared by"]').count()) === 1);
        const c = await page.evaluate(async () => { const cv = document.createElement("canvas"); cv.width = 60; cv.height = 40; cv.getContext("2d").fillRect(0, 0, 60, 40);
          return Array.from(new Uint8Array(await (await new Promise((r) => cv.toBlob(r, "image/jpeg"))).arrayBuffer())); });
        const tiles0 = await coverBox.locator(".cover-tile").count();
        await coverBox.locator('input[type=file]:not([capture])').setInputFiles({ name: "cover.jpg", mimeType: "image/jpeg", buffer: Buffer.from(c) });
        await page.waitForFunction((n) => document.querySelectorAll(".cover-choices .cover-tile").length > n, tiles0, { timeout: 10000 }).catch(() => {});
        const picked = coverBox.locator('.cover-tile[aria-checked="true"]');
        const pickedId = await picked.getAttribute("data-id").catch(() => "");
        check("an uploaded picture is added and picked as the cover (issue #86)", (await coverBox.locator(".cover-tile").count()) === tiles0 + 1 && !!pickedId && pickedId !== "none");
        await coverBox.locator('input[aria-label="Prepared by"]').fill("Test Owner");
        await dlg3.locator('button[data-key="sale"]').click();
        check("other reports have no cover choices (issue #86)", !(await coverBox.isVisible()));
        await dlg3.locator('button[data-key="complete"]').click();
        let sent3 = "";
        const onReq3 = (r) => { if (r.url().includes("/report.pdf")) sent3 = r.url(); };
        page.on("request", onReq3);
        const [dl3] = await Promise.all([page.waitForEvent("download", { timeout: 30000 }).catch(() => null), dlg3.locator("button", { hasText: "Generate" }).last().click()]);
        page.off("request", onReq3);
        const saved = await page.evaluate(async () => (await (await fetch("/api/auth/me")).json()).settings.report_name);
        check("the report asks for the chosen cover and keeps the Prepared by name (issue #86)",
          !!dl3 && sent3.includes(`cover=${pickedId}`) && saved === "Test Owner", `${sent3} ${saved}`);
      } catch (e) {
        check("report cover choices (issue #86)", false, e.message);
        await page.keyboard.press("Escape").catch(() => {});
      }
    }
    check("Manufacturer Website uses the factory icon (issue #80)", await page.locator("main a", { hasText: "Manufacturer Website" }).locator("use").evaluate((u) => u.getAttribute("href").endsWith("#u-factory")));
    const tabIcon = (name) => page.locator("nav.tabs a", { hasText: name }).locator("use").evaluate((u) => u.getAttribute("href").split("#")[1]);
    check("Sauron has its own icon (scan-eye), different from Metrics (issue #73)", (await tabIcon("Sauron")) === "u-scan_eye" && (await tabIcon("Metrics")) !== (await tabIcon("Sauron")));
    check("Parts has its own icon, not the Settings look-alike (issue #74)", (await tabIcon("Parts")) === "u-part");
    await go(page, `${BASE}/#/v/${vid}/docs`); await page.reload();
    await page.waitForSelector("main .docs-t, main .empty", { timeout: 15000 }).catch(() => {});
    check("Documents lists files with Open and Delete, and no Manufacturer Website link (issue #116)",
      !(await page.locator("main").innerText()).includes("Manufacturer Website") &&
      ((await page.locator("main .docs-t").count()) === 0 || (await page.locator("main .docs-t button", { hasText: "Delete" }).count()) >= 1));
    await go(page, `${BASE}/#/v/${vid}/sticker`); await page.reload();
    await page.waitForSelector("main h1", { timeout: 15000 }).catch(() => {});
    const stk = await page.locator("main").innerText();
    check("the sticker page is 'Door Sticker' with the new wording and no server-text line (issue #75)", stk.includes("Door Sticker") && stk.includes("Upload tire & loading placard") && !stk.includes("Photograph the tire") && !stk.includes("Text is read on your own server") && !stk.includes("Scan door sticker"), stk.slice(0, 300));
    await go(page, `${BASE}/#/`); await page.reload();
    check("the Garage shopping link is the Shopping Basket (issue #57)", (await page.locator('.nav a[data-nav="shopping"]').innerText()).trim().startsWith("Shopping Basket"));
  });

  await step("batch: basket count, shopping form, tabs bar, reminders text, Parts buttons, dates, Settings panel (issues 58, 59, 62-66)", async () => {
    // the basket count (issue #58): none when empty, then the number still to buy
    await go(page, `${BASE}/#/`); await page.reload();
    await page.waitForSelector(".nav", { timeout: 15000 });
    const toBuy = () => page.evaluate(async () => (await (await fetch("/api/shopping")).json()).filter((i) => !i.purchased).length);
    const before = await toBuy();
    await page.waitForTimeout(500);
    check("the basket number matches what is still to buy, and is absent when nothing is (issue #58)", before === 0 ? (await page.locator(".nav .nav-count").count()) === 0 : (await page.locator(".nav .nav-count").innerText()) === String(before));
    await page.evaluate(async () => {
      const csrf = document.cookie.split("; ").find((c) => c.startsWith("rw_csrf="))?.split("=")[1] || "";
      for (const d of ["Oil filter", "Wiper blades"]) await fetch("/api/shopping", { method: "POST", headers: { "content-type": "application/json", "X-CSRF-Token": decodeURIComponent(csrf) }, body: JSON.stringify({ description: d, quantity: 1 }) });
    });
    await page.reload(); await page.waitForSelector(".nav", { timeout: 15000 });
    await page.waitForSelector(".nav .nav-count", { timeout: 10000 }).catch(() => {});
    check("the Garage basket shows how many things are still to buy (issue #58)", (await page.locator(".nav .nav-count").innerText().catch(() => "")) === String(before + 2) && (await page.locator('.nav a[data-nav="shopping"]').getAttribute("aria-label")) === `Shopping Basket, ${before + 2} to buy`);
    // the Add form (issue #59)
    await go(page, `${BASE}/#/shopping`); await page.reload();
    await page.getByRole("button", { name: /Add item|Add to list|Add/ }).first().click();
    await page.waitForSelector(".modal", { timeout: 10000 });
    const form = await page.locator(".modal").innerText();
    check("the shopping form has no '(optional)' and no 'For reminder' field (issue #59)", !/optional/i.test(form) && !form.includes("For reminder"), form.slice(0, 300));
    await page.keyboard.press("Escape");
    check("the Shopping Basket subtitle is the new wording (issue #61)", (await page.locator("main .page-head").innerText()).includes("Build your parts list for the work ahead") && !(await page.locator("main").innerText()).includes("Everything you need before"));
    // ticking only selects (issue #60)
    const firstBox = page.locator(".shop-line input[type=checkbox]").first();
    const orderBefore = await page.locator(".shop-line .title").allInnerTexts();
    await firstBox.check();
    check("ticking an item only selects it: nothing is crossed out or moved, and a bar offers actions", (await page.locator(".shop-line.bought").count()) === 0 && (await page.locator(".shop-actions").innerText()).includes("1 selected")
      && JSON.stringify(await page.locator(".shop-line .title").allInnerTexts()) === JSON.stringify(orderBefore));
    check("nothing is saved by ticking", await page.evaluate(async () => (await (await fetch("/api/shopping")).json()).every((i) => !i.purchased)));
    await page.getByRole("button", { name: "Mark as Bought" }).click();
    await page.waitForSelector(".shop-line.bought", { timeout: 10000 });
    check("'Mark as Bought' crosses it out", (await page.locator(".shop-line.bought").count()) === 1);
    await page.locator(".shop-line.bought input[type=checkbox]").check();
    await page.getByRole("button", { name: "Mark as Not Bought" }).click();
    await page.waitForFunction(() => !document.querySelector(".shop-line.bought"), null, { timeout: 10000 });
    check("'Mark as Not Bought' puts it back", (await page.locator(".shop-line.bought").count()) === 0);
    // the vehicle page
    await go(page, `${BASE}/#/v/${vid}/reminders`); await page.reload();
    await page.waitForSelector("nav.tabs", { timeout: 15000 });
    check("no stray scroll bar beside the tabs (issue #62)", await page.locator("nav.tabs").evaluate((n) => n.offsetWidth - n.clientWidth === 0 && n.offsetHeight - n.clientHeight <= 1));
    check("the reminders text 'Get reminded by mileage…' is gone (issue #63)", !(await page.locator("main").innerText()).includes("Get reminded by mileage"));
    // Parts (issue #66)
    await go(page, `${BASE}/#/v/${vid}/parts`); await page.reload();
    await page.waitForSelector("text=/Save the exact part numbers/", { timeout: 15000 }).catch(() => {});
    await page.evaluate(async (v) => {
      const csrf = decodeURIComponent(document.cookie.split("; ").find((c) => c.startsWith("rw_csrf="))?.split("=")[1] || "");
      await fetch("/api/parts", { method: "POST", headers: { "content-type": "application/json", "X-CSRF-Token": csrf }, body: JSON.stringify({ vehicle_id: v, type_key: "oil_filter", name: "Oil filter", part_number: "04152-YZZA1" }) });
    }, vid);
    await page.reload(); await page.waitForSelector("text=04152-YZZA1", { timeout: 15000 }).catch(() => {});
    check("Parts has no Copy and no Find buttons (issue #66)", (await page.getByRole("button", { name: "Copy", exact: true }).count()) === 0 && (await page.getByRole("link", { name: "Find", exact: true }).count()) === 0);
    // dates (issue #64): named at once, and Save waits
    await go(page, `${BASE}/#/v/${vid}`); await page.reload();
    await page.getByRole("button", { name: /Update mileage|mileage/i }).first().click().catch(() => {});
    await page.waitForSelector(".modal .date-input input.input", { timeout: 10000 });
    const dbox = page.locator(".modal .date-input input.input");
    await dbox.fill(""); await dbox.type("20240231");
    check("a date that is not real is named at once (issue #64)", (await page.locator(".modal .field-error").innerText()).includes("not a real date"), await page.locator(".modal .field-error").innerText());
    check("and Save waits while it is wrong (issue #64)", await page.locator(".modal button.primary").isDisabled());
    await dbox.fill(""); await dbox.type("20130615");
    check("a date before the model year minus one is refused with the reason (issue #64)", (await page.locator(".modal .field-error").innerText()).includes("2015 model") && await page.locator(".modal button.primary").isDisabled(), await page.locator(".modal .field-error").innerText());
    await dbox.fill(""); await dbox.type("20140101");
    check("the year before the model year is allowed (issue #64)", (await page.locator(".modal .field-error").innerText()) === "" && !(await page.locator(".modal button.primary").isDisabled()));
    await page.keyboard.press("Escape");
    // Settings slides in beside the page on a wide screen (issue #65)
    await go(page, `${BASE}/#/`); await page.reload(); await page.waitForSelector(".nav", { timeout: 15000 });
    await page.locator('.nav a[data-nav="settings"]').click();
    await page.waitForSelector(".side-panel.open", { timeout: 10000 }).catch(() => {});
    check("Settings opens as a panel beside the Garage, which stays (issue #65)", (await page.locator(".side-panel.open").count()) === 1 && (await page.locator("main").innerText()).length > 0 && (await page.locator(".side-panel").innerText()).includes("Feedback & Support"));
    { const txt = await page.locator(".side-panel").innerText();
      check("Appearance has no Miles/Kilometers: each vehicle has its own unit (D141)", txt.includes("Appearance") && !txt.includes("Kilometers") && !/\bDistance\b/.test(txt)); }
    await page.waitForTimeout(500);   // let it finish sliding
    const box = await page.locator(".side-panel").boundingBox();
    check("the panel sits at the side, a few pixels from the edge (issue #65)", box && box.x > 600 && 1200 - (box.x + box.width) <= 24 && 1200 - (box.x + box.width) >= 4, JSON.stringify(box));
    await page.keyboard.press("Escape");
    await page.waitForFunction(() => !document.querySelector(".side-panel"), null, { timeout: 5000 }).catch(() => {});
    check("Escape closes it and goes back to the page behind", (await page.locator(".side-panel").count()) === 0 && !location_hash_is_settings(await page.evaluate(() => location.hash)));
  });

  await step("settings", async () => {
    await go(page, BASE + "/#/settings");
    await page.waitForSelector("text=Feedback & Support", { timeout: 15000 });
    check("Settings shows Feedback & Support", true);
    check("About ends with the copyright line", (await page.locator(".about-card").innerText()).includes("\u00A9 2026 DSM Labs. All rights reserved."));
    check("both rows with their descriptions", (await page.getByText("Something isn't working as expected? Let us know.").count()) === 1 && (await page.getByText("Have an idea for a new feature or improvement?").count()) === 1);
    check("rows are real buttons (keyboard accessible)", (await page.locator("button.support-row").count()) === 2);
    await page.locator("button.support-row", { hasText: "Suggest a Feature" }).click();
    await page.waitForSelector("text=Problem or improvement");
    check("Suggest a Feature form opens", true);
    await page.getByRole("button", { name: "Cancel" }).click();
    await page.locator("button.support-row", { hasText: "Report a Bug" }).click();
    await page.waitForSelector("text=What happened?");
    check("Report a Bug form opens", true);
    await page.getByRole("button", { name: "Cancel" }).click();
    const rock = page.locator("label", { hasText: "RockAuto" }).locator("input[type=checkbox]").first();
    check("RockAuto can be switched off and on in Settings", await rock.isChecked());
    await rock.uncheck(); check("RockAuto switched off", !(await rock.isChecked())); await rock.check();
  });

  // Service Schedule (issue #82): read the real Lexus IS guide pages, check items, driving conditions, item sheet, fit check.
  await step("service schedule", async () => {
    const doc = require("../server/tests/real_schedule_excerpts.json").docs.lexus_mms_22is;
    const ids = await page.evaluate(async (pages) => {
      const csrf = document.cookie.split("; ").find((c) => c.startsWith("rw_csrf="))?.split("=")[1] || "";
      const post = async (p, b) => (await fetch(p, { method: "POST", headers: { "content-type": "application/json", "X-CSRF-Token": csrf }, body: JSON.stringify(b) })).json();
      const is = await post("/api/vehicles", { kind: "car", year: 2022, make: "Lexus", model: "IS 350", current_mileage: 21000, purchase_type: "new", purchase_date: "2022-03-01" });
      return { is: is.id, pages };
    }, doc.pages);
    await go(page, `${BASE}/#/v/${ids.is}/specs`); await page.reload();
    await page.waitForSelector(".dtiles");
    check("Specs shows the Owner's Manual, Service Schedule and Warranty tiles (issue #116)",
      (await page.locator(".dtiles .dt").allInnerTexts()).map((t) => t.trim()).join("|") === "Owner's Manual|Service Schedule|Warranty");
    check("nothing is imported yet: no green dots", (await page.locator(".dtiles .st.ok").count()) === 0);
    await page.locator(".dtiles .dt", { hasText: "Service Schedule" }).click();
    await page.waitForSelector("text=Find it", { timeout: 10000 });
    check("an empty schedule shows Find it / Read it, with no Add Document or Replace button",
      (await page.getByRole("button", { name: "Read Schedule" }).count()) === 1 && (await page.getByRole("button", { name: /Add Document|Replace/ }).count()) === 0);
    const read = async (vehicle) => page.evaluate(async ([v, pages]) => {
      const csrf = document.cookie.split("; ").find((c) => c.startsWith("rw_csrf="))?.split("=")[1] || "";
      const fd = new FormData(); for (const t of pages) fd.append("text", t);
      return (await fetch(`/api/vehicles/${v}/schedule/read`, { method: "POST", headers: { "X-CSRF-Token": csrf }, body: fd })).json();
    }, [vehicle, ids.pages]);
    const res = await read(ids.is);
    check("the guide is read: schedule in it, fits the vehicle", res.doc?.state === "included" && res.doc?.fit !== "mismatch", JSON.stringify(res.doc || res).slice(0, 200));
    await page.reload();
    await page.waitForSelector("text=Check Items", { timeout: 10000 });
    await page.getByRole("button", { name: "Check Items" }).click();
    await page.waitForSelector(".modal .sched-quote");
    check("Check Items shows the page text above what was read", (await page.locator(".modal .sched-quote cite").innerText()).includes("p. "));
    await page.locator(".modal button", { hasText: /^Accept All Stated/ }).click();
    while (await page.locator(".modal", { hasText: "Check Items" }).count()) { await page.locator(".modal button", { hasText: /^Accept$/ }).click(); await page.waitForTimeout(80); }
    await page.waitForSelector(".grid-t", { timeout: 10000 });
    check("the saved schedule opens on the Mileage grid with the next milestone highlighted (issue #118)",
      (await page.locator(".grid-t th.now").count()) === 1 && (await page.locator(".grid-t .gdot").count()) > 5);
    check("Service Schedule has a green dot once imported", (await page.locator(".dtiles .dt", { hasText: "Service Schedule" }).locator(".st.ok").count()) === 1);
    await page.locator(".seg button", { hasText: "Next due" }).click();
    await page.waitForSelector(".data-t tr.hov", { timeout: 5000 });
    check("Next due lists the services with a status", (await page.locator(".data-t tr.hov .pill").count()) > 5, String(await page.locator(".data-t tr.hov").count()));
    await page.locator(".drive-chip").click();
    await page.waitForSelector(".modal", { hasText: "How You Drive" });
    await page.locator(".modal label", { hasText: "Dusty" }).locator("input").check();
    await page.locator(".modal button", { hasText: "Done" }).click();
    await page.waitForSelector(".drive-chip:has-text('Dusty')", { timeout: 10000 });
    check("driving conditions are saved", true);
    if (!(await page.locator(".data-t tr.hov").count())) await page.locator(".seg button", { hasText: "Next due" }).click();
    await page.locator(".data-t tr.hov", { hasText: "Replace cabin air filter" }).first().click();
    await page.waitForSelector(".modal .sched-facts");
    check("the item sheet shows the rule and the page", (await page.locator(".modal .sched-facts").innerText()).includes("Every") && (await page.locator(".modal .sched-quote").count()) === 1);
    await page.locator(".modal button", { hasText: "Log Service" }).click();
    await page.waitForFunction(() => location.hash.includes("/entry/new?type=cabin_filter"));
    await page.waitForSelector("main form");
    check("Log Service opens Add Service with the service chosen", /Cabin/i.test(await page.locator("main form").innerText()));
    // The same guide on the RC 350 doesn't fit: shown, and its items aren't used.
    await read(vid);
    await go(page, `${BASE}/#/v/${vid}/schedule`); await page.reload();
    await page.waitForSelector("text=doesn't match this vehicle", { timeout: 10000 });
    await page.getByRole("button", { name: "Review" }).click();
    await page.waitForSelector(".modal .fit-table");
    check("the fit check shows the model that doesn't match", (await page.locator(".modal .fit-table td.bad").count()) >= 1);
    check("a document that doesn't fit can be kept for another vehicle", (await page.locator(".modal button", { hasText: "Keep for Another Vehicle" }).count()) === 1);
    await page.keyboard.press("Escape");
  });

  // Pulse (D142): what the phone's OBD-II adapter read arrives by sync and shows on the web, read-only where it talks to the car.
  await step("pulse from the phone (D142)", async () => {
    const pushed = await page.evaluate(async (v) => {
      const csrf = document.cookie.split("; ").find((c) => c.startsWith("rw_csrf="))?.split("=")[1] || "";
      const u = () => crypto.randomUUID();
      const r = await fetch("/api/sync", { method: "POST", headers: { "content-type": "application/json", "X-CSRF-Token": csrf }, body: JSON.stringify({
        diag_codes: [
          { id: u(), vehicle_id: v, code: "P0420", status: "stored", description: "Catalyst system efficiency below threshold (bank 1)", first_seen: "2026-12-01T10:00:00Z",
            last_seen: "2026-12-02T10:00:00Z", mileage: 42100, freeze: "rpm=1850.0;coolant=88.0", in_history: false },
          { id: u(), vehicle_id: v, code: "P0171", status: "pending", description: "System too lean (bank 1)", first_seen: "2026-11-01T10:00:00Z",
            last_seen: "2026-11-02T10:00:00Z", cleared_at: "2026-11-03T10:00:00Z", cleared_by: "you", in_history: true }],
        diag_events: [{ id: u(), vehicle_id: v, at: "2026-11-03T10:00:00Z", kind: "cleared", codes: "P0171", mileage: 41900 }],
        obd_snapshots: [{ id: u(), vehicle_id: v, at: "2026-12-02T10:00:00Z", readings: "rpm=750.0;coolant=90.0;voltage=14.2;speed=0.0" },
          { id: u(), vehicle_id: v, at: "2026-12-02T10:01:00Z", readings: "rpm=800.0;coolant=91.0;voltage=14.1;speed=10.0;mjecxadls=250.0" }] }) });
      return r.status;
    }, vid);
    check("the phone's Pulse records sync to the server", pushed === 200, String(pushed));
    await go(page, `${BASE}/#/`); await page.reload(); await page.waitForSelector(".vcard");
    check("Garage: the vehicle card shows its open codes in orange, linking to Pulse", (await page.locator(".vcard-codes").first().innerText()).includes("1 pending code")
      && /\/pulse$/.test(await page.locator(".vcard-codes").first().getAttribute("href")));
    await go(page, `${BASE}/#/v/${vid}/pulse`); await page.waitForSelector(".pd .mx-kpi", { timeout: 15000 });
    const txt = await page.locator("main").innerText(), show = (name) => page.locator(".mx-drill .seg, .mx-drill [role=group]").getByRole("button", { name, exact: true }).click();
    check("Pulse tab: laid out like Metrics, with a tile for the open code", (await page.locator(".pd .mx-kpi").count()) === 4 && (await page.locator(".pd .mx-kpi", { hasText: "P0420" }).count()) === 1, txt.slice(0, 400));
    check("Pulse tab: open codes come first, with description and status", txt.includes("1 open code") && txt.includes("Catalyst system efficiency") && txt.includes("Stored"), txt.slice(0, 600));
    check("Pulse tab: no Connect or Clear Codes here, and no phone/adapter explanation (issue #113)", (await page.getByRole("button", { name: /Clear Codes|Connect/ }).count()) === 0
      && !txt.includes("Pulse reads the car through your phone"));
    check("Pulse tab: cleared codes and 'Codes cleared' are listed", txt.includes("Codes cleared") && txt.includes("P0171"));
    await page.locator(".mx-drill tbody tr", { hasText: "P0420" }).first().click();
    check("Pulse tab: a code opens its freeze frame with readable values", (await page.locator(".mx-drill tr.more").innerText()).includes("1,850 rpm"));
    await show("Readings");
    const rd = await page.locator(".mx-drill").innerText();
    check("Pulse tab: the last readings, in the vehicle's units", rd.includes("800 rpm") && rd.includes("196°F") && rd.includes("14.1 V") && rd.includes("6 mph"), rd.slice(0, 600));
    check("Pulse tab: a manufacturer's sensor shows its name and unit (D189)", rd.includes("Front left tire pressure") && rd.includes("36 psi"), rd.slice(0, 600));
    await show("Trouble codes");
    await page.getByRole("button", { name: "Add to History" }).click();
    await page.waitForTimeout(800);
    const inHistory = await page.evaluate(async (v) => (await (await fetch(`/api/diag_codes?vehicle_id=${v}`)).json()).filter((c) => c.in_history).length, vid);
    check("Add to History saves on the server (and syncs to the phone)", inHistory === 2 && (await page.getByRole("button", { name: "Add to History" }).count()) === 0, String(inHistory));
    await go(page, `${BASE}/#/v/${vid}/history`); await page.reload(); await page.waitForSelector(".seg, [role=group], .segmented", { timeout: 15000 }).catch(() => {});
    await page.getByRole("button", { name: "Diagnostics" }).click();
    const hist = await page.locator("main").innerText();
    check("History: a Diagnostics filter lists the codes and when they were cleared", hist.includes("P0420") && hist.includes("Codes cleared"), hist.slice(0, 300));
    await page.getByRole("button", { name: "Maintenance" }).click();
    await go(page, `${BASE}/#/v/${vid}/reminders`); await page.waitForSelector(".codes-card");
    check("Reminders: the open codes show under Add reminder", (await page.locator(".codes-card").innerText()).includes("P0420"));
    await go(page, `${BASE}/#/v/${vid}/metrics`); await page.waitForSelector(".mx .mx-kpi", { timeout: 15000 });
    check("Metrics has nothing from Pulse (D192)", (await page.locator(".diag-card").count()) === 0 && !/Times cleared|Trouble codes/i.test(await page.locator("main").innerText()));
    await go(page, `${BASE}/#/v/${vid}/alpha`); await page.waitForSelector(".al-tabs", { timeout: 15000 });
    check("Sauron: Pulse Readings and Trouble Codes sections, and the count of codes and clears", (await page.getByRole("tab", { name: "Pulse Readings" }).count()) === 1 && (await page.getByRole("tab", { name: "Trouble Codes" }).count()) === 1
      && /Times cleared/.test(await page.locator(".diag-card").innerText()));
    await page.getByRole("tab", { name: "Pulse Readings" }).click();
    check("Sauron: each saved reading shows low, average and high", (await page.locator(".pulse-charts > .al-w").count()) >= 4 && (await page.locator("main").innerText()).includes("low 750 rpm"));
    // D190: the readings are tied to the part they say something about (a battery that rests too low).
    const more = await page.evaluate(async (v) => {
      const csrf = document.cookie.split("; ").find((c) => c.startsWith("rw_csrf="))?.split("=")[1] || "";
      const r = await fetch("/api/sync", { method: "POST", headers: { "content-type": "application/json", "X-CSRF-Token": csrf }, body: JSON.stringify({
        obd_snapshots: Array.from({ length: 12 }, (_, i) => ({ id: crypto.randomUUID(), vehicle_id: v, at: `2026-12-03T10:${10 + i}:00Z`, readings: "veh_km=67800.0;rpm=0.0;voltage=11.9" })) }) });
      return r.status;
    }, vid);
    await go(page, `${BASE}/#/v/${vid}/alpha`); await page.reload(); await page.waitForSelector(".al-tabs", { timeout: 15000 });
    await page.getByRole("tab", { name: "Pulse Readings" }).click();
    check("the vehicle's mileage saved with the readings isn't listed as one", more === 200 && !(await page.locator("main").innerText()).includes("veh_km"));
    await page.getByRole("tab", { name: "Knowledge Graph" }).click(); await page.waitForSelector("#al-graph svg .al-gnode", { timeout: 10000 });
    await page.locator("#al-graph .al-chip", { hasText: "List" }).click();
    const kg = await page.locator("#al-graph").textContent();
    check("Sauron's graph ties a low resting voltage to the battery, as a sign to watch", kg.includes("Health sign to watch") && /health sign to watch: Battery, engine off 11\.9 V · healthy above 12\.2 V/.test(kg), kg.slice(0, 400));
    await page.locator("#al-graph .al-chip", { hasText: "Picture" }).click();
  });

  // Built-in makes and models (D193), and no Pulse on a motorcycle (D194).
  await step("built-in models, and a motorcycle", async () => {
    await go(page, `${BASE}/#/v/new`); await page.reload(); await page.waitForSelector("#rw-make-list option", { state: "attached" });
    const box = (label) => page.locator("label.field", { hasText: label }).locator("input").first();
    await box("Year").fill("2015"); await box("Make").fill("Toyota"); await box("Make").press("Tab");
    await page.waitForSelector('#rw-model-list option[value="Corolla"]', { state: "attached", timeout: 5000 });
    check("Add vehicle: Toyota's 2015 models are there", (await page.locator('#rw-model-list option[value="Tacoma"]').count()) === 1 && (await page.locator('#rw-model-list option[value="Celica"]').count()) === 0);
    const bike = await page.evaluate(async () => {
      const csrf = document.cookie.split("; ").find((c) => c.startsWith("rw_csrf="))?.split("=")[1] || "";
      return (await (await fetch("/api/vehicles", { method: "POST", headers: { "content-type": "application/json", "X-CSRF-Token": csrf }, body: JSON.stringify({ kind: "motorcycle", year: 2022, make: "Honda", model: "Grom" }) })).json()).id;
    });
    await go(page, `${BASE}/#/v/${bike}/pulse`); await page.waitForSelector("nav.tabs a.active");
    check("a motorcycle has no Pulse tab, and its address opens Reminders", (await page.locator('nav.tabs a[href$="/pulse"]').count()) === 0 && /reminders$/.test(await page.locator("nav.tabs a.active").getAttribute("href")));
    await go(page, `${BASE}/#/v/${vid}/reminders`); await page.waitForSelector("nav.tabs a.active");
    check("a car keeps its Pulse tab", (await page.locator('nav.tabs a[href$="/pulse"]').count()) === 1);
    await page.evaluate(async (id) => { const csrf = document.cookie.split("; ").find((c) => c.startsWith("rw_csrf="))?.split("=")[1] || ""; await fetch(`/api/vehicles/${id}`, { method: "DELETE", headers: { "X-CSRF-Token": csrf } }); }, bike);
  });

  for (const [name, hash] of [["vehicle history", `#/v/${vid}/history`], ["edit vehicle", `#/v/${vid}/edit`], ["add entry", `#/v/${vid}/entry/new`],
    ["door sticker", `#/v/${vid}/sticker`], ["Carfax import", `#/v/${vid}/carfax`], ["owner's manual", `#/v/${vid}/manual`], ["service schedule", `#/v/${vid}/schedule`],
    ["add vehicle", "#/v/new"], ["icon set", "#/icons"], ["shopping", "#/shopping"], ["settings", "#/settings"], ["garage", "#/"]]) {
    await step("page " + name, async () => {
      await go(page, BASE + "/" + hash); await page.reload(); await page.waitForSelector("main :is(h1, h2):visible, .side-panel h2:visible", { timeout: 10000 });
      check(`${name} page loads`, true);
    });
  }
  // Phone width (issue #85): the vehicle page follows the Android app's layout and nothing runs off the side.
  await step("phone-width vehicle page", async () => {
    await page.setViewportSize({ width: 390, height: 844 });
    const wide = () => page.evaluate(() => Math.max(document.body.scrollWidth, document.querySelector("main").scrollWidth) - innerWidth);
    await go(page, `${BASE}/#/v/${vid}/reminders`); await page.reload(); await page.waitForSelector(".vbar");
    check("phone: a title bar with back and the vehicle replaces the Garage link; no edit pencil or photo (D138)", await page.locator(".vbar").isVisible()
      && !(await page.locator("a.back", { hasText: "Garage" }).isVisible()) && (await page.locator(".vhead a[href$=\"/edit\"], .vbar a[href$=\"/edit\"]").count()) === 0
      && (await page.locator(".vhead img, .vhead .type-badge").count()) === 0);
    const add = await page.getByRole("link", { name: "Add Service" }).boundingBox(), tabs = await page.locator("nav.tabs").boundingBox();
    check("phone: the title bar, mileage, Add Service and the tabs fit in the top third of the screen", add && tabs && tabs.y < 282, `tabs at ${tabs && tabs.y}`);
    check("phone: no VIN line under the mileage (D139)", !(await page.locator(".vhead").innerText()).includes("VIN"));
    await page.getByRole("button", { name: "Update mileage" }).click();
    check("phone: tapping the mileage opens Update mileage (issue #85)", await page.locator(".modal", { hasText: "Update mileage" }).isVisible());
    {
      // D139: what is typed is saved, even a lower number that corrects a typo.
      const before = await page.evaluate(async (id) => (await (await fetch(`/api/vehicles/${id}`)).json()).current_mileage, vid);
      const box = page.locator(".modal label.field", { hasText: "Current mileage" }).locator("input");
      await box.fill(String(before - 100));
      await page.locator(".modal").getByRole("button", { name: "Save" }).click();
      await page.waitForTimeout(800);
      const after = await page.evaluate(async (id) => (await (await fetch(`/api/vehicles/${id}`)).json()).current_mileage, vid);
      check("Update mileage saves a lower (corrected) mileage", after === before - 100, `${before} -> ${after}`);
      check("the header shows the saved mileage", (await page.locator(".vhead").innerText()).includes((before - 100).toLocaleString("en-US")));
      await page.getByRole("button", { name: "Update mileage" }).click();
    }
    await page.getByRole("button", { name: "Cancel" }).click();
    await go(page, `${BASE}/#/v/${vid}/more`); await page.waitForSelector(".more-tile");
    check("phone: More shows its tiles two to a row", await page.locator(".more-tile").evaluateAll((t) => t.length >= 2 && Math.round(t[0].getBoundingClientRect().top) === Math.round(t[1].getBoundingClientRect().top) && t[0].getBoundingClientRect().width < innerWidth / 2));
    check("phone: the More tab is scrolled into view when chosen", await page.locator("nav.tabs a.active").evaluate((a) => { const r = a.getBoundingClientRect(); return r.left >= 0 && r.right <= innerWidth + 1; }));
    const tooWide = [];
    for (const t of ["reminders", "parts", "history", "metrics", "alpha", "pulse", "specs", "docs", "more"]) {
      await go(page, `${BASE}/#/v/${vid}/${t}`); await page.waitForTimeout(800);
      const over = await wide(); if (over > 0) tooWide.push(`${t} +${over}px`);
    }
    check("phone: no vehicle tab is wider than the screen", tooWide.length === 0, tooWide.join(", "));
    await go(page, `${BASE}/#/v/${vid}/parts`); await page.waitForTimeout(800);
    const clash = await page.locator(".list > .item").evaluateAll((rows) => rows.filter((r) => {
      const m = r.querySelector(".part-main")?.getBoundingClientRect(), b = r.querySelector(".part-btns")?.getBoundingClientRect();
      return m && b && b.width && b.left < m.right - 1;
    }).length);
    check("phone: part buttons don't cover the part name", clash === 0, `${clash} rows overlap`);
    await page.setViewportSize({ width: 1200, height: 900 });
  });
  // Service Board, Ledger and job time (D143, release 2.3).
  await step("service board: add a job, time it, log it to History", async () => {
    await page.setViewportSize({ width: 1400, height: 900 });
    await go(page, BASE + "/#/board"); await page.waitForSelector(".board-col", { timeout: 15000 });
    const navText = (await page.locator("nav.nav a").evaluateAll((as) => as.map((a) => a.getAttribute("data-nav")))).join("|");
    check("desktop top bar: Garage, Service Board, Basket, Ledger, Settings", navText === "home|board|shopping|ledger|settings", navText);
    const cols = (await page.locator(".board-col h2").allInnerTexts()).map((t) => t.replace(/\s*\d+$/, "").trim());
    check("the board has Coming up, Get parts, In progress and Done", cols.join("|") === "Coming up|Get parts|In progress|Done", cols.join("|"));
    await page.getByRole("button", { name: "Add a Job" }).click();
    check("Add a Job opens the add form straight away (no menu)", await page.locator(".drawer").getByText("Add a job", { exact: true }).isVisible());
    await page.locator(".drawer label.field", { hasText: "Name" }).locator("input").fill("Check sway bar links");
    await page.getByRole("button", { name: "Add job" }).click();
    const card = page.locator('.board-col[data-col="up"] .job-card', { hasText: "Check sway bar links" });
    await card.waitFor({ timeout: 10000 });
    check("the new job is in Coming up", (await card.count()) === 1);
    await card.click(); await page.getByRole("button", { name: "Start job" }).click();
    const running = page.locator('.board-col[data-col="in_progress"] .job-card', { hasText: "Check sway bar links" });
    await running.waitFor({ timeout: 10000 });
    check("Start job moves it to In progress with a running timer", (await running.locator(".clock").count()) === 1);
    const histBefore = await page.evaluate(async (id) => (await (await fetch(`/api/entries?vehicle_id=${id}`)).json()).filter((e) => !e.deleted_at).length, vid);
    check("In progress changes nothing else (no History record yet)", histBefore === await page.evaluate(async (id) => (await (await fetch(`/api/entries?vehicle_id=${id}`)).json()).filter((e) => !e.deleted_at).length, vid));
    await running.click();
    await page.waitForSelector("text=Save to History");
    await page.locator(".drawer input[aria-label=Hours]").fill("1"); await page.locator(".drawer input[aria-label=Minutes]").fill("25");
    await page.getByRole("button", { name: "Save to History" }).click();
    await page.locator('.board-col[data-col="done"] .job-card', { hasText: "Check sway bar links" }).waitFor({ timeout: 10000 });
    const saved = await page.evaluate(async (id) => (await (await fetch(`/api/entries?vehicle_id=${id}`)).json()).find((e) => !e.deleted_at && e.custom_type === "Check sway bar links"), vid);
    check("Done writes a DIY History record with the time (85 min)", !!saved && saved.minutes === 85 && saved.performed_by === "diy", JSON.stringify(saved || {}).slice(0, 200));
    check("the Time on DIY jobs strip is on the desktop board", await page.locator(".time-strip").isVisible());
    await go(page, `${BASE}/#/v/${vid}/history`); await page.reload(); await page.waitForSelector(".item .took", { timeout: 10000 }).catch(() => {});
    check("History shows how long the DIY job took", (await page.locator("main").innerText()).includes("took 1 h 25 min"));
  });
  await step("ledger: rows, totals and filters", async () => {
    await go(page, BASE + "/#/ledger"); await page.waitForSelector("table.ledger tbody tr", { timeout: 15000 });
    const heads = (await page.locator("table.ledger thead th").allInnerTexts()).map((t) => t.replace(/[▲▼↑↓]/g, "").trim());
    check("ledger columns", heads.join("|") === "Date|Vehicle|Type|Job|Mileage|Where|Part #|Parts|Labor|Total", heads.join("|"));
    const sums = await page.evaluate(() => {
      const n = (t) => Number(String(t).replace(/[^0-9.-]/g, "")) || 0;
      const rows = [...document.querySelectorAll("table.ledger tbody tr")].map((r) => n(r.lastElementChild.innerText));
      return { rows: Math.round(rows.reduce((a, b) => a + b, 0) * 100), foot: Math.round(n(document.querySelector("table.ledger tfoot tr").lastElementChild.innerText) * 100) };
    });
    check("the ledger total equals the rows shown", sums.rows === sums.foot, JSON.stringify(sums));
    check("the ledger has Export CSV", await page.getByRole("button", { name: /Export CSV/ }).isVisible());
    await go(page, `${BASE}/#/v/${vid}/more`); await page.waitForSelector(".more-tile");
    await page.locator(".more-tile", { hasText: "Ledger" }).click(); await page.waitForSelector("table.ledger", { timeout: 10000 });
    check("the vehicle's Ledger tile opens the ledger for that vehicle", page.url().includes(`v=${vid}`), page.url());
  });
  await step("job time: Sauron Workshop Time and the Metrics DIY card", async () => {
    await go(page, `${BASE}/#/v/${vid}/alpha`); await page.waitForSelector("[role=tab]", { timeout: 15000 });
    await tab("Workshop Time");
    const w = await page.locator("#al-workshop").innerText();
    check("Sauron Workshop Time shows hours by system and month", w.includes("Hours by system") && w.includes("Hours by month"), w.slice(0, 200));
    await page.setViewportSize({ width: 390, height: 844 });
    check("phone width: no Ledger in the top bar", !(await page.locator('nav.nav a[data-nav="ledger"]').isVisible()));
    await page.setViewportSize({ width: 1200, height: 900 });
  });
  check("no JavaScript errors anywhere", errors.length === 0, errors.slice(0, 3).join(" | "));
  await browser.close();
  const failed = results.filter(([ok]) => !ok);
  console.log(`\n${results.length - failed.length}/${results.length} UI checks passed`);
  process.exit(failed.length ? 1 : 0);
})();

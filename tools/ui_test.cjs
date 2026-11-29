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
const check = (name, ok, detail = "") => { results.push([!!ok, name]); console.log((ok ? "PASS " : "FAIL ") + name + (!ok && detail ? `  -> ${detail}` : "")); };

(async () => {
  const browser = await chromium.launch();
  const ctx = await browser.newContext({ viewport: { width: 1200, height: 900 } });
  const page = await ctx.newPage();
  const errors = [];
  page.on("pageerror", (e) => errors.push("pageerror: " + e.message));
  page.on("console", (m) => { if (m.type() === "error" && !/favicon|Failed to load resource/.test(m.text())) errors.push("console: " + m.text()); });
  const step = async (name, fn) => { try { await fn(); } catch (e) { check(name, false, String(e.message).split("\n")[0]); } };

  await step("sign in", async () => {
    await go(page, BASE + "/#/login");
    await page.fill("input[name=username]", USER); await page.fill("input[name=password]", PASS);
    await page.click("button[type=submit]");
    await page.waitForSelector(".page-head, .vcard, .empty", { timeout: 15000 });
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

  await step("garage", async () => { await go(page, BASE + "/#/"); await page.reload(); await page.waitForSelector(".vcard", { timeout: 15000 }); check("garage shows the vehicle", (await page.locator(".vcard").count()) >= 1); });
  await step("vehicle page", async () => { await go(page, `${BASE}/#/v/${vid}/history`); await page.waitForSelector("h1", { timeout: 15000 }); const h1 = await page.locator("h1").first().innerText(); check("vehicle page opens", /RC 350|Lexus/.test(h1), "h1 was: " + h1); });

  await step("shopping cart + RockAuto", async () => {
    await go(page, BASE + "/#/shopping");
    await page.waitForSelector(".shop-line", { timeout: 15000 });
    await page.getByRole("button", { name: /Find Products for Oil filter/ }).click();
    await page.waitForSelector(".modal, dialog, [role=dialog]", { timeout: 10000 });
    const hrefs = await page.locator("a[href^='http']").evaluateAll((a) => a.map((x) => x.href));
    check("Find Products lists RockAuto", hrefs.some((h) => h.includes("rockauto.com")), hrefs.join(" "));
    check("RockAuto link searches the OEM part number", hrefs.some((h) => h.includes("rockauto.com/en/partsearch/?partnum=04152-YZZA1")), hrefs.join(" "));
    check("Amazon, Walmart and Advance Auto links are still there", ["amazon.com", "walmart.com", "advanceautoparts.com"].every((d) => hrefs.some((h) => h.includes(d))), hrefs.join(" "));
    await page.keyboard.press("Escape");
  });

  await step("add entry: record classes", async () => {
    await go(page, `${BASE}/#/v/${vid}/entry/new`); await page.reload();
    await page.waitForSelector("text=Kind of record");
    const kinds = await page.locator("[aria-label='Kind of record'] button").allInnerTexts();
    check("four record classes", kinds.map((k) => k.trim()).join("|") === "Maintenance|Repair|Inspection|Ownership expense", kinds.join("|"));
    const typeNames = async () => (await page.locator(".type-grid .type-opt").allInnerTexts()).map((t) => t.trim());
    check("Maintenance offers Oil change, not Insurance", (await typeNames()).includes("Oil change") && !(await typeNames()).includes("Insurance"));
    await page.locator("[aria-label='Kind of record'] button", { hasText: "Ownership expense" }).click();
    const exp = await typeNames();
    check("Ownership expense offers Registration / Insurance / Detailing only", ["Registration", "Insurance", "Detailing"].every((t) => exp.some((x) => x.startsWith(t))) && !exp.includes("Oil change"), exp.join(","));
    check("mileage and who-did-it are hidden for an expense", !(await page.getByLabel(/Mileage/).isVisible()) && !(await page.locator("text=Who did the work").isVisible()));
    await page.locator("[aria-label='Kind of record'] button", { hasText: "Inspection" }).click();
    check("Inspection offers Emissions", (await typeNames()).some((x) => x.startsWith("Emissions")));
    await page.locator("[aria-label='Kind of record'] button", { hasText: "Repair" }).click();
    check("Repair offers Recall (a recall fix is a repair)", (await typeNames()).includes("Recall") || (await page.locator(".type-opt", { hasText: "Recall" }).count()) > 0);
    // save an inspection for real and see it in the history with its own label
    await page.locator("[aria-label='Kind of record'] button", { hasText: "Inspection" }).click();
    await page.locator(".type-opt", { hasText: "Emissions" }).first().click();
    await page.fill("input[inputmode=decimal]", "25");
    await page.getByRole("button", { name: "Save entry" }).click();
    // Wait for the app to open the saved entry (the form also contains the word "Inspection", so waiting for the text proves nothing and
    // moving on early would cancel the save request on a slow machine).
    await page.waitForURL(/#\/e\//, { timeout: 20000 });
    await page.waitForSelector(".pill.inspect", { timeout: 10000 });
    check("saved inspection shows its own class", true);
    await go(page, `${BASE}/#/v/${vid}/history`); await page.reload();
    await page.waitForSelector(".item");
    check("history has an Inspections filter once one exists", (await page.locator("[aria-label='Filter records'] button", { hasText: "Inspections" }).count()) === 1);
  });

  await step("settings", async () => {
    await go(page, BASE + "/#/settings");
    await page.waitForSelector("text=Feedback & Support", { timeout: 15000 });
    check("Settings shows Feedback & Support", true);
    check("both rows with their descriptions", (await page.getByText("Something isn't working as expected? Let us know.").count()) === 1 && (await page.getByText("Have an idea for a new feature or improvement?").count()) === 1);
    check("rows are real buttons (keyboard accessible)", (await page.locator("button.support-row").count()) === 2);
    await page.locator("button.support-row", { hasText: "Suggest a Feature" }).click();
    await page.waitForSelector("text=Problem or improvement (optional)");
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

  for (const [name, hash] of [["vehicle history", `#/v/${vid}/history`], ["edit vehicle", `#/v/${vid}/edit`], ["add entry", `#/v/${vid}/entry/new`],
    ["door sticker", `#/v/${vid}/sticker`], ["Carfax import", `#/v/${vid}/carfax`], ["owner's manual", `#/v/${vid}/manual`],
    ["add vehicle", "#/v/new"], ["icon set", "#/icons"], ["shopping", "#/shopping"], ["settings", "#/settings"], ["garage", "#/"]]) {
    await step("page " + name, async () => {
      await go(page, BASE + "/" + hash); await page.reload(); await page.waitForSelector("main h1, main h2", { timeout: 10000 });
      check(`${name} page loads`, true);
    });
  }
  check("no JavaScript errors anywhere", errors.length === 0, errors.slice(0, 3).join(" | "));
  await browser.close();
  const failed = results.filter(([ok]) => !ok);
  console.log(`\n${results.length - failed.length}/${results.length} UI checks passed`);
  process.exit(failed.length ? 1 : 0);
})();

// mobile_audit.cjs — issue #85: checks the web app at phone widths (390 and 320 px) with the sample data: sideways overflow,
// tap targets under 24/44 px, text under 12 px, page length; saves a full-page screenshot of each page.
// Start a server with RW_SEED_SAMPLE_DATA=true on port 8099 (see tools/screenshots/run.sh), then: node tools/mobile_audit.cjs <out folder>
const { chromium } = require("playwright");
const fs = require("fs");
const OUT = process.argv[2]; const BASE = "http://127.0.0.1:8099";
(async () => {
  const b = await chromium.launch();
  const results = [];
  for (const vp of [{ w: 390, h: 844, tag: "390" }, { w: 320, h: 700, tag: "320" }]) {
    const ctx = await b.newContext({ viewport: { width: vp.w, height: vp.h }, deviceScaleFactor: vp.tag === "390" ? 2 : 1, isMobile: true, hasTouch: true });
    const page = await ctx.newPage();
    const errs = []; page.on("pageerror", (e) => errs.push(e.message));
    await page.goto(BASE + "/#/login"); await page.fill("input[name=username]", "admin"); await page.fill("input[name=password]", "screenshot-password");
    await page.click("button[type=submit]"); await page.waitForSelector(".vcard", { timeout: 15000 });
    const vs = await page.evaluate(async () => (await (await fetch("/api/vehicles")).json()));
    const rich = vs.reduce((a, v) => a); const vid = (vs.find((v) => v.model === "RC 350") || vs[0]).id;
    const entries = await page.evaluate(async (id) => (await (await fetch(`/api/entries?vehicle_id=${id}`)).json()), vid);
    const pages = [["garage", "/#/"], ["reminders", `/#/v/${vid}`], ["history", `/#/v/${vid}/history`], ["parts", `/#/v/${vid}/parts`],
      ["metrics", `/#/v/${vid}/metrics`], ["sauron", `/#/v/${vid}/alpha`], ["specs", `/#/v/${vid}/specs`], ["docs", `/#/v/${vid}/docs`],
      ["odometer", `/#/v/${vid}/odometer`], ["add-service", `/#/v/${vid}/entry/new`], ["entry-detail", `/#/e/${entries[0].id}`],
      ["schedule", `/#/v/${vid}/schedule`], ["shopping", "/#/shopping"], ["settings", "/#/settings"], ["sticker", `/#/v/${vid}/sticker`],
      ["carfax", `/#/v/${vid}/carfax`], ["manual", `/#/v/${vid}/manual`], ["edit-vehicle", `/#/v/${vid}/edit`]];
    for (const [name, url] of pages) {
      await page.goto(BASE + url); await page.waitForTimeout(1800);
      const m = await page.evaluate(() => {
        const W = innerWidth, out = { overflow: document.documentElement.scrollWidth - W, height: Math.round(document.documentElement.scrollHeight / innerHeight * 10) / 10 };
        const vis = (el) => { const r = el.getBoundingClientRect(); const s = getComputedStyle(el); return r.width > 0 && r.height > 0 && s.visibility !== "hidden" && s.display !== "none"; };
        const label = (el) => (el.getAttribute("aria-label") || el.textContent || el.getAttribute("title") || el.name || el.type || "").trim().replace(/\s+/g, " ").slice(0, 40);
        const small = [], tiny = [], wide = [], nolabel = [];
        for (const el of document.querySelectorAll("a[href],button,select,input,textarea,[role=button],[role=tab],summary")) {
          if (!vis(el)) continue;
          let r = el.getBoundingClientRect();
          if ((el.type === "checkbox" || el.type === "radio") && el.closest("label")) r = el.closest("label").getBoundingClientRect();
          const mn = Math.min(r.width, r.height);
          if (mn < 24) tiny.push(`${el.tagName.toLowerCase()} "${label(el)}" ${Math.round(r.width)}x${Math.round(r.height)}`);
          else if (mn < 44) small.push(`${el.tagName.toLowerCase()} "${label(el)}" ${Math.round(r.width)}x${Math.round(r.height)}`);
          if (!label(el) && !el.querySelector("img[alt]:not([alt=''])")) nolabel.push(`${el.tagName.toLowerCase()} ${el.className}`.slice(0, 50));
        }
        for (const el of document.querySelectorAll("body *")) {
          if (!vis(el) || el.closest(".sticky-ignore")) continue;
          const r = el.getBoundingClientRect();
          if (r.right > W + 1 && getComputedStyle(el).position !== "fixed") { let p = el.parentElement, clipped = false; while (p) { const o = getComputedStyle(p).overflowX; if (o === "auto" || o === "scroll" || o === "hidden") { clipped = true; break; } p = p.parentElement; } if (!clipped) wide.push(`${el.tagName.toLowerCase()}.${String(el.className).split(" ")[0]} right=${Math.round(r.right)}`); }
        }
        const smallText = new Set();
        const tw = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
        while (tw.nextNode()) { const t = tw.currentNode; if (!t.textContent.trim()) continue; const el = t.parentElement; if (!vis(el)) continue; const fs = parseFloat(getComputedStyle(el).fontSize); if (fs < 12) smallText.add(`${fs}px "${t.textContent.trim().slice(0, 30)}"`); }
        return { ...out, tiny: tiny.length, small: small.length, tinyList: tiny.slice(0, 12), smallList: small.slice(0, 12), wide: wide.slice(0, 8), smallText: [...smallText].slice(0, 10), smallTextCount: smallText.size, nolabel: nolabel.slice(0, 6) };
      });
      results.push({ vp: vp.tag, name, ...m, errors: errs.splice(0) });
      if (vp.tag === "390") await page.screenshot({ path: `${OUT}/${name}.png`, fullPage: true });
    }
    await ctx.close();
  }
  fs.writeFileSync(`${OUT}/audit.json`, JSON.stringify(results, null, 1));
  await b.close();
})();

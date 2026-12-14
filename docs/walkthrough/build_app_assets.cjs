// build_app_assets.cjs — photographs the drawn screens (shot.html) for the Android app's walkthrough, in light and dark,
// and prints where the tour's ring goes on each picture.  Needs Playwright.  Usage:  node docs/walkthrough/build_app_assets.cjs OUTDIR
const { chromium } = require('playwright'); const path = require('path'); const fs = require('fs');
const out = process.argv[2] || '/tmp/walk_png'; fs.mkdirSync(out, { recursive: true });
const SHOTS = { garage: 'garage', board: 'board', basket: 'basket', reminders: 'Reminders', parts: 'Parts', history: 'History', metrics: 'Metrics', specs: 'Specs', documents: 'Documents', more: 'More' };
(async () => {
  const b = await chromium.launch(); const p = await b.newPage({ viewport: { width: 360, height: 720 }, deviceScaleFactor: 2 });
  const rings = {};
  for (const [name, s] of Object.entries(SHOTS)) for (const theme of ['light', 'dark']) {
    await p.goto('file://' + path.resolve(__dirname, 'shot.html') + `?s=${s}&theme=${theme}`); await p.waitForTimeout(150);
    await (await p.$('#shot')).screenshot({ path: `${out}/walk_${name}_${theme[0]}.png` });
    if (theme === 'light' && !['garage', 'board', 'basket'].includes(name)) rings[name] = await p.evaluate(() => {
      const on = document.querySelector('.m-tabs .on').getBoundingClientRect(), nx = (document.querySelector('.m-tabs .on').nextElementSibling || document.querySelector('.m-tabs .on')).getBoundingClientRect();
      return { one: [on.left / 360, on.top / 720, on.width / 360, on.height / 720], two: [on.left / 360, on.top / 720, (nx.right - on.left) / 360, on.height / 720] };
    });
  }
  console.log(JSON.stringify(rings, null, 1)); await b.close();
})();

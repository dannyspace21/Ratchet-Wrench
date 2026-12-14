// shared.js — the drawings of the app's screens (made from the app's real colors, icons and wording) and the helpers
// the example pages share.  The vehicles, numbers and parts in the drawings are made-up examples.
// The words of the walkthrough itself come from text.js; the icons come from icons.js (build_icons.py).
window.WT = (() => {
  const esc = s => String(s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
  // Plain text to safe HTML.  [words](https://link) becomes a link; nothing else is allowed.
  const fmt = s => esc(s).replace(/\[([^\]]+)\]\((https:\/\/[^)\s]+)\)/g, '<a href="$2" target="_blank" rel="noopener">$1</a>');
  const ic = (n, s = 22) => `<svg width="${s}" height="${s}" viewBox="0 0 24 24" aria-hidden="true">${(window.ICONS || {})['ui_' + n] || (window.ICONS || {})['type_' + n] || ''}</svg>`;
  const tb = (type, kind = 'neutral') => `<span class="m-badge ${kind}">${ic(type, 26)}</span>`;

  // Which screen each step of the first-launch cards shows (the words are in text.js, live).
  const STEPS = ['garage', 'vehicle', 'board', 'basket', 'metrics']
    .map((screen, i) => ({ screen, get title() { return window.WORDS.a.steps[i].title; }, get text() { return window.WORDS.a.steps[i].text; } }));
  // The editor page sends new wording (wtWords) or asks to jump somewhere (wtGoto); each page passes in what to redraw.
  const listen = (onWords, onGoto) => addEventListener('message', e => {
    const d = e.data || {};
    if (d.wtWords) { window.WORDS = d.wtWords; onWords(); }
    if (d.wtGoto && onGoto) onGoto(d.wtGoto);
  });

  const pill = (t, k) => `<em class="m-pill ${k}">${t}</em>`;
  const top = (t, back) => `<header class="m-top">${back ? ic('chevron_left', 24) : ''}<b>${t}</b></header>`;
  const btn = (t, icon, k = 'pri', cls = '') => `<span class="m-btn ${k} ${cls}">${icon ? ic(icon, 20) : ''}${t}</span>`;
  const lrow = (badge, a, lines, right = '') => `<div class="m-lr">${badge}<div class="m-lt"><b>${a}</b>${lines.map(l => `<small>${l}</small>`).join('')}</div>${right}</div>`;

  const NAV = [['garage', 'home', 'Garage'], ['board', 'board', 'Service Board'], ['plus'], ['shopping', 'basket', 'Basket'], ['settings', 'settings', 'Settings']];
  const bar = on => `<nav class="m-bar">${NAV.map(([k, i, l]) => k === 'plus'
    ? `<span class="m-plus">${ic('plus', 26)}</span>`
    : `<span class="m-nav${on === k ? ' on' : ''}"><i>${ic(i)}</i>${l}</span>`).join('')}</nav>`;

  // ---- the example vehicles (made up)
  const VEH = [
    { name: 'Daily Driver', full: '2019 Honda CR-V', km: '48,210 mi', kind: 'car', art: 'car', pill: ['Due soon', 'warn'] },
    { name: 'Weekend Hauler', full: '2015 Ford F-150', km: '112,900 mi', kind: 'car', art: 'truck', pill: null },
    { name: 'Trail Bike', full: '2012 Kawasaki KLR650', km: '9,480 mi', kind: 'motorcycle', art: 'bike', pill: ['Overdue', 'bad'] },
  ];
  const garage = () => `${top('Garage')}<div class="m-body scroll">${VEH.map(v => `<div class="m-card gc"><div class="m-cover">${(window.ART || {})[v.art] || ic(v.kind, 40)}</div>
    <div class="m-gb"><b>${v.name}</b><small>${v.full}</small><div class="m-gr"><b class="mi">${v.km}</b>${v.pill ? pill(...v.pill) : ''}<span class="m-edit">${ic('edit', 20)}</span></div></div></div>`).join('')}</div>${bar('garage')}`;

  // ---- a vehicle's tabs
  const TABS = ['Reminders', 'Parts', 'History', 'Metrics', 'Sauron', 'Pulse', 'Specs', 'Documents', 'More'];
  const cartBtns = `<span class="m-ib">${ic('cart', 22)}</span><span class="m-ib">${ic('basket_plus', 22)}</span>`;
  const BODY = {
    Reminders: () => `<div class="m-pad">${btn('Add Reminder', 'plus', 'pri', 'wide')}
      <div class="m-card">${lrow(tb('oil_change'), 'Oil change', ['420 mi left · 18 days left', 'every 5,000 mi or every 6 months'], pill('Due soon', 'warn'))}</div>
      <div class="m-card">${lrow(tb('tire_rotation'), 'Tire rotation', ['2,100 mi left', 'every 7,500 mi'], pill('OK', 'ok'))}</div>
      <div class="m-card">${lrow(tb('cabin_filter'), 'Cabin air filter', ['6,300 mi left · 214 days left', 'every 15,000 mi or every 12 months'], pill('OK', 'ok'))}</div>
      <div class="m-card">${lrow(tb('brake_fluid'), 'Brake fluid', ['598 days left', 'every 36 months'], pill('OK', 'ok'))}</div></div>`,
    Parts: () => `<div class="m-pad"><div class="m-two">${btn('Add part', 'plus')}${btn('Honda parts', 'external', 'out')}</div>
      <div class="m-card">${lrow(tb('oil_filter'), 'Oil filter', ['<b>15400-PLM-A02</b>', 'Honda genuine'], cartBtns)}</div>
      <div class="m-card">${lrow(tb('cabin_filter'), 'Cabin air filter', ['<b>80292-TG0-A01</b>'], cartBtns)}</div>
      <div class="m-card">${lrow(tb('wipers'), 'Wiper blades', ['<b>No part number yet</b>', '26 in and 17 in'], cartBtns)}</div></div>`,
    History: () => `<div class="m-pad">
      <div class="m-card">${lrow(tb('brake_inspection', 'inspect'), 'Brake inspection', ['Nov 30, 2026 · 47,900 mi'], '<b>$89.00</b>')}</div>
      <div class="m-card">${lrow(tb('oil_change', 'maint'), 'Oil change', ['Jun 2, 2026 · 40,700 mi'], '<b>$64.50</b>')}</div>
      <div class="m-card">${lrow(tb('tire_replacement', 'maint'), 'Tires, set of 4', ['Mar 14, 2026 · 37,200 mi'], '<b>$812.00</b>')}</div>
      <div class="m-card">${lrow(tb('battery', 'repair'), 'Battery', ['Jan 9, 2026 · 35,600 mi'], '<b>$189.99</b>')}</div></div>`,
    Metrics: () => `<div class="m-pad"><div class="m-chips"><span class="on">All time</span><span>5 years</span><span>2 years</span><span>12 months</span></div>
      <div class="m-tiles"><div class="m-tile"><small>RECORDS</small><b>14</b><small>all logged work</small></div><div class="m-tile on"><small>TOTAL SPENT</small><b>$3,482.50</b><small>12 with a cost</small></div>
      <div class="m-tile"><small>OIL CHANGE</small><b>6</b><small>times done</small></div><div class="m-tile"><small>AVG. MI BETWEEN</small><b>5,120</b><small>about every 6 months</small></div></div>
      <div class="m-card m-donut"><b>By category</b><small>Tap a category to filter everything by it</small><div><svg viewBox="0 0 42 42" width="104" height="104"><g fill="none" stroke-width="7" transform="rotate(-90 21 21)">
        <circle cx="21" cy="21" r="15.9" stroke="#0D9488" stroke-dasharray="46 54"/><circle cx="21" cy="21" r="15.9" stroke="#EA580C" stroke-dasharray="28 72" stroke-dashoffset="-46"/><circle cx="21" cy="21" r="15.9" stroke="#1D4ED8" stroke-dasharray="16 84" stroke-dashoffset="-74"/><circle cx="21" cy="21" r="15.9" stroke="#6D28D9" stroke-dasharray="10 90" stroke-dashoffset="-90"/></g></svg>
        <ul><li><i style="background:#0D9488"></i>Fluids and filters</li><li><i style="background:#EA580C"></i>Tires</li><li><i style="background:#1D4ED8"></i>Brakes</li><li><i style="background:#6D28D9"></i>Other</li></ul></div></div></div>`,
    Specs: () => `<div class="m-pad"><div class="m-tiles3"><div><i></i>Owner’s Manual</div><div><i></i>Service Schedule</div><div><i></i>Warranty</div></div>
      <small class="m-k">VEHICLE</small><div class="m-card m-kv"><p><small>VIN</small>1HGCV1F3XKA123456</p><p><small>Year</small>2019</p><p><small>Make</small>Honda</p><p><small>Model</small>CR-V</p></div></div>`,
    Documents: () => `<div class="m-pad">${[['Owner’s manual', 'PDF · 412 pages · 18.4 MB'], ['Carfax report', 'PDF · 6 pages · 310 KB'], ['Warranty booklet', 'PDF · 28 pages · 2.1 MB']].map(([a, b]) => `<div class="m-card">${lrow(`<span class="m-badge neutral">${ic('book', 26)}</span>`, a, [b], '<span class="m-link">Open</span>')}</div>`).join('')}</div>`,
    More: () => `<div class="m-pad"><div class="m-more">${[['sticker', 'Door Sticker', 'Read tire sizes and pressures from the sticker'], ['carfax', 'Import Carfax', 'Add service records from a Carfax PDF'], ['report', 'Generate Report', 'History report as a PDF'], ['factory', 'Manufacturer Website', 'Honda']].map(([i, a, b]) => `<div class="m-card"><span class="m-badge neutral">${ic(i, 26)}</span><b>${a}</b><small>${b}</small></div>`).join('')}</div></div>`,
  };
  const tabs = tab => { const a = TABS.indexOf(tab), from = Math.max(0, Math.min(a - 1, TABS.length - 4)); return `<div class="m-tabs">${TABS.slice(from, from + 5).map(t => `<span class="${t === tab ? 'on' : ''}">${t}</span>`).join('')}</div>`; };
  const vehicle = (tab = 'Reminders', mileage = '48,210 mi', fab = true) => `${top('Daily Driver', 1)}<div class="m-body"><div class="m-mile"><b>${mileage}</b></div>${tabs(tab)}${(BODY[tab] || BODY.Reminders)()}</div>${fab ? `<span class="m-fab">${ic('plus', 22)}Add Service</span>` : ''}`;

  const board = () => `${top('Service Board')}<div class="m-body"><div class="m-chips pad"><span class="on">Coming up 3</span><span>Get parts 1</span><span>In progress</span><span>Done</span></div><div class="m-pad">
    <div class="m-card bc rec"><div class="m-bt"><small>Daily Driver</small>${pill('Recall', 'bad')}</div><b>Fuel pump relay</b><small class="bad">Open recall</small><div class="m-bb">${btn('Mark Fixed', 'check', 'pri')}</div></div>
    <div class="m-card bc"><div class="m-bt"><small>Daily Driver</small></div><b>Oil change</b><small class="warn">Due soon · 420 mi left</small><small>You usually take 45 min</small><div class="m-bb">${btn('Get Parts', 'basket', 'out')}${btn('Start Job', 'timer', 'pri')}</div></div>
    <div class="m-card bc"><div class="m-bt"><small>Weekend Hauler</small></div><b>Tire rotation</b><small>2,100 mi left</small><div class="m-bb">${btn('Get Parts', 'basket', 'out')}${btn('Start Job', 'timer', 'pri')}</div></div></div></div>${bar('board')}`;

  const basket = () => `${top('Shopping Basket')}<div class="m-body"><div class="m-pad"><small class="m-sub">Build your parts list for the work ahead</small>
    <div class="m-chips"><span class="on">All</span><span>Daily Driver</span><span>Weekend Hauler</span></div><b>Daily Driver</b>
    ${[['Engine oil 0W-20', 'OEM 08798-9031', '5 qt · full synthetic', 'For: Oil change', 0], ['Oil filter', 'OEM 15400-PLM-A02', '', 'For: Oil change', 0], ['Cabin air filter', 'OEM 80292-TG0-A01', '', 'For: Cabin air filter', 1]].map(([a, b, c, d, on]) => `<div class="m-card"><div class="m-lr"><span class="m-box${on ? ' on' : ''}">${on ? ic('check', 16) : ''}</span><div class="m-lt"><b>${a}</b><small><b>${b}</b></small>${c ? `<small>${c}</small>` : ''}<small>${d}</small></div></div></div>`).join('')}</div></div>${bar('shopping')}`;

  const SCREENS = { garage, vehicle: () => vehicle('Reminders'), board, basket, metrics: () => vehicle('Metrics') };
  const screen = k => `<div class="m-screen">${SCREENS[k]()}</div>`;
  const vscreen = (tab, mileage, fab) => `<div class="m-screen">${vehicle(tab, mileage, fab)}</div>`;

  const CSS = `
  body{margin:0;min-height:100dvh;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:18px;padding:24px 16px;background:light-dark(#e9ebef,#05080f);color:var(--m-ink);font:16px/1.5 Roboto,system-ui,sans-serif}
  *{box-sizing:border-box;min-width:0}
  .intro{max-width:560px;text-align:center}.intro h1{font-size:26px;line-height:1.15;margin:0 0 6px}.intro p{margin:0;color:var(--m-mut)}.intro a,.note a{color:var(--m-acc)}
  .phone{position:relative;width:360px;height:740px;flex:none;border:10px solid #111;border-radius:44px;overflow:hidden;background:var(--m-bg);box-shadow:0 20px 50px #0003}
  .again{font:600 15px Roboto,system-ui,sans-serif;min-height:44px;padding:0 18px;border-radius:99px;border:1px solid var(--m-line);background:var(--m-card);color:var(--m-ink);cursor:pointer}
  .note{font-size:13px;color:var(--m-mut)}
  .embed body{padding:0;background:transparent}.embed .intro,.embed .note{display:none}
  @media(max-width:420px){body{padding:0}.phone{width:100vw;height:100dvh;border:0;border-radius:0}.intro,.note,.again{display:none}}
  .wt-pane,#stage{position:absolute;inset:0}[hidden]{display:none!important}
  button{font-family:inherit}button:focus-visible{outline:3px solid var(--m-acc);outline-offset:2px}
  @media(prefers-reduced-motion:reduce){*{transition:none!important;animation:none!important}}
  .ex{position:absolute;z-index:1;bottom:92px;left:16px;font-size:11px;font-weight:700;color:var(--m-acc);background:var(--m-accS);padding:3px 8px;border-radius:99px}
  .m-screen{position:absolute;inset:0;display:flex;flex-direction:column;background:var(--m-bg);color:var(--m-ink);font:14px/1.35 Roboto,system-ui,sans-serif;text-align:left;overflow:hidden}
  .m-top{display:flex;align-items:center;gap:8px;padding:14px 12px 10px 16px;font-size:22px;min-height:64px}.m-top b{font-weight:700}
  .m-body{flex:1;overflow:hidden;display:flex;flex-direction:column;position:relative;min-height:0}
  .m-body.scroll{padding:8px 16px;gap:10px}
  .m-pad{padding:12px 16px;display:flex;flex-direction:column;gap:10px}
  .m-k{color:var(--m-mut);font-size:11px;font-weight:700;letter-spacing:.04em}.m-sub{color:var(--m-mut)}
  .m-card{background:var(--m-card);border:1px solid var(--m-line);border-radius:16px}
  .m-card small,.m-lt small{display:block;color:var(--m-mut);font-size:12px}
  .m-cover{aspect-ratio:16/9;background:linear-gradient(180deg,light-dark(#dbeafe,#172554) 0,light-dark(#eef2f7,#1e2a44) 68%,light-dark(#cbd5e1,#2b3852) 68%);display:grid;place-items:end center;color:var(--m-mut);border-radius:15px 15px 0 0;padding:6px 10px 0;overflow:hidden}.m-cover svg{width:100%;height:100%}
  .art-pic{display:block}.art-pic svg{width:100%;height:auto;display:block}
  .gc{overflow:hidden;flex:none}.m-gb{padding:12px 12px 12px 16px;display:flex;flex-direction:column;gap:3px}.m-gb>b{font-size:16px}.m-gb small{font-size:12px}
  .m-gr{display:flex;align-items:center;gap:8px}.m-gr .mi{flex:1;font-size:16px;font-weight:800}
  .m-edit{width:44px;height:44px;border-radius:12px;background:var(--m-accS);color:var(--m-acc);display:grid;place-items:center}
  .m-pill{font-style:normal;font-weight:700;font-size:12px;padding:2px 9px;border-radius:99px;white-space:nowrap}
  .m-pill.warn{background:var(--m-warnS);color:var(--m-warn)}.m-pill.ok{background:var(--m-okS);color:var(--m-ok)}.m-pill.bad{background:var(--m-badS);color:var(--m-bad)}
  small.bad{color:var(--m-bad)!important}small.warn{color:var(--m-warn)!important}
  .m-mile{padding:2px 16px 4px;font-size:16px}
  .m-tabs{display:flex;overflow:hidden;white-space:nowrap;border-bottom:1px solid var(--m-line);padding-left:6px}
  .m-tabs span{padding:12px 14px;font-weight:600;font-size:14px;color:var(--m-mut);border-bottom:3px solid transparent;flex:none}.m-tabs .on{color:var(--m-acc);border-color:var(--m-acc)}
  .m-btn{display:inline-flex;align-items:center;justify-content:center;gap:8px;min-height:52px;padding:0 16px;border-radius:14px;font-weight:600;font-size:14px;flex:1}
  .m-btn.pri{background:var(--m-acc);color:#fff}.m-btn.out{border:1px solid var(--m-line);color:var(--m-ink);background:transparent}.m-btn.wide{flex:none}
  .m-two{display:flex;gap:8px}
  .m-lr{display:flex;align-items:center;gap:14px;padding:14px;min-height:64px}.m-lt{flex:1;display:flex;flex-direction:column;gap:2px}.m-lt>b{font-size:14px}.m-lt small b{color:var(--m-ink)}
  .m-badge{flex:none;width:48px;height:48px;border-radius:14px;display:grid;place-items:center;background:var(--m-sv);color:var(--m-ink)}
  .m-badge.maint{background:var(--m-maintS);color:var(--m-maint)}.m-badge.repair{background:var(--m-badS);color:var(--m-bad)}.m-badge.inspect{background:var(--m-inspS);color:var(--m-insp)}
  .m-ib{width:44px;height:44px;display:grid;place-items:center;color:var(--m-acc);flex:none;margin-left:-6px}
  .m-link{color:var(--m-acc);font-weight:600}
  .m-chips{display:flex;gap:8px;overflow:hidden;white-space:nowrap}.m-chips.pad{padding:4px 16px 0}
  .m-chips span{padding:7px 12px;border-radius:9px;border:1px solid var(--m-line);font-weight:600;font-size:13px;color:var(--m-ink);flex:none}.m-chips .on{background:var(--m-accS);border-color:var(--m-acc);color:var(--m-acc)}
  .m-tiles{display:grid;grid-template-columns:1fr 1fr;gap:10px}.m-tile{background:var(--m-card);border:1px solid var(--m-line);border-radius:12px;padding:12px;display:flex;flex-direction:column}.m-tile.on{border:2px solid var(--m-acc);padding:11px}
  .m-tile small{color:var(--m-mut);font-size:11px;font-weight:700}.m-tile small:last-child{font-weight:400;font-size:12px}.m-tile b{font-size:22px}
  .m-donut{padding:14px}.m-donut>div{display:flex;align-items:center;gap:14px;margin-top:8px}.m-donut ul{list-style:none;margin:0;padding:0;font-size:13px}.m-donut li{display:flex;align-items:center;gap:8px;padding:2px 0}.m-donut li i{width:10px;height:10px;border-radius:3px}
  .m-tiles3{display:grid;grid-template-columns:repeat(3,1fr);gap:8px}.m-tiles3 div{background:var(--m-card);border:1px solid var(--m-line);border-radius:12px;padding:10px 6px;font-size:12px;font-weight:600;text-align:center}
  .m-tiles3 i{display:block;width:8px;height:8px;border-radius:9px;background:var(--m-ok);margin:0 auto 5px}
  .m-kv{padding:6px 14px}.m-kv p{margin:0;padding:8px 0;border-bottom:1px solid var(--m-line)}.m-kv p:last-child{border:0}.m-kv small{display:block}
  .m-more{display:grid;grid-template-columns:1fr 1fr;gap:10px}.m-more .m-card{padding:12px;display:flex;flex-direction:column;gap:4px}.m-more b{font-size:14px}
  .m-bt{display:flex;align-items:center;gap:8px}.m-bt small{flex:1;font-weight:600}.bc{padding:14px;display:flex;flex-direction:column;gap:6px}.bc>b{font-size:16px}.bc.rec{border-color:var(--m-bad)}.m-bb{display:flex;gap:8px;margin-top:4px}
  .m-box{width:22px;height:22px;border-radius:5px;border:2px solid var(--m-mut);display:grid;place-items:center;flex:none}.m-box.on{background:var(--m-acc);border-color:var(--m-acc);color:#fff}
  .m-fab{position:absolute;right:16px;bottom:16px;display:flex;gap:12px;align-items:center;background:var(--m-accS);color:var(--m-accT);font-weight:600;font-size:14px;padding:16px 20px;border-radius:16px;box-shadow:0 4px 12px #0003}
  .m-bar{display:flex;align-items:center;background:var(--m-card);border-top:1px solid var(--m-line);padding:6px 4px 10px;box-shadow:0 -4px 8px #0001}
  .m-nav{flex:1;display:flex;flex-direction:column;align-items:center;gap:3px;font-size:11px;color:var(--m-mut);padding:4px 0}
  .m-nav i{display:grid;place-items:center;width:56px;height:30px;border-radius:99px}.m-nav.on{color:var(--m-acc)}.m-nav.on i{background:var(--m-accS)}
  .m-plus{width:50px;height:50px;border-radius:50%;background:var(--m-acc);color:#fff;display:grid;place-items:center;margin:0 4px;box-shadow:0 4px 12px #ea580c55}
  .m-logo{display:grid;place-items:center;width:96px;height:96px;border-radius:24px;background:#fff;box-shadow:0 8px 20px #0003}.m-logo svg{width:76px;height:76px}`;
  const VARS = `--m-bg:light-dark(#f6f7f9,#0b1120);--m-card:light-dark(#fff,#121a2b);--m-sv:light-dark(#f1f3f6,#1a2438);--m-ink:light-dark(#111827,#e8ecf3);--m-mut:light-dark(#5b6577,#9aa6bb);--m-line:light-dark(#e3e7ee,#26324a);--m-acc:light-dark(#ea580c,#fb7a35);--m-accS:light-dark(#fff1e8,#3a1f12);--m-accT:light-dark(#c2410c,#fd9a63);--m-maint:light-dark(#0d9488,#2dd4bf);--m-maintS:light-dark(#e3f6f4,#0f3330);--m-bad:light-dark(#dc2626,#f87171);--m-badS:light-dark(#fdeaea,#3b1618);--m-warn:light-dark(#b45309,#fbbf24);--m-warnS:light-dark(#fef3e2,#3a2a0c);--m-ok:light-dark(#15803d,#4ade80);--m-okS:light-dark(#e6f6ec,#12321f);--m-insp:light-dark(#1d4ed8,#7aa2ff);--m-inspS:light-dark(#e5edff,#172554)`;
  document.head.insertAdjacentHTML('afterbegin', `<style>:root{color-scheme:light dark;${VARS}}:root[data-theme=light]{color-scheme:light}:root[data-theme=dark]{color-scheme:dark}${CSS}</style>`);

  // The real app icon (brand/logo-mark.svg, the same artwork as the launcher icon).
  const LOGO = `<span class="m-logo">${window.APP_LOGO || ''}</span>`;

  // Slide between steps the way the app does (ui/Motion.kt): forward comes in from the right, back goes out to the right.
  function slide(el, html, forward) {
    if (matchMedia('(prefers-reduced-motion: reduce)').matches) { el.innerHTML = `<div class="wt-pane">${html}</div>`; return; }
    const old = el.firstElementChild;
    const next = document.createElement('div'); next.className = 'wt-pane'; next.innerHTML = html;
    el.appendChild(next);
    const d = { duration: 300, easing: 'cubic-bezier(.2,0,0,1)' };
    next.animate([{ transform: `translateX(${forward ? 100 : -30}%)` }, { transform: 'none' }], d);
    if (old) old.animate([{ transform: 'none' }, { transform: `translateX(${forward ? -30 : 100}%)` }], d).onfinish = () => old.remove();
  }
  function pane(el, html) { el.innerHTML = `<div class="wt-pane">${html}</div>`; }

  if (location.hash === '#embed') document.documentElement.classList.add('embed');
  const art = k => (window.ART || {})[k] || '';
  return { STEPS, screen, vscreen, tabs, ic, slide, pane, LOGO, listen, fmt, esc, TABS, art };
})();

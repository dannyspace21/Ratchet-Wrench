// shared.js — the walkthrough steps and simple drawings of the app's screens, used by all three example pages.
// The words describe what the Android app has today (Garage, a vehicle's tabs, Service Board, Basket, Settings).
// The vehicles and numbers are examples only.
window.WT = (() => {
  const STEPS = [
    { screen: 'garage', spot: '.due', title: 'Your Garage',
      text: 'This is home. You see your vehicles, what is due soon, and your recent work. Tap + at the bottom to add a vehicle. You can scan the VIN barcode instead of typing it.' },
    { screen: 'vehicle', spot: '.veh', title: 'Everything about one vehicle',
      text: 'Tap a vehicle to open its page. Reminders shows what is due. History keeps every service. Specs and Documents hold the numbers and the owner’s manual. Tap Add Service to log work.' },
    { screen: 'board', spot: '[data-n=board]', title: 'Plan your jobs',
      text: 'The Service Board follows each job: Coming up, Get parts, In progress, Done. When you mark a job Done, it is saved to History and its reminder starts over.' },
    { screen: 'basket', spot: '[data-n=basket]', title: 'Your parts list',
      text: 'The Basket lists the parts a job needs. Add them from a reminder or type them in. Search opens the store’s own website. Tick each part off as you buy it.' },
    { screen: 'settings', spot: '[data-n=settings]', title: 'Works on your phone alone',
      text: 'No computer needed: everything stays on this phone and works offline. You can connect to your computer later to sync. Replay this walkthrough any time from Settings.' },
  ];

  const P = {
    home: 'M3 11l9-7 9 7v9a1 1 0 0 1-1 1h-5v-6H9v6H4a1 1 0 0 1-1-1z',
    board: 'M4 4h5v16H4zM10 4h5v10h-5zM16 4h4v7h-4z',
    basket: 'M3 9h18l-2 11H5zM8 9l4-6 4 6',
    settings: 'M12 8a4 4 0 1 0 0 8 4 4 0 0 0 0-8zM12 2v3M12 19v3M2 12h3M19 12h3M5 5l2 2M17 17l2 2M5 19l2-2M17 7l2-2',
    plus: 'M12 5v14M5 12h14',
    back: 'M15 5l-7 7 7 7',
    chev: 'M9 5l7 7-7 7',
    wrench: 'M14 7a4 4 0 1 0 3 3l4 4-3 3-4-4a4 4 0 0 0-3-3',
    check: 'M5 12l5 5 9-10',
    search: 'M11 4a7 7 0 1 0 0 14 7 7 0 0 0 0-14zM16 16l5 5',
  };
  const ic = (n, s = 22) => `<svg width="${s}" height="${s}" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="${P[n]}"/></svg>`;

  const NAV = [['garage', 'home', 'Garage'], ['board', 'board', 'Service Board'], ['plus'], ['basket', 'basket', 'Basket'], ['settings', 'settings', 'Settings']];
  const bar = on => `<nav class="m-bar">${NAV.map(([k, i, l]) => k === 'plus'
    ? `<span class="m-plus" data-n="plus">${ic('plus', 26)}</span>`
    : `<span class="m-nav${on === k ? ' on' : ''}" data-n="${k}"><i>${ic(i)}</i>${l}</span>`).join('')}</nav>`;
  const top = (t, back) => `<header class="m-top">${back ? ic('back') : ''}<b>${t}</b></header>`;
  const row = (a, b, c = '') => `<div class="m-row"><div><b>${a}</b><small>${b}</small></div>${c}</div>`;

  const SCREENS = {
    garage: () => `${top('Garage')}<div class="m-body">
      <div class="m-card due"><small class="m-k">Due soon</small>${row('Oil change', '2019 Honda CR-V · in 400 mi', '<em class="m-pill warn">Soon</em>')}${row('Tire rotation', '2015 Ford F-150 · in 3 weeks')}</div>
      <small class="m-k">Your vehicles</small>
      <div class="m-card veh"><div class="m-car"></div><div><b>2019 Honda CR-V</b><small>48,210 mi · 2 due</small></div></div>
      <div class="m-card vc"><div class="m-car b"></div><div><b>2015 Ford F-150</b><small>112,900 mi · all good</small></div></div>
      <small class="m-k">Recent work</small>
      <div class="m-card">${row('Brake inspection', 'CR-V · Nov 30', '<em>$89.00</em>')}</div>
      </div>${bar('garage')}`,
    vehicle: () => `${top('2019 Honda CR-V', 1)}<div class="m-body">
      <div class="m-hero veh"><div class="m-car"></div><div><b>48,210 mi</b><small>Tap to update mileage</small></div></div>
      <div class="m-tabs"><span class="on">Reminders</span><span>Parts</span><span>History</span><span>Metrics</span><span>Specs</span><span>Documents</span><span>More</span></div>
      <div class="m-card">${row('Oil change', 'Every 7,500 mi or 12 months', '<em class="m-pill warn">400 mi</em>')}${row('Cabin air filter', 'Every 15,000 mi', '<em class="m-pill ok">OK</em>')}${row('Brake fluid', 'Every 3 years', '<em class="m-pill ok">OK</em>')}</div>
      <span class="m-fab">${ic('wrench', 18)} Add Service</span></div>`,
    board: () => `${top('Service Board')}<div class="m-body">
      <div class="m-seg"><span class="on">Coming up</span><span>Get parts</span><span>In progress</span><span>Done</span></div>
      <div class="m-card">${row('Oil change', '2019 Honda CR-V · about 45 min')}<div class="m-btns"><span>Get parts</span><span class="pri">Start</span></div></div>
      <div class="m-card">${row('Tire rotation', '2015 Ford F-150 · about 30 min')}<div class="m-btns"><span>Get parts</span><span class="pri">Start</span></div></div>
      </div>${bar('board')}`,
    basket: () => `${top('Shopping Basket')}<div class="m-body">
      <div class="m-card">${['Engine oil 0W-20 · 5 qt|CR-V · Oil change', 'Oil filter · 15400-PLM-A02|CR-V · Oil change', 'Cabin air filter|CR-V'].map((t, i) => {
        const [a, b] = t.split('|'); return `<div class="m-row"><span class="m-box${i === 2 ? ' on' : ''}">${i === 2 ? ic('check', 14) : ''}</span><div><b>${a}</b><small>${b}</small></div><span class="m-ghost">${ic('search', 16)}</span></div>`; }).join('')}</div>
      </div>${bar('basket')}`,
    settings: () => `${top('Settings')}<div class="m-body">
      <small class="m-k">Account</small><div class="m-card">${row('On this phone only', 'Works offline. No computer needed.')}${row('Connect to my computer or server', 'Sync both ways', ic('chev', 16))}</div>
      <small class="m-k">Reminders</small><div class="m-card">${row('Allow notifications', 'Get told when service is due', '<span class="m-sw"></span>')}</div>
      <small class="m-k">Help</small><div class="m-card new">${row('Show walkthrough again', 'The 5-step tour of the app', ic('chev', 16))}</div>
      </div>${bar('settings')}`,
  };

  const CSS = `
  body{margin:0;min-height:100dvh;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:18px;padding:24px 16px;box-sizing:border-box;background:light-dark(#e9ebef,#05080f);color:var(--m-ink);font:16px/1.5 Roboto,system-ui,sans-serif}
  *{box-sizing:border-box;min-width:0}
  .intro{max-width:560px;text-align:center}.intro h1{font-size:26px;line-height:1.15;margin:0 0 6px}.intro p{margin:0;color:var(--m-mut)}.intro a{color:var(--m-acc)}
  .phone{position:relative;width:360px;height:740px;flex:none;border:10px solid #111;border-radius:44px;overflow:hidden;background:var(--m-bg);box-shadow:0 20px 50px #0003}
  .again{font:600 15px Roboto,system-ui,sans-serif;min-height:44px;padding:0 18px;border-radius:99px;border:1px solid var(--m-line);background:var(--m-card);color:var(--m-ink);cursor:pointer}
  .note{font-size:13px;color:var(--m-mut)}
  .embed body{padding:0;background:transparent}.embed .intro,.embed .note{display:none}
  @media(max-width:420px){body{padding:0}.phone{width:100vw;height:100dvh;border:0;border-radius:0}.intro,.note,.again{display:none}}
  .wt-pane,#stage{position:absolute;inset:0}[hidden]{display:none!important}
  button{font-family:inherit}button:focus-visible{outline:3px solid var(--m-acc);outline-offset:2px}
  @media(prefers-reduced-motion:reduce){*{transition:none!important;animation:none!important}}
  .m-screen{position:absolute;inset:0;display:flex;flex-direction:column;background:var(--m-bg);color:var(--m-ink);font:14px/1.35 Roboto,system-ui,sans-serif;text-align:left}
  .m-top{display:flex;align-items:center;gap:10px;padding:16px 16px 10px;font-size:20px}
  .m-body{flex:1;overflow:hidden;padding:0 14px;display:flex;flex-direction:column;gap:8px;position:relative}
  .m-k{color:var(--m-mut);font-size:12px;font-weight:600;margin-top:4px}
  .m-card,.m-hero{background:var(--m-card);border:1px solid var(--m-line);border-radius:16px;padding:6px 12px}
  .veh,.vc,.m-hero{display:flex;align-items:center;gap:12px;padding:10px 12px}
  .m-car{width:58px;height:40px;border-radius:10px;flex:none;background:linear-gradient(160deg,#9aa6bb,#5b6577)}.m-car.b{background:linear-gradient(160deg,#ea580c,#9a3412)}
  .m-card small,.m-hero small,.m-row small{display:block;color:var(--m-mut);font-size:12px}
  .m-row{display:flex;align-items:center;gap:10px;padding:7px 0}.m-row+.m-row{border-top:1px solid var(--m-line)}.m-row>div{flex:1}
  .m-row em{font-style:normal;font-weight:600;font-size:12px}
  .m-pill{padding:2px 8px;border-radius:99px}.m-pill.warn{background:var(--m-warnS);color:var(--m-warn)}.m-pill.ok{background:var(--m-okS);color:var(--m-ok)}
  .m-tabs,.m-seg{display:flex;gap:6px;overflow:hidden;font-size:13px;font-weight:600;color:var(--m-mut)}
  .m-tabs span{padding:6px 2px;border-bottom:2px solid transparent;white-space:nowrap}.m-tabs .on{color:var(--m-acc);border-color:var(--m-acc)}
  .m-seg span{padding:6px 10px;border-radius:99px;background:var(--m-card);border:1px solid var(--m-line);white-space:nowrap}.m-seg .on{background:var(--m-acc);color:#fff;border-color:var(--m-acc)}
  .m-btns{display:flex;gap:8px;justify-content:flex-end;padding:4px 0 8px}.m-btns span{padding:5px 12px;border-radius:99px;border:1px solid var(--m-line);font-size:12px;font-weight:600}.m-btns .pri{background:var(--m-acc);color:#fff;border-color:var(--m-acc)}
  .m-fab{position:absolute;right:14px;bottom:18px;display:flex;gap:6px;align-items:center;background:var(--m-acc);color:#fff;font-weight:600;padding:12px 16px;border-radius:16px;box-shadow:0 6px 16px #0003}
  .m-box{width:20px;height:20px;border-radius:6px;border:2px solid var(--m-mut);display:grid;place-items:center;flex:none}.m-box.on{background:var(--m-acc);border-color:var(--m-acc);color:#fff}
  .m-ghost{color:var(--m-acc)}
  .m-sw{width:34px;height:20px;border-radius:99px;background:var(--m-acc);position:relative}.m-sw::after{content:"";position:absolute;right:3px;top:3px;width:14px;height:14px;border-radius:50%;background:#fff}
  .new{outline:2px dashed var(--m-acc);outline-offset:2px}
  .m-bar{display:flex;align-items:center;background:var(--m-card);border-top:1px solid var(--m-line);padding:6px 4px 10px}
  .m-nav{flex:1;display:flex;flex-direction:column;align-items:center;gap:2px;font-size:11px;color:var(--m-mut);padding:4px 0;border-radius:14px}
  .m-nav i{display:grid;place-items:center;width:50px;height:28px;border-radius:99px}.m-nav.on{color:var(--m-acc)}.m-nav.on i{background:var(--m-accS)}
  .m-plus{width:50px;height:50px;border-radius:50%;background:var(--m-acc);color:#fff;display:grid;place-items:center;margin:0 4px;box-shadow:0 4px 12px #ea580c55}
  `;
  const VARS = `--m-bg:light-dark(#f6f7f9,#0b1120);--m-card:light-dark(#fff,#121a2b);--m-ink:light-dark(#111827,#e8ecf3);--m-mut:light-dark(#5b6577,#9aa6bb);--m-line:light-dark(#e3e7ee,#26324a);--m-acc:light-dark(#ea580c,#fb7a35);--m-accS:light-dark(#fff1e8,#3a1f12);--m-warn:light-dark(#b45309,#fbbf24);--m-warnS:light-dark(#fef3e2,#3a2a0c);--m-ok:light-dark(#15803d,#4ade80);--m-okS:light-dark(#e6f6ec,#12321f)`;
  document.head.insertAdjacentHTML('afterbegin', `<style>:root{color-scheme:light dark;${VARS}}:root[data-theme=light]{color-scheme:light}:root[data-theme=dark]{color-scheme:dark}${CSS}</style>`);

  const screen = k => `<div class="m-screen">${SCREENS[k]()}</div>`;
  const LOGO = `<svg viewBox="0 0 64 64" width="40" height="40" aria-hidden="true"><rect width="64" height="64" rx="14" fill="#EA580C"/><path d="M22.3 17.6l24 24a3.3 3.3 0 0 1-4.6 4.7l-24-24a3.3 3.3 0 0 1 4.6-4.7z" fill="#fff"/><circle cx="18.6" cy="18.6" r="7.4" fill="#fff"/><circle cx="45" cy="45" r="6.4" fill="#fff"/><path d="M14 9.7l7.2 7.1-4.4 4.4-7.1-7.1z" fill="#EA580C"/></svg>`;

  // Slide between steps the way the app does (ui/Motion.kt): forward comes in from the right, back goes out to the right.
  function slide(el, html, forward) {
    if (matchMedia('(prefers-reduced-motion: reduce)').matches) { el.innerHTML = html; return; }
    const old = el.firstElementChild;
    const next = document.createElement('div'); next.className = 'wt-pane'; next.innerHTML = html;
    el.appendChild(next);
    const d = { duration: 300, easing: 'cubic-bezier(.2,0,0,1)' };
    next.animate([{ transform: `translateX(${forward ? 100 : -30}%)` }, { transform: 'none' }], d);
    if (old) old.animate([{ transform: 'none' }, { transform: `translateX(${forward ? -30 : 100}%)` }], d).onfinish = () => old.remove();
  }
  function pane(el, html) { el.innerHTML = `<div class="wt-pane">${html}</div>`; }

  // Embedded in the overview page: only the phone is shown.
  if (location.hash === '#embed') document.documentElement.classList.add('embed');
  return { STEPS, screen, ic, slide, pane, LOGO };
})();

// app.js — starts the web app and decides which screen to show.
//
// The address bar holds the current screen after the "#", e.g.
//   #/                     garage dashboard
//   #/v/<id>/history       a vehicle (tabs: reminders, parts, history, metrics, alpha, pulse, frodo, specs, docs, more)
//   #/v/new                add a vehicle
//   #/v/<id>/edit          edit a vehicle
//   #/v/<id>/entry/new     add a maintenance/repair entry
//   #/e/<id>               one entry;  #/e/<id>/edit to change it
//   #/v/<id>/sticker       door-jamb sticker scan + review
//   #/v/<id>/carfax        Carfax import + review
//   #/v/<id>/manual        Owner's Manual: import (fluid specs + review), then its pages (#116)
//   #/v/<id>/schedule      Service Schedule: import, then the mileage grid / next due (#82, #118)
//   #/v/<id>/warranty      Warranty: import, then the coverage table (#117)
//   #/shopping             the shopping list
//   #/board                the Service Board (D143)
//   #/ledger               the Ledger: every record in one table (issue #99); ?v=<vehicle>&year=<yyyy>
//   #/settings, #/icons, #/login

import { api, getMe, noteServerWeb, pageIsStale } from "./api.js";
import { h, mount, loading, showError, setPrefs, applyTheme, icon } from "./ui.js";
import { loginView, setupView } from "./views/login.js";
import { dashboardView } from "./views/dashboard.js";
import { vehicleView, vehicleFormView } from "./views/vehicle.js";
import { entryFormView, entryDetailView } from "./views/entry.js";
import { stickerView, carfaxView } from "./views/scan.js";
import { settingsView, iconsView } from "./views/settings.js";
import { shoppingListView } from "./views/shopping-list.js";
import { docHubView } from "./views/docs-hub.js";
import { boardView } from "./views/board-view.js";
import { ledgerView } from "./views/ledger-view.js";

const UUID = "([0-9a-fA-F-]{36})";
const routes = [
  [/^\/login$/, loginView, { public: true }],
  [/^\/setup$/, setupView, { public: true }],
  [/^\/$/, dashboardView, { nav: "home" }],
  [/^\/v\/new$/, vehicleFormView, { nav: "home" }],
  [new RegExp(`^/v/${UUID}/edit$`), vehicleFormView, { nav: "home" }],
  [new RegExp(`^/v/${UUID}/entry/new$`), entryFormView, { nav: "home" }],
  [new RegExp(`^/v/${UUID}/sticker$`), stickerView, { nav: "home" }],
  [new RegExp(`^/v/${UUID}/carfax$`), carfaxView, { nav: "home" }],
  [new RegExp(`^/v/${UUID}/(manual|schedule|warranty)$`), docHubView, { nav: "home" }],
  [new RegExp(`^/v/${UUID}(?:/(history|specs|reminders|parts|metrics|alpha|pulse|frodo|odometer|docs|more))?$`), vehicleView, { nav: "home" }],
  [new RegExp(`^/e/${UUID}/edit$`), entryFormView, { nav: "home", entryEdit: true }],
  [new RegExp(`^/e/${UUID}$`), entryDetailView, { nav: "home" }],
  [/^\/shopping$/, shoppingListView, { nav: "shopping" }],
  [/^\/board$/, boardView, { nav: "board", wide: true }],
  [/^\/ledger$/, ledgerView, { nav: "ledger", wide: true }],
  [/^\/settings$/, settingsView, { nav: "settings" }],
  [/^\/icons$/, iconsView, { nav: "icons" }],
];

/** Split "#/path?x=1" into a path and query parameters. */
function parseHash() {
  const raw = location.hash.replace(/^#/, "") || "/";
  const [path, qs] = raw.split("?");
  return { path, query: new URLSearchParams(qs || "") };
}

let renderCounter = 0;

/** The number of things still to buy, next to the basket in the top bar (nothing shown when the basket is empty; issue #58). */
async function updateBasketCount() {
  const link = document.querySelector('[data-nav="shopping"]');
  if (!link) return;
  try {
    const count = (await api("/api/shopping")).filter((i) => !i.purchased).length;
    link.querySelector(".nav-count")?.remove();
    link.setAttribute("aria-label", count ? `Shopping Basket, ${count} to buy` : "Shopping Basket");
    if (count) link.append(h("span", { class: "nav-count" }, String(count)));
  } catch { /* the number is a convenience: leave it as it was */ }
}
window.addEventListener("rw-basket", updateBasketCount);

// Settings on a wide screen (issue #65): it slides in from the side and stops a few pixels from the page, which stays where it was.
const wideScreen = () => window.matchMedia("(min-width: 900px)").matches;
let panel = null;
let pageHash = "#/";   // the page behind the panel (where "Close" goes back to)
function closePanel(animate = true) {
  if (!panel) return;
  const p = panel; panel = null;
  document.body.classList.remove("has-panel");
  p.classList.remove("open");
  if (animate) setTimeout(() => p.remove(), 260); else p.remove();
}
async function openSettingsPanel(query) {
  if (panel) return;
  const body = h("div", { class: "side-panel-body" });
  const close = h("button", { class: "btn ghost", type: "button", "aria-label": "Close Settings", onclick: () => { location.hash = pageHash; } }, icon("u-x"));
  panel = h("aside", { class: "side-panel", role: "dialog", "aria-label": "Settings" },
    h("div", { class: "side-panel-head" }, h("span", {}), close), body);   // no "Settings" title: the top bar shows it (issue #106)
  document.body.append(panel);
  await settingsView(body, { query });
  document.body.classList.add("has-panel");
  requestAnimationFrame(() => requestAnimationFrame(() => panel?.classList.add("open")));
  document.title = "Settings · Ratchet Wrench";
}
window.addEventListener("keydown", (e) => { if (e.key === "Escape" && panel) location.hash = pageHash; });

/** Draw the screen for the current address. */
async function render() {
  const myTurn = ++renderCounter;
  const main = document.getElementById("main");
  const topbar = document.getElementById("topbar");
  const { path, query } = parseHash();
  const match = routes.find(([re]) => re.test(path));
  if (!match) { location.hash = "#/"; return; }
  const [re, view, opts] = match;
  const params = path.match(re).slice(1);

  if (!opts.public) {
    try {
      const me = await getMe();
      setPrefs(me.settings);
      applyTheme(me.settings.theme);
    } catch { return; } // api() already redirected to the login page
  }
  if (myTurn !== renderCounter) return; // user navigated again meanwhile

  topbar.hidden = !!opts.public;
  for (const a of document.querySelectorAll("[data-nav]")) a.classList.toggle("active", a.dataset.nav === opts.nav);
  if (opts.nav === "settings" && wideScreen()) {
    try {
      if (!main.childElementCount) { mount(main, loading()); await dashboardView(main, { params: [], query, nav: "home" }); }   // opened straight at Settings: show the Garage behind it
      if (myTurn === renderCounter) await openSettingsPanel(query);
    } catch (err) { if (err?.status !== 401) showError(err); }
    updateBasketCount();
    return;
  }
  pageHash = location.hash || "#/";
  closePanel();
  main.classList.toggle("wide", !!opts.wide);
  mount(main, loading());
  try {
    await view(main, { params, query, ...opts });
    document.title = (main.querySelector("h1")?.textContent || "Garage") + " · Ratchet Wrench";
  } catch (err) {
    if (err?.status !== 401) showError(err);
  }
  window.scrollTo(0, 0);
  if (!opts.public) updateBasketCount();
}

// After an update the page loads the new web app by itself (D180): when you move to another screen, or come back
// to the tab, and no box is open.  The page then opens where you were.
const reloadIfStale = () => {
  if (pageIsStale() && !document.querySelector(".modal-back")) { location.reload(); return true; }
  return false;
};
window.addEventListener("hashchange", () => { if (!reloadIfStale()) render(); });
document.addEventListener("visibilitychange", async () => {
  if (document.visibilityState !== "visible") return;
  try { noteServerWeb((await fetch("/api/health", { cache: "no-store" })).headers.get("X-RW-Web")); } catch { /* offline */ }
  reloadIfStale();
});
render();

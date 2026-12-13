// settings.js — Settings (theme, currency, push alerts, password, users, API
// docs, sign out) and the icon set overview.

import { api, getCatalog, getMe, refreshMe, forgetMe } from "../api.js";
import { affiliateOn, prefs as shopPrefs, savePrefs as saveShopPrefs, webPlatform } from "../shopping.js";
import { h, mount, icon, field, moneyField, parseMoney, segmented, toast, showError, setPrefs, modal, applyTheme } from "../ui.js";
import { wrenchLoader } from "../wrench-loader.js";
import { UPDATE_BUSY, updateStep } from "../updates.js";

export async function settingsView(main) {
  const me = await getMe();
  const s = me.settings;

  const save = async (changes, message = "Saved") => {
    try {
      await api("/api/auth/settings", { method: "PUT", body: changes });
      const fresh = await refreshMe();
      setPrefs(fresh.settings);
      toast(message);
    } catch (e) { showError(e); }
  };

  // Appearance
  const theme = segmented([
    { value: "light", label: "Light", icon: "u-sun" }, { value: "dark", label: "Dark", icon: "u-moon" }, { value: "system", label: "System", icon: "u-monitor" }],
  s.theme, (val) => { applyTheme(val); save({ theme: val }, "Theme saved"); }, "Theme");
  // No Miles/Kilometers here (D141): each vehicle has its own unit, set in Edit vehicle.
  // No Currency (issue #102): amounts are always US dollars.

  // Shop labor rate (D143): Metrics multiplies your DIY hours by it to show what a shop would have charged.  Blank = not set.
  const rate = moneyField("Shop labor rate (per hour)", { value: s.shop_rate_cents ? (s.shop_rate_cents / 100).toFixed(2) : "" },
    "What a shop near you charges an hour. Metrics uses it to show what your DIY time saved. Leave it blank to hide the savings.");
  rate.input.addEventListener("change", () => save({ shop_rate_cents: parseMoney(rate.input.value) }, "Shop labor rate saved"));

  // No Push alerts here (issue #103): the phone app shows reminders on its own.

  // Password
  const cur = field("Current password", { type: "password", autocomplete: "current-password" });
  const nw = field("New password", { type: "password", autocomplete: "new-password", minlength: 10 }, "At least 10 characters. Other devices will be signed out.");
  const pwForm = h("form", { class: "form", onsubmit: async (e) => {
    e.preventDefault();
    try {
      await api("/api/auth/change-password", { method: "POST", body: { current_password: cur.input.value, new_password: nw.input.value } });
      cur.input.value = ""; nw.input.value = "";
      toast("Password changed");
    } catch (err) { showError(err); }
  } }, h("div", { class: "form-grid" }, cur, nw), h("div", {}, h("button", { class: "btn primary", type: "submit" }, icon("u-key"), "Change password")));

  // Users (admins)
  let usersCard = null;
  if (me.is_admin) {
    const users = await api("/api/auth/users");
    usersCard = h("section", { class: "card stack" }, h("h2", {}, "Users"),
      h("div", { class: "list" }, users.map((u) => h("div", { class: "item" }, h("span", { class: "type-badge neutral" }, icon("u-user", "lg")),
        h("div", { class: "main" }, h("span", { class: "title" }, u.username), h("span", { class: "meta" }, u.is_admin ? "Administrator" : "User"))))),
      h("div", {}, h("button", { class: "btn", type: "button", onclick: addUser }, icon("u-plus"), "Add user")));
  }

  // Account (issue #104): password and users on their own page inside Settings.
  const showAccount = () => mount(main,
    h("button", { class: "btn ghost settings-back", type: "button", onclick: () => settingsView(main, {}) }, icon("u-chevron_left"), "Settings"),
    h("div", { class: "page-head" }, h("h1", {}, "Account")),
    h("div", { class: "stack-lg" },
      h("section", { class: "card stack" }, h("h2", {}, "Change password"), pwForm),
      usersCard,
      h("section", { class: "card stack" }, h("p", { class: "muted small" }, `Signed in as ${me.username}.`),
        h("div", { class: "btn-row" }, h("button", { class: "btn danger", type: "button", onclick: async () => {
          try { await api("/api/auth/logout", { method: "POST" }); } catch { /* already logged out */ }
          forgetMe();
          location.hash = "#/login";
        } }, icon("u-logout"), "Sign Out")))));
  const row = (ic, title, sub, onclick) => h("button", { class: "settings-row", type: "button", onclick },
    icon(ic), h("span", { class: "settings-row-text" }, h("b", {}, title), h("span", { class: "muted small" }, sub)), icon("u-chevron_right"));

  const version = me.server?.version || "development build";
  mount(main, h("div", { class: "page-head settings-head" }, h("h1", {}, "Settings")),
    h("div", { class: "stack-lg" },
      h("section", { class: "card stack" }, h("h2", {}, "Appearance"),
        h("div", { class: "field" }, h("span", {}, "Theme"), theme)),
      "shop_rate_cents" in s ? h("section", { class: "card stack" }, h("h2", {}, "Job time"), rate) : null,
      h("section", { class: "card" }, row("u-user", "Account", me.is_admin ? "Password and users" : "Password", showAccount)),
      pairCard(),
      await shoppingCard(),
      bugCard(me),
      me.is_admin ? await updatesCard() : null,
      h("section", { class: "card stack" }, h("h2", {}, "More"),
        h("div", { class: "btn-row" },
          h("a", { class: "btn", href: "/api/docs", target: "_blank", rel: "noopener" }, icon("u-book"), "API documentation"))),
      // About (issue #100), last, worded like the phone's.
      h("section", { class: "about-card" }, h("img", { src: "/brand/logo-mark.svg", alt: "", width: 40, height: 40 }),
        h("b", {}, "About Ratchet Wrench"), h("span", { class: "muted" }, `Version ${version}`))));
}

// ---------------------------------------------------------------------------
// Updates (Docker): one button checks for a new version and installs it.  The updater container does the work
// (server/app/updater.py); this server restarts on the new version and the page reloads itself.
// ---------------------------------------------------------------------------
async function updatesCard() {
  let info;
  try { info = await api("/api/updates"); } catch { return null; }
  if (!info.available) {
    if (!info.docker) return null;   // Windows desktop app and development copies: nothing to show here
    return h("section", { class: "card stack" }, h("h2", {}, "Updates"),
      h("p", { class: "muted" }, "To update with one click, download the newest docker-compose.yml (or run the install command again), then run: docker compose up -d. Until then, update with: docker compose pull, then docker compose up -d."));
  }
  const out = h("p", { class: "muted", role: "status", "aria-live": "polite" });
  const spinner = wrenchLoader("Updating");
  spinner.classList.add("small");
  spinner.hidden = true;
  const btn = h("button", { class: "btn primary", type: "button" }, icon("u-sync"), "Check for updates");
  const startVersion = info.version;
  const show = (s) => {
    const step = updateStep(s, startVersion);
    out.textContent = step.text;
    out.classList.toggle("update-error", !!step.error);
    spinner.hidden = !step.busy;
    btn.disabled = step.busy || !!step.done;
    return step;
  };
  const follow = async () => {
    const until = Date.now() + 15 * 60 * 1000;
    while (Date.now() < until) {
      await new Promise((r) => setTimeout(r, 2000));
      if (!btn.isConnected) return;   // left Settings; the update carries on by itself
      let s = null;
      try { s = await api("/api/updates"); } catch { /* restarting */ }
      if (s && s.state === "idle") s = { state: "error", message: "The updater restarted before it finished. Press Check for updates again." };
      const step = show(s);
      if (step.done) { setTimeout(() => location.reload(), 1500); return; }
      if (!step.busy) return;
    }
    show({ state: "error", message: "The update is taking longer than expected. Reload this page in a few minutes to see if it finished." });
  };
  btn.addEventListener("click", async () => {
    show({ state: "checking", message: "Checking for a new version…" });
    try { show(await api("/api/updates", { method: "POST" })); }
    catch (e) { show({ state: "error", message: e.message }); return; }
    follow();
  });
  // On opening Settings: follow an update that is still running; otherwise only an unfinished one's error is worth showing.
  if (info.reachable === false) show({ state: "error", message: "The updater isn't running. Start it with: docker compose up -d" });
  else if (UPDATE_BUSY.includes(info.state)) { show(info); follow(); }
  else if (info.state === "error") show(info);
  return h("section", { class: "card stack" }, h("h2", {}, "Updates"),
    h("p", { class: "muted" }, `You have version ${info.version}. Check for a new version and install it in one step. Your vehicles and documents are kept.`),
    h("div", {}, btn), h("div", { class: "prog" }, spinner, out));
}

async function addUser() {
  const name = field("Username", { autocapitalize: "none", maxlength: 64 });
  const pass = field("Password", { type: "password", autocomplete: "new-password" }, "At least 10 characters.");
  const admin = h("input", { type: "checkbox" });
  const ok = await modal({ title: "Add user", body: h("div", { class: "form" }, name, pass, h("label", { class: "check" }, admin, h("span", {}, "Administrator"))),
    actions: [{ label: "Cancel", value: false }, { label: "Create", primary: true, value: true }] });
  if (!ok) return;
  try {
    await api("/api/auth/users", { method: "POST", body: { username: name.input.value.trim(), password: pass.input.value, is_admin: admin.checked } });
    toast("User created");
    window.dispatchEvent(new HashChangeEvent("hashchange"));
  } catch (e) { showError(e); }
}

export async function iconsView(main) {
  const catalog = await getCatalog();
  const groups = {};
  for (const t of catalog.types) (groups[t.category] ||= []).push(t);
  mount(main, h("div", { class: "page-head" }, h("div", {}, h("h1", {}, "Icon set"),
    h("p", { class: "sub muted" }, `${catalog.types.length} maintenance & repair types for cars and motorcycles — one consistent style.`))),
  Object.entries(groups).map(([cat, list]) => h("section", { class: "icon-cat" }, h("h3", {}, cat),
    h("div", { class: "icon-grid" }, list.map((t) => h("div", { class: "icon-tile" },
      h("span", { class: "type-badge" + (t.category === "Repairs" ? " repair" : "") }, icon("t-" + t.key, "lg")), t.label))))));
}

// ---------------------------------------------------------------------------
// Connect a phone with a QR code (no typing the address, username or password)
// ---------------------------------------------------------------------------
function pairCard() {
  const local = ["localhost", "127.0.0.1", "[::1]"].includes(location.hostname);
  const address = field("Address your phone uses to reach this computer", {
    value: local ? "" : location.origin, placeholder: "Leave blank to detect it, or e.g. http://192.168.1.20:8077",
  }, "Desktop app: the address shown in its window. Docker: this computer's address and port 8000.");
  const out = h("div", { class: "stack" });
  const show = h("button", { class: "btn primary", type: "button", onclick: async () => {
    show.disabled = true;
    try {
      const r = await api("/api/auth/pair", { method: "POST", body: { address: address.input.value.trim() || null } });
      const until = new Date(r.expires_at).toLocaleTimeString([], { hour: "numeric", minute: "2-digit" });
      out.replaceChildren(
        h("img", { src: r.qr_svg, alt: "QR code to connect your phone", class: "pair-qr", width: 240, height: 240 }),
        h("p", {}, "On your phone: open Ratchet Wrench → ", h("strong", {}, "Scan QR code"), " (on the Connect screen or in Settings → Sync)."),
        h("p", { class: "muted small" }, `Connects to ${r.address}. Works once, until ${until}. Phone and computer must be on the same Wi-Fi.`));
    } catch (e) { showError(e); } finally { show.disabled = false; }
  } }, icon("u-scan"), "Show QR code");
  return h("section", { class: "card stack" }, h("h2", {}, "Connect a phone"),
    h("p", { class: "muted" }, "Show a one-time QR code and scan it with the Android app — no address, username or password to type."),
    address, h("div", {}, show), out);
}

// ---------------------------------------------------------------------------
// Feedback & Support: "Report a Bug" and "Suggest a Feature".  Both send through
// this server to GitHub Issues (or, where sending isn't set up, open a pre-filled
// issue on the project's GitHub page).  You see everything before it's sent.
// ---------------------------------------------------------------------------
export const ISSUE_URL = "https://github.com/dannyspace21/Ratchet-Wrench/issues/new";

export function bugReportUrl(platform, details) {
  const q = new URLSearchParams({ template: "bug_report.yml", labels: "bug", platform, details });
  return `${ISSUE_URL}?${q.toString()}`;
}

export function featureRequestUrl(title, description, problem) {
  const body = [description, problem ? `## The problem or improvement it addresses\n${problem}` : ""].filter(Boolean).join("\n\n");
  const q = new URLSearchParams({ title: `[Feature] ${title}`, labels: "user-report", body });
  return `${ISSUE_URL}?${q.toString()}`;
}

/** One clickable row: icon on the left, text, chevron on the right. */
function supportRow(iconName, title, text, onclick) {
  return h("button", { class: "support-row", type: "button", onclick },
    h("span", { class: "support-icon" }, icon(iconName)),
    h("span", { class: "support-text" }, h("strong", {}, title), h("span", { class: "muted small" }, text)),
    h("span", { class: "support-chevron" }, icon("u-chevron_right")));
}

function bugCard(me) {
  const platform = /Windows|Macintosh|Linux/.exec(navigator.userAgent)?.[0] || "Browser";
  const where = location.hostname === "127.0.0.1" || location.hostname === "localhost" ? "desktop app" : "server";
  const details = [`Web app (${where})`, `Platform: ${platform === "Macintosh" ? "macOS" : platform}`, `Browser: ${navigator.userAgent}`].join("\n");
  return h("section", { class: "card stack" }, h("h2", {}, "Feedback & Support"),
    h("div", { class: "support-list" },
      supportRow("u-bug", "Report a Bug", "Something isn't working as expected? Let us know.",
        () => reportBug(me, platform === "Macintosh" ? "macOS" : platform, details)),
      supportRow("u-lightbulb", "Suggest a Feature", "Have an idea for a new feature or improvement?", () => suggestFeature())),
    h("p", { class: "muted small" }, "Reports and suggestions go straight to the project's GitHub page. You'll see everything before it's sent."));
}

/** The in-app feature suggestion form; sends through this server to GitHub Issues. */
async function suggestFeature() {
  let ready = false;
  try { ready = (await api("/api/bug-report")).enabled; } catch { /* treat as not set up */ }
  const title = field("Title", { maxlength: 200, required: true, placeholder: "e.g. Dark mode for the phone app" });
  const description = field("Description", { tag: "textarea", maxlength: 4000, required: true, placeholder: "What would you like to see?" });
  const problem = field("Problem or improvement", { tag: "textarea", maxlength: 4000, placeholder: "What problem would it solve, or what would it make better?" });
  const body = h("div", { class: "form" }, title, description, problem,
    h("p", { class: "muted small" }, "Suggestions are public on GitHub. Don't include personal information (names, addresses, VINs, plates)."),
    ready ? null : h("p", { class: "small" }, "Sending from here isn't set up on this computer yet, so this will open the suggestion on GitHub instead."));
  for (;;) {
    const choice = await modal({ title: "Suggest a Feature", body, dismissOnBackdrop: false, dismissOnEscape: false,
      actions: [{ label: "Cancel", value: null }, { label: ready ? "Send suggestion" : "Continue on GitHub", primary: true, value: "send" }] });
    if (choice !== "send") return;
    const t = title.input.value.trim(), d = description.input.value.trim();
    if (t.length < 5) { toast("Please give your idea a short title.", "error"); continue; }
    if (!d) { toast("Please describe your idea.", "error"); continue; }
    if (!ready) { window.open(featureRequestUrl(t, d, problem.input.value.trim()), "_blank", "noopener"); return; }
    try {
      const r = await api("/api/feature-request", { method: "POST", body: { title: t, description: d, problem: problem.input.value.trim() } });
      toast(`Thanks! Suggested as #${r.number}.`);
      return;
    } catch (e) { showError(e); return; }
  }
}

/** The in-app bug report form; sends through this server to GitHub Issues. */
async function reportBug(me, platform, details) {
  let ready = false;
  try { ready = (await api("/api/bug-report")).enabled; } catch { /* treat as not set up */ }
  const summary = field("What's the problem? (one line)", { maxlength: 200, required: true, placeholder: "e.g. The Save button does nothing on the Specs tab" });
  const what = field("What happened?", { tag: "textarea", maxlength: 4000 });
  const steps = field("What were you doing? (steps)", { tag: "textarea", maxlength: 4000, placeholder: "1. Opened my car\n2. Tapped Specs\n3. …" });
  const expected = field("What did you expect?", { tag: "textarea", maxlength: 2000 });
  const include = h("input", { type: "checkbox", checked: true });
  const preview = h("pre", { class: "small muted bug-details" }, details);
  const body = h("div", { class: "form" }, summary, what, steps, expected,
    h("label", { class: "check" }, include, " Include these technical details"), preview,
    h("p", { class: "muted small" }, "Reports are public on GitHub. Don't include personal information (names, addresses, VINs, plates)."),
    me.is_admin ? h("p", { class: "small bug-reminder" },
      "Reminder for the owner: bug reports currently use a GitHub key built into the app. Move them to the relay service (option 1) — see docs/BUG-REPORTS.md.") : null,
    ready ? null : h("p", { class: "small" }, "Sending from here isn't set up on this computer yet, so this will open the report on GitHub instead."));
  for (;;) {
    const choice = await modal({ title: "Report a Bug", body, dismissOnBackdrop: false, dismissOnEscape: false,
      actions: [{ label: "Cancel", value: null }, { label: ready ? "Send report" : "Continue on GitHub", primary: true, value: "send" }] });
    if (choice !== "send") return;
    const text = summary.input.value.trim();
    if (text.length < 5) { toast("Please describe the problem in a few words.", "error"); continue; }
    if (!ready) {
      window.open(bugReportUrl(platform, [text, what.input.value, steps.input.value, include.checked ? details : ""].filter(Boolean).join("\n\n")), "_blank", "noopener");
      return;
    }
    try {
      const r = await api("/api/bug-report", { method: "POST", body: { summary: text, what_happened: what.input.value, steps: steps.input.value,
        expected: expected.input.value, details: include.checked ? details : "" } });
      toast(`Thanks! Reported as #${r.number}.`);
      return;
    } catch (e) { showError(e); return; }
  }
}

// ---------------------------------------------------------------------------
// Smart Shopping: on/off, which retailers to show, preferred retailer.
// Kept in this browser only (like a display preference); nothing is synced.
// ---------------------------------------------------------------------------
async function shoppingCard() {
  const catalog = await getCatalog();
  const p = shopPrefs();
  const save = () => { saveShopPrefs(p); toast("Saved"); };
  const on = h("input", { type: "checkbox", checked: p.enabled });
  on.addEventListener("change", () => { p.enabled = on.checked; save(); });
  const boxes = (catalog.retailers || []).filter((r) => r.enabled).map((r) => {
    const b = h("input", { type: "checkbox", checked: !p.disabled.includes(r.key) });
    b.addEventListener("change", () => {
      p.disabled = b.checked ? p.disabled.filter((k) => k !== r.key) : [...new Set([...p.disabled, r.key])];
      save();
    });
    return h("label", { class: "row option-row" }, b, h("span", {}, r.name));
  });
  const preferred = field("Preferred retailer (listed first)", { tag: "select", value: p.preferred || "",
    options: [{ value: "", label: "No preference" }, ...(catalog.retailers || []).filter((r) => r.enabled).map((r) => ({ value: r.key, label: r.name }))] });
  preferred.input.addEventListener("change", () => { p.preferred = preferred.input.value || null; save(); });
  // Affiliate links: only offered when the administrator set up an approved
  // program for this platform (catalog/affiliates.json); this browser can opt out.
  const platform = webPlatform();
  const programs = (catalog.retailers || []).filter((r) => r.enabled && affiliateOn(r, platform, true));
  let affiliate = null;
  if (programs.length) {
    const box = h("input", { type: "checkbox", checked: p.affiliate !== false });
    box.addEventListener("change", () => { p.affiliate = box.checked; save(); });
    affiliate = h("div", { class: "stack" }, h("strong", {}, "Affiliate links"),
      h("label", { class: "row option-row" }, box, h("span", {}, `Use affiliate links for ${programs.map((r) => r.name).join(", ")}`)),
      h("p", { class: "muted small" }, ...programs.map((r) => r.affiliate.disclosure + " "),
        "Prices and search results are the same either way, and commissions never affect what's suggested. Turn this off for ordinary links."));
  }
  return h("section", { class: "card stack" }, h("h2", {}, "Smart Shopping"),
    h("p", { class: "muted" }, "“Find Products” buttons on reminders and parts. They open a search on the retailer's own website using your vehicle's specs and part numbers. You never have to buy anything, and nothing is sent from Ratchet Wrench."),
    h("label", { class: "row option-row" }, on, h("span", {}, "Show shopping buttons")),
    h("div", { class: "stack" }, h("strong", {}, "Retailers"), boxes), preferred, affiliate);
}

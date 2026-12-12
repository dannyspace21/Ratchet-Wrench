// board-view.js — the Service Board (D143): plan the work, gather the parts, time the job, log it.
//
//   Coming up    reminders that are due or overdue and open recalls (the app puts them here), plus jobs you add
//   Get parts    the job's parts, kept in step with the Basket (ticking one off ticks it there)
//   In progress  a timer runs.  Nothing else changes.
//   Done         the log form: date, mileage, DIY or Shop, time to complete, parts used, cost.  Saving writes the History entry,
//                resets the reminder, marks a recall fixed and takes the used parts off the Basket.
//
// Cards move by dragging them to another column, or with the buttons in the panel a card opens.  The board's rules (what is in
// which column, time text) are in jobtime.js and tested with the phone's cases.

import { api, getCatalog } from "../api.js";
import { defaultKindFor } from "../kinds.js";
import { listItemsFor } from "../shopping.js";
import { shoppingContext } from "./shopping-ui.js";
import {
  h, mount, icon, money, dateText, today, vehicleName, field, moneyField, dateField, mileageField, segmented, toast, showError,
  parseMoney, parseIntOrNull, emptyState,
} from "../ui.js";
import { boardColumns, clockText, timerMinutes, durText, splitMinutes, joinMinutes, usualMinutes, averages, stoppedStatus, jobItems } from "../jobtime.js";

const COLUMNS = [
  ["up", "Coming up", "Due soon or overdue, from your reminders and recalls."],
  ["parts", "Get parts", "Parts to buy. Ticking one here ticks it in the Basket."],
  ["in_progress", "In progress", "A timer runs. Nothing else changes yet."],
  ["done", "Done", "Logged to History."],
];
let filter = "all";   // the vehicle chip, kept while the page re-draws
let ticker = null;

export async function boardView(main) {
  const [vehicles, reminders, recalls, jobs, shopping, entries, catalog] = await Promise.all([
    api("/api/vehicles"), api("/api/reminders"), api("/api/recalls").catch(() => []), api("/api/jobs").catch(() => null),
    api("/api/shopping"), api("/api/entries"), getCatalog()]);
  if (jobs === null) {   // a server older than 2.3 has no jobs
    mount(main, h("h1", {}, "Service Board"), emptyState("u-board", "Update the server", "The Service Board needs Ratchet Wrench 2.3 or newer on the computer or home server."));
    return;
  }
  const label = Object.fromEntries(catalog.types.map((t) => [t.key, t.label]));
  const byId = Object.fromEntries(vehicles.map((v) => [v.id, v]));
  if (filter !== "all" && !byId[filter]) filter = "all";
  const reload = () => window.dispatchEvent(new HashChangeEvent("hashchange"));

  const cols = boardColumns({ jobs, reminders: reminders.filter((r) => byId[r.vehicle_id]), recalls: recalls.filter((r) => byId[r.vehicle_id]), label });
  const shown = (c) => filter === "all" || c.vehicle_id === filter;

  // ------------------------------------------------------------------ actions
  async function materialize(card, status, extra = {}) {
    if (card.job) return card.job;
    return api("/api/jobs", { method: "POST", body: { ...extra, vehicle_id: card.vehicle_id, title: card.title.slice(0, 128),
      type_key: card.recall ? "recall" : (card.type_key || "custom"), reminder_id: card.reminder?.id || null, recall_id: card.recall?.id || null, status } });
  }
  async function getParts(card) {
    const job = await materialize(card, "parts");
    if (card.job) await api(`/api/jobs/${job.id}`, { method: "PATCH", body: { status: "parts", started_at: null } });
    let added = 0;
    if (card.reminder) {
      const v = byId[card.vehicle_id];
      const have = jobItems(job, shopping).map((i) => i.description.toLowerCase());
      for (const l of listItemsFor(card.reminder.type_key, card.title, await shoppingContext(v), catalog)) {
        if (have.includes(l.description.toLowerCase())) continue;
        await api("/api/shopping", { method: "POST", body: { ...l, vehicle_id: v.id, reminder_id: card.reminder.id, job_id: job.id, quantity: 1 } });
        added++;
      }
    }
    window.dispatchEvent(new Event("rw-basket"));
    toast(added ? `Added ${added} part${added === 1 ? "" : "s"} to the Basket` : "Moved to Get parts. Add the parts it needs.");
  }
  async function start(card) {
    const at = new Date().toISOString();
    const job = await materialize(card, "in_progress", { started_at: at });
    if (card.job) await api(`/api/jobs/${job.id}`, { method: "PATCH", body: { status: "in_progress", started_at: at } });
    toast("Timer started. History and reminders don't change until Done.");
  }
  async function stop(card) {
    await api(`/api/jobs/${card.job.id}`, { method: "PATCH", body: { status: stoppedStatus(jobItems(card.job, shopping)), started_at: null } });
    toast("Timer stopped and cleared.");
  }
  async function backToUp(card) {
    if (!card.job) return;
    await api(`/api/jobs/${card.job.id}`, { method: "PATCH", body: { status: "up", started_at: null } });
  }
  const run = (fn) => async (...a) => { try { await fn(...a); closeDrawer(); reload(); } catch (e) { showError(e); } };
  const act = { parts: run(getParts), in_progress: run(start), stop: run(stop), up: run(backToUp) };

  // ------------------------------------------------------------------ drawer
  const scrim = h("div", { class: "drawer-scrim", onclick: () => closeDrawer() });
  const drawer = h("aside", { class: "drawer", role: "dialog", "aria-modal": "true" });
  function openDrawer(title, sub, body, foot) {
    drawer.setAttribute("aria-label", title);
    drawer.replaceChildren(h("div", { class: "drawer-head" }, h("div", {}, h("div", { class: "muted small b" }, sub), h("h2", {}, title)),
      h("button", { class: "btn ghost icon-only", type: "button", "aria-label": "Close", onclick: () => closeDrawer() }, icon("u-x"))),
    h("div", { class: "drawer-body" }, body), h("div", { class: "drawer-foot" }, foot));
    document.body.append(scrim, drawer);
    requestAnimationFrame(() => requestAnimationFrame(() => { scrim.classList.add("open"); drawer.classList.add("open"); drawer.querySelector("input, button.primary")?.focus(); }));
  }
  function closeDrawer() { scrim.classList.remove("open"); drawer.classList.remove("open"); setTimeout(() => { scrim.remove(); drawer.remove(); }, 260); }
  const onKey = (e) => { if (e.key === "Escape" && drawer.isConnected) closeDrawer(); };
  document.addEventListener("keydown", onKey);

  const dueText = (c) => {
    if (c.recall) return c.recall.park_it ? "Open recall · don't drive it" : "Open recall · the dealer fixes it free";
    const d = c.reminder?.due;
    if (d && ["overdue", "due_soon"].includes(d.status)) {
      const bits = [];
      if (d.miles_left !== null && d.miles_left !== undefined) bits.push(d.miles_left <= 0 ? `${Math.abs(d.miles_left).toLocaleString()} mi overdue` : `in ${d.miles_left.toLocaleString()} mi`);
      if (d.due_date) bits.push(d.days_left <= 0 ? `due ${dateText(d.due_date)}` : dateText(d.due_date));
      return bits.join(" · ") || (d.status === "overdue" ? "Overdue" : "Due soon");
    }
    if (c.job?.status === "done") return `Done ${dateText((c.job.done_at || "").slice(0, 10))}`;
    return "Added by you";
  };

  function partsList(card) {
    const job = card.job;
    const items = job ? jobItems(job, shopping) : [];
    const list = h("div", { class: "list" }, items.map((i) => {
      const box = h("input", { type: "checkbox", checked: i.purchased, "aria-label": `Have ${i.description}`,
        onchange: async () => { try { await api(`/api/shopping/${i.id}`, { method: "PATCH", body: { purchased: box.checked } }); i.purchased = box.checked; window.dispatchEvent(new Event("rw-basket")); } catch (e) { box.checked = !box.checked; showError(e); } } });
      return h("label", { class: "check job-part" }, box, h("span", {}, i.description, i.part_number ? h("span", { class: "muted small" }, ` · ${i.part_number}`) : null));
    }));
    if (!job) return h("p", { class: "muted small" }, card.recall ? "No parts needed: the dealer does the recall repair." : "Get parts adds what this job usually needs to the Basket.");
    const name = h("input", { class: "input", placeholder: "Add a part, e.g. drain plug gasket", "aria-label": "Part to add", maxlength: 200 });
    const add = h("button", { class: "btn small", type: "button", onclick: async () => {
      const d = name.value.trim(); if (!d) return;
      try { const it = await api("/api/shopping", { method: "POST", body: { vehicle_id: job.vehicle_id, job_id: job.id, reminder_id: job.reminder_id || null, description: d, quantity: 1 } });
        shopping.push(it); name.value = ""; list.replaceWith(partsList(card)); window.dispatchEvent(new Event("rw-basket")); } catch (e) { showError(e); } } }, icon("u-plus"), "Add");
    return h("div", { class: "stack" }, items.length ? list : h("p", { class: "muted small" }, "No parts listed yet."), h("div", { class: "inline-row" }, name, add),
      h("p", { class: "muted small" }, "Ticked means you have it. The Basket shows the same list."));
  }

  function openCard(card) {
    const v = byId[card.vehicle_id];
    const status = card.job?.status || "up";
    if (status === "in_progress") return openLog(card);
    if (status === "done") {
      openDrawer(card.title, v ? vehicleName(v) : "", h("p", {}, "This job is in the vehicle's History."),
        [h("button", { class: "btn", type: "button", onclick: () => closeDrawer() }, "Close"),
          card.job.entry_id ? h("a", { class: "btn primary", href: `#/e/${card.job.entry_id}`, onclick: () => closeDrawer() }, "Open in History") : null]);
      return;
    }
    const usual = usualMinutes(entries, card.vehicle_id, card.type_key, card.title, label);
    const every = card.reminder ? [card.reminder.interval_miles ? `every ${card.reminder.interval_miles.toLocaleString()} ${v?.mileage_unit || "mi"}` : null,
      card.reminder.interval_months ? `every ${card.reminder.interval_months} months` : null].filter(Boolean).join(" or ") : "";
    const remove = card.job && !card.reminder && !card.recall
      ? h("button", { class: "btn danger", type: "button", onclick: run(async () => { await api(`/api/jobs/${card.job.id}`, { method: "DELETE" }); toast("Removed from the board"); }) }, "Remove") : null;
    openDrawer(card.title, v ? `${vehicleName(v)} · ${(v.current_mileage ?? 0).toLocaleString()} ${v.mileage_unit}` : "", h("div", { class: "stack" },
      h("p", { class: "b" }, dueText(card)), every ? h("p", { class: "muted small" }, every) : null,
      usual ? h("p", { class: "muted small" }, icon("u-timer"), ` You usually take ${durText(usual)}.`) : null,
      card.recall?.summary ? h("p", { class: "small" }, card.recall.summary) : null,
      h("h3", {}, "Parts"), partsList(card)),
    [remove, h("span", { class: "grow" }),
      status === "up" && !card.recall ? h("button", { class: "btn", type: "button", onclick: () => act.parts(card) }, icon("u-basket"), "Get parts") : null,
      card.recall ? h("button", { class: "btn primary", type: "button", onclick: () => openLog(card) }, "Mark fixed")
        : h("button", { class: "btn primary", type: "button", onclick: () => act.in_progress(card) }, icon("u-timer"), "Start job")]);
  }

  // ------------------------------------------------------------------ the log form (Done)
  function openLog(card) {
    const v = byId[card.vehicle_id];
    const job = card.job;
    const started = job?.started_at;
    const mins = started ? timerMinutes(started) : null;
    const isRecall = !!card.recall;
    let by = isRecall ? "shop" : "diy";
    const date = dateField("Date", { value: today(), max: today(), modelYear: v?.year });
    const miles = mileageField(`Mileage (${v?.mileage_unit || "mi"})`, { value: v?.current_mileage ?? "" });
    const hm = splitMinutes(mins);
    const hrs = h("input", { class: "input", inputmode: "numeric", value: hm.h, "aria-label": "Hours", maxlength: 4 });
    const min = h("input", { class: "input", inputmode: "numeric", value: hm.m, "aria-label": "Minutes", maxlength: 4 });
    const timeBox = h("div", { class: "field" }, h("span", {}, "Time to complete"), h("div", { class: "inline-row time-boxes" }, hrs, h("span", { class: "muted" }, "h"), min, h("span", { class: "muted" }, "min")),
      h("span", { class: "hint" }, started ? `From the timer: started ${new Date(started).toLocaleTimeString([], { hour: "numeric", minute: "2-digit" })}. Change it if you took a break.` : "No timer ran. Enter how long it took, or leave it blank."));
    const shopName = field("Shop", { maxlength: 128 });
    const labor = moneyField("Labor");
    const shopBox = h("div", { class: "stack" }, shopName, labor);
    const total = h("strong", {});
    const rows = (job ? jobItems(job, shopping) : []).map((i) => ({ item: i, used: true, name: i.description, part_number: i.part_number || "", qty: i.quantity || 1, cents: null }));
    const partsBox = h("div", { class: "stack" });
    const sumParts = () => rows.filter((r) => r.used && r.name.trim()).reduce((s, r) => s + (r.cents ?? 0) * (r.qty || 1), 0);
    const anyPartCost = () => rows.some((r) => r.used && r.cents !== null);
    const recompute = () => {
      const l = by === "shop" ? parseMoney(labor.input.value) : null;
      total.textContent = money(sumParts() + (l ?? 0));
    };
    function drawParts() {
      partsBox.replaceChildren(...rows.map((r) => {
        const used = h("input", { type: "checkbox", checked: r.used, "aria-label": `Used ${r.name || "this part"}`, onchange: () => { r.used = used.checked; recompute(); } });
        const name = h("input", { class: "input", value: r.name, placeholder: "Part", "aria-label": "Part name", maxlength: 128, oninput: () => { r.name = name.value; recompute(); } });
        const cost = moneyField("Cost", { value: r.cents !== null ? (r.cents / 100).toFixed(2) : "" });
        cost.input.setAttribute("aria-label", `Cost of ${r.name || "this part"}`);
        cost.input.addEventListener("input", () => { r.cents = parseMoney(cost.input.value); recompute(); });
        cost.querySelector("span").remove();
        return h("div", { class: "log-part" }, used, h("div", { class: "grow" }, name, r.part_number ? h("span", { class: "muted small" }, r.part_number) : null), cost);
      }), h("button", { class: "btn small", type: "button", onclick: () => { rows.push({ item: null, used: true, name: "", part_number: "", qty: 1, cents: null }); drawParts(); partsBox.querySelector(".log-part:last-of-type input.input")?.focus(); } }, icon("u-plus"), "Add a part"));
      recompute();
    }
    const showBy = () => { timeBox.hidden = by === "shop"; shopBox.hidden = by !== "shop"; recompute(); };
    const bySeg = segmented([{ value: "diy", label: "DIY" }, { value: "shop", label: "Shop" }], by, (x) => { by = x; showBy(); }, "Who did the work");
    labor.input.addEventListener("input", recompute);
    const notes = field("Notes", { tag: "textarea", maxlength: 5000, placeholder: "Anything worth remembering next time" });
    const effects = [`Add “${card.title}” to ${v ? vehicleName(v) : "the vehicle"}'s History`,
      card.reminder ? "Reset the reminder" : null, card.recall ? "Mark the recall fixed" : null,
      rows.length ? "Take the used parts off the Basket" : null, "Keep the time for Metrics and Sauron"].filter(Boolean);
    const save = h("button", { class: "btn primary", type: "button" }, icon("u-check"), "Save to History");
    save.addEventListener("click", async () => {
      if (date.problem && date.problem()) { date.input.focus(); return; }
      save.disabled = true;
      try {
        const when = date.input.value || today();
        const mileage = parseIntOrNull(miles.input.value);
        const minutes = by === "diy" ? joinMinutes(hrs.value, min.value) : null;
        const laborCents = by === "shop" ? parseMoney(labor.input.value) : null;
        const used = rows.filter((r) => r.used && r.name.trim());
        const partsCents = anyPartCost() ? sumParts() : null;
        const totalCents = partsCents === null && laborCents === null ? null : (partsCents ?? 0) + (laborCents ?? 0);
        const typeKey = isRecall ? "recall" : (card.type_key || "custom");
        const e = await api("/api/entries", { method: "POST", body: {
          vehicle_id: card.vehicle_id, kind: isRecall ? "repair" : defaultKindFor(catalog, typeKey), type_key: typeKey,
          custom_type: typeKey === "custom" ? card.title.slice(0, 64) : "", date: when, mileage, description: card.title.slice(0, 500),
          cost_cents: totalCents, parts_cost_cents: partsCents, labor_cost_cents: laborCents, performed_by: by,
          shop_name: by === "shop" ? shopName.input.value.trim() : "", notes: notes.input.value, ...(minutes ? { minutes } : {}) } });
        for (const r of used) {
          await api("/api/entry_parts", { method: "POST", body: { vehicle_id: card.vehicle_id, entry_id: e.id, name: r.name.trim().slice(0, 128),
            part_number: r.part_number.slice(0, 64), quantity: r.qty || 1, unit_cost_cents: r.cents } }).catch(() => {});
        }
        if (card.reminder) await api(`/api/reminders/${card.reminder.id}`, { method: "PATCH", body: { last_done_date: when, last_done_mileage: mileage ?? card.reminder.last_done_mileage ?? null } });
        if (card.recall) await api(`/api/recalls/${card.recall.id}`, { method: "PATCH", body: { status: "done", done_date: when, entry_id: e.id } });
        for (const r of used) if (r.item) await api(`/api/shopping/${r.item.id}`, { method: "DELETE" }).catch(() => {});
        const doneBody = { status: "done", entry_id: e.id, done_at: new Date().toISOString(), started_at: null };
        if (job) await api(`/api/jobs/${job.id}`, { method: "PATCH", body: doneBody });
        else { const j = await materialize(card, "done"); await api(`/api/jobs/${j.id}`, { method: "PATCH", body: doneBody }); }
        window.dispatchEvent(new Event("rw-basket"));
        toast(`Saved to History${card.reminder ? " and the reminder was reset" : ""}`);
        closeDrawer(); reload();
      } catch (err) { save.disabled = false; showError(err); }
    });
    openDrawer(card.title, `${v ? vehicleName(v) : ""} · log to History`, h("div", { class: "stack" },
      h("div", { class: "form-grid two" }, date, miles),
      h("div", { class: "field" }, h("span", {}, "Done by"), bySeg),
      timeBox, shopBox,
      h("div", { class: "field" }, h("span", {}, "Parts used"), partsBox),
      notes,
      h("div", { class: "row between log-total" }, h("span", {}, "Total"), total),
      h("div", { class: "log-effects" }, h("b", {}, "Saving will:"), effects.map((t) => h("div", {}, "✓ ", t)))),
    [h("button", { class: "btn", type: "button", onclick: () => { closeDrawer(); if (started) toast("Still in progress. The timer keeps running."); } }, "Cancel"), save]);
    drawParts(); showBy();
  }

  // ------------------------------------------------------------------ add a job
  function openAdd() {
    const types = catalog.types.filter((t) => t.key !== "recall");
    const vPick = field("Vehicle", { tag: "select", value: filter !== "all" ? filter : vehicles[0]?.id, options: vehicles.map((v) => ({ value: v.id, label: vehicleName(v) })) });
    const what = field("What", { tag: "select", value: "custom", options: [{ value: "custom", label: "Something else (name it below)" }, ...types.filter((t) => t.key !== "custom").map((t) => ({ value: t.key, label: t.label }))] });
    const name = field("Name", { maxlength: 128, placeholder: "e.g. Front end clunk, check sway bar links" });
    what.input.addEventListener("change", () => { name.hidden = what.input.value !== "custom"; });
    const notes = field("Notes", { tag: "textarea", maxlength: 5000 });
    const save = h("button", { class: "btn primary", type: "button" }, icon("u-plus"), "Add job");
    save.addEventListener("click", async () => {
      const typeKey = what.input.value;
      const title = typeKey === "custom" ? name.input.value.trim() : label[typeKey];
      if (!title) { name.input.focus(); toast("Name the job.", "error"); return; }
      try { await api("/api/jobs", { method: "POST", body: { vehicle_id: vPick.input.value, title: title.slice(0, 128), type_key: typeKey, status: "up", notes: notes.input.value } });
        toast("Added to Coming up"); closeDrawer(); reload(); } catch (e) { showError(e); }
    });
    openDrawer("Add a job", "Service Board", h("div", { class: "stack" }, vPick, what, name, notes, h("p", { class: "muted small" }, "It starts in Coming up. Add its parts from the card.")),
      [h("button", { class: "btn", type: "button", onclick: () => closeDrawer() }, "Cancel"), save]);
    setTimeout(() => name.input.focus(), 300);
  }

  // ------------------------------------------------------------------ the board
  const cardEl = (c) => {
    const v = byId[c.vehicle_id];
    const status = c.job?.status || "up";
    let extra = null;
    if (status === "in_progress") {
      extra = h("div", { class: "job-timer" }, h("span", { class: "dot" }), h("span", { class: "clock", "data-started": c.job.started_at }, clockText(c.job.started_at)),
        h("span", { class: "muted small" }, `started ${new Date(c.job.started_at).toLocaleTimeString([], { hour: "numeric", minute: "2-digit" })}`));
    } else if (status === "done") {
      const e = entries.find((x) => x.id === c.job.entry_id);
      extra = h("div", { class: "job-logged" }, icon("u-check"), " Logged", e ? ` · ${e.performed_by === "shop" ? "Shop" : (durText(e.minutes) || "DIY")}${e.cost_cents == null ? "" : ` · ${money(e.cost_cents)}`}` : "");
    } else if (c.job) {
      const items = jobItems(c.job, shopping);
      if (items.length) {
        const have = items.filter((i) => i.purchased).length;
        const bar = h("span", { class: "meter" }, h("i", {}));
        bar.firstChild.style.setProperty("width", `${Math.round((have / items.length) * 100)}%`);
        extra = h("div", { class: "job-parts" }, h("span", {}, `${have} of ${items.length} parts`), bar);
      }
    }
    const el = h("div", { class: "job-card" + (c.recall ? " recall" : ""), draggable: "true", tabindex: "0", role: "button", "data-key": c.key,
      "aria-label": `${c.title}, ${v ? vehicleName(v) : ""}. Press Enter to open.`,
      onclick: () => openCard(c), onkeydown: (e) => { if (e.key === "Enter") openCard(c); } },
    h("span", { class: "muted small b" }, v ? vehicleName(v) : "", c.recall ? h("span", { class: "pill repair" }, "Recall") : null),
    h("strong", {}, c.title),
    h("span", { class: "job-due " + (c.reminder?.due?.status === "overdue" || c.recall ? "bad" : c.reminder?.due?.status === "due_soon" ? "soon" : "") }, dueText(c)),
    extra);
    el.addEventListener("dragstart", (e) => { e.dataTransfer.setData("text/plain", c.key); el.classList.add("dragging"); });
    el.addEventListener("dragend", () => el.classList.remove("dragging"));
    return el;
  };
  const all = [...cols.up, ...cols.parts, ...cols.in_progress, ...cols.done];
  const board = h("div", { class: "board" }, COLUMNS.map(([key, title, hint]) => {
    const list = cols[key].filter(shown);
    const col = h("section", { class: "board-col", "data-col": key, "aria-label": title },
      h("h2", {}, title, h("span", { class: "muted" }, String(list.length))), h("p", { class: "muted small" }, hint),
      list.map(cardEl), key === "up" ? h("button", { class: "btn dashed", type: "button", onclick: openAdd }, icon("u-plus"), "Add a Job") : null);
    col.addEventListener("dragover", (e) => { e.preventDefault(); col.classList.add("over"); });
    col.addEventListener("dragleave", (e) => { if (!col.contains(e.relatedTarget)) col.classList.remove("over"); });
    col.addEventListener("drop", (e) => {
      e.preventDefault(); col.classList.remove("over");
      const c = all.find((x) => x.key === e.dataTransfer.getData("text/plain"));
      if (!c) return;
      const from = c.job?.status || "up";
      if (from === key || from === "done") return;
      if (key === "done") openLog(c);
      else if (key === "parts") act.parts(c);
      else if (key === "in_progress") act.in_progress(c);
      else if (from === "in_progress") act.stop(c);
      else act.up(c);
    });
    return col;
  }));

  const chips = h("div", { class: "vchips" }, [["all", "All vehicles"], ...vehicles.map((v) => [v.id, vehicleName(v)])].map(([id, text]) =>
    h("button", { type: "button", class: "vchip" + (filter === id ? " on" : ""), "aria-pressed": String(filter === id), onclick: () => { filter = id; reload(); } }, text)));

  const avg = averages(entries.filter((e) => filter === "all" || e.vehicle_id === filter), label).slice(0, 6);
  const longest = Math.max(1, ...avg.map((a) => a.avg));
  const strip = h("section", { class: "card time-strip" }, h("div", { class: "section-title" }, h("h2", {}, "Time on DIY jobs"),
    h("span", { class: "muted small" }, "From the timer and the time you enter. Also in Metrics and Sauron.")),
  avg.length ? avg.map((a) => { const bar = h("i", {}); bar.style.setProperty("width", `${Math.max(3, Math.round((a.avg / longest) * 100))}%`);
    return h("div", { class: "time-row" }, h("span", {}, a.name), h("span", { class: "time-bar" }, bar), h("span", { class: "muted small" }, `${durText(a.avg)} · ${a.count} job${a.count === 1 ? "" : "s"}`)); })
    : h("p", { class: "muted" }, "Start a job and press Done to see how long your jobs take."));

  mount(main, h("div", { class: "page-head" },
    h("div", {}, h("h1", {}, "Service Board"), h("p", { class: "sub muted" }, "Drag a card to the next column, or click it. Only Done changes History and reminders.")), chips),
  vehicles.length ? board : emptyState("u-car", "No vehicles yet", "Add a vehicle first.", h("a", { class: "btn primary", href: "#/v/new" }, "Add vehicle")), strip);

  clearInterval(ticker);
  ticker = setInterval(() => {
    const clocks = document.querySelectorAll(".job-timer .clock");
    if (!clocks.length && !document.querySelector(".board")) { clearInterval(ticker); document.removeEventListener("keydown", onKey); return; }
    clocks.forEach((c) => { c.textContent = clockText(c.dataset.started); });
  }, 1000);
}

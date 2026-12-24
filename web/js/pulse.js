// pulse.js — what the web shows of Pulse (issue #21, D142).  The phone reads the car through its OBD-II adapter and syncs the results
// here: trouble codes, "Codes cleared" events and saved readings.  Connecting, live readings and Clear Codes stay on the phone (they talk
// to the car).  Readings are stored in metric (as the phone saves them) and shown in the vehicle's own units, like the phone does
// (android .../domain/obd/Obd.kt: Pids).  Pure functions, unit tested in web/tests/pulse.test.mjs.

/** key, label, metric unit, decimals, measure.  Same list and order as the phone (Obd.kt: Pids), checked by catalog/pulse_tests.json. */
export const PIDS = [
  ["rpm", "Engine speed", "rpm", 0, ""], ["coolant", "Coolant", "°C", 0, "temp"], ["voltage", "Battery", "V", 1, ""],
  ["speed", "Speed", "km/h", 0, "speed"], ["load", "Engine load", "%", 0, ""], ["atf_pan", "Transmission fluid", "°C", 0, "temp"],
  ["atf_conv", "Transmission converter", "°C", 0, "temp"], ["oil", "Oil temperature", "°C", 0, "temp"],
  ["intake", "Intake air", "°C", 0, "temp"], ["ambient", "Outside air", "°C", 0, "temp"],
  ["coolant_s1", "Coolant sensor 1", "°C", 0, "temp"], ["coolant_s2", "Coolant sensor 2", "°C", 0, "temp"],
  ["cat_b1s1", "Catalyst bank 1 sensor 1", "°C", 0, "temp"], ["cat_b2s1", "Catalyst bank 2 sensor 1", "°C", 0, "temp"],
  ["cat_b1s2", "Catalyst bank 1 sensor 2", "°C", 0, "temp"], ["cat_b2s2", "Catalyst bank 2 sensor 2", "°C", 0, "temp"],
  ["manifold_temp", "Manifold surface", "°C", 0, "temp"], ["stft1", "Short fuel trim", "%", 1, ""],
  ["ltft1", "Long fuel trim", "%", 1, ""], ["stft2", "Short fuel trim, bank 2", "%", 1, ""],
  ["ltft2", "Long fuel trim, bank 2", "%", 1, ""], ["lambda_cmd", "Commanded lambda", "", 3, ""], ["fuel", "Fuel level", "%", 0, ""],
  ["fuel_rate", "Fuel rate", "L/h", 2, "flow"], ["fuel_press", "Fuel pressure", "kPa", 0, "press"],
  ["rail_vac", "Fuel rail (to manifold)", "kPa", 0, "press"], ["rail_press", "Fuel rail pressure", "kPa", 0, "press"],
  ["rail_abs", "Fuel rail, absolute", "kPa", 0, "press"], ["ethanol", "Ethanol in fuel", "%", 0, ""],
  ["map", "Manifold pressure", "kPa", 0, ""], ["baro", "Barometric pressure", "kPa", 0, ""], ["maf", "Air flow", "g/s", 1, ""],
  ["throttle", "Throttle", "%", 0, ""], ["throttle_rel", "Throttle, relative", "%", 0, ""],
  ["throttle_b", "Throttle sensor B", "%", 0, ""], ["throttle_c", "Throttle sensor C", "%", 0, ""],
  ["throttle_cmd", "Commanded throttle", "%", 0, ""], ["pedal_d", "Accelerator sensor D", "%", 0, ""],
  ["pedal_e", "Accelerator sensor E", "%", 0, ""], ["pedal_f", "Accelerator sensor F", "%", 0, ""],
  ["pedal_rel", "Accelerator, relative", "%", 0, ""], ["timing", "Timing advance", "°", 1, ""],
  ["inj_timing", "Injection timing", "°", 1, ""], ["load_abs", "Absolute load", "%", 0, ""],
  ["torque_dem", "Torque requested", "%", 0, ""], ["torque_act", "Torque, actual", "%", 0, ""],
  ["torque_ref", "Reference torque", "Nm", 0, "torque"], ["torque_fric", "Friction torque", "%", 0, ""],
  ["gear_ratio", "Gear ratio", "", 2, ""], ["hybrid_batt", "Hybrid battery", "%", 0, ""], ["egr_cmd", "Commanded EGR", "%", 0, ""],
  ["egr_err", "EGR error", "%", 1, ""], ["purge", "EVAP purge", "%", 0, ""], ["evap_press", "EVAP pressure", "Pa", 0, ""],
  ["evap_abs", "EVAP pressure, absolute", "kPa", 1, ""], ["evap_wide", "EVAP pressure, wide", "Pa", 0, ""],
  ["runtime", "Run time", "s", 0, ""], ["odometer", "Odometer", "km", 0, "dist"], ["mil_dist", "Driven with light on", "km", 0, "dist"],
  ["clr_dist", "Driven since codes cleared", "km", 0, "dist"], ["mil_time", "Time with light on", "min", 0, ""],
  ["clr_time", "Time since codes cleared", "min", 0, ""], ["warmups", "Warm-ups since cleared", "", 0, ""],
  ["o2b1s1_v", "O2 bank 1 sensor 1", "V", 3, ""], ["o2b1s1_trim", "O2 bank 1 sensor 1 trim", "%", 1, ""],
  ["o2b1s1_lam", "O2 bank 1 sensor 1 lambda", "", 3, ""], ["o2b1s1_wv", "O2 bank 1 sensor 1 voltage", "V", 3, ""],
  ["o2b1s1_ma", "O2 bank 1 sensor 1 current", "mA", 2, ""], ["o2b1s2_v", "O2 bank 1 sensor 2", "V", 3, ""],
  ["o2b1s2_trim", "O2 bank 1 sensor 2 trim", "%", 1, ""], ["o2b1s2_lam", "O2 bank 1 sensor 2 lambda", "", 3, ""],
  ["o2b1s2_wv", "O2 bank 1 sensor 2 voltage", "V", 3, ""], ["o2b1s2_ma", "O2 bank 1 sensor 2 current", "mA", 2, ""],
  ["o2b1s3_v", "O2 bank 1 sensor 3", "V", 3, ""], ["o2b1s3_trim", "O2 bank 1 sensor 3 trim", "%", 1, ""],
  ["o2b1s3_lam", "O2 bank 1 sensor 3 lambda", "", 3, ""], ["o2b1s3_wv", "O2 bank 1 sensor 3 voltage", "V", 3, ""],
  ["o2b1s3_ma", "O2 bank 1 sensor 3 current", "mA", 2, ""], ["o2b1s4_v", "O2 bank 1 sensor 4", "V", 3, ""],
  ["o2b1s4_trim", "O2 bank 1 sensor 4 trim", "%", 1, ""], ["o2b1s4_lam", "O2 bank 1 sensor 4 lambda", "", 3, ""],
  ["o2b1s4_wv", "O2 bank 1 sensor 4 voltage", "V", 3, ""], ["o2b1s4_ma", "O2 bank 1 sensor 4 current", "mA", 2, ""],
  ["o2b2s1_v", "O2 bank 2 sensor 1", "V", 3, ""], ["o2b2s1_trim", "O2 bank 2 sensor 1 trim", "%", 1, ""],
  ["o2b2s1_lam", "O2 bank 2 sensor 1 lambda", "", 3, ""], ["o2b2s1_wv", "O2 bank 2 sensor 1 voltage", "V", 3, ""],
  ["o2b2s1_ma", "O2 bank 2 sensor 1 current", "mA", 2, ""], ["o2b2s2_v", "O2 bank 2 sensor 2", "V", 3, ""],
  ["o2b2s2_trim", "O2 bank 2 sensor 2 trim", "%", 1, ""], ["o2b2s2_lam", "O2 bank 2 sensor 2 lambda", "", 3, ""],
  ["o2b2s2_wv", "O2 bank 2 sensor 2 voltage", "V", 3, ""], ["o2b2s2_ma", "O2 bank 2 sensor 2 current", "mA", 2, ""],
  ["o2b2s3_v", "O2 bank 2 sensor 3", "V", 3, ""], ["o2b2s3_trim", "O2 bank 2 sensor 3 trim", "%", 1, ""],
  ["o2b2s3_lam", "O2 bank 2 sensor 3 lambda", "", 3, ""], ["o2b2s3_wv", "O2 bank 2 sensor 3 voltage", "V", 3, ""],
  ["o2b2s3_ma", "O2 bank 2 sensor 3 current", "mA", 2, ""], ["o2b2s4_v", "O2 bank 2 sensor 4", "V", 3, ""],
  ["o2b2s4_trim", "O2 bank 2 sensor 4 trim", "%", 1, ""], ["o2b2s4_lam", "O2 bank 2 sensor 4 lambda", "", 3, ""],
  ["o2b2s4_wv", "O2 bank 2 sensor 4 voltage", "V", 3, ""], ["o2b2s4_ma", "O2 bank 2 sensor 4 current", "mA", 2, ""],
  ["o2b3s1_v", "O2 bank 3 sensor 1", "V", 3, ""], ["o2b3s1_trim", "O2 bank 3 sensor 1 trim", "%", 1, ""],
  ["o2b3s1_lam", "O2 bank 3 sensor 1 lambda", "", 3, ""], ["o2b3s1_wv", "O2 bank 3 sensor 1 voltage", "V", 3, ""],
  ["o2b3s1_ma", "O2 bank 3 sensor 1 current", "mA", 2, ""], ["o2b3s2_v", "O2 bank 3 sensor 2", "V", 3, ""],
  ["o2b3s2_trim", "O2 bank 3 sensor 2 trim", "%", 1, ""], ["o2b3s2_lam", "O2 bank 3 sensor 2 lambda", "", 3, ""],
  ["o2b3s2_wv", "O2 bank 3 sensor 2 voltage", "V", 3, ""], ["o2b3s2_ma", "O2 bank 3 sensor 2 current", "mA", 2, ""],
  ["o2b4s1_v", "O2 bank 4 sensor 1", "V", 3, ""], ["o2b4s1_trim", "O2 bank 4 sensor 1 trim", "%", 1, ""],
  ["o2b4s1_lam", "O2 bank 4 sensor 1 lambda", "", 3, ""], ["o2b4s1_wv", "O2 bank 4 sensor 1 voltage", "V", 3, ""],
  ["o2b4s1_ma", "O2 bank 4 sensor 1 current", "mA", 2, ""], ["o2b4s2_v", "O2 bank 4 sensor 2", "V", 3, ""],
  ["o2b4s2_trim", "O2 bank 4 sensor 2 trim", "%", 1, ""], ["o2b4s2_lam", "O2 bank 4 sensor 2 lambda", "", 3, ""],
  ["o2b4s2_wv", "O2 bank 4 sensor 2 voltage", "V", 3, ""], ["o2b4s2_ma", "O2 bank 4 sensor 2 current", "mA", 2, ""],
].map(([key, label, unit, decimals, measure]) => ({ key, label, unit, decimals, measure }));
export const PID = Object.fromEntries(PIDS.map((p) => [p.key, p]));
/** Add the manufacturer sensors' names (web/obd/names.tsv, the phone's own list) for the keys in [need]; standard ones are never changed. */
export function addMakerNames(tsv, need) {
  for (const line of String(tsv).split("\n")) {
    const key = line.slice(0, line.indexOf("\t"));
    if (!need.has(key) || PID[key]) continue;
    const [, label, unit, decimals, measure] = line.split("\t");
    PID[key] = { key, label, unit, decimals: Number(decimals), measure, maker: true };
  }
}
export const QUICK = ["rpm", "coolant", "voltage", "speed"];
export const STATUS_LABEL = { stored: "Stored", pending: "Pending", permanent: "Permanent" };

/** "rpm=750.0;coolant=90.0" → { rpm: 750, coolant: 90 } (anything unreadable is skipped). */
export function parseReadings(s) {
  const out = {};
  for (const kv of String(s || "").split(";")) {
    const i = kv.indexOf("=");
    if (i <= 0) continue;
    const n = Number(kv.slice(i + 1));
    if (Number.isFinite(n)) out[kv.slice(0, i)] = n;
  }
  return out;
}

/** The value and unit to show: a vehicle kept in miles shows °F, mph, miles, psi, gallons and lb-ft; one kept in km stays metric. */
export function show(key, metric, distanceUnit) {
  const p = PID[key] || { unit: "", measure: "" };
  if (distanceUnit !== "mi") return [metric, p.unit];
  if (p.measure === "temp") return [metric * 9 / 5 + 32, "°F"];
  if (p.measure === "speed") return [metric * 0.621371, "mph"];
  if (p.measure === "dist") return [metric * 0.621371, "mi"];
  if (p.measure === "press") return [metric * 0.1450377, "psi"];
  if (p.measure === "flow") return [metric * 0.2641721, "gal/h"];
  if (p.measure === "torque") return [metric * 0.7375621, "lb-ft"];
  if (p.measure === "vol") return [metric * 0.2641721, "gal"];
  return [metric, p.unit];
}

/** "1,726 rpm", "196°F", "14.2 V": always US digits (never the browser's own number format, same rule as money). */
export function readingText(key, metric, distanceUnit) {
  const p = PID[key] || { decimals: 1 };
  if ((p.measure || "").startsWith("pick:")) {   // a state, not an amount: "pick:0=Off|1=On"
    const n = `${Math.round(metric)}=`;
    return p.measure.slice(5).split("|").find((w) => w.startsWith(n))?.slice(n.length) ?? String(Math.round(metric));
  }
  const [v, u] = show(key, metric, distanceUnit);
  const num = v.toLocaleString("en-US", { minimumFractionDigits: p.decimals, maximumFractionDigits: p.decimals });
  return num + (u === "%" || u.startsWith("°") ? u : u ? ` ${u}` : "");
}

/** Same rule as the phone (DtcText.severity): misfires and overheating first; pending codes are a heads-up. */
export function severity(code, status) {
  if (/^P03/.test(code) || /^P0(217|524|520)/.test(code)) return "high";
  if (status === "pending") return "low";
  return "medium";
}

export const isOpen = (c) => !c.cleared_at && !c.deleted_at;
export const codesText = (n) => `${n} pending code${n === 1 ? "" : "s"}`;

/** Open codes per vehicle id (Garage line). */
export function openByVehicle(codes) {
  const out = {};
  for (const c of codes || []) if (isOpen(c)) out[c.vehicle_id] = (out[c.vehicle_id] || 0) + 1;
  return out;
}

/** Metrics' Diagnostics card: codes found, open, times cleared, last cleared, the code that came back most. */
export function diagSummary(codes, events) {
  const live = (codes || []).filter((c) => !c.deleted_at), ev = (events || []).filter((e) => !e.deleted_at);
  const freq = {};
  for (const c of live) freq[c.code] = (freq[c.code] || 0) + 1;
  const top = Object.entries(freq).sort((a, b) => b[1] - a[1] || (a[0] < b[0] ? 1 : -1))[0] || null;
  const last = ev.map((e) => e.at).sort().pop() || null;
  return { found: live.length, open: live.filter(isOpen).length, clears: ev.length, lastCleared: last, mostFrequent: top };
}

/**
 * Saved snapshots → per reading: the latest value, when, and the series for a chart.
 * Returns [{ key, label, latest, at, series: [[ms, value]…], count }] in the phone's order, only readings that were saved.
 */
export function readingSeries(snapshots) {
  const by = {};
  const sorted = [...(snapshots || [])].filter((s) => !s.deleted_at).sort((a, b) => (a.at < b.at ? -1 : a.at > b.at ? 1 : 0));
  for (const s of sorted) {
    const ms = Date.parse(s.at);
    if (!Number.isFinite(ms)) continue;
    for (const [k, v] of Object.entries(parseReadings(s.readings))) (by[k] ||= []).push([ms, v]);
  }
  const keys = [...PIDS.map((p) => p.key).filter((k) => by[k]), ...Object.keys(by).filter((k) => PID[k]?.maker).sort((a, b) => PID[a].label.localeCompare(PID[b].label)),
    ...Object.keys(by).filter((k) => !PID[k]).sort()];
  return keys.map((k) => {
    const series = by[k];
    const [at, latest] = series[series.length - 1];
    return { key: k, label: PID[k]?.label || k, latest, at, series, count: series.length };
  });
}

/** Components a code may relate to (same list as the phone's FrodoGraph.relatedComponents); drawn dashed, "not verified". */
export function relatedComponents(code) {
  const c = String(code).toUpperCase();
  const inSet = (...xs) => xs.includes(c);
  if (inSet("P0420", "P0421", "P0430")) return ["catalytic_converter", "exhaust"];
  if (c.startsWith("P030") || c === "P0316") return ["spark_plugs", "ignition_coils"];
  if (c.startsWith("P035")) return ["ignition_coils"];
  if (inSet("P0171", "P0174", "P0172", "P0175", "P0101", "P0102", "P0103")) return ["air_filter", "fuel_filter", "fuel_system_cleaning"];
  if (inSet("P0128", "P0125")) return ["thermostat", "coolant"];
  if (inSet("P0217", "P0115", "P0116", "P0117", "P0118")) return ["coolant", "thermostat", "radiator", "water_pump"];
  if (inSet("P0562", "P0563", "P0560", "P0620")) return ["battery", "alternator"];
  if (c.startsWith("P044") || c.startsWith("P045")) return ["fuel_filter"];
  if (inSet("P0505", "P0506", "P0507", "P0121", "P0122", "P0123", "P2135")) return ["throttle_body"];
  if (c.startsWith("P07") || c.startsWith("P08")) return ["transmission_fluid"];
  if (inSet("P0520", "P0521", "P0522", "P0523", "P0524")) return ["oil_change"];
  if (c.startsWith("C003") || c.startsWith("C004") || c.startsWith("C005")) return ["wheel_bearings", "abs"];
  return [];
}

/** Frodo's knowledge graph: Sauron's graph plus a "Diagnostics (Pulse)" system with the codes and the latest saved readings (phone: FrodoGraph.extend). */
export function extendGraph(g, codes, snapshots, distanceUnit) {
  const live = (codes || []).filter((c) => !c.deleted_at);
  const series = readingSeries(snapshots);
  if (!live.length && !series.length) return g;
  const nodes = [...g.nodes], edges = [...g.edges];
  const ids = new Set(g.nodes.map((n) => n.id));
  const edge = (from, to, type, verb, dashed) => edges.push({ from, to, type, verb, dashed });
  nodes.push({ id: "sys:Diagnostics", kind: "system", label: "Diagnostics (Pulse)" });
  edge("veh", "sys:Diagnostics", "contains", "contains", false);
  if (live.length) {
    nodes.push({ id: "cmp:obd_codes", kind: "component", label: "Trouble codes", key: "obd_codes", system: "Diagnostics (Pulse)", records: 0, parts: 0 });
    edge("sys:Diagnostics", "cmp:obd_codes", "contains", "contains", false);
    const by = {};
    for (const c of live) (by[c.code] ||= []).push(c);
    for (const [code, list] of Object.entries(by)) {
      const newest = list.reduce((a, b) => (b.first_seen > a.first_seen ? b : a));
      const state = list.some(isOpen) ? "open" : "cleared";
      const id = `ref:dtc:${code}`;
      nodes.push({ id, kind: "ref", label: code, refKind: "dtc", title: (newest.description || "") + (list.length > 1 ? ` · seen ${list.length} times` : ""), source: `Read by Pulse · ${state}` });
      edge("cmp:obd_codes", id, "ref", state === "open" ? "open code" : "cleared code", true);
      for (const k of relatedComponents(code)) if (ids.has(`cmp:${k}`)) edge(`cmp:${k}`, id, "ref", "may relate to (not verified)", true);
    }
  }
  if (series.length) {
    nodes.push({ id: "cmp:obd_live", kind: "component", label: "Saved readings", key: "obd_live", system: "Diagnostics (Pulse)", records: 0, parts: 0 });
    edge("sys:Diagnostics", "cmp:obd_live", "contains", "contains", false);
    for (const s of series) {
      if (!PID[s.key] || PID[s.key].maker) continue;   // hundreds of nodes would bury the rest (the phone does the same)
      const id = `ref:obd:${s.key}`;
      nodes.push({ id, kind: "ref", label: `${s.label} ${readingText(s.key, s.latest, distanceUnit)}`, refKind: "obd", title: `latest of ${s.count} saved`, source: "Read by Pulse" });
      edge("cmp:obd_live", id, "ref", "reading", true);
    }
  }
  return { ...g, nodes, edges };
}

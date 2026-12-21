// backup.js — the words Settings → Your data shows for a backup (D174).  Kept apart from the page so it can be tested
// without a browser.  The page is js/views/your-data.js; the server side is server/app/backup.py.

export function sizeText(bytes) {
  const n = Number(bytes) || 0;
  if (n < 1024) return `${n} B`;
  const units = ["KB", "MB", "GB", "TB"];
  let v = n / 1024;
  let i = 0;
  while (v >= 1024 && i < units.length - 1) { v /= 1024; i += 1; }
  return `${v.toFixed(v >= 100 || i === 0 ? 0 : 1)} ${units[i]}`;
}

/** The rows of the "what's in it" table, worded like the phone's (Backup.kt BackupSummary.lines). */
export function summaryLines(s) {
  const rows = [
    ["Vehicles", s.vehicles], ["Service records", s.records], ["Photos and receipts", s.photos],
    ["Documents", s.documents], ["Reminders and schedule items", s.reminders],
  ];
  if (s.users > 1) rows.unshift(["Accounts", s.users]);
  return rows.map(([label, n]) => [label, Number(n || 0).toLocaleString("en-US")]);
}

/** "3 files, 1.2 GB" under the table. */
export function filesLine(s) {
  const n = Number(s.files || 0);
  return `${n.toLocaleString("en-US")} ${n === 1 ? "file" : "files"}, ${sizeText(s.bytes)}, plus specs, the schedule, warranty, Pulse and every account's settings.`;
}

/** "Dec 21, 2026" from the manifest's ISO time, or "" when it has none. */
export function madeOn(iso) {
  if (!iso) return "";
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return "";
  return d.toLocaleDateString("en-US", { month: "short", day: "numeric", year: "numeric" });
}

/** True when the server holds anything a restore would replace. */
export function hasData(s) {
  return !!s && (Number(s.vehicles || 0) + Number(s.records || 0) + Number(s.files || 0)) > 0;
}

const plural = (n, one, many) => `${Number(n || 0).toLocaleString("en-US")} ${Number(n) === 1 ? one : many}`;

/** "On this server now: 1 vehicle, 64 service records and 1.2 GB of photos and documents." */
export function nowLine(s) {
  return `On this server now: ${plural(s.vehicles, "vehicle", "vehicles")}, ${plural(s.records, "service record", "service records")} ` +
    `and ${sizeText(s.bytes)} of photos and documents.`;
}

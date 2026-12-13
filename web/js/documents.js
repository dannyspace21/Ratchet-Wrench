// documents.js — which saved files are the vehicle's Owner's Manual, Service Schedule and Warranty
// (issues #116, #117), and whether each is imported.  The same rules on Android (domain/Documents.kt).
//
//   * a file is used for the Warranty when a saved coverage came from it, and for the Service Schedule
//     when a schedule document was read from it;
//   * a PDF is the Owner's Manual unless it is only a warranty booklet or a separate maintenance guide;
//   * deleting a file never deletes what was saved from it: the schedule and warranty stay, and say
//     that their document was deleted ("gone").

const NOT_MANUAL_DOC = new Set(["maintenance_guide", "service_book", "supplement"]);
// What a file was added as starts its caption ("Service schedule (from host) https://…").
const NOT_MANUAL_CAPTION = /^(Warranty booklet|Service schedule|Maintenance document)\b/;
const LINK_AT_END = /https?:\/\/\S+$/;

const live = (x) => x && !x.deleted_at;

/** {attachment id: Set("manual" | "schedule" | "warranty")} */
export function uses(atts, scheduleDocs, warranty) {
  const out = {};
  for (const a of atts.filter(live)) {
    const u = new Set();
    if (warranty.some((w) => live(w) && w.attachment_id === a.id)) u.add("warranty");
    const docs = scheduleDocs.filter((d) => live(d) && d.attachment_id === a.id);
    if (docs.length) u.add("schedule");
    const guideOnly = docs.length && docs.every((d) => NOT_MANUAL_DOC.has(d.doc_type));
    const bookletOnly = u.has("warranty") && !docs.length;
    if (a.category === "manual" && a.content_type === "application/pdf" && !guideOnly && !bookletOnly &&
        !(NOT_MANUAL_CAPTION.test(a.caption || "") && !docs.some((d) => d.doc_type === "owners_manual"))) u.add("manual");
    out[a.id] = u;
  }
  return out;
}

/**
 * What is imported for the vehicle.
 * items: the schedule's lines; returns {manual: the newest manual attachment or null, schedule, warranty, gone: {schedule, warranty}}.
 */
export function imported(atts, scheduleDocs, items, warranty) {
  const u = uses(atts, scheduleDocs, warranty);
  const withFile = (id) => atts.some((a) => live(a) && a.id === id && a.has_file);
  const manual = atts.filter((a) => live(a) && a.has_file && u[a.id]?.has("manual"))
    .sort((a, b) => String(b.created_at).localeCompare(String(a.created_at)))[0] || null;
  const docs = scheduleDocs.filter((d) => live(d) && d.in_use && items.some((i) => live(i) && i.doc_id === d.id && i.review === "accepted"));
  const cover = warranty.filter(live);
  return {
    manual,
    schedule: docs.length > 0,
    warranty: cover.length > 0,
    gone: {
      schedule: docs.length > 0 && docs.every((d) => d.attachment_id && !withFile(d.attachment_id)),
      warranty: cover.length > 0 && cover.every((w) => w.attachment_id && !withFile(w.attachment_id)),
    },
  };
}

/**
 * A file's name in lists: its caption without the link, named for what it was added as.  Files saved before 2.5.3
 * were all called "Owner's manual (from …)" even when added as the Service Schedule or the Warranty, and
 * "Maintenance document" is the old name of a schedule: both are shown as what the file is used for.
 * u: the file's uses (from uses()).
 */
export function docName(a, u) {
  const cap = (a.caption || "").trim();
  const link = LINK_AT_END.exec(cap)?.[0];
  let t = (link ? cap.slice(0, -link.length) : cap).trim();
  const as = u && !u.has("manual") ? (u.has("schedule") ? "Service schedule" : u.has("warranty") ? "Warranty booklet" : null) : null;
  if (as && /^Owner's manual\b/.test(t)) t = as + t.slice("Owner's manual".length);
  t = t.replace(/^Maintenance document\b/, "Service schedule");
  return t || a.original_name || "File";
}

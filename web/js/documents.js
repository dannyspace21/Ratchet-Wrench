// documents.js — which saved files are the vehicle's Owner's Manual, Service Schedule and Warranty
// (issues #116, #117), and whether each is imported.  The same rules on Android (domain/Documents.kt).
//
//   * a file is used for the Warranty when a saved coverage came from it, and for the Service Schedule
//     when a schedule document was read from it;
//   * a PDF is the Owner's Manual unless it is only a warranty booklet or a separate maintenance guide;
//   * deleting a file never deletes what was saved from it: the schedule and warranty stay, and say
//     that their document was deleted ("gone").

const NOT_MANUAL_DOC = new Set(["maintenance_guide", "service_book", "supplement"]);
const NOT_MANUAL_CAPTION = new Set(["Warranty booklet", "Maintenance document"]);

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
        !(NOT_MANUAL_CAPTION.has(a.caption) && !docs.some((d) => d.doc_type === "owners_manual"))) u.add("manual");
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

// manual-viewer.js — an imported Owner's Manual shown as its pages (issue #116).
//
// The manual's contents (its chapters) on the left; on the toolbar line the page controls, a search,
// zoom and "Open PDF in a new tab".  Pages are drawn by pdf.js (Mozilla, Apache-2.0), kept in
// web/vendor/pdfjs-<version>/ and loaded only when a manual is opened.  It runs without eval and
// draws to a canvas, inside the app's Content-Security-Policy.

import { h, icon, mount } from "../ui.js";
import { wrenchLoader } from "../wrench-loader.js";

const BASE = new URL("../../vendor/pdfjs-6.5.438/", import.meta.url);
let lib = null;

async function pdfjs() {
  if (!lib) {
    lib = await import(new URL("pdf.min.js", BASE).href);
    lib.GlobalWorkerOptions.workerSrc = new URL("pdf.worker.min.js", BASE).href;
  }
  return lib;
}

const ZOOMS = [0.5, 0.75, 1, 1.25, 1.5, 2, 3];

export function manualViewer(body, att) {
  const fileUrl = `/api/attachments/${att.id}/file`;
  const toc = h("nav", { class: "toc", "aria-label": "Contents" });
  const canvas = h("canvas", { class: "pdf-page", "aria-label": "Manual page" });
  const pagewrap = h("div", { class: "pagewrap", tabindex: "0" });
  const pageIn = h("input", { class: "input page-in", type: "number", min: "1", value: "1", "aria-label": "Page" });
  const of = h("span", { class: "muted small" }, "of …");
  const prev = h("button", { class: "btn small", type: "button", "aria-label": "Previous page" }, icon("u-chevron_left"));
  const next = h("button", { class: "btn small", type: "button", "aria-label": "Next page" }, icon("u-chevron_right"));
  const search = h("input", { class: "input search-in", type: "search", placeholder: "Search the manual", "aria-label": "Search the manual" });
  const found = h("span", { class: "muted small found", "aria-live": "polite" });
  const zoomOut = h("button", { class: "btn small", type: "button", "aria-label": "Zoom out" }, "−");
  const zoomIn = h("button", { class: "btn small", type: "button", "aria-label": "Zoom in" }, "+");
  const zoomText = h("span", { class: "muted small zoom" }, "100%");
  const open = h("a", { class: "btn small", href: fileUrl, target: "_blank", rel: "noopener" }, icon("u-external"), "Open PDF in a new tab");
  const tool = h("div", { class: "vtool" }, prev, h("span", { class: "small" }, "Page"), pageIn, of, next, search, found, zoomOut, zoomText, zoomIn,
    h("span", { class: "sp" }), open);
  const loader = wrenchLoader("Opening the manual");
  loader.classList.add("small");
  const status = h("p", { class: "muted small center" }, "Opening the manual…");
  mount(pagewrap, h("div", { class: "pdf-loading" }, loader, status));
  mount(body, h("section", { class: "card viewer" }, toc, h("div", { class: "vmain" }, tool, pagewrap)));

  const key = `rw-manual-page-${att.id}`;
  let doc = null, page = 1, zoom = 1, task = null, chapters = [], hits = [], hitAt = 0, query = "";
  const texts = [];

  const go = (n) => { if (!doc) return; page = Math.max(1, Math.min(doc.numPages, n)); draw(); };
  prev.addEventListener("click", () => go(page - 1));
  next.addEventListener("click", () => go(page + 1));
  pageIn.addEventListener("change", () => go(parseInt(pageIn.value, 10) || 1));
  zoomOut.addEventListener("click", () => { zoom = ZOOMS[Math.max(0, ZOOMS.indexOf(zoom) - 1)]; draw(); });
  zoomIn.addEventListener("click", () => { zoom = ZOOMS[Math.min(ZOOMS.length - 1, ZOOMS.indexOf(zoom) + 1)]; draw(); });
  pagewrap.addEventListener("keydown", (e) => {
    if (e.key === "ArrowLeft" || e.key === "PageUp") { e.preventDefault(); go(page - 1); }
    if (e.key === "ArrowRight" || e.key === "PageDown") { e.preventDefault(); go(page + 1); }
  });
  search.addEventListener("keydown", (e) => { if (e.key === "Enter") { e.preventDefault(); find(); } });
  search.addEventListener("input", () => { if (!search.value.trim()) { hits = []; query = ""; found.textContent = ""; } });

  async function draw() {
    pageIn.value = String(page);
    prev.disabled = page <= 1;
    next.disabled = page >= doc.numPages;
    zoomText.textContent = `${Math.round(zoom * 100)}%`;
    localStorage.setItem(key, String(page));
    for (const a of toc.querySelectorAll("a")) a.classList.remove("on");
    const current = [...chapters].reverse().find((c) => c.page <= page);
    if (current) current.el.classList.add("on");
    try {
      const p = await doc.getPage(page);
      const base = p.getViewport({ scale: 1 });
      const fit = Math.max(200, Math.min(pagewrap.clientWidth - 36, 900));
      const vp = p.getViewport({ scale: (fit / base.width) * zoom });
      const ratio = window.devicePixelRatio || 1;
      canvas.width = Math.floor(vp.width * ratio);
      canvas.height = Math.floor(vp.height * ratio);
      canvas.style.width = `${Math.floor(vp.width)}px`;
      canvas.style.height = `${Math.floor(vp.height)}px`;
      if (task) task.cancel();
      task = p.render({ canvas, canvasContext: canvas.getContext("2d"), viewport: vp, transform: ratio !== 1 ? [ratio, 0, 0, ratio, 0, 0] : null });
      await task.promise;
      if (canvas.parentNode !== pagewrap) mount(pagewrap, canvas);
    } catch (e) {
      if (e?.name !== "RenderingCancelledException") failed();
    }
  }

  function failed() {
    mount(pagewrap, h("div", { class: "notice" }, icon("u-warning"),
      h("p", {}, "This page couldn't be shown here. ", h("a", { href: fileUrl, target: "_blank", rel: "noopener" }, "Open the PDF in a new tab"), " instead.")));
  }

  async function pageOf(dest) {
    try {
      const d = typeof dest === "string" ? await doc.getDestination(dest) : dest;
      if (!Array.isArray(d) || !d.length) return null;
      return typeof d[0] === "number" ? d[0] + 1 : (await doc.getPageIndex(d[0])) + 1;
    } catch { return null; }
  }

  async function contents() {
    let outline = null;
    try { outline = await doc.getOutline(); } catch { outline = null; }
    // Two levels, like the phone (PdfOutline.kt): the chapters and the sections in them.  A manual that puts everything
    // under one bookmark with its own name (Lexus/Toyota) shows what is under it instead (2.5.3).
    let top = outline || [];
    if (top.length === 1 && top[0].items?.length) top = top[0].items;
    const items = [];
    for (const o of top) {
      const p = await pageOf(o.dest);
      if (p) items.push({ title: o.title, page: p, level: 0 });
      for (const k of o.items || []) {
        const kp = await pageOf(k.dest);
        if (kp) items.push({ title: k.title, page: kp, level: 1 });
      }
    }
    if (!items.length) { mount(toc, h("p", { class: "muted small" }, "This PDF has no contents list. Use the page controls or search.")); return; }
    chapters = items.map((c) => ({ ...c, el: h("a", { href: "#", class: c.level ? "sub" : "", onclick: (e) => { e.preventDefault(); go(c.page); } }, h("span", { class: "t" }, c.title), h("span", { class: "p" }, c.page)) }));
    mount(toc, chapters.map((c) => c.el));
    draw();
  }

  async function textOf(n) {
    if (texts[n] == null) {
      try {
        const t = await (await doc.getPage(n)).getTextContent();
        texts[n] = t.items.map((i) => i.str || "").join(" ").toLowerCase();
      } catch { texts[n] = ""; }
    }
    return texts[n];
  }

  // Enter: the next page with the words; Enter again: the one after.
  async function find() {
    const q = search.value.trim().toLowerCase();
    if (!q || !doc) return;
    if (q !== query) {
      query = q;
      hits = [];
      for (let n = 1; n <= doc.numPages; n++) {
        if (n % 20 === 0) found.textContent = `Searching… page ${n} of ${doc.numPages}`;
        if ((await textOf(n)).includes(q)) hits.push(n);
        if (query !== q) return;   // a new search started
      }
      if (!hits.length) { found.textContent = "Not found"; return; }
      hitAt = Math.max(0, hits.findIndex((n) => n >= page));   // the first from the page you're on
    } else if (hits.length) hitAt = (hitAt + 1) % hits.length;
    if (!hits.length) { found.textContent = "Not found"; return; }
    found.textContent = `${hitAt + 1} of ${hits.length} pages`;
    go(hits[hitAt]);
  }

  (async () => {
    try {
      const pdf = await pdfjs();
      // isEvalSupported: false: the reader never builds code from a PDF (the page's security policy forbids it anyway).
      const loading = pdf.getDocument({ url: fileUrl, withCredentials: true, isEvalSupported: false, standardFontDataUrl: new URL("standard_fonts/", BASE).href,
        wasmUrl: new URL("wasm/", BASE).href });
      loading.onProgress = ({ loaded, total }) => {
        if (total) status.textContent = `Opening the manual… ${Math.round((loaded / total) * 100)}%`;
      };
      doc = await loading.promise;
      of.textContent = `of ${doc.numPages}`;
      pageIn.max = String(doc.numPages);
      page = Math.min(doc.numPages, parseInt(localStorage.getItem(key) || "1", 10) || 1);
      await draw();
      contents();
    } catch {
      mount(toc);
      failed();
    }
  })();
}

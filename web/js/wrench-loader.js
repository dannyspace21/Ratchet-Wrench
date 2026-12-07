// wrench-loader.js — the "working" animation (issue #86): the app's wrench icon tightening a bolt.
// Same drawing as brand/wrench-loader.svg and android ui/WrenchLoader.kt (timing in app.css).  Show it
// only while the work runs and remove it when the work ends.  Less motion asked for = a still picture.
import { h } from "./ui.js";

const NS = "http://www.w3.org/2000/svg";
const WRENCH = "M20.5 7a5 5 0 0 1-6.6 4.7l-7.3 7.3a2.1 2.1 0 0 1-3-3l7.3-7.3A5 5 0 0 1 17 2.5l-3 3 .5 3.5 3.5.5z";

function el(tag, attrs, ...kids) {
  const e = document.createElementNS(NS, tag);
  for (const [k, v] of Object.entries(attrs)) e.setAttribute(k, v);
  e.append(...kids);
  return e;
}

export function wrenchLoader(label = "Working") {
  const svg = el("svg", { viewBox: "0 0 200 200", "aria-hidden": "true" },
    el("circle", { class: "rw-washer", cx: "130", cy: "90", r: "27" }),
    el("polygon", { class: "rw-bt", points: "145.0,94.0 134.0,105.0 119.0,101.0 115.0,86.0 126.0,75.0 141.0,79.0" }),
    el("g", { class: "rw-wl" }, el("g", { class: "rw-wt" }, el("g", { transform: "translate(15.9 39.6) scale(7)" },
      el("path", { class: "rw-wrench", d: WRENCH })))));
  return h("div", { class: "wrench-loader", role: "img", "aria-label": label }, svg);
}

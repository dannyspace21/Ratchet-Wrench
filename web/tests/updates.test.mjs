// Settings → Updates: the text and state shown for each answer of the updater (D152).
import test from "node:test";
import assert from "node:assert/strict";
import { updateStep } from "../js/updates.js";

test("no answer while the server restarts keeps the wrench turning", () => {
  assert.deepEqual(updateStep(null, "2.5.4"), { busy: true, text: "Restarting Ratchet Wrench with the new version…" });
});

test("each working step is busy and shows the updater's words", () => {
  for (const state of ["checking", "downloading", "installing", "restarting"]) {
    const s = updateStep({ state, message: `step ${state}`, version: "2.5.4" }, "2.5.4");
    assert.equal(s.busy, true);
    assert.equal(s.text, `step ${state}`);
  }
});

test("done reloads on the new version", () => {
  const s = updateStep({ state: "done", version: "2.5.5", new_version: "2.5.5" }, "2.5.4");
  assert.equal(s.done, true);
  assert.equal(s.busy, false);
  assert.equal(s.text, "Updated to version 2.5.5. Reloading…");
});

test("the new version answering counts as done even before the updater says so", () => {
  const s = updateStep({ state: "restarting", version: "2.5.5", new_version: "2.5.5" }, "2.5.4");
  assert.equal(s.done, true);
});

test("up to date and errors stop the wrench", () => {
  assert.deepEqual(updateStep({ state: "up_to_date", message: "You have the latest version (2.5.4).", version: "2.5.4" }, "2.5.4"),
    { busy: false, text: "You have the latest version (2.5.4)." });
  const e = updateStep({ state: "error", message: "Couldn't download the new version.", version: "2.5.4" }, "2.5.4");
  assert.equal(e.busy, false);
  assert.equal(e.error, true);
  assert.equal(e.text, "Couldn't download the new version.");
});

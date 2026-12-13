// The name Documents shows for a saved file (catalog/doc_name_tests.json; the phone runs the same cases).
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { docName, uses } from "../js/documents.js";

const { cases } = JSON.parse(readFileSync(new URL("../../catalog/doc_name_tests.json", import.meta.url), "utf8"));

for (const c of cases) {
  test(c.name, () => {
    assert.equal(docName({ caption: c.caption, original_name: c.original }, new Set(c.uses)), c.want);
  });
}

test("a schedule or warranty from a link is not taken for the owner's manual", () => {
  const sched = { id: "s", category: "manual", content_type: "application/pdf", caption: "Service schedule (from h.com) https://h.com/s.pdf" };
  const war = { id: "w", category: "manual", content_type: "application/pdf", caption: "Warranty booklet (from h.com) https://h.com/w.pdf" };
  const u = uses([sched, war], [], []);
  assert.deepEqual([...u.s], []);
  assert.deepEqual([...u.w], []);
});

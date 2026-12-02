// Typing rules for dates and mileage (web/js/inputs.js); the phone runs the same table (InputFormatTest.kt).
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { formatDateDigits, dateCaret, validDate, groupThousands } from "../js/inputs.js";

const t = JSON.parse(readFileSync(new URL("../../catalog/input_format_tests.json", import.meta.url), "utf8"));
for (const c of t.date_typing) test(`typing a date: ${JSON.stringify(c.raw)} after ${JSON.stringify(c.previous)}`, () => assert.equal(formatDateDigits(c.raw, c.previous), c.out));
for (const c of t.valid_dates) test(`is ${JSON.stringify(c.text)} a date?`, () => assert.equal(validDate(c.text), c.valid));
for (const c of t.thousands) test(`mileage ${JSON.stringify(c.text)}`, () => assert.equal(groupThousands(c.text), c.out));
for (const c of t.date_caret) test(`the cursor after typing ${JSON.stringify(c.raw)} (cursor at ${c.caret})`, () => {
  const out = formatDateDigits(c.raw, c.previous);
  assert.equal(out, c.out); assert.equal(dateCaret(c.raw, c.caret, out), c.caret_out);
});

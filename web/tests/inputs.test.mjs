// Typing rules for dates and mileage (web/js/inputs.js); the phone runs the same table (InputFormatTest.kt).
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { formatDateDigits, dateCaret, validDate, groupThousands, earliestDate, dateProblem, moneyDigits, groupMoney, moneyFinal } from "../js/inputs.js";

const t = JSON.parse(readFileSync(new URL("../../catalog/input_format_tests.json", import.meta.url), "utf8"));
for (const c of t.date_typing) test(`typing a date: ${JSON.stringify(c.raw)} after ${JSON.stringify(c.previous)}`, () => assert.equal(formatDateDigits(c.raw, c.previous), c.out));
for (const c of t.valid_dates) test(`is ${JSON.stringify(c.text)} a date?`, () => assert.equal(validDate(c.text), c.valid));
for (const c of t.earliest_dates) test(`earliest date for a ${c.year} model`, () => assert.equal(earliestDate(c.year), c.earliest));
for (const c of t.date_problems) test(`what is wrong with ${JSON.stringify(c.text)} (min ${c.min}, max ${c.max})?`, () => assert.equal(dateProblem(c.text, { min: c.min, max: c.max }), c.problem));
for (const c of t.thousands) test(`mileage ${JSON.stringify(c.text)}`, () => assert.equal(groupThousands(c.text), c.out));
for (const c of t.money_typing) test(`money typed ${JSON.stringify(c.text)}`, () => { assert.equal(moneyDigits(c.text), c.out); assert.equal(groupMoney(c.text), c.shown); });
for (const c of t.money_final) test(`money box left as ${JSON.stringify(c.text)}`, () => assert.equal(moneyFinal(c.text), c.out));
for (const c of t.date_caret) test(`the cursor after typing ${JSON.stringify(c.raw)} (cursor at ${c.caret})`, () => {
  const out = formatDateDigits(c.raw, c.previous);
  assert.equal(out, c.out); assert.equal(dateCaret(c.raw, c.caret, out), c.caret_out);
});

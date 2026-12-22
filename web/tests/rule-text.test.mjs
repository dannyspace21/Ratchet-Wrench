// How a schedule line listed at set mileages reads (catalog/rule_text_tests.json; the phone runs the same cases).
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { pointsText } from "../js/schedule.js";

const { cases } = JSON.parse(readFileSync(new URL("../../catalog/rule_text_tests.json", import.meta.url), "utf8"));
for (const c of cases) test(c.name, () => assert.deepEqual(pointsText(c.d, c.m, "mi", c.em), { first: c.first, then: c.then }));

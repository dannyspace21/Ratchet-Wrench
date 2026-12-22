// Settings → Backup and restore: the words shown for a backup (D177).
import test from "node:test";
import assert from "node:assert/strict";
import { sizeText, summaryLines, filesLine, madeOn, hasData, nowLine } from "../js/backup.js";

test("sizes read like the phone's", () => {
  assert.equal(sizeText(0), "0 B");
  assert.equal(sizeText(2048), "2 KB");
  assert.equal(sizeText(5 * 1024 * 1024), "5.0 MB");
  assert.equal(sizeText(1.5 * 1024 ** 3), "1.5 GB");
  assert.equal(sizeText(250 * 1024 ** 2), "250 MB");
});

test("summary rows, with Accounts only when there is more than one", () => {
  const one = summaryLines({ users: 1, vehicles: 2, records: 1234, photos: 0, documents: 3, reminders: 9 });
  assert.deepEqual(one[0], ["Vehicles", "2"]);
  assert.deepEqual(one[1], ["Service records", "1,234"]);
  assert.equal(one.length, 5);
  assert.deepEqual(summaryLines({ users: 3 })[0], ["Accounts", "3"]);
});

test("files line and date", () => {
  assert.match(filesLine({ files: 1, bytes: 10 }), /^1 file, 10 B, plus/);
  assert.equal(madeOn("2026-12-21T18:00:00+00:00"), "Dec 21, 2026");
  assert.equal(madeOn(""), "");
  assert.equal(madeOn("nonsense"), "");
});

test("an empty server has nothing to replace", () => {
  assert.equal(hasData({ vehicles: 0, records: 0, files: 0 }), false);
  assert.equal(hasData({ vehicles: 1 }), true);
  assert.equal(hasData(null), false);
});

test("what is on the server now reads as a sentence", () => {
  assert.equal(nowLine({ vehicles: 1, records: 64, bytes: 2048 }), "On this server now: 1 vehicle, 64 service records and 2 KB of photos and documents.");
  assert.equal(nowLine({ vehicles: 2, records: 1, bytes: 0 }), "On this server now: 2 vehicles, 1 service record and 0 B of photos and documents.");
});

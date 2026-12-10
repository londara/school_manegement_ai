// req: S7-T13 — the synthetic known-answer oracle: half-up rounding, ties, mention edges, and the committed sheets
// in src/backend/src/test/resources/known-answer-sheets are exactly what the oracle writes (no hand edits).
import assert from "node:assert/strict";
import { mkdtempSync, readdirSync, readFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { test } from "node:test";
import { CASES, expected, figures, mention, ranks, round2, write } from "./known-answers.mjs";

const COMMITTED = new URL("../../backend/src/test/resources/known-answer-sheets/", import.meta.url);

test("rounds half up at the 3rd decimal, once", () => {
  assert.equal(round2(57n, 8n), "7.13"); // 7.125
  assert.equal(round2(7124n, 1000n), "7.12");
  assert.equal(round2(400n, 9n), "44.44");
  assert.equal(round2(2n, 3n), "0.67");
  assert.equal(round2(0n, 1n), "0.00");
});

test("absent counts as 0 or is left out; uncounted subjects never count", () => {
  const subjects = [
    { code: "A1", max: "10", coefficient: 2, counted: true },
    { code: "B1", max: "10", coefficient: 1, counted: true },
    { code: "PE", max: "10", coefficient: 1, counted: false },
  ];
  assert.deepEqual(figures(subjects, { A1: "8", B1: "A", PE: "1" }, true),
    { total: "16.00", average: "5.33", percent: "53.33" });
  assert.deepEqual(figures(subjects, { A1: "8", B1: "A", PE: "1" }, false),
    { total: "16.00", average: "8.00", percent: "80.00" });
});

test("ties: skip 1, 2, 2, 4 and dense 1, 2, 2, 3", () => {
  const rows = ["9.00", "8.00", "8.00", "7.00"].map((average) => ({ average }));
  assert.deepEqual(ranks(rows, "SKIP"), [1, 2, 2, 4]);
  assert.deepEqual(ranks(rows, "DENSE"), [1, 2, 2, 3]);
});

test("mention edges: 49.99 is the lower band, 50.00 the next", () => {
  const bands = [{ min: "0", name: "low" }, { min: "50", name: "mid" }, { min: "90", name: "top" }];
  assert.equal(mention("49.99", bands), "low");
  assert.equal(mention("50.00", bands), "mid");
  assert.equal(mention("100.00", bands), "top");
});

test("every case has the worked rows its comments promise", () => {
  const primary = expected(CASES[0]);
  assert.deepEqual(primary.find((r) => r.student === "S02"),
    { ...primary.find((r) => r.student === "S02"), total: "42.75", average: "7.13", percent: "71.25", rank: 4 });
  assert.equal(primary.find((r) => r.student === "S04").percent, "50.00");
  assert.equal(expected(CASES[1]).filter((r) => r.average === "40.00").length, 4);
});

test("the committed sheets are exactly what the oracle writes", () => {
  const dir = mkdtempSync(join(tmpdir(), "known-answers-"));
  for (const c of CASES) write(dir, c);
  const cases = readdirSync(dir).sort();
  assert.deepEqual(cases, readdirSync(COMMITTED, { withFileTypes: true })
    .filter((e) => e.isDirectory()).map((e) => e.name).sort());
  const text = (p) => readFileSync(p, "utf8").replace(/\r\n/g, "\n");
  for (const name of cases) {
    for (const file of readdirSync(join(dir, name))) {
      assert.equal(text(new URL(`${name}/${file}`, COMMITTED)), text(join(dir, name, file)), `${name}/${file}`);
    }
  }
});

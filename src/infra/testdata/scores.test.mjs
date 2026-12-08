// req: S4-T02c — synthetic scores: two tests of semester 1, every subject of the class's curriculum, about 5 %
// absent, never changes a real curriculum, never locks, safe to load twice.
import assert from "node:assert/strict";
import { test } from "node:test";
import { ABSENT, maxScore, scoresSql, SUBJECTS, tests } from "./scores.mjs";
import { buildSql, plan } from "./lib.mjs";

const HASH = "$argon2id$v=19$m=19456,t=2,p=1$c2FsdHNhbHRzYWx0$aGFzaGhhc2hoYXNoaGFzaA";

test("nothing unless asked; the flag is checked", () => {
  assert.deepEqual([...scoresSql("2026-2027", false)], []);
  assert.throws(() => plan({ schools: 1, teachers: 1, seed: 1, students: 5, scores: "yes" }));
  assert.throws(() => [...scoresSql("2026", true)]);
});

test("semesters and the two tests follow the year's dates", () => {
  const t = tests("2026-2027");
  assert.deepEqual(t.semesters, [
    { number: 1, start: "2026-11-01", end: "2027-03-31" },
    { number: 2, start: "2027-04-01", end: "2027-08-31" },
  ]);
  assert.deepEqual(t.periods.map((p) => [p.type, p.month, p.day]),
    [["MONTHLY_TEST", 12, "2026-12-20"], ["SEMESTER_EXAM", null, "2027-03-20"]]);
  // both tests fall inside semester 1
  for (const p of t.periods) assert.ok(p.day >= t.semesters[0].start && p.day <= t.semesters[0].end);
});

test("subjects: coefficients, one not counted, max 10 in primary and 50 in secondary", () => {
  assert.equal(SUBJECTS.length, 6);
  assert.ok(SUBJECTS.every((s) => s.code.startsWith("SYN-")));
  assert.deepEqual(SUBJECTS.filter((s) => !s.counted).map((s) => s.code), ["SYN-PE"]);
  assert.deepEqual(SUBJECTS.filter((s) => s.coef === 2).map((s) => s.code), ["SYN-KHM", "SYN-MATH"]);
  assert.equal(maxScore(6), 10);
  assert.equal(maxScore(7), 50);
});

test("set-up statements are safe to run twice and never replace a real curriculum", () => {
  const [subjects, semesters, periods, curriculum] = [...scoresSql("2026-2027", true)];
  assert.match(subjects, /^-- Scores \(S4-T02c\)/);
  assert.match(subjects, /on conflict \(code\) do nothing;$/);
  assert.match(semesters, /on conflict \(academic_year_id, number\) do nothing;$/);
  assert.match(periods, /'MONTHLY_TEST', 12, /);
  assert.match(periods, /'SEMESTER_EXAM', null::smallint, /);
  assert.match(periods, /on conflict do nothing;$/);
  assert.match(curriculum, /emis_code like 'SYN-%'/);
  assert.match(curriculum, /where not exists \(select 1 from curriculum_subjects cs/);
  assert.match(curriculum, /cs\.track_id is not distinct from g\.track_id/);
  assert.match(curriculum, /case when g\.grade_id <= 6 then 10 else 50 end/);
});

test("one statement per test and grade: sheets, then their scores", () => {
  const parts = [...scoresSql("2026-2027", true)].slice(4);
  assert.equal(parts.length, 2 * 12);
  parts.forEach((p, i) => {
    assert.match(p, new RegExp(`where c\\.grade_id = ${(i % 12) + 1} and`));
    assert.match(p, /^with sh as \(\ninsert into score_sheets/);
    assert.match(p, /returning id, academic_year_id, class_id, school_id, assessment_period_id, subject_id\)\ninsert into scores/);
    assert.match(p, /\nfrom sh\n/);                                   // only the sheets just inserted, no search
    assert.match(p, /y\.name = '2026-2027'/);
    assert.match(p, /emis_code like 'SYN-%'/);
    assert.match(p, /cs\.track_id is not distinct from c\.track_id/); // the class's own curriculum
    assert.match(p, /on conflict do nothing;$/);
    assert.equal(p.includes("assessment_period_locks"), false);     // never locks
  });
  assert.match(parts[0], /p\.period_type = 'MONTHLY_TEST' and p\.period_month = 12/);
  assert.match(parts[0], /date '2026-12-20'/);
  assert.match(parts[12], /p\.period_type = 'SEMESTER_EXAM' and p\.period_month is null/);
  assert.match(parts[12], /date '2027-03-20'/);
});

test("about 5 % absent; scores in quarter points, from 30 % to at most the max", () => {
  assert.equal(ABSENT, 50);
  const p = [...scoresSql("2026-2027", true)][4];
  assert.match(p, /case when h\.r < 50 then null\n\s+else round\(cs\.max_score \* \(300 \+ h\.q \* 0\.7\) \/ 1000 \* 4\) \/ 4 end,\n\s+h\.r < 50/);
  assert.match(p, /\+ 1000\) % 1000 as r/);                           // never negative, no abs() overflow
  assert.match(p, /e\.enrolled_on <= date '2026-12-20'/);             // only students in the class on test day
  assert.match(p, /e\.left_on >= date '2026-12-20'/);
  // the same formula in JavaScript: q = 0 gives 30 %, q = 999 never goes above the max
  const score = (max, q) => Math.round(max * (300 + q * 0.7) / 1000 * 4) / 4;
  for (const max of [10, 50]) {
    assert.equal(score(max, 0), max * 0.3);
    assert.ok(score(max, 999) <= max);
    for (let q = 0; q < 1000; q++) assert.equal(score(max, q) * 4 % 1, 0);
  }
});

test("the generator adds scores after attendance, inside the transaction", () => {
  const sql = buildSql(plan({ schools: 2, teachers: 2, seed: 3, students: 10, attendanceWeeks: 1, scores: true,
    year: "2026-2027" }), { passwordHash: HASH });
  const scores = sql.indexOf("-- Scores (S4-T02c)");
  assert.ok(scores > sql.indexOf("-- Attendance history"));
  assert.ok(scores < sql.lastIndexOf("commit;"));
  assert.equal(buildSql(plan({ schools: 2, teachers: 2, seed: 3, students: 10 }), { passwordHash: HASH })
    .includes("insert into scores"), false);
});

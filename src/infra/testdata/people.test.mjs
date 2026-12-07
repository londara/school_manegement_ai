// req: S2-T14 — synthetic classes, staff, students, guardians and enrollments follow the database rules.
import assert from "node:assert/strict";
import { test } from "node:test";
import { buildSql, plan, sqlParts } from "./lib.mjs";
import { schoolPeople, yearDates } from "./people.mjs";

const HASH = "$argon2id$v=19$m=19456,t=2,p=1$c2FsdHNhbHRzYWx0$aGFzaGhhc2hoYXNoaGFzaA";
const CODE_RULE = /^[0-9A-Za-z-]{4,30}$/;   // student_code_pattern setting (V62)

function people(i = 3, opt = {}) {
  const data = plan({ schools: 6, teachers: 4, seed: 9, students: 40, ...opt });
  const users = new Map(data.users.map((u) => [u.username, u]));
  return { data, p: schoolPeople(data.schools[i - 1], i, users, data.people) };
}

test("no people unless asked; students imply at least one class per grade", () => {
  assert.equal(plan({ schools: 2, teachers: 1, seed: 1 }).people, null);
  assert.equal(plan({ schools: 2, teachers: 1, seed: 1, students: 5 }).people.classesPerGrade, 1);
  assert.equal(plan({ schools: 2, teachers: 1, seed: 1, classesPerGrade: 2 }).people.students, 0);
  assert.throws(() => plan({ schools: 1, teachers: 1, seed: 1, students: 5000 }));
  assert.throws(() => plan({ schools: 1, teachers: 1, seed: 1, classesPerGrade: 11 }));
  assert.throws(() => yearDates("2025-2027"));
  assert.deepEqual(yearDates("2025-2026"), { start: "2025-11-01", end: "2026-08-31", first: 2025 });
});

test("classes follow the grades the school teaches and the track rule", () => {
  // school 3 is a high school (levels 2 and 3): grades 7–12
  const { p } = people(3, { classesPerGrade: 2 });
  assert.deepEqual([...new Set(p.classes.map((c) => c.grade))], [7, 8, 9, 10, 11, 12]);
  assert.equal(p.classes.length, 12);
  for (const c of p.classes) {
    assert.equal(c.track === null, c.grade < 10);            // EXT-003
    assert.match(c.homeroom, /^SYN-000003-T\d{3}$/);
  }
  assert.equal(new Set(p.classes.map((c) => c.name)).size, p.classes.length);
});

test("students are valid, spread over classes, and siblings share a guardian", () => {
  const { p } = people(1);   // primary school: grades 1–6
  assert.equal(p.students.length, 40);
  assert.equal(new Set(p.students.map((s) => s.code)).size, 40);
  for (const s of p.students) {
    assert.match(s.code, CODE_RULE);
    assert.ok(!s.code.startsWith("TMP-"));
    assert.match(s.name, /^[ក-៿]+ [ក-៿]+$/);
    assert.ok(["M", "F"].includes(s.gender));
    assert.match(s.dob, /^\d{4}-\d{2}-\d{2}$/);
    const cls = p.classes.find((c) => c.name === s.className);
    assert.equal(Number(s.dob.slice(0, 4)), 2025 - (cls.grade + 6));   // age fits the grade
  }
  assert.equal(p.guardians.length, 30);                    // every 4th student is a sibling
  for (const g of p.guardians) assert.match(g.phone, /^000 \d{6}$/);
  assert.ok(p.staff.every((s) => /^SYN-\d{6}-(D|A|T\d{3})$/.test(s.code)));
  assert.equal(p.staff.find((s) => s.position === "DIRECTOR").username, "syn.s00001.director");
});

test("same seed, same people", () => {
  assert.deepEqual(people(2).p, people(2).p);
});

test("SQL adds the year, people and enrollments inside the transaction, safe to re-run", () => {
  const sql = buildSql(plan({ schools: 3, teachers: 2, seed: 4, students: 10 }), { passwordHash: HASH });
  const begin = sql.indexOf("begin;");
  const commit = sql.lastIndexOf("commit;");
  for (const table of ["academic_years", "staff", "school_staff", "classes", "guardians", "students",
    "student_guardians", "enrollments"]) {
    const at = sql.indexOf(`insert into ${table} `);
    assert.ok(at > begin && at < commit, `${table} inside the transaction`);
  }
  assert.match(sql, /where name = '2025-2026' and not exists \(select 1 from academic_years where is_current\)/);
  assert.equal((sql.match(/on conflict/g) ?? []).length + (sql.match(/where not exists/g) ?? []).length >= 12, true);
  assert.match(sql, /null::int/);      // classes below grade 10 have no track
});

test("10,000 schools stream without building one huge string", () => {
  const data = plan({ schools: 10_000, teachers: 2, seed: 5, students: 1 });
  let parts = 0;
  let largest = 0;
  for (const part of sqlParts(data, { passwordHash: HASH })) {
    parts++;
    largest = Math.max(largest, part.length);
  }
  assert.ok(parts > 3000);
  assert.ok(largest < 2_000_000, `largest statement ${largest} chars`);
});

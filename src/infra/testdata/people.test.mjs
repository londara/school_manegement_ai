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

// req: S5-T02 — synthetic parent logins for the parent screens and the "results day" load test
test("parent logins only with --parents: one per guardian, role PARENT, linked, safe to re-run", () => {
  assert.equal(people().p.guardians.some((g) => g.username), false);
  const { p } = people(3, { parents: true });
  assert.deepEqual(p.guardians.slice(0, 2).map((g) => g.username), ["syn.s00003.p0001", "syn.s00003.p0002"]);
  assert.equal(new Set(p.guardians.map((g) => g.username)).size, p.guardians.length);
  // siblings share a guardian, so some parents have two children (the parent screen's child switcher)
  const children = new Map();
  for (const s of p.students) children.set(s.guardian, (children.get(s.guardian) ?? 0) + 1);
  assert.ok([...children.values()].some((n) => n >= 2));

  const sql = buildSql(plan({ schools: 2, teachers: 1, seed: 4, students: 8, parents: true }), { passwordHash: HASH });
  assert.match(sql, /'syn\.s00001\.p0001', '\$argon2id\$/);
  assert.match(sql, /select u\.id, 8, 'SELF' from users u/);
  assert.match(sql, /update guardians g set user_id = u\.id/);
  assert.match(sql, /and g\.user_id is null;/);        // never re-links a guardian
  assert.ok(sql.indexOf("update guardians g") < sql.lastIndexOf("commit;"));
  assert.doesNotMatch(buildSql(plan({ schools: 1, teachers: 1, seed: 4, students: 4 }), { passwordHash: HASH }),
    /\.p0001/);
  assert.throws(() => plan({ schools: 1, teachers: 1, seed: 1, students: 4, parents: "yes" }));
});

// req: S6-T02 — every second synthetic parent linked to a mock Telegram chat; one announcement per school
test("telegram links only with --telegram: every second parent, unique fake chats, safe to re-run", () => {
  assert.equal(people(3, { parents: true }).p.guardians.some((g) => g.chat), false);
  const { p } = people(3, { parents: true, telegram: true });
  const linked = p.guardians.filter((g) => g.chat);
  assert.equal(linked.length, Math.ceil(p.guardians.length / 2));
  assert.equal(p.guardians[0].chat, 800_000_030_001);
  assert.equal(p.guardians[1].chat, null);
  assert.equal(new Set(linked.map((g) => g.chat)).size, linked.length);

  const sql = buildSql(plan({ schools: 2, teachers: 1, seed: 4, students: 8, parents: true, telegram: true }),
    { passwordHash: HASH });
  assert.match(sql, /update users u set telegram_chat_id = v\.chat/);
  assert.match(sql, /and u\.telegram_chat_id is null/);             // never re-links
  assert.match(sql, /\('syn\.s00001\.p0001', 800000010001\)/);
  assert.match(sql, /insert into announcements .*\n.*'PARENTS'/);
  assert.match(sql, /\('SYN-000001', 'syn\.s00001\.director'\)/);
  assert.match(sql, /where not exists \(select 1 from announcements a/);
  assert.throws(() => plan({ schools: 1, teachers: 1, seed: 1, students: 4, telegram: true }), /needs --parents/);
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

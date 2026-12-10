// req: S7-T12 — report summary rows for the dashboard load at 10,000 schools: only when asked, synthetic schools
// only, never over a real refresh, the year created when no students are generated.
import assert from "node:assert/strict";
import { test } from "node:test";
import { buildSql, plan } from "./lib.mjs";
import { summarySql } from "./summary.mjs";

const HASH = "$argon2id$v=19$m=19456,t=2,p=1$c2FsdHNhbHRzYWx0$aGFzaGhhc2hoYXNoaGFzaA";

test("nothing unless asked; the flag is checked", () => {
  assert.equal(plan({ schools: 1, teachers: 1, seed: 1 }).summary, null);
  assert.doesNotMatch(buildSql(plan({ schools: 1, teachers: 1, seed: 1 }), { passwordHash: HASH }), /report_school_grade_summary/);
  assert.throws(() => plan({ schools: 1, teachers: 1, seed: 1, summary: "yes" }));
});

test("synthetic schools only, the grades each teaches, never over rows a refresh wrote", () => {
  const sql = summarySql("2026-2027");
  assert.match(sql, /where s\.emis_code like 'SYN-%'/);
  assert.match(sql, /join grades g on g\.level_id = sl\.level_id/);
  assert.match(sql, /not exists \(select 1 from report_school_grade_summary r where r\.school_id = s\.id and r\.academic_year_id = y\.id\)/);
  assert.match(sql, /y\.name = '2026-2027'/);
  // female never above the total (table check): 48 % of students, half of each other measure
  assert.match(sql, /t\.n, t\.n \* 48 \/ 100, t\.n \/ 20, t\.n \/ 40/);
});

test("without students the year is created first; with students it is created once, before the people", () => {
  const alone = buildSql(plan({ schools: 2, teachers: 1, seed: 1, year: "2026-2027", summary: true }), { passwordHash: HASH });
  assert.ok(alone.indexOf("insert into academic_years") < alone.indexOf("insert into report_school_grade_summary"));
  assert.ok(alone.indexOf("insert into report_school_grade_summary") < alone.lastIndexOf("commit;"));
  const full = buildSql(plan({ schools: 2, teachers: 1, seed: 1, students: 5, year: "2026-2027", summary: true }), { passwordHash: HASH });
  assert.equal(full.split("insert into academic_years").length - 1, 1);
  assert.ok(full.indexOf("insert into enrollments") < full.indexOf("insert into report_school_grade_summary"));
});

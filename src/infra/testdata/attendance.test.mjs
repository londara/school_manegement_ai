// req: S3-T10 — synthetic attendance history: only weeks before today, only school days and synthetic schools,
// about 5 % marked, safe to load twice.
import assert from "node:assert/strict";
import { test } from "node:test";
import { attendanceSql, MARKS } from "./attendance.mjs";
import { buildSql, plan } from "./lib.mjs";

const HASH = "$argon2id$v=19$m=19456,t=2,p=1$c2FsdHNhbHRzYWx0$aGFzaGhhc2hoYXNoaGFzaA";

test("nothing unless asked; weeks are checked", () => {
  assert.deepEqual([...attendanceSql("2026-2027", 0)], []);
  assert.throws(() => [...attendanceSql("2026-2027", 53)]);
  assert.throws(() => [...attendanceSql("2026-2027", 1.5)]);
  assert.throws(() => plan({ schools: 1, teachers: 1, seed: 1, students: 5, attendanceWeeks: -1 }));
});

test("one statement per day back (sessions, then their records), never today", () => {
  const parts = [...attendanceSql("2026-2027", 2)];
  assert.equal(parts.length, 1 + 14);
  assert.match(parts[0], /^-- Attendance history/);
  const days = parts.slice(1).map((p) => /- (\d+)\)/.exec(p)?.[1]);
  assert.deepEqual([...new Set(days)].map(Number), Array.from({ length: 14 }, (_, i) => i + 1));
  for (const p of parts.slice(1)) {
    assert.match(p, /now\(\) at time zone 'Asia\/Phnom_Penh'/);   // Cambodia's today, worked out at load time
    assert.match(p, /y\.name = '2026-2027'/);
    assert.match(p, /emis_code like 'SYN-%'/);                    // synthetic schools only
    assert.match(p, /on conflict do nothing;$/);                    // loading twice is harmless
  }
});

test("sessions only on school days inside the year, taken by the homeroom teacher or the director", () => {
  const sessions = [...attendanceSql("2026-2027", 1)][1];
  assert.match(sessions, /^with se as \(\ninsert into attendance_sessions/);
  assert.match(sessions, /setting_key = 'school_week_days'/);
  assert.match(sessions, /not exists \(select 1 from holidays h/);
  assert.match(sessions, /between y\.start_date and y\.end_date/);
  assert.match(sessions, /coalesce\(uh\.id, ud\.id\)/);
  assert.match(sessions, /time '07:15'/);
});

test("about 5 % of enrolled students are marked, split late / with / without permission", () => {
  assert.equal(MARKS.late + MARKS.absentPermission + MARKS.absentNoPermission, 50);
  const records = [...attendanceSql("2026-2027", 1)][1];
  assert.match(records, /returning id, academic_year_id, class_id, school_id, attendance_date\)\ninsert into attendance_records/);
  assert.match(records, /\nfrom se\n/);                              // only the sessions just inserted, no search
  assert.match(records, /when h\.r < 20 then 'LATE' when h\.r < 35 then 'ABSENT_PERMISSION' else 'ABSENT_NO_PERMISSION'/);
  assert.match(records, /h\.r < 50/);
  assert.match(records, /e\.enrolled_on <= se\.attendance_date/);  // only students in the class on that day
  assert.match(records, /\+ 1000\) % 1000/);                         // never negative, no abs() overflow
});

test("the generator adds the history after the students, inside the transaction", () => {
  const sql = buildSql(plan({ schools: 2, teachers: 2, seed: 3, students: 10, attendanceWeeks: 1, year: "2026-2027" }),
    { passwordHash: HASH });
  const history = sql.indexOf("-- Attendance history");
  assert.ok(history > sql.indexOf("insert into enrollments"));
  assert.ok(history < sql.lastIndexOf("commit;"));
  assert.equal(buildSql(plan({ schools: 2, teachers: 2, seed: 3, students: 10 }), { passwordHash: HASH })
    .includes("attendance_sessions"), false);
});

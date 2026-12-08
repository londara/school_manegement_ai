// req: S3-T10, TEST-PLAN §8 — attendance history for the synthetic schools: the last N weeks of school days before
// today (Cambodia), one session per class and day, about 5 % of students late or absent.
// Pure function (tested in attendance.test.mjs). The SQL works out the days itself when it is loaded, so the same
// file always gives "the weeks before today", and it never touches today (left for the load test and E2E).
import { lit } from "./lib.mjs";

/** Share of students marked per school day, in thousandths: late, absent with permission, without permission. */
export const MARKS = { late: 20, absentPermission: 15, absentNoPermission: 15 };

/**
 * SQL statements, one per day back (sessions, then their records), so each stays small even for 10,000 schools.
 * Only synthetic schools (EMIS code SYN-…), only school days (setting school_week_days, minus holidays), only days
 * inside the academic year. Safe to load twice (unique keys).
 * @param year  academic year name (e.g. 2026-2027)
 * @param weeks how many weeks back (0 = nothing)
 */
export function* attendanceSql(year, weeks) {
  if (!Number.isInteger(weeks) || weeks < 0 || weeks > 52) throw new Error("attendance weeks must be 0..52");
  if (weeks === 0) return;
  const late = MARKS.late;
  const permission = late + MARKS.absentPermission;
  const all = permission + MARKS.absentNoPermission;
  yield `-- Attendance history (S3-T10): ${weeks} weeks of school days before today, about ${all / 10} % marked.`;
  for (let back = 1; back <= weeks * 7; back++) {
    const day = `((now() at time zone 'Asia/Phnom_Penh')::date - ${back})`;
    // One statement per day: the sessions just inserted feed the records directly (RETURNING), so the records
    // never search a whole year partition for the day (10,000 schools × 52 weeks).
    yield `with se as (
insert into attendance_sessions (academic_year_id, class_id, school_id, attendance_date, taken_by, taken_at)
select y.id, c.id, c.school_id, ${day}, coalesce(uh.id, ud.id), (${day} + time '07:15') at time zone 'Asia/Phnom_Penh'
from classes c
join academic_years y on y.id = c.academic_year_id and y.name = ${lit(year)}
join schools s on s.id = c.school_id and s.emis_code like 'SYN-%'
left join staff st on st.id = c.homeroom_staff_id
left join users uh on uh.id = st.user_id
left join users ud on ud.username = 'syn.s' || right(s.emis_code, 5) || '.director'
where ${day} between y.start_date and y.end_date
  and extract(isodow from ${day})::text = any (string_to_array(
        (select setting_value from system_settings where setting_key = 'school_week_days'), ','))
  and not exists (select 1 from holidays h where h.holiday_date = ${day})
  and coalesce(uh.id, ud.id) is not null
on conflict do nothing
returning id, academic_year_id, class_id, school_id, attendance_date)
insert into attendance_records (academic_year_id, attendance_session_id, enrollment_id, school_id, attendance_date, status)
select se.academic_year_id, se.id, e.id, se.school_id, se.attendance_date,
       case when h.r < ${late} then 'LATE' when h.r < ${permission} then 'ABSENT_PERMISSION' else 'ABSENT_NO_PERMISSION' end
from se
join enrollments e on e.class_id = se.class_id and e.enrolled_on <= se.attendance_date
     and (e.left_on is null or e.left_on >= se.attendance_date)
cross join lateral (select ((hashtext(e.id::text || ':' || se.attendance_date::text)::bigint % 1000) + 1000) % 1000 as r) h
where h.r < ${all}
on conflict do nothing;`;
  }
}

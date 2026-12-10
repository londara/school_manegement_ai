// req: S7-T12, FR-RPT-001..005, DB design §6 — a nightly report summary for synthetic schools that have none yet,
// so the dashboards and reports can be load-tested at 10,000 schools without 3 million students.
import { lit } from "./lib.mjs";

/**
 * One row per synthetic school and grade it teaches, for the year, with made-up counts that pass the table's checks
 * (female ≤ total). Schools that already have rows for the year (a real refresh ran) are left alone. A refresh
 * replaces these rows with the real counts: a school without classes then has no rows again.
 */
export function summarySql(year) {
  return `-- S7-T12: report summary rows for synthetic schools without any for ${year}
insert into report_school_grade_summary (school_id, academic_year_id, grade_id, district_id, province_id,
       students_total, students_female, repeaters_total, repeaters_female, dropouts_total, dropouts_female,
       id_poor_total, id_poor_female, disability_total, disability_female, transferred_in, transferred_out, classes,
       refreshed_at)
select s.id, y.id, g.id, s.district_id, d.province_id,
       t.n, t.n * 48 / 100, t.n / 20, t.n / 40, t.n / 30, t.n / 60, t.n / 6, t.n / 12, t.n / 50, t.n / 100,
       (s.id % 3)::int, (s.id % 2)::int, 2, now()
from schools s
join districts d on d.id = s.district_id
join academic_years y on y.name = ${lit(year)}
join school_levels sl on sl.school_id = s.id
join grades g on g.level_id = sl.level_id
cross join lateral (select (60 + (s.id * 7 + g.id * 13) % 60)::int as n) t
where s.emis_code like 'SYN-%'
  and not exists (select 1 from report_school_grade_summary r where r.school_id = s.id and r.academic_year_id = y.id);`;
}

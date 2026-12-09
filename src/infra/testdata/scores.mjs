// req: S4-T02c, TEST-PLAN §8 — synthetic scores for the synthetic schools: the December monthly test and the
// semester 1 exam, every subject of the class's curriculum, about 5 % of students absent.
// Pure function (tested in scores.test.mjs). Load as the table owner (no row-level security). Never locks a period,
// so the load test and E2E can still save scores.
import { lit } from "./lib.mjs";
import { yearDates } from "./people.mjs";

/** Students absent from a test, in thousandths. */
export const ABSENT = 50;

/**
 * Synthetic subjects (codes SYN-…). Used only for a grade / track of the year that has no curriculum yet, so a real
 * curriculum (EXT-001) is never changed. PE is not counted in the average, to exercise that rule.
 */
export const SUBJECTS = [
  { code: "SYN-KHM", kh: "ភាសាខ្មែរ", en: "Khmer", coef: 2, counted: true },
  { code: "SYN-MATH", kh: "គណិតវិទ្យា", en: "Mathematics", coef: 2, counted: true },
  { code: "SYN-SCI", kh: "វិទ្យាសាស្ត្រ", en: "Science", coef: 1, counted: true },
  { code: "SYN-SOC", kh: "សិក្សាសង្គម", en: "Social studies", coef: 1, counted: true },
  { code: "SYN-ENG", kh: "ភាសាអង់គ្លេស", en: "English", coef: 1, counted: true },
  { code: "SYN-PE", kh: "អប់រំកាយ", en: "Physical education", coef: 1, counted: false },
];

/** Max score: 10 in primary (grades 1–6), 50 in secondary. */
export const maxScore = (grade) => (grade <= 6 ? 10 : 50);

/**
 * The two tests that get scores: semester 1's December test and its exam, with the day the scores were entered.
 * @param year academic year name (e.g. 2026-2027)
 */
export function tests(year) {
  const { start, end } = yearDates(year);
  const first = Number(start.slice(0, 4));
  return {
    semesters: [
      { number: 1, start, end: `${first + 1}-03-31` },
      { number: 2, start: `${first + 1}-04-01`, end },
    ],
    periods: [
      { key: "DEC", type: "MONTHLY_TEST", month: 12, kh: "ប្រឡងប្រចាំខែធ្នូ", en: "December test", sort: 2, day: `${first}-12-20` },
      { key: "EXAM1", type: "SEMESTER_EXAM", month: null, kh: "ប្រឡងឆមាសទី១", en: "Semester 1 exam", sort: 5, day: `${first + 1}-03-20` },
    ],
  };
}

/**
 * SQL statements: subjects, semesters, the two tests, a curriculum for grades without one, then one statement per
 * test and grade (sheets, then their scores) so each stays small even for 10,000 schools. Safe to load twice.
 * @param year   academic year name
 * @param enabled whether to add scores at all
 */
export function* scoresSql(year, enabled) {
  if (!enabled) return;
  const { semesters, periods } = tests(year);
  const y = lit(year);
  yield `-- Scores (S4-T02c): the December test and the semester 1 exam, about ${ABSENT / 10} % absent.
insert into subjects (code, name_kh, name_en) values
${SUBJECTS.map((s) => `(${lit(s.code)}, ${lit(s.kh)}, ${lit(s.en)})`).join(",\n")}
on conflict (code) do nothing;`;
  yield `insert into semesters (academic_year_id, number, start_date, end_date)
select y.id, v.number, v.start_date::date, v.end_date::date
from academic_years y, (values
${semesters.map((s) => `(${s.number}, ${lit(s.start)}, ${lit(s.end)})`).join(",\n")}
) v(number, start_date, end_date)
where y.name = ${y}
on conflict (academic_year_id, number) do nothing;`;
  yield `insert into assessment_periods (academic_year_id, semester_id, period_type, period_month, name_kh, name_en, sort_order)
select y.id, se.id, v.period_type, v.period_month, v.name_kh, v.name_en, v.sort_order
from academic_years y
join semesters se on se.academic_year_id = y.id and se.number = 1
cross join (values
${periods.map((p) => `(${lit(p.type)}, ${p.month ?? "null::smallint"}, ${lit(p.kh)}, ${lit(p.en)}, ${p.sort})`).join(",\n")}
) v(period_type, period_month, name_kh, name_en, sort_order)
where y.name = ${y}
on conflict do nothing;`;
  yield `insert into curriculum_subjects (academic_year_id, grade_id, track_id, subject_id, max_score, coefficient,
  is_counted_in_average, sort_order)
select g.year_id, g.grade_id, g.track_id, s.id, case when g.grade_id <= 6 then 10 else 50 end, v.coef, v.counted, v.sort
from (select distinct c.academic_year_id as year_id, c.grade_id, c.track_id
      from classes c
      join academic_years y on y.id = c.academic_year_id and y.name = ${y}
      join schools sc on sc.id = c.school_id and sc.emis_code like 'SYN-%') g
cross join (values
${SUBJECTS.map((s, i) => `(${lit(s.code)}, ${s.coef}, ${s.counted}, ${i + 1})`).join(",\n")}
) v(code, coef, counted, sort)
join subjects s on s.code = v.code
where not exists (select 1 from curriculum_subjects cs where cs.academic_year_id = g.year_id
                  and cs.grade_id = g.grade_id and cs.track_id is not distinct from g.track_id);`;
  for (const p of periods) {
    const month = p.month === null ? "p.period_month is null" : `p.period_month = ${p.month}`;
    for (let grade = 1; grade <= 12; grade++) {
      // One statement per test and grade: the sheets just inserted feed their scores directly (RETURNING).
      yield `with sh as (
insert into score_sheets (academic_year_id, class_id, school_id, assessment_period_id, subject_id, entered_by, entered_at)
select y.id, c.id, c.school_id, p.id, cs.subject_id, coalesce(uh.id, ud.id),
       -- never in the future: a sheet "saved" after now would look changed since any calculation (S5-T11)
       least((date ${lit(p.day)} + time '10:00') at time zone 'Asia/Phnom_Penh', now())
from classes c
join academic_years y on y.id = c.academic_year_id and y.name = ${y}
join schools s on s.id = c.school_id and s.emis_code like 'SYN-%'
join semesters se on se.academic_year_id = y.id and se.number = 1
join assessment_periods p on p.semester_id = se.id and p.period_type = ${lit(p.type)} and ${month}
join curriculum_subjects cs on cs.academic_year_id = y.id and cs.grade_id = c.grade_id
     and cs.track_id is not distinct from c.track_id
left join staff st on st.id = c.homeroom_staff_id
left join users uh on uh.id = st.user_id
left join users ud on ud.username = 'syn.s' || right(s.emis_code, 5) || '.director'
where c.grade_id = ${grade} and coalesce(uh.id, ud.id) is not null
on conflict do nothing
returning id, academic_year_id, class_id, school_id, assessment_period_id, subject_id)
insert into scores (academic_year_id, score_sheet_id, school_id, class_id, enrollment_id, assessment_period_id,
  subject_id, score, is_absent)
select sh.academic_year_id, sh.id, sh.school_id, sh.class_id, e.id, sh.assessment_period_id, sh.subject_id,
       case when h.r < ${ABSENT} then null
            else round(cs.max_score * (300 + h.q * 0.7) / 1000 * 4) / 4 end,
       h.r < ${ABSENT}
from sh
join classes c on c.id = sh.class_id
join curriculum_subjects cs on cs.academic_year_id = sh.academic_year_id and cs.grade_id = c.grade_id
     and cs.track_id is not distinct from c.track_id and cs.subject_id = sh.subject_id
join enrollments e on e.class_id = sh.class_id and e.enrolled_on <= date ${lit(p.day)}
     and (e.left_on is null or e.left_on >= date ${lit(p.day)})
cross join lateral (select
  ((hashtext(e.id::text || ':' || sh.id::text)::bigint % 1000) + 1000) % 1000 as r,
  ((hashtext(sh.id::text || ':' || e.id::text || ':q')::bigint % 1000) + 1000) % 1000 as q) h
on conflict do nothing;`;
    }
  }
}

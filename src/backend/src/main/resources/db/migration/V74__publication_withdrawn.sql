-- S5-T04: a published result that is calculated again after a correction (confirmed, API-RES-01) is withdrawn
-- until the director publishes it again (publish_count + 1). Families see nothing of a withdrawn result: the
-- calculation clears student_results.published_at, and the two rules below skip withdrawn publications.
-- req: FR-RES-002, BR-038, BR-039, API-RES-01, API-RES-04

alter table result_publications add column withdrawn_at timestamptz;

create or replace function app_family_sees_score(p_enrollment_id bigint, p_class_id bigint, p_period_id integer)
returns boolean
language sql
stable
security definer
set search_path = public
as $$
    select p_enrollment_id = any (app_family_enrollment_ids())
       and exists (
           select 1
           from assessment_periods ap
           join result_publications rp on rp.class_id = p_class_id and rp.academic_year_id = ap.academic_year_id
           where ap.id = p_period_id and rp.withdrawn_at is null
             and ((rp.result_type = 'PERIOD' and rp.assessment_period_id = ap.id)
                  or (rp.result_type = 'SEMESTER' and rp.semester_id = ap.semester_id)
                  or rp.result_type = 'YEAR'))
$$;

drop policy result_publications_family_read on result_publications;
create policy result_publications_family_read on result_publications for select
    using (app_family() and withdrawn_at is null and class_id = any ((select app_family_class_ids())::bigint[]));

-- the teacher comment (PATCH /student-results/{resultId}/comment, API-RES-07) finds a result by its ID alone; the
-- primary key starts with the year. Before go-live, so a plain index (RA-4-02 applies after go-live).
create index ix_student_results_id on student_results (id);

-- S5-T05: the report book shows the homeroom teacher's name. Families cannot read staff rows (and should not:
-- phone, ID, ...), so this owner-rights lookup gives the name only, and only for a class the caller sees as
-- staff or as family. The report book cache is shared by staff and families: both must get the same name.
create or replace function app_homeroom_name(p_class_id bigint)
returns varchar
language sql
stable
security definer
set search_path = public
as $$
    select st.name_kh
    from classes c join staff st on st.id = c.homeroom_staff_id
    where c.id = p_class_id
      and (app_can_see_school_id(c.school_id) or (app_family() and c.id = any (app_family_class_ids())))
$$;

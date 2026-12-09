-- req: S5-T01, FR-RES-002/004/005, FR-PAR-002/003, FR-CLS-005, BR-006/007/038..040/051, AMB-004 — DB design §4.8, §4.10
-- Sprint 5 data model: result publication, stored report book PDFs, promotion details, and row-level security
-- for parents and students (they see only their own family's rows, and results only once published).
-- H2 copy: src/test/resources/db/h2/V73__publication_parents_promotion.sql (tables only; no functions or RLS).

-- ---------------------------------------------------------------------------
-- Publication (FR-RES-002, BR-038/039): one row per class and result. Publishing sets student_results.published_at
-- of the class's rows in the same transaction; republishing after a correction counts up publish_count.
-- Small table (about classes x results per year), not partitioned.
-- ---------------------------------------------------------------------------
create table result_publications (
    id                   bigint generated always as identity primary key,
    academic_year_id     integer      not null references academic_years (id),
    school_id            bigint       not null,
    class_id             bigint       not null,
    result_type          varchar(10)  not null,
    assessment_period_id integer,
    semester_id          integer,
    published_at         timestamptz  not null default now(),
    published_by         bigint       not null references users (id),
    publish_count        integer      not null default 1,
    constraint fk_result_publications_class foreign key (class_id, school_id) references classes (id, school_id),
    constraint fk_result_publications_period foreign key (assessment_period_id, academic_year_id)
        references assessment_periods (id, academic_year_id),
    constraint fk_result_publications_semester foreign key (semester_id, academic_year_id)
        references semesters (id, academic_year_id),
    constraint ck_result_publications_type check (
        (result_type = 'PERIOD' and assessment_period_id is not null and semester_id is null)
        or (result_type = 'SEMESTER' and semester_id is not null and assessment_period_id is null)
        or (result_type = 'YEAR' and semester_id is null and assessment_period_id is null)),
    constraint ck_result_publications_count check (publish_count >= 1),
    -- "is this result of this class published?" (publish, parent views, score visibility below)
    constraint uq_result_publications unique nulls not distinct
        (class_id, result_type, assessment_period_id, semester_id)
);
-- the director's results screen: publications of the school's year
create index ix_result_publications_school on result_publications (school_id, academic_year_id);

-- ---------------------------------------------------------------------------
-- Report book PDFs (FR-RES-004): one stored file per student and published result, made once and served from
-- storage; deleted (and made again on request) when the class's results are republished.
-- ---------------------------------------------------------------------------
alter table files drop constraint ck_files_purpose;
alter table files add constraint ck_files_purpose
    check (purpose in ('IMPORT_UPLOAD', 'IMPORT_REPORT', 'EXPORT', 'TEMPLATE', 'REPORT_BOOK'));

create table report_book_files (
    id                   bigint generated always as identity primary key,
    academic_year_id     integer     not null references academic_years (id),
    school_id            bigint      not null references schools (id),
    enrollment_id        bigint      not null references enrollments (id),
    result_type          varchar(10) not null,
    assessment_period_id integer,
    semester_id          integer,
    file_id              bigint      not null references files (id),
    created_at           timestamptz not null default now(),
    constraint ck_report_book_files_type check (
        (result_type = 'PERIOD' and assessment_period_id is not null and semester_id is null)
        or (result_type = 'SEMESTER' and semester_id is not null and assessment_period_id is null)
        or (result_type = 'YEAR' and semester_id is null and assessment_period_id is null)),
    -- "this student's PDF of this result" (made once)
    constraint uq_report_book_files unique nulls not distinct
        (enrollment_id, result_type, assessment_period_id, semester_id)
);
create index ix_report_book_files_file on report_book_files (file_id);   -- retention: file removed → row removed

-- ---------------------------------------------------------------------------
-- Promotion (FR-CLS-005, BR-006/007): enrollments.year_result exists since V64; record who decided and when.
-- ---------------------------------------------------------------------------
alter table enrollments add column year_result_by bigint references users (id);
alter table enrollments add column year_result_at timestamptz;
-- a student's enrollments over the years (parents' family lookup below, promotion, history); the existing unique
-- index covers ACTIVE rows only
create index ix_enrollments_student on enrollments (student_id);

insert into system_settings (setting_key, setting_value, description) values
    ('promotion_pass_percent', '50',
     'Promotion suggests PROMOTED when the YEAR average is at least this % of the maximum (PM 2026-12-09)');

-- ---------------------------------------------------------------------------
-- Row-level security for parents and students (BR-039, BR-051, AMB-004)
--
-- The app sets app.family = '1' for a session whose user is a parent or a student (ScopedJpaTransactionManager).
-- Staff sessions never have it, so every family rule below costs them one setting check and nothing else.
-- The family lookups run with the owner's rights (security definer): they read the guardian links directly, so
-- the policies never call each other (no RLS recursion) and a parent never needs read rights on the links.
-- All family rules are SELECT only: parents and students never write these tables.
-- ---------------------------------------------------------------------------

-- Staff rules ask "may this user see the school?" (V66). They did so by reading `schools` through its own RLS,
-- which from now on also lets a family see its children's school (schools_family_read below) and would then
-- open the whole school to a parent. The check now uses the staff scope only (nationwide / school / district /
-- province, as schools_read), never the family rule.
create or replace function app_can_see_school_id(p_school_id bigint)
returns boolean
language sql
stable
as $$
    select app_scope_all()
        or p_school_id = any (app_ids('app.school_ids'))
        or exists (select 1 from schools s where s.id = p_school_id and app_can_see_school(s.id, s.district_id))
$$;

create or replace function app_family()
returns boolean
language sql
stable
as $$
    select coalesce(current_setting('app.family', true), '') = '1' and app_user_id() is not null
$$;

-- the students of the current user: their children (parent) or themselves (student)
create or replace function app_family_student_ids()
returns bigint[]
language sql
stable
security definer
set search_path = public
as $$
    select case when not app_family() then '{}'::bigint[] else coalesce((
        select array_agg(distinct x.id) from (
            select sg.student_id as id
            from guardians g
            join student_guardians sg on sg.guardian_id = g.id
            where g.user_id = app_user_id()
            union all
            select s.id from students s where s.user_id = app_user_id()) x), '{}'::bigint[]) end
$$;

create or replace function app_family_enrollment_ids()
returns bigint[]
language sql
stable
security definer
set search_path = public
as $$
    select coalesce(array_agg(e.id), '{}'::bigint[])
    from enrollments e
    where e.student_id = any (app_family_student_ids())
$$;

create or replace function app_family_class_ids()
returns bigint[]
language sql
stable
security definer
set search_path = public
as $$
    select coalesce(array_agg(distinct e.class_id), '{}'::bigint[])
    from enrollments e
    where e.student_id = any (app_family_student_ids())
$$;

create or replace function app_family_school_ids()
returns bigint[]
language sql
stable
security definer
set search_path = public
as $$
    select coalesce(array_agg(distinct x.school_id), '{}'::bigint[]) from (
        select e.school_id from enrollments e where e.student_id = any (app_family_student_ids())
        union all
        select s.school_id from students s where s.id = any (app_family_student_ids())) x
$$;

-- A family member sees a score only once a result that contains it is published for the class: the period's own
-- result, its semester's result, or the year's result.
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
           where ap.id = p_period_id
             and ((rp.result_type = 'PERIOD' and rp.assessment_period_id = ap.id)
                  or (rp.result_type = 'SEMESTER' and rp.semester_id = ap.semester_id)
                  or rp.result_type = 'YEAR'))
$$;

-- The "(select f())" form makes PostgreSQL work the list out once per query, not once per row.
create policy students_family_read on students for select
    using (app_family() and id = any ((select app_family_student_ids())::bigint[]));

create policy enrollments_family_read on enrollments for select
    using (app_family() and student_id = any ((select app_family_student_ids())::bigint[]));

create policy classes_family_read on classes for select
    using (app_family() and id = any ((select app_family_class_ids())::bigint[]));

create policy schools_family_read on schools for select
    using (app_family() and id = any ((select app_family_school_ids())::bigint[]));

-- attendance is not published: a family sees its own records at once (FR-PAR-002 "attendance by month")
create policy attendance_records_family_read on attendance_records for select
    using (app_family() and enrollment_id = any ((select app_family_enrollment_ids())::bigint[]));

-- results only once published (BR-039)
create policy student_results_family_read on student_results for select
    using (app_family() and published_at is not null
           and enrollment_id = any ((select app_family_enrollment_ids())::bigint[]));

create policy scores_family_read on scores for select
    using (app_family() and app_family_sees_score(enrollment_id, class_id, assessment_period_id));

alter table result_publications enable row level security;
create policy result_publications_scope on result_publications
    using (app_can_see_school_id(school_id)) with check (app_can_see_school_id(school_id));
create policy result_publications_family_read on result_publications for select
    using (app_family() and class_id = any ((select app_family_class_ids())::bigint[]));

alter table report_book_files enable row level security;
create policy report_book_files_scope on report_book_files
    using (app_can_see_school_id(school_id)) with check (app_can_see_school_id(school_id));
create policy report_book_files_family_read on report_book_files for select
    using (app_family() and enrollment_id = any ((select app_family_enrollment_ids())::bigint[]));

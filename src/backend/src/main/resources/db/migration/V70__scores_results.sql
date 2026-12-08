-- req: S4-T01, FR-SCO-001..005, FR-RES-001/003, BR-031..037, AMB-002, AMB-003, NFR-SCALE-04, DB design §4.10,
--      PM decisions 2026-12-08 (absent = 0, average in points, 2 decimals half up, all active students ranked)
-- Per-school period locks, score sheets, scores and calculated results.
-- H2 copy: src/test/resources/db/h2/V70__scores_results.sql (no partitions, functions, triggers or RLS there).

-- ---------------------------------------------------------------------------
-- Calculation rules as settings (BR-035, BR-036, AMB-003, PM 2026-12-08) — read by the calculation job
-- ---------------------------------------------------------------------------
insert into system_settings (setting_key, setting_value, description) values
    ('score_decimals', '2', 'Most decimal places in a score; averages are rounded half up to this before ranking'),
    ('result_absent_counts_as_zero', 'true', 'A student absent from a test gets 0 in that subject (PM 2026-12-08)'),
    ('result_rank_ties', 'SKIP', 'SKIP = equal averages share a rank and the next rank is skipped (1, 2, 2, 4)'),
    ('result_semester_weights', '1,1', 'Semester = (monthly test average x w1 + exam x w2) / (w1 + w2) (BR-035)'),
    ('result_year_weights', '1,1', 'Year = (semester 1 x w1 + semester 2 x w2) / (w1 + w2) (BR-035)');

-- ---------------------------------------------------------------------------
-- Lock per school (AMB-002). Test periods are national; whether one is locked depends on the school.
-- A row = locked; unlocking deletes it (the reason is in the audit log). assessment_periods.is_locked is unused.
-- ---------------------------------------------------------------------------
create table assessment_period_locks (
    assessment_period_id integer     not null references assessment_periods (id),
    school_id            bigint      not null references schools (id),
    locked_at            timestamptz not null default now(),
    locked_by            bigint      not null references users (id),
    primary key (assessment_period_id, school_id)
);
comment on column assessment_periods.is_locked is 'Unused since V70: locks are per school (assessment_period_locks)';
-- lets sheets and results refer to (period, year), so a period of another year is refused (PERIOD_WRONG_YEAR)
alter table assessment_periods add constraint uq_assessment_periods_id_year unique (id, academic_year_id);

-- ---------------------------------------------------------------------------
-- Score sheets: one per class, period and subject. Holds the version for "save the whole sheet" (optimistic
-- locking, like attendance sessions) and makes the completion overview cheap.
-- ---------------------------------------------------------------------------
create table score_sheets (
    id                   bigint generated always as identity,
    academic_year_id     integer     not null references academic_years (id),
    class_id             bigint      not null,
    school_id            bigint      not null,
    assessment_period_id integer     not null,
    subject_id           integer     not null references subjects (id),
    entered_by           bigint      not null references users (id),
    entered_at           timestamptz not null default now(),
    updated_by           bigint      references users (id),
    updated_at           timestamptz,
    version              integer     not null default 0,
    primary key (academic_year_id, id),
    constraint fk_score_sheets_class foreign key (class_id, school_id) references classes (id, school_id),
    constraint fk_score_sheets_period foreign key (assessment_period_id, academic_year_id)
        references assessment_periods (id, academic_year_id),
    constraint uq_score_sheets unique (academic_year_id, class_id, assessment_period_id, subject_id)
) partition by list (academic_year_id);

-- ---------------------------------------------------------------------------
-- Scores (the largest table, ~300 million rows a year nationally). A score or absent, never both (BR-033).
-- 0 <= score <= max (curriculum) is checked by the service: the max depends on the class's grade and track.
-- ---------------------------------------------------------------------------
create table scores (
    id                   bigint generated always as identity,
    academic_year_id     integer      not null,
    score_sheet_id       bigint       not null,
    school_id            bigint       not null,
    class_id             bigint       not null,
    enrollment_id        bigint       not null references enrollments (id),
    assessment_period_id integer      not null,
    subject_id           integer      not null,
    score                numeric(6, 2),
    is_absent            boolean      not null default false,
    primary key (academic_year_id, id),
    constraint fk_scores_sheet foreign key (academic_year_id, score_sheet_id)
        references score_sheets (academic_year_id, id) on delete cascade,
    constraint ck_scores_value check (
        (is_absent and score is null) or (not is_absent and score is not null and score >= 0)),
    constraint uq_scores_student unique (academic_year_id, enrollment_id, assessment_period_id, subject_id)
) partition by list (academic_year_id);
-- the sheet (class, period, subject) and the class overview / calculation (class, period)
create index ix_scores_class_period on scores (class_id, assessment_period_id, subject_id);

-- ---------------------------------------------------------------------------
-- Calculated results (FR-RES-001): stored so ranking lists and report books load fast and ranks stay fixed.
-- ---------------------------------------------------------------------------
create table student_results (
    id                     bigint generated always as identity,
    academic_year_id       integer       not null,
    school_id              bigint        not null,
    class_id               bigint        not null,
    enrollment_id          bigint        not null references enrollments (id),
    result_type            varchar(10)   not null,
    assessment_period_id   integer,
    semester_id            integer,
    total_score            numeric(9, 2) not null,     -- sum of score x coefficient
    average                numeric(6, 2) not null,     -- in points, as on the official sheets (PM 2026-12-08)
    average_percent        numeric(5, 2) not null,     -- 0..100, picks the mention
    class_rank             integer       not null,
    class_size             integer       not null,
    mention_rule_id        integer       references mention_rules (id),
    absences_permission    integer,                    -- filled for the report book (Sprint 5)
    absences_no_permission integer,
    teacher_comment        varchar(1000),
    calculated_at          timestamptz   not null default now(),
    published_at           timestamptz,
    primary key (academic_year_id, id),
    constraint fk_student_results_period foreign key (assessment_period_id, academic_year_id)
        references assessment_periods (id, academic_year_id),
    constraint fk_student_results_semester foreign key (semester_id, academic_year_id)
        references semesters (id, academic_year_id),
    constraint ck_student_results_type check (
        (result_type = 'PERIOD' and assessment_period_id is not null and semester_id is null)
        or (result_type = 'SEMESTER' and semester_id is not null and assessment_period_id is null)
        or (result_type = 'YEAR' and semester_id is null and assessment_period_id is null)),
    constraint ck_student_results_rank check (class_rank between 1 and class_size),
    constraint ck_student_results_percent check (average_percent between 0 and 100),
    constraint uq_student_results unique nulls not distinct
        (academic_year_id, enrollment_id, result_type, assessment_period_id, semester_id)
) partition by list (academic_year_id);
-- the class ranking list
create index ix_student_results_class on student_results (class_id, result_type, assessment_period_id, semester_id,
    class_rank);

-- ---------------------------------------------------------------------------
-- Year partitions for every year-partitioned table, in one owner-rights function (S4-T01).
-- ensure_attendance_partitions (V68) stays as a name for the callers that already use it.
-- ---------------------------------------------------------------------------
create table score_sheets_default partition of score_sheets default;
create table scores_default partition of scores default;
create table student_results_default partition of student_results default;

create or replace function ensure_year_partitions(p_year_id integer)
returns void
language plpgsql
security definer
set search_path = public
as $$
declare
    t text;
begin
    foreach t in array array['attendance_sessions', 'attendance_records', 'score_sheets', 'scores',
                             'student_results'] loop
        if to_regclass(format('%s_y%s', t, p_year_id)) is null then
            execute format('create table %I partition of %I for values in (%s)', t || '_y' || p_year_id, t,
                           p_year_id);
        end if;
    end loop;
end
$$;
revoke all on function ensure_year_partitions(integer) from public;

create or replace function ensure_attendance_partitions(p_year_id integer)
returns void
language sql
security definer
set search_path = public
as $$ select ensure_year_partitions(p_year_id) $$;

do $$
begin
    if exists (select 1 from pg_roles where rolname = 'sms_app') then
        grant execute on function ensure_year_partitions(integer) to sms_app;
    end if;
end
$$;

select ensure_year_partitions(id) from academic_years;

-- ---------------------------------------------------------------------------
-- A locked period refuses score changes in the database too (BR-034), not only in the service.
-- ---------------------------------------------------------------------------
-- owner rights, so row-level security on the locks table can never hide a lock from the check
create or replace function scores_refuse_when_locked()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
declare
    v_period integer;
    v_school bigint;
begin
    if tg_op = 'DELETE' then
        v_period := old.assessment_period_id;
        v_school := old.school_id;
    else
        v_period := new.assessment_period_id;
        v_school := new.school_id;
    end if;
    if exists (select 1 from assessment_period_locks l
               where l.assessment_period_id = v_period and l.school_id = v_school) then
        raise exception 'PERIOD_LOCKED: period % is locked for school %', v_period, v_school
            using errcode = 'P0001';
    end if;
    if tg_op = 'DELETE' then
        return old;
    end if;
    return new;
end
$$;
create trigger trg_scores_locked before insert or update or delete on scores
    for each row execute function scores_refuse_when_locked();
create trigger trg_score_sheets_locked before insert or update or delete on score_sheets
    for each row execute function scores_refuse_when_locked();

-- ---------------------------------------------------------------------------
-- Row-level security: a school sees only its own locks, sheets, scores and results (as attendance, V68)
-- ---------------------------------------------------------------------------
alter table assessment_period_locks enable row level security;
create policy assessment_period_locks_scope on assessment_period_locks
    using (app_can_see_school_id(school_id)) with check (app_can_see_school_id(school_id));

alter table score_sheets enable row level security;
create policy score_sheets_scope on score_sheets
    using (app_can_see_school_id(school_id)) with check (app_can_see_school_id(school_id));

alter table scores enable row level security;
create policy scores_scope on scores
    using (app_can_see_school_id(school_id)) with check (app_can_see_school_id(school_id));

alter table student_results enable row level security;
create policy student_results_scope on student_results
    using (app_can_see_school_id(school_id)) with check (app_can_see_school_id(school_id));

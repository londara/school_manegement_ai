-- req: S7-T02, FR-TRF-001..005, FR-STU-006/007, FR-RES-006, FR-RPT-001..005, BR-008, BR-010..014, BR-041,
--      BR-060/061 — DB design §4.10, §4.13, §6, §8.2 #7
-- Sprint 7 data model: transfers between schools, history before the system, certificates, Grade 9 / 12 national
-- exam results, one history timeline per student, and the report summary tables refreshed every night.
-- H2 copy: src/test/resources/db/h2/V78__transfers_history_reports.sql (tables and the view; no partial indexes,
-- no row-level security).
--
-- Who sees what (PM 2026-12-10):
-- * A transfer row is seen by staff of the sending school and of the receiving school.
-- * Until it accepts, the receiving school does NOT see the student row (students RLS follows the current school).
--   The service shows it a summary only (name, code, gender, date of birth, grade, sending school, yearly history
--   summary), read through SystemReads after checking the waiting transfer. No scores, attendance, guardians or
--   contact data.
-- * Accepting moves students.school_id to the new school, so from then on the new school sees the student. Rows of
--   earlier schools (enrollments, results) keep their own school's RLS; the history service reads them for a
--   student the user may see (SystemReads, narrow and audited), so the history follows the student.

-- ---------------------------------------------------------------------------
-- Transfers (DB §4.13, BR-010..014)
-- ---------------------------------------------------------------------------
create table student_transfers (
    id                 bigint generated always as identity primary key,
    student_id         bigint       not null references students (id),
    from_school_id     bigint       references schools (id),       -- empty: coming from outside the system
    to_school_id       bigint       references schools (id),       -- empty: leaving the system (abroad ...)
    from_enrollment_id bigint       references enrollments (id),   -- the enrollment that ended
    to_enrollment_id   bigint       references enrollments (id),   -- the new one, set when the receiver accepts
    transfer_type      varchar(15)  not null,
    reason             varchar(300) not null,
    transfer_letter_no varchar(50),                                -- official letter number, free text (PM 2026-12-03)
    status             varchar(10)  not null default 'REQUESTED',
    reject_reason      varchar(300),
    requested_by       bigint       not null references users (id),
    requested_at       timestamptz  not null default now(),
    decided_by         bigint       references users (id),         -- who accepted / rejected / cancelled
    decided_at         timestamptz,
    version            integer      not null default 0,
    constraint ck_student_transfers_type check (transfer_type in
        ('LEVEL_CHANGE', 'MID_YEAR', 'BETWEEN_YEARS', 'FROM_OUTSIDE', 'TO_OUTSIDE')),
    constraint ck_student_transfers_status check (status in ('REQUESTED', 'ACCEPTED', 'REJECTED', 'CANCELLED')),
    constraint ck_student_transfers_schools check (
        (transfer_type = 'FROM_OUTSIDE' and from_school_id is null and to_school_id is not null)
        or (transfer_type = 'TO_OUTSIDE' and from_school_id is not null and to_school_id is null)
        or (transfer_type not in ('FROM_OUTSIDE', 'TO_OUTSIDE') and from_school_id is not null
            and to_school_id is not null and from_school_id <> to_school_id)),
    constraint ck_student_transfers_reject check ((status = 'REJECTED') = (reject_reason is not null)),
    constraint ck_student_transfers_decided check ((status = 'REQUESTED') = (decided_at is null)),
    constraint ck_student_transfers_accepted check (status <> 'ACCEPTED' or to_school_id is null
                                                    or to_enrollment_id is not null)
);
-- BR-013: one waiting transfer per student (a second request → TRANSFER_PENDING)
create unique index ux_student_transfers_waiting on student_transfers (student_id) where status = 'REQUESTED';
-- the receiving school's "incoming" list (stays small: only waiting rows)
create index ix_student_transfers_incoming on student_transfers (to_school_id, requested_at desc)
    where status = 'REQUESTED';
-- the sending school's "outgoing" list and the receiving school's history of decided transfers
create index ix_student_transfers_from on student_transfers (from_school_id, requested_at desc);
create index ix_student_transfers_to on student_transfers (to_school_id, requested_at desc);
-- one student's moves (history timeline)
create index ix_student_transfers_student on student_transfers (student_id);

-- ---------------------------------------------------------------------------
-- History before the system or outside it (DB §4.13, FR-STU-006, BR-008)
-- ---------------------------------------------------------------------------
create table prior_education_records (
    id                 bigint generated always as identity primary key,
    student_id         bigint        not null references students (id),
    academic_year_name varchar(9)    not null,                     -- 2014-2015
    grade_id           smallint      not null references grades (id),
    school_id          bigint        references schools (id),      -- when the school is in the system
    school_name_text   varchar(200),                               -- when it is not (private school, abroad)
    result             varchar(10),
    average            numeric(6, 2),
    note               varchar(300),
    entered_by         bigint        not null references users (id),
    entered_at         timestamptz   not null default now(),
    updated_by         bigint        references users (id),
    updated_at         timestamptz,
    version            integer       not null default 0,
    constraint ck_prior_education_year check (academic_year_name ~ '^[0-9]{4}-[0-9]{4}$'
        and substring(academic_year_name, 6, 4)::integer = substring(academic_year_name, 1, 4)::integer + 1),
    constraint ck_prior_education_school check (school_id is not null or school_name_text is not null),
    constraint ck_prior_education_result check (result in ('PROMOTED', 'REPEAT', 'GRADUATED', 'DROPPED_OUT')),
    constraint ck_prior_education_average check (average is null or average >= 0),
    -- one row per student, year and grade (the import is safe to run twice)
    constraint uq_prior_education unique (student_id, academic_year_name, grade_id)
);

-- ---------------------------------------------------------------------------
-- National exams: Grade 9 and Grade 12 / Bac II (DB §4.10, FR-RES-006, BR-041)
-- ---------------------------------------------------------------------------
create table national_exam_results (
    id               bigint generated always as identity primary key,
    student_id       bigint        not null references students (id),
    academic_year_id integer       not null references academic_years (id),
    school_id        bigint        not null references schools (id),   -- the school the student sat the exam from
    exam_type        varchar(10)   not null,
    candidate_number varchar(30),
    track_id         smallint      references tracks (id),             -- Grade 12
    total_score      numeric(7, 2),
    overall_grade    char(1),
    passed           boolean       not null,
    subject_grades   jsonb,                                            -- {"MATH":"B","KHMER":"A"}
    entered_by       bigint        not null references users (id),
    entered_at       timestamptz   not null default now(),
    updated_by       bigint        references users (id),
    updated_at       timestamptz,
    version          integer       not null default 0,
    constraint ck_national_exam_type check (exam_type in ('GRADE_9', 'GRADE_12')),
    constraint ck_national_exam_grade check (overall_grade in ('A', 'B', 'C', 'D', 'E', 'F')),
    constraint ck_national_exam_track check (exam_type = 'GRADE_12' or track_id is null),
    constraint ck_national_exam_score check (total_score is null or total_score >= 0),
    constraint uq_national_exam_results unique (student_id, academic_year_id, exam_type)
);
-- the school's pass list for a year (API-NEX-03)
create index ix_national_exam_school on national_exam_results (school_id, academic_year_id, exam_type);
-- pass-rate statistics (DB §5)
create index ix_national_exam_year on national_exam_results (academic_year_id, exam_type);

-- ---------------------------------------------------------------------------
-- Certificates and diplomas (DB §4.13, FR-TRF-005)
-- ---------------------------------------------------------------------------
create table student_certificates (
    id                      bigint generated always as identity primary key,
    student_id              bigint       not null references students (id),
    certificate_type        varchar(25)  not null,
    academic_year_id        integer      references academic_years (id),
    academic_year_name      varchar(9),                          -- for certificates from before the system
    school_id               bigint       references schools (id),        -- issuing school
    national_exam_result_id bigint       references national_exam_results (id),
    certificate_number      varchar(50),
    issued_on               date,
    file_id                 bigint       references files (id),          -- scanned copy
    note                    varchar(300),
    entered_by              bigint       not null references users (id),
    entered_at              timestamptz  not null default now(),
    updated_by              bigint       references users (id),
    updated_at              timestamptz,
    version                 integer      not null default 0,
    constraint ck_student_certificates_type check (certificate_type in
        ('PRIMARY_COMPLETION', 'LOWER_SECONDARY_DIPLOMA', 'UPPER_SECONDARY_DIPLOMA', 'OTHER')),
    constraint ck_student_certificates_year check (academic_year_id is not null or academic_year_name is not null)
);
create index ix_student_certificates_student on student_certificates (student_id);
create index ix_prior_education_student on prior_education_records (student_id);
create index ix_national_exam_student on national_exam_results (student_id);

-- ---------------------------------------------------------------------------
-- One history timeline per student (DB §4.13). security_invoker: the reader's row-level security applies, so the
-- view never opens rows the reader could not read from the tables themselves.
-- ---------------------------------------------------------------------------
create view v_student_history with (security_invoker = true) as
select p.student_id,
       'PRIOR'                       as source,
       p.id                          as source_id,
       cast(substring(p.academic_year_name, 1, 4) as integer) as start_year,
       p.academic_year_name          as academic_year_name,
       cast(null as integer)         as academic_year_id,
       p.grade_id                    as grade_id,
       cast(null as smallint)        as track_id,
       p.school_id                   as school_id,
       p.school_name_text            as school_name_text,
       cast(null as bigint)          as class_id,
       cast(null as varchar(50))     as class_name,
       cast(null as varchar(20))     as status,
       p.result                      as result,
       false                         as is_repeater,
       p.average                     as average
from prior_education_records p
union all
select e.student_id,
       'ENROLLMENT',
       e.id,
       extract(year from ay.start_date)::integer,
       ay.name,
       ay.id,
       c.grade_id,
       c.track_id,
       e.school_id,
       cast(null as varchar(200)),
       c.id,
       c.name,
       e.status,
       e.year_result,
       e.is_repeater,
       (select r.average from student_results r
        where r.academic_year_id = c.academic_year_id and r.enrollment_id = e.id and r.result_type = 'YEAR')
from enrollments e
join classes c on c.id = e.class_id and c.school_id = e.school_id
join academic_years ay on ay.id = c.academic_year_id;

-- ---------------------------------------------------------------------------
-- Report summary tables (DB §6, §8.2 #7, FR-RPT-001..005, BR-060/061). One row per school, year and grade,
-- filled by the nightly refresh job (system scope, one school at a time); dashboards and exports read only these
-- rows and show refreshed_at as dataAsOf (FR-RPT-005). district_id / province_id are copied from the school so an
-- officer's dashboard is one index range, not a join over 10,000 schools.
-- Counting (DB §6): an enrollment TRANSFERRED_OUT is not counted at the school it left (the student is counted at
-- the receiving school); a dropout is counted where the student left. ID Poor and disability come from the
-- encrypted class S fields, so the job counts them in the application.
-- ---------------------------------------------------------------------------
create table report_school_grade_summary (
    school_id          bigint      not null references schools (id),
    academic_year_id   integer     not null references academic_years (id),
    grade_id           smallint    not null references grades (id),
    district_id        integer     not null references districts (id),
    province_id        smallint    not null references provinces (id),
    students_total     integer     not null default 0,
    students_female    integer     not null default 0,
    repeaters_total    integer     not null default 0,
    repeaters_female   integer     not null default 0,
    dropouts_total     integer     not null default 0,
    dropouts_female    integer     not null default 0,
    id_poor_total      integer     not null default 0,
    id_poor_female     integer     not null default 0,
    disability_total   integer     not null default 0,
    disability_female  integer     not null default 0,
    transferred_in     integer     not null default 0,
    transferred_out    integer     not null default 0,
    classes            integer     not null default 0,
    refreshed_at       timestamptz not null default now(),
    primary key (school_id, academic_year_id, grade_id),
    constraint ck_report_summary_counts check (students_female <= students_total and repeaters_female <= repeaters_total
        and dropouts_female <= dropouts_total and id_poor_female <= id_poor_total
        and disability_female <= disability_total)
);
-- district / province / national dashboards for one year
create index ix_report_summary_district on report_school_grade_summary (academic_year_id, district_id);
create index ix_report_summary_province on report_school_grade_summary (academic_year_id, province_id);

-- One row per nightly run: start, end, schools done, failures (operations and the "before 06:00" check, S7-T12).
create table report_refresh_runs (
    id               bigint generated always as identity primary key,
    academic_year_id integer     not null references academic_years (id),
    started_at       timestamptz not null default now(),
    finished_at      timestamptz,
    schools_total    integer     not null default 0,
    schools_done     integer     not null default 0,
    schools_failed   integer     not null default 0,
    status           varchar(10) not null default 'RUNNING',
    constraint ck_report_refresh_runs_status check (status in ('RUNNING', 'SUCCEEDED', 'FAILED'))
);
create index ix_report_refresh_runs_started on report_refresh_runs (started_at desc);

-- ---------------------------------------------------------------------------
-- Row-level security (PostgreSQL only)
-- ---------------------------------------------------------------------------

-- Transfers: staff of the sending or the receiving school. Families do not read transfer rows (their child's new
-- school shows through the enrollment). A sending school writes its own requests; the receiving school accepts or
-- rejects; a FROM_OUTSIDE transfer is written by the receiving school.
alter table student_transfers enable row level security;
create policy student_transfers_staff on student_transfers
    using (not app_family()
           and (app_can_see_school_id(from_school_id) or app_can_see_school_id(to_school_id)))
    with check (not app_family()
                and (app_can_see_school_id(from_school_id) or app_can_see_school_id(to_school_id)));

-- Student-owned rows follow the student (the subquery sees only students the user may see: staff of the current
-- school, the area's officers, or the family's own children).
alter table prior_education_records enable row level security;
create policy prior_education_staff on prior_education_records
    using (not app_family() and exists (select 1 from students s where s.id = student_id))
    with check (not app_family() and exists (select 1 from students s where s.id = student_id));
create policy prior_education_family_read on prior_education_records for select
    using (app_family() and student_id = any ((select app_family_student_ids())::bigint[]));

alter table student_certificates enable row level security;
create policy student_certificates_staff on student_certificates
    using (not app_family() and exists (select 1 from students s where s.id = student_id))
    with check (not app_family() and exists (select 1 from students s where s.id = student_id));
create policy student_certificates_family_read on student_certificates for select
    using (app_family() and student_id = any ((select app_family_student_ids())::bigint[]));

-- National exam results: the student's current school, and the school the exam was sat from (its pass list stays
-- readable after the student moves on). The family reads its own child's results (FR-RES-006).
alter table national_exam_results enable row level security;
create policy national_exam_staff on national_exam_results
    using (not app_family()
           and (app_can_see_school_id(school_id) or exists (select 1 from students s where s.id = student_id)))
    with check (not app_family() and app_can_see_school_id(school_id)
                and exists (select 1 from students s where s.id = student_id));
create policy national_exam_family_read on national_exam_results for select
    using (app_family() and student_id = any ((select app_family_student_ids())::bigint[]));

-- Summary rows: read by staff inside the school's area (school, district, province, nationwide); written only by
-- the system refresh job. No personal data, so no family rule is needed.
alter table report_school_grade_summary enable row level security;
create policy report_summary_read on report_school_grade_summary for select
    using (not app_family() and (app_scope_all()
           or school_id = any (app_ids('app.school_ids'))
           or district_id::bigint = any (app_ids('app.district_ids'))
           or province_id::bigint = any (app_ids('app.province_ids'))));
create policy report_summary_system on report_school_grade_summary
    using (app_scope_all()) with check (app_scope_all());

alter table report_refresh_runs enable row level security;
create policy report_refresh_runs_system on report_refresh_runs
    using (app_scope_all()) with check (app_scope_all());

-- req: S5-T01, FR-RES-002/004/005, FR-PAR-002/003, FR-CLS-005, BR-006/007/038..040/051, AMB-004 — DB design §4.8, §4.10
-- Sprint 5 data model: result publication, stored report book PDFs, promotion details, and row-level security
-- for parents and students (they see only their own family's rows, and results only once published).
-- H2 copy of the PostgreSQL migration: tables only. The family rules (functions + RLS) are PostgreSQL only.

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
    published_at         timestamp with time zone  not null default now(),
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
    created_at           timestamp with time zone not null default now(),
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
alter table enrollments add column year_result_at timestamp with time zone;
-- a student's enrollments over the years (parents' family lookup below, promotion, history); the existing unique
-- index covers ACTIVE rows only
create index ix_enrollments_student on enrollments (student_id);

insert into system_settings (setting_key, setting_value, description) values
    ('promotion_pass_percent', '50',
     'Promotion suggests PROMOTED when the YEAR average is at least this % of the maximum (PM 2026-12-09)');

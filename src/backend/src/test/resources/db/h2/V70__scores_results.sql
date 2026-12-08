-- req: S4-T01, FR-SCO-001..005, FR-RES-001/003 — H2 copy of V70 (no partitions, functions, triggers or RLS;
-- the locked-period rule is enforced by the service and, on PostgreSQL, also by a trigger).
insert into system_settings (setting_key, setting_value, description) values
    ('score_decimals', '2', 'Most decimal places in a score; averages are rounded half up to this before ranking'),
    ('result_absent_counts_as_zero', 'true', 'A student absent from a test gets 0 in that subject (PM 2026-12-08)'),
    ('result_rank_ties', 'SKIP', 'SKIP = equal averages share a rank and the next rank is skipped (1, 2, 2, 4)'),
    ('result_semester_weights', '1,1', 'Semester = (monthly test average x w1 + exam x w2) / (w1 + w2) (BR-035)'),
    ('result_year_weights', '1,1', 'Year = (semester 1 x w1 + semester 2 x w2) / (w1 + w2) (BR-035)');

alter table assessment_periods add constraint uq_assessment_periods_id_year unique (id, academic_year_id);

create table assessment_period_locks (
    assessment_period_id integer     not null references assessment_periods (id),
    school_id            bigint      not null references schools (id),
    locked_at            timestamp with time zone not null default current_timestamp,
    locked_by            bigint      not null references users (id),
    primary key (assessment_period_id, school_id)
);

create table score_sheets (
    id                   bigint generated always as identity,
    academic_year_id     integer     not null references academic_years (id),
    class_id             bigint      not null,
    school_id            bigint      not null,
    assessment_period_id integer     not null,
    subject_id           integer     not null references subjects (id),
    entered_by           bigint      not null references users (id),
    entered_at           timestamp with time zone not null default current_timestamp,
    updated_by           bigint      references users (id),
    updated_at           timestamp with time zone,
    version              integer     not null default 0,
    primary key (academic_year_id, id),
    constraint fk_score_sheets_class foreign key (class_id, school_id) references classes (id, school_id),
    constraint fk_score_sheets_period foreign key (assessment_period_id, academic_year_id)
        references assessment_periods (id, academic_year_id),
    constraint uq_score_sheets unique (academic_year_id, class_id, assessment_period_id, subject_id)
);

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
);
create index ix_scores_class_period on scores (class_id, assessment_period_id, subject_id);

create table student_results (
    id                     bigint generated always as identity,
    academic_year_id       integer       not null,
    school_id              bigint        not null,
    class_id               bigint        not null,
    enrollment_id          bigint        not null references enrollments (id),
    result_type            varchar(10)   not null,
    assessment_period_id   integer,
    semester_id            integer,
    total_score            numeric(9, 2) not null,
    average                numeric(6, 2) not null,
    average_percent        numeric(5, 2) not null,
    class_rank             integer       not null,
    class_size             integer       not null,
    mention_rule_id        integer       references mention_rules (id),
    absences_permission    integer,
    absences_no_permission integer,
    teacher_comment        varchar(1000),
    calculated_at          timestamp with time zone not null default current_timestamp,
    published_at           timestamp with time zone,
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
);
create index ix_student_results_class on student_results (class_id, result_type, assessment_period_id, semester_id,
    class_rank);

-- req: FR-CLS-001..004/006, BR-002, BR-004 — DB design §4.8
-- Classes, enrollments, teaching assignments.
-- H2 copy: src/test/resources/db/h2/V64__classes.sql
-- enrollments / teaching_assignments carry school_id (copied from the class, kept equal by a composite FK)
-- so row-level security and per-school queries need no join.

create table classes (
    id                bigint generated always as identity primary key,
    school_id         bigint      not null references schools (id),
    academic_year_id  integer     not null references academic_years (id),
    grade_id          smallint    not null references grades (id),
    track_id          smallint    references tracks (id),        -- required in grades with has_tracks (service)
    name              varchar(50) not null,                      -- 7A, 12 វិទ្យាសាស្ត្រ 1
    shift             varchar(10) not null default 'MORNING',
    homeroom_staff_id bigint      references staff (id),
    room              varchar(30),
    version           integer     not null default 0,
    created_at        timestamptz not null default now(),
    updated_at        timestamptz not null default now(),
    constraint ck_classes_shift check (shift in ('MORNING', 'AFTERNOON', 'FULL_DAY')),
    constraint uq_classes_school_year_name unique (school_id, academic_year_id, name),
    constraint uq_classes_id_school unique (id, school_id)
);
create index ix_classes_year_grade on classes (academic_year_id, grade_id);
create index ix_classes_homeroom on classes (homeroom_staff_id);

create table enrollments (
    id           bigint generated always as identity primary key,
    student_id   bigint       not null references students (id),
    class_id     bigint       not null,
    school_id    bigint       not null,
    enrolled_on  date         not null,
    status       varchar(20)  not null default 'ACTIVE',
    left_on      date,
    leave_reason varchar(300),
    is_repeater  boolean      not null default false,
    year_result  varchar(20),
    version      integer      not null default 0,
    created_at   timestamptz  not null default now(),
    updated_at   timestamptz  not null default now(),
    constraint fk_enrollments_class foreign key (class_id, school_id) references classes (id, school_id),
    constraint uq_enrollments_student_class unique (student_id, class_id),
    constraint ck_enrollments_status check (status in ('ACTIVE', 'TRANSFERRED_OUT', 'DROPPED_OUT', 'COMPLETED')),
    constraint ck_enrollments_year_result check (year_result in ('PROMOTED', 'REPEAT', 'GRADUATED')),
    -- BR-004: leaving needs a date; dropping out also needs a reason
    constraint ck_enrollments_left check ((status in ('TRANSFERRED_OUT', 'DROPPED_OUT')) = (left_on is not null)),
    constraint ck_enrollments_reason check (status <> 'DROPPED_OUT' or leave_reason is not null),
    constraint ck_enrollments_dates check (left_on is null or left_on >= enrolled_on)
);
create index ix_enrollments_class_status on enrollments (class_id, status);   -- class list
create index ix_enrollments_school on enrollments (school_id);
-- BR-002: a student is ACTIVE in only one class at a time
create unique index ux_enrollments_active_student on enrollments (student_id) where status = 'ACTIVE';

create table teaching_assignments (
    id         bigint generated always as identity primary key,
    class_id   bigint      not null,
    school_id  bigint      not null,
    subject_id integer     not null references subjects (id),
    staff_id   bigint      not null references staff (id),
    created_at timestamptz not null default now(),
    constraint fk_teaching_assignments_class foreign key (class_id, school_id) references classes (id, school_id),
    constraint uq_teaching_assignments unique (class_id, subject_id)                 -- one teacher per subject
);
create index ix_teaching_assignments_staff on teaching_assignments (staff_id);     -- teacher home

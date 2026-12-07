-- req: FR-ADM-004, FR-STU-001/002/004/008, BR-001/003/005/009/053, ADR-004 (class S fields encrypted) — DB design §4.5
-- Staff, students (one lifelong record), guardians.
-- H2 copy: src/test/resources/db/h2/V63__people.sql
-- Deviation from DB design §4.5 (documented in SPRINT-2-LOG): students.school_id = the student's CURRENT school.
-- It lets row-level security and school lists work without a join, and a student who is not yet in a class
-- still belongs to a school. Transfers (Sprint 7) move it.

-- ---------------------------------------------------------------------------
-- Staff
-- ---------------------------------------------------------------------------
create table staff (
    id            bigint generated always as identity primary key,
    user_id       bigint       unique references users (id),   -- optional login
    registered_school_id bigint not null references schools (id),  -- school that registered the record (RLS)
    staff_code    varchar(30)  unique,                         -- civil-servant ID (contract staff may have none)
    name_kh       varchar(200) not null,
    name_latin    varchar(200),
    gender        char(1),
    date_of_birth date,
    phone         varchar(20),
    qualification varchar(200),
    version       integer      not null default 0,
    created_at    timestamptz  not null default now(),
    updated_at    timestamptz  not null default now(),
    constraint ck_staff_gender check (gender in ('M', 'F'))
);
create index ix_staff_name_kh_trgm on staff using gin (name_kh gin_trgm_ops);
create index ix_staff_name_latin_trgm on staff using gin (name_latin gin_trgm_ops);

-- Where a staff member works; ended rows are kept as history (transfers, retirement).
create table school_staff (
    id         bigint generated always as identity primary key,
    school_id  bigint      not null references schools (id),
    staff_id   bigint      not null references staff (id),
    position   varchar(20) not null,
    start_date date        not null,
    end_date   date,
    created_at timestamptz not null default now(),
    constraint ck_school_staff_position check (position in
        ('DIRECTOR', 'DEPUTY_DIRECTOR', 'TEACHER', 'ADMIN_STAFF', 'LIBRARIAN', 'OTHER')),
    constraint ck_school_staff_dates check (end_date is null or end_date >= start_date)
);
create index ix_school_staff_current on school_staff (school_id) where end_date is null;
create index ix_school_staff_staff on school_staff (staff_id);
-- one open assignment per staff member per school
create unique index ux_school_staff_open on school_staff (staff_id, school_id) where end_date is null;

-- ---------------------------------------------------------------------------
-- Students: one record for life (Grade 1 → 12)
-- ---------------------------------------------------------------------------
create table students (
    id               bigint generated always as identity primary key,
    student_code     varchar(30)  not null unique,       -- official ID or temporary TMP-… (BR-001, BR-009)
    school_id        bigint       not null references schools (id),   -- current school (see header)
    name_kh          varchar(200) not null,
    name_latin       varchar(200),
    gender           char(1)      not null,
    date_of_birth    date         not null,
    place_of_birth   varchar(200),
    commune_id       integer      references communes (id),
    village          varchar(100),
    address_detail   varchar(300),
    -- Class S fields (ethnicity, disability + note, ID Poor level + number) as one AES-256-GCM value
    -- encrypted by the application (ADR-004); never searchable, never logged.
    sensitive_enc    bytea,
    sensitive_key_id smallint,
    user_id          bigint       unique references users (id),       -- optional student login
    version          integer      not null default 0,
    created_at       timestamptz  not null default now(),
    updated_at       timestamptz  not null default now(),
    constraint ck_students_gender check (gender in ('M', 'F')),
    constraint ck_students_sensitive check ((sensitive_enc is null) = (sensitive_key_id is null))
);
create index ix_students_school on students (school_id);
create index ix_students_dob_name on students (date_of_birth, name_kh);   -- duplicate warning (BR-003)
create index ix_students_name_kh_trgm on students using gin (name_kh gin_trgm_ops);
create index ix_students_name_latin_trgm on students using gin (name_latin gin_trgm_ops);
-- "students still on a temporary ID" (FR-STU-008)
create index ix_students_temp_code on students (school_id) where student_code like 'TMP-%';

-- Temporary → official ID changes (FR-STU-008: history kept)
create table student_code_changes (
    id         bigint generated always as identity primary key,
    student_id bigint      not null references students (id),
    old_code   varchar(30) not null,
    new_code   varchar(30) not null,
    changed_by bigint      references users (id),
    changed_at timestamptz not null default now()
);
create index ix_student_code_changes_student on student_code_changes (student_id);

-- ---------------------------------------------------------------------------
-- Guardians
-- ---------------------------------------------------------------------------
create table guardians (
    id         bigint generated always as identity primary key,
    name_kh    varchar(200) not null,
    name_latin varchar(200),
    gender     char(1),
    phone      varchar(20),
    occupation varchar(100),
    user_id    bigint       unique references users (id),   -- parent login + Telegram (Sprint 6)
    registered_school_id bigint not null references schools (id),  -- school that registered the record (RLS)
    version    integer      not null default 0,
    created_at timestamptz  not null default now(),
    updated_at timestamptz  not null default now(),
    constraint ck_guardians_gender check (gender in ('M', 'F'))
);
create index ix_guardians_phone on guardians (phone);

create table student_guardians (
    student_id   bigint      not null references students (id),
    guardian_id  bigint      not null references guardians (id),
    relationship varchar(20) not null,
    is_primary   boolean     not null default false,
    created_at   timestamptz not null default now(),
    primary key (student_id, guardian_id),
    constraint ck_student_guardians_relationship check (relationship in
        ('FATHER', 'MOTHER', 'GRANDPARENT', 'SIBLING', 'GUARDIAN', 'OTHER'))
);
create index ix_student_guardians_guardian on student_guardians (guardian_id);   -- parent app: "my children"
create unique index ux_student_guardians_primary on student_guardians (student_id) where is_primary;  -- BR-005

-- req: CONST-TECH-04, ADR-003 §2 #1 — H2 copy of db/migration/V1 for unit tests.
-- Keep tables and columns identical to PostgreSQL; SchemaDriftPostgresTest checks this.

create table education_levels (
    id          smallint     primary key,
    code        varchar(30)  not null unique,
    name_kh     varchar(100) not null,
    name_en     varchar(100) not null,
    first_grade smallint     not null,
    last_grade  smallint     not null,
    constraint ck_education_levels_grades check (first_grade between 1 and 12 and last_grade between first_grade and 12)
);

create table grades (
    id       smallint    primary key,
    level_id smallint    not null references education_levels (id),
    name_kh  varchar(50) not null,
    name_en  varchar(50) not null,
    constraint ck_grades_id check (id between 1 and 12)
);
create index ix_grades_level on grades (level_id);

create table tracks (
    id      smallint     primary key,
    code    varchar(30)  not null unique,
    name_kh varchar(100) not null,
    name_en varchar(100) not null
);

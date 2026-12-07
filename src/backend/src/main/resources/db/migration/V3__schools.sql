-- req: FR-ADM-001, DB design §4.3 — schools and the levels each school teaches.
-- Only the super admin creates / edits schools (SCHOOL_MANAGE, AMB-010).

-- Trigram search on Khmer / Latin names (pg_trgm is a trusted extension: the database owner may create it).
create extension if not exists pg_trgm;

create table schools (
    id          bigint generated always as identity primary key,
    emis_code   varchar(20)  unique,              -- optional MoEYS EMIS code (PM: optional)
    name_kh     varchar(200) not null,
    name_en     varchar(200),
    district_id integer      not null references districts (id),
    commune_id  integer      references communes (id),
    village     varchar(100),
    phone       varchar(20),
    email       varchar(150),
    is_active   boolean      not null default true,
    version     integer      not null default 0,   -- optimistic locking (API §8)
    created_at  timestamptz  not null default now(),
    updated_at  timestamptz  not null default now()
);
create index ix_schools_district on schools (district_id);
create index ix_schools_commune on schools (commune_id);
create index ix_schools_name_kh_trgm on schools using gin (name_kh gin_trgm_ops);

create table school_levels (
    school_id bigint   not null references schools (id),
    level_id  smallint not null references education_levels (id),
    primary key (school_id, level_id)
);
create index ix_school_levels_level on school_levels (level_id);

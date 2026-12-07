-- req: CONST-TECH-04 — H2 copy of db/migration/V3 (no pg_trgm / GIN index in H2).

create table schools (
    id          bigint generated always as identity primary key,
    emis_code   varchar(20)  unique,
    name_kh     varchar(200) not null,
    name_en     varchar(200),
    district_id integer      not null references districts (id),
    commune_id  integer      references communes (id),
    village     varchar(100),
    phone       varchar(20),
    email       varchar(150),
    is_active   boolean      not null default true,
    version     integer      not null default 0,
    created_at  timestamp with time zone not null default current_timestamp,
    updated_at  timestamp with time zone not null default current_timestamp
);
create index ix_schools_district on schools (district_id);
create index ix_schools_commune on schools (commune_id);

create table school_levels (
    school_id bigint   not null references schools (id),
    level_id  smallint not null references education_levels (id),
    primary key (school_id, level_id)
);
create index ix_school_levels_level on school_levels (level_id);

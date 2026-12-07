-- NOTE (numbering): V1–V5 schema, V50–V51 seed, V60 grants. Every NEW migration must use the next number
-- above the highest applied one (V62, V63 ...): Flyway rejects lower numbers on existing databases.
-- req: NFR-SEC-ACCESS (layer 3), ADR-004 §2.2 #1, BR-050, AMB-010
-- Row-level security: the database itself checks the user's scope, as a second safety layer
-- behind the application. The app sets the scope at the start of every transaction with
-- set_config(..., true) (ScopedJpaTransactionManager):
--   app.scope        'ALL' for nationwide roles (super admin, ministry) and system jobs
--   app.school_ids   comma list of schools granted directly
--   app.district_ids comma list of districts granted
--   app.province_ids comma list of provinces granted
-- RLS applies to the app role (sms_app). The owner role (migrations) and superusers bypass it.
-- More tables get policies as their modules are built (students, enrollments, scores ...).
-- PostgreSQL only — there is no H2 copy of this file (H2 has no row-level security).

create or replace function app_ids(setting_name text)
returns bigint[]
language sql
stable
as $$
    select coalesce(string_to_array(nullif(current_setting(setting_name, true), ''), ',')::bigint[], '{}'::bigint[])
$$;

create or replace function app_scope_all()
returns boolean
language sql
stable
as $$
    select coalesce(current_setting('app.scope', true), '') = 'ALL'
$$;

create or replace function app_can_see_school(p_school_id bigint, p_district_id integer)
returns boolean
language sql
stable
as $$
    select app_scope_all()
        or p_school_id = any (app_ids('app.school_ids'))
        or p_district_id::bigint = any (app_ids('app.district_ids'))
        or exists (select 1 from districts d
                   where d.id = p_district_id
                     and d.province_id::bigint = any (app_ids('app.province_ids')))
$$;

alter table schools enable row level security;

-- Read: schools inside the user's scope
create policy schools_read on schools
    for select
    using (app_can_see_school(id, district_id));

-- Write: only nationwide scope (super admin; only SCHOOL_MANAGE holders reach this code) — AMB-010
create policy schools_write on schools
    for all
    using (app_scope_all())
    with check (app_scope_all());

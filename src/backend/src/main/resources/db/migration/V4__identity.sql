-- req: FR-AUTH-001..009, FR-ADM-002/003, BR-050, BR-052..055 — DB design §4.4, ADR-006
-- Users, roles with scope, permissions, sessions (refresh tokens), one-time codes, login history.

-- ---------------------------------------------------------------------------
-- Monthly partitions helper (used by login_history and audit_logs).
-- Creates partitions from the current month up to months_ahead months later.
-- Must run as the table owner (a nightly job keeps 12 months ahead).
-- Partitions of audit_logs never get UPDATE / DELETE for the app role (ADR-005).
-- ---------------------------------------------------------------------------
create or replace function ensure_monthly_partitions(parent_table text, months_ahead integer)
returns void
language plpgsql
as $$
declare
    first_month date := date_trunc('month', now())::date;
    from_day    date;
    to_day      date;
    part_name   text;
    i           integer;
begin
    for i in 0 .. months_ahead loop
        from_day  := (first_month + make_interval(months => i))::date;
        to_day    := (first_month + make_interval(months => i + 1))::date;
        part_name := format('%s_p%s', parent_table, to_char(from_day, 'YYYYMM'));
        if to_regclass(part_name) is null then
            execute format('create table %I partition of %I for values from (%L) to (%L)',
                           part_name, parent_table, from_day, to_day);
            if exists (select 1 from pg_roles where rolname = 'sms_app') then
                execute format('revoke update, delete, truncate on %I from sms_app', part_name);
            end if;
        end if;
    end loop;
end
$$;

-- ---------------------------------------------------------------------------
-- Users: everyone who logs in
-- ---------------------------------------------------------------------------
create table users (
    id                   bigint generated always as identity primary key,
    username             varchar(100) not null unique,
    password_hash        varchar(255) not null,          -- Argon2id, never plain text (BR-057)
    display_name         varchar(200) not null,
    phone                varchar(20),
    email                varchar(150),
    telegram_chat_id     bigint unique,
    preferred_language   char(2)      not null default 'km',
    is_active            boolean      not null default true,
    must_change_password boolean      not null default true,   -- BR-054
    password_changed_at  timestamptz,
    failed_login_count   integer      not null default 0,      -- BR-055
    locked_until         timestamptz,
    last_login_at        timestamptz,
    permission_version   integer      not null default 1,      -- ADR-006 #7
    version              integer      not null default 0,
    created_at           timestamptz  not null default now(),
    updated_at           timestamptz  not null default now(),
    constraint ck_users_language check (preferred_language in ('km', 'en'))
);
create index ix_users_phone on users (phone);

-- ---------------------------------------------------------------------------
-- Roles: fixed data. scope_type says which scope column a role assignment needs.
-- role_rank: a user may only give roles with a lower or equal rank than their own (BR-052).
-- ---------------------------------------------------------------------------
create table roles (
    id         smallint     primary key,
    code       varchar(40)  not null unique,
    name_kh    varchar(100) not null,
    name_en    varchar(100) not null,
    scope_type varchar(20)  not null,
    role_rank  smallint     not null,
    constraint ck_roles_scope_type check (scope_type in ('SYSTEM', 'NATIONAL', 'PROVINCE', 'DISTRICT', 'SCHOOL', 'SELF')),
    constraint uq_roles_id_scope unique (id, scope_type)
);

create table permissions (
    id          integer      primary key,
    code        varchar(60)  not null unique,
    description varchar(200) not null
);

create table role_permissions (
    role_id       smallint not null references roles (id),
    permission_id integer  not null references permissions (id),
    primary key (role_id, permission_id)
);
create index ix_role_permissions_permission on role_permissions (permission_id);

-- ---------------------------------------------------------------------------
-- User roles with scope (BR-050). The composite FK copies the role's scope_type,
-- and the CHECK makes the scope columns match it — so a TEACHER can never be
-- given without a school, and nobody gets nationwide access by accident.
-- ---------------------------------------------------------------------------
create table user_roles (
    id          bigint generated always as identity primary key,
    user_id     bigint      not null references users (id),
    role_id     smallint    not null,
    scope_type  varchar(20) not null,
    school_id   bigint      references schools (id),
    district_id integer     references districts (id),
    province_id smallint    references provinces (id),
    created_at  timestamptz not null default now(),
    created_by  bigint      references users (id),
    constraint fk_user_roles_role_scope foreign key (role_id, scope_type) references roles (id, scope_type),
    constraint ck_user_roles_scope check (
        (scope_type in ('SYSTEM', 'NATIONAL', 'SELF')
            and school_id is null and district_id is null and province_id is null)
        or (scope_type = 'PROVINCE' and province_id is not null and school_id is null and district_id is null)
        or (scope_type = 'DISTRICT' and district_id is not null and school_id is null and province_id is null)
        or (scope_type = 'SCHOOL' and school_id is not null and district_id is null and province_id is null)
    )
);
create index ix_user_roles_user on user_roles (user_id);
create index ix_user_roles_school_role on user_roles (school_id, role_id);
create unique index uq_user_roles_assignment
    on user_roles (user_id, role_id, coalesce(school_id, 0), coalesce(district_id, 0), coalesce(province_id, 0));

-- ---------------------------------------------------------------------------
-- Sessions: one row per refresh token; tokens stored only as SHA-256 hashes.
-- family_id groups rotated tokens so reuse of an old token revokes the family (ADR-006 #3).
-- ---------------------------------------------------------------------------
create table user_sessions (
    id                 bigint generated always as identity primary key,
    user_id            bigint       not null references users (id),
    family_id          uuid         not null,
    refresh_token_hash char(64)     not null unique,
    device_name        varchar(100),
    ip_address         varchar(45),
    user_agent         varchar(300),
    created_at         timestamptz  not null default now(),
    last_used_at       timestamptz,
    expires_at         timestamptz  not null,
    revoked_at         timestamptz,
    revoke_reason      varchar(30)
);
create index ix_user_sessions_user_active on user_sessions (user_id) where revoked_at is null;
create index ix_user_sessions_family on user_sessions (family_id);

-- ---------------------------------------------------------------------------
-- One-time codes: password reset and Telegram linking (no SMS, BR-058)
-- ---------------------------------------------------------------------------
create table verification_codes (
    id         bigint generated always as identity primary key,
    user_id    bigint       not null references users (id),
    purpose    varchar(20)  not null,
    code_hash  char(64)     not null,
    sent_to    varchar(100),                 -- Telegram chat
    attempts   smallint     not null default 0,
    expires_at timestamptz  not null,
    used_at    timestamptz,
    created_at timestamptz  not null default now(),
    constraint ck_verification_codes_purpose check (purpose in ('PASSWORD_RESET', 'PHONE_VERIFY', 'TELEGRAM_LINK'))
);
create index ix_verification_codes_active on verification_codes (user_id, purpose) where used_at is null;

-- ---------------------------------------------------------------------------
-- Login history: every attempt; partitioned by month, kept 1 year (BR §4)
-- ---------------------------------------------------------------------------
create table login_history (
    id             bigint generated always as identity,
    user_id        bigint       references users (id),
    username_tried varchar(100) not null,
    success        boolean      not null,
    failure_reason varchar(30),
    ip_address     varchar(45),
    user_agent     varchar(300),
    created_at     timestamptz  not null default now(),
    primary key (id, created_at),
    constraint ck_login_history_reason check (failure_reason in ('WRONG_PASSWORD', 'LOCKED', 'DISABLED', 'UNKNOWN_USER'))
) partition by range (created_at);
create table login_history_default partition of login_history default;
select ensure_monthly_partitions('login_history', 12);
create index ix_login_history_user_created on login_history (user_id, created_at desc);
create index ix_login_history_created_brin on login_history using brin (created_at);

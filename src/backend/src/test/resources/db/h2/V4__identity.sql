-- req: CONST-TECH-04 — H2 copy of db/migration/V4.
-- Differences (PostgreSQL-only, tested on real PostgreSQL instead): no partitioning, no partial or
-- expression indexes, no plpgsql partition function.

create table users (
    id                   bigint generated always as identity primary key,
    username             varchar(100) not null unique,
    password_hash        varchar(255) not null,
    display_name         varchar(200) not null,
    phone                varchar(20),
    email                varchar(150),
    telegram_chat_id     bigint unique,
    preferred_language   char(2)      not null default 'km',
    is_active            boolean      not null default true,
    must_change_password boolean      not null default true,
    password_changed_at  timestamp with time zone,
    failed_login_count   integer      not null default 0,
    locked_until         timestamp with time zone,
    last_login_at        timestamp with time zone,
    permission_version   integer      not null default 1,
    version              integer      not null default 0,
    created_at           timestamp with time zone not null default current_timestamp,
    updated_at           timestamp with time zone not null default current_timestamp,
    constraint ck_users_language check (preferred_language in ('km', 'en'))
);
create index ix_users_phone on users (phone);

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

create table user_roles (
    id          bigint generated always as identity primary key,
    user_id     bigint      not null references users (id),
    role_id     smallint    not null,
    scope_type  varchar(20) not null,
    school_id   bigint      references schools (id),
    district_id integer     references districts (id),
    province_id smallint    references provinces (id),
    created_at  timestamp with time zone not null default current_timestamp,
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

create table user_sessions (
    id                 bigint generated always as identity primary key,
    user_id            bigint       not null references users (id),
    family_id          uuid         not null,
    refresh_token_hash char(64)     not null unique,
    device_name        varchar(100),
    ip_address         varchar(45),
    user_agent         varchar(300),
    created_at         timestamp with time zone not null default current_timestamp,
    last_used_at       timestamp with time zone,
    expires_at         timestamp with time zone not null,
    revoked_at         timestamp with time zone,
    revoke_reason      varchar(30)
);
create index ix_user_sessions_user on user_sessions (user_id);
create index ix_user_sessions_family on user_sessions (family_id);

create table verification_codes (
    id         bigint generated always as identity primary key,
    user_id    bigint       not null references users (id),
    purpose    varchar(20)  not null,
    code_hash  char(64)     not null,
    sent_to    varchar(100),
    attempts   smallint     not null default 0,
    expires_at timestamp with time zone not null,
    used_at    timestamp with time zone,
    created_at timestamp with time zone not null default current_timestamp,
    constraint ck_verification_codes_purpose check (purpose in ('PASSWORD_RESET', 'PHONE_VERIFY', 'TELEGRAM_LINK'))
);
create index ix_verification_codes_user_purpose on verification_codes (user_id, purpose);

create table login_history (
    id             bigint generated always as identity,
    user_id        bigint       references users (id),
    username_tried varchar(100) not null,
    success        boolean      not null,
    failure_reason varchar(30),
    ip_address     varchar(45),
    user_agent     varchar(300),
    created_at     timestamp with time zone not null default current_timestamp,
    primary key (id, created_at),
    constraint ck_login_history_reason check (failure_reason in ('WRONG_PASSWORD', 'LOCKED', 'DISABLED', 'UNKNOWN_USER'))
);
create index ix_login_history_user_created on login_history (user_id, created_at);

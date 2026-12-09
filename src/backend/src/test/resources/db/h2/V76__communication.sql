-- req: S6-T01, FR-ATT-007, FR-PAR-001/004/005, FR-AUTH-006, FR-COM-001..003, BR-027, BR-058, BR-063 — DB design §4.12
-- H2 copy of db/migration/V76 (tables only). PostgreSQL-only parts: partial indexes (plain indexes here),
-- num_nonnulls (spelled out here), row-level security and its function.

alter table users add column telegram_linked_at timestamp with time zone;
alter table users add column telegram_bot smallint not null default 1;
alter table users add constraint ck_users_telegram_bot check (telegram_bot between 1 and 50);
alter table users add column announcements_read_at timestamp with time zone;

create index ix_verification_codes_link on verification_codes (code_hash);

create table notifications (
    id           bigint generated always as identity primary key,
    user_id      bigint       references users (id),
    chat_id      bigint,
    channel      varchar(10)  not null,
    bot          smallint     not null default 1,
    priority     smallint     not null,
    kind         varchar(30)  not null,
    message      clob,
    status       varchar(10)  not null default 'PENDING',
    attempts     smallint     not null default 0,
    send_after   timestamp with time zone not null default now(),
    last_error   varchar(200),
    related_type varchar(30),
    related_id   bigint,
    dedupe_key   varchar(120),
    created_at   timestamp with time zone not null default now(),
    sent_at      timestamp with time zone,
    read_at      timestamp with time zone,
    constraint ck_notifications_channel check (channel in ('TELEGRAM', 'IN_APP')),
    constraint ck_notifications_status check (status in ('PENDING', 'SENT', 'FAILED', 'CANCELLED')),
    constraint ck_notifications_priority check (priority between 0 and 3),
    constraint ck_notifications_kind check (kind in ('BOT_REPLY', 'PASSWORD_RESET_CODE', 'ABSENCE_ALERT',
        'RESULTS_READY', 'ANNOUNCEMENT', 'TELEGRAM_LINKED')),
    constraint ck_notifications_recipient check (user_id is not null or (chat_id is not null and channel = 'TELEGRAM')),
    constraint ck_notifications_in_app check (channel = 'TELEGRAM' or (user_id is not null and status in ('SENT', 'CANCELLED'))),
    constraint ck_notifications_bot check (bot between 1 and 50),
    constraint uq_notifications_dedupe unique (dedupe_key)
);
create index ix_notifications_pending on notifications (bot, status, priority, send_after);
create index ix_notifications_user_pending on notifications (user_id, status);
create index ix_notifications_in_app on notifications (user_id, channel, id);
create index ix_notifications_created on notifications (created_at);

create table announcements (
    id            bigint generated always as identity primary key,
    school_id     bigint       references schools (id),
    class_id      bigint,
    district_id   integer      references districts (id),
    province_id   smallint     references provinces (id),
    audience      varchar(10)  not null,
    title         varchar(200) not null,
    body          varchar(4000) not null,
    send_telegram boolean      not null default false,
    created_by    bigint       not null references users (id),
    created_at    timestamp with time zone not null default now(),
    updated_by    bigint       references users (id),
    updated_at    timestamp with time zone,
    removed_by    bigint       references users (id),
    removed_at    timestamp with time zone,
    version       integer      not null default 0,
    constraint fk_announcements_class foreign key (class_id, school_id) references classes (id, school_id),
    constraint ck_announcements_audience check (audience in ('ALL', 'STAFF', 'PARENTS', 'STUDENTS')),
    constraint ck_announcements_target check ((case when school_id is null then 0 else 1 end)
        + (case when district_id is null then 0 else 1 end) + (case when province_id is null then 0 else 1 end) <= 1),
    constraint ck_announcements_class check (class_id is null or school_id is not null)
);
create index ix_announcements_school on announcements (school_id, created_at);
create index ix_announcements_district on announcements (district_id, created_at);
create index ix_announcements_province on announcements (province_id, created_at);
create index ix_announcements_created on announcements (created_at);

insert into system_settings (setting_key, setting_value, description) values
    ('absence_alert_delay_minutes', '30',
     'Absence alerts go out this many minutes after the sheet is saved; a correction before then counts (PM 2026-12-09)');

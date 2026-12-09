-- req: S6-T01, FR-ATT-007, FR-PAR-001/004/005, FR-AUTH-006, FR-COM-001..003, BR-027, BR-058, BR-063 — DB design §4.12
-- Sprint 6 data model: outgoing messages (Telegram and in-app), announcements, Telegram link details.
-- H2 copy: src/test/resources/db/h2/V76__communication.sql (tables only; no partial indexes, no RLS).
--
-- How messages are made (ADR-010): a user action never writes messages for other people. Saving attendance,
-- publishing results or posting an announcement queues a job (jobs table, same transaction); the job runs in the
-- worker with system scope, reads the final state and writes the `notifications` rows; the Telegram sender sends
-- them. So the row-level security rule below allows writes by system sessions only, and reads of one's own rows.

-- ---------------------------------------------------------------------------
-- Users: Telegram link details (telegram_chat_id exists since V4) and the announcement read mark
-- ---------------------------------------------------------------------------
alter table users add column telegram_linked_at timestamptz;
-- Telegram allows ~30 messages/s per bot. One bot for the pilot (PM 2026-12-09); several bots can later each serve
-- a group of schools: the bot that linked a chat is the only one that may write to it.
alter table users add column telegram_bot smallint not null default 1;
alter table users add constraint ck_users_telegram_bot check (telegram_bot between 1 and 50);
-- In-app: announcements newer than this are "unread" (one column instead of one row per reader and announcement:
-- a province announcement reaches hundreds of thousands of users).
alter table users add column announcements_read_at timestamptz;

-- The bot finds a link code by its hash (it does not know the user yet). Small: only codes not used yet.
create index ix_verification_codes_link on verification_codes (code_hash)
    where purpose = 'TELEGRAM_LINK' and used_at is null;

-- ---------------------------------------------------------------------------
-- Outgoing messages (DB §4.12): Telegram messages and in-app notifications. No SMS (BR-058).
-- Not partitioned: the sender reads only PENDING rows through a tiny partial index, the in-app list reads one
-- user's rows; old rows are deleted by the retention job (Sprint 7). ADR-010 has the sizing.
-- ---------------------------------------------------------------------------
create table notifications (
    id           bigint generated always as identity primary key,
    user_id      bigint       references users (id),          -- recipient; null only for a bot reply to an unlinked chat
    chat_id      bigint,                                      -- set only for a reply to a chat without a user
    channel      varchar(10)  not null,
    bot          smallint     not null default 1,
    -- 0 interactive (bot replies, reset codes) · 1 absence alert · 2 results ready · 3 announcement (ADR-007 #6)
    priority     smallint     not null,
    kind         varchar(30)  not null,
    message      text,                                        -- rendered in the recipient's language; cleared for codes once sent
    status       varchar(10)  not null default 'PENDING',
    attempts     smallint     not null default 0,
    send_after   timestamptz  not null default now(),        -- next try (back-off, Telegram retry_after)
    last_error   varchar(200),
    related_type varchar(30),                                 -- e.g. ATTENDANCE, RESULT_PUBLICATION, ANNOUNCEMENT
    related_id   bigint,
    dedupe_key   varchar(120),                                -- e.g. one absence alert per child, recipient and day
    created_at   timestamptz  not null default now(),
    sent_at      timestamptz,
    read_at      timestamptz,                                 -- in-app only
    constraint ck_notifications_channel check (channel in ('TELEGRAM', 'IN_APP')),
    constraint ck_notifications_status check (status in ('PENDING', 'SENT', 'FAILED', 'CANCELLED')),
    constraint ck_notifications_priority check (priority between 0 and 3),
    constraint ck_notifications_kind check (kind in ('BOT_REPLY', 'PASSWORD_RESET_CODE', 'ABSENCE_ALERT',
        'RESULTS_READY', 'ANNOUNCEMENT', 'TELEGRAM_LINKED')),
    constraint ck_notifications_recipient check (user_id is not null or (chat_id is not null and channel = 'TELEGRAM')),
    constraint ck_notifications_in_app check (channel = 'TELEGRAM' or (user_id is not null and status in ('SENT', 'CANCELLED'))),
    constraint ck_notifications_bot check (bot between 1 and 50),
    -- a job that runs twice (retry, a second save) never queues the same message twice
    constraint uq_notifications_dedupe unique (dedupe_key)
);
-- the Telegram sender: waiting messages of one bot, most urgent first (stays tiny: sent rows leave the index)
create index ix_notifications_pending on notifications (bot, priority, send_after)
    where status = 'PENDING' and channel = 'TELEGRAM';
-- unlinking / a chat that blocked the bot: cancel that user's waiting messages
create index ix_notifications_user_pending on notifications (user_id) where status = 'PENDING';
-- the bell: my in-app notifications, newest first (keyset paging on id), and the unread count
create index ix_notifications_in_app on notifications (user_id, id desc) where channel = 'IN_APP';
create index ix_notifications_unread on notifications (user_id) where channel = 'IN_APP' and read_at is null;
-- retention (Sprint 7): oldest first
create index ix_notifications_created on notifications (created_at);

-- ---------------------------------------------------------------------------
-- Announcements (FR-COM-001, BR-063). Target: one class, one school, one district, one province, or the whole
-- country (all empty). Audience: everyone, staff, parents or students of that target.
-- ---------------------------------------------------------------------------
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
    created_at    timestamptz  not null default now(),
    updated_by    bigint       references users (id),
    updated_at    timestamptz,
    removed_by    bigint       references users (id),
    removed_at    timestamptz,
    version       integer      not null default 0,
    constraint fk_announcements_class foreign key (class_id, school_id) references classes (id, school_id),
    constraint ck_announcements_audience check (audience in ('ALL', 'STAFF', 'PARENTS', 'STUDENTS')),
    constraint ck_announcements_target check (num_nonnulls(school_id, district_id, province_id) <= 1),
    constraint ck_announcements_class check (class_id is null or school_id is not null)
);
-- "announcements for me": the latest of my schools, my district, my province and the whole country
create index ix_announcements_school on announcements (school_id, created_at desc) where removed_at is null;
create index ix_announcements_district on announcements (district_id, created_at desc)
    where removed_at is null and district_id is not null;
create index ix_announcements_province on announcements (province_id, created_at desc)
    where removed_at is null and province_id is not null;
create index ix_announcements_national on announcements (created_at desc)
    where removed_at is null and school_id is null and district_id is null and province_id is null;

insert into system_settings (setting_key, setting_value, description) values
    ('absence_alert_delay_minutes', '30',
     'Absence alerts go out this many minutes after the sheet is saved; a correction before then counts (PM 2026-12-09)');

-- ---------------------------------------------------------------------------
-- Row-level security
-- ---------------------------------------------------------------------------

-- Messages: each user reads (and marks read) only their own; only system sessions (jobs, sender) write them.
alter table notifications enable row level security;
create policy notifications_system on notifications
    using (app_scope_all()) with check (app_scope_all());
create policy notifications_own_read on notifications for select
    using (user_id = app_user_id());
create policy notifications_own_mark on notifications for update
    using (user_id = app_user_id() and channel = 'IN_APP') with check (user_id = app_user_id() and channel = 'IN_APP');

-- Announcements: who may write is the scope of the target (a school's staff, an officer of the district or
-- province, nationwide roles for the whole country); BR-063. Reading: staff of the school, families of the
-- school's children; announcements of a district, province or the country carry no personal data and are read by
-- anyone logged in (the service still filters by audience and by the reader's place).
create or replace function app_can_manage_announcement(p_school_id bigint, p_district_id integer, p_province_id integer)
returns boolean
language sql
stable
as $$
    select case
        when p_school_id is not null then app_can_see_school_id(p_school_id)
        when p_district_id is not null then app_scope_all()
            or p_district_id::bigint = any (app_ids('app.district_ids'))
            or exists (select 1 from districts d where d.id = p_district_id
                       and d.province_id::bigint = any (app_ids('app.province_ids')))
        when p_province_id is not null then app_scope_all()
            or p_province_id::bigint = any (app_ids('app.province_ids'))
        else app_scope_all()
    end
$$;

alter table announcements enable row level security;
create policy announcements_staff on announcements
    using (not app_family() and app_can_manage_announcement(school_id, district_id, province_id))
    with check (not app_family() and app_can_manage_announcement(school_id, district_id, province_id));
create policy announcements_area_read on announcements for select
    using (school_id is null);
create policy announcements_family_read on announcements for select
    using (app_family() and school_id = any ((select app_family_school_ids())::bigint[]));

-- req: CX-3-04 (cross-validation round 1)
-- Telegram resends an update until the webhook answers 200. Each update ID is recorded here in the same transaction
-- that queues its job, so a crash between "seen" and "queued" can no longer drop an update: either both are saved
-- or neither, and Telegram's resend is handled. Rows older than two days are removed by the nightly retention job.
create table telegram_seen_updates (
    id         bigint      generated always as identity primary key,
    bot        smallint    not null,
    update_id  bigint      not null,
    seen_at    timestamptz not null default now(),
    constraint uq_telegram_seen_updates unique (bot, update_id)
);
create index ix_telegram_seen_updates_seen on telegram_seen_updates (seen_at);

alter table telegram_seen_updates enable row level security;
create policy telegram_seen_updates_system on telegram_seen_updates
    using (app_scope_all()) with check (app_scope_all());

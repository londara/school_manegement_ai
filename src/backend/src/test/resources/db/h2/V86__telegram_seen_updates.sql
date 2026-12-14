-- req: CX-3-04 (cross-validation round 1). H2 copy of the PostgreSQL migration, without row-level security.
create table telegram_seen_updates (
    id         bigint      generated always as identity primary key,
    bot        smallint    not null,
    update_id  bigint      not null,
    seen_at    timestamp with time zone not null default now(),
    constraint uq_telegram_seen_updates unique (bot, update_id)
);
create index ix_telegram_seen_updates_seen on telegram_seen_updates (seen_at);

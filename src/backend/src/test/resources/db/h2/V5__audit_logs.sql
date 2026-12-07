-- req: CONST-TECH-04 — H2 copy of db/migration/V5 (no partitions; jsonb stored as text in H2).

create table audit_logs (
    id         bigint generated always as identity,
    created_at timestamp with time zone not null default current_timestamp,
    user_id    bigint,
    school_id  bigint,
    request_id varchar(64),
    action     varchar(30)  not null,
    table_name varchar(63)  not null,
    record_id  bigint,
    reason     varchar(500),
    old_data   varchar(100000),
    new_data   varchar(100000),
    prev_hash  char(64),
    hash       char(64)     not null,
    primary key (id, created_at)
);
create index ix_audit_logs_table_record on audit_logs (table_name, record_id);
create index ix_audit_logs_user_created on audit_logs (user_id, created_at);

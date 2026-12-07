-- req: FR-OPS-001, BR-056, NFR-OPS-AUDIT — ADR-005
-- Append-only audit log, partitioned by month, hash chain for tamper evidence.
-- Kept 5 years (2 years online, then archived). The app role may only INSERT and SELECT (see V60).

create table audit_logs (
    id         bigint generated always as identity,
    created_at timestamptz  not null default now(),
    user_id    bigint,                        -- no FK: records outlive user changes
    school_id  bigint,
    request_id varchar(64),
    action     varchar(30)  not null,         -- INSERT / UPDATE / DELETE / LOCK / UNLOCK / PUBLISH ...
    table_name varchar(63)  not null,
    record_id  bigint,
    reason     varchar(500),
    old_data   jsonb,                         -- changed fields only; sensitive fields stored as "[encrypted]"
    new_data   jsonb,
    prev_hash  char(64),
    hash       char(64)     not null,         -- sha256(prev_hash + row), verified nightly
    primary key (id, created_at)
) partition by range (created_at);

create table audit_logs_default partition of audit_logs default;
select ensure_monthly_partitions('audit_logs', 12);

create index ix_audit_logs_table_record on audit_logs (table_name, record_id);
create index ix_audit_logs_user_created on audit_logs (user_id, created_at);
create index ix_audit_logs_created_brin on audit_logs using brin (created_at);

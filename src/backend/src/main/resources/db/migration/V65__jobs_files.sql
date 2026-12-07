-- req: FR-OPS-002, API §7 / §9.21, ADR-007 (amended 2026-12-03: PostgreSQL queue), ADR-002 (SeaweedFS / S3)
-- Background jobs (the queue itself) and stored files (uploads, reports, exports).
-- H2 copy: src/test/resources/db/h2/V65__jobs_files.sql

create table files (
    id            bigint generated always as identity primary key,
    storage_key   varchar(300) not null unique,   -- object key in S3 / path under the local folder
    file_name     varchar(255) not null,          -- name shown on download
    content_type  varchar(100) not null,
    size_bytes    bigint       not null,
    sha256        char(64)     not null,
    purpose       varchar(30)  not null,
    owner_user_id bigint       references users (id),
    school_id     bigint       references schools (id),
    created_at    timestamptz  not null default now(),
    expires_at    timestamptz,                    -- removed by the retention job after this
    constraint ck_files_purpose check (purpose in ('IMPORT_UPLOAD', 'IMPORT_REPORT', 'EXPORT', 'TEMPLATE')),
    constraint ck_files_size check (size_bytes >= 0)
);
create index ix_files_owner on files (owner_user_id);
create index ix_files_expires on files (expires_at);

-- The queue: workers take QUEUED rows with FOR UPDATE SKIP LOCKED (no Redis Streams needed).
create table jobs (
    id               bigint generated always as identity primary key,
    job_type         varchar(40)  not null,
    status           varchar(20)  not null default 'QUEUED',
    school_id        bigint       references schools (id),
    requested_by     bigint       references users (id),     -- null for system jobs
    payload          text         not null,                   -- JSON
    progress         smallint     not null default 0,
    progress_message varchar(200),
    attempts         smallint     not null default 0,
    max_attempts     smallint     not null default 3,
    run_after        timestamptz  not null default now(),     -- retry back-off
    locked_by        varchar(100),                            -- worker instance
    locked_at        timestamptz,
    heartbeat_at     timestamptz,                             -- stuck-job detection
    result           text,                                    -- JSON summary
    result_file_id   bigint       references files (id),
    error_code       varchar(60),
    error_detail     varchar(500),
    created_at       timestamptz  not null default now(),
    started_at       timestamptz,
    finished_at      timestamptz,
    constraint ck_jobs_status check (status in ('QUEUED', 'RUNNING', 'SUCCEEDED', 'FAILED', 'CANCELLED')),
    constraint ck_jobs_progress check (progress between 0 and 100),
    constraint ck_jobs_attempts check (attempts >= 0 and max_attempts >= 1)
);
-- Workers poll only waiting jobs: a small partial index stays fast however many finished jobs exist.
create index ix_jobs_ready on jobs (run_after) where status = 'QUEUED';
create index ix_jobs_running on jobs (heartbeat_at) where status = 'RUNNING';
create index ix_jobs_requested_by on jobs (requested_by, created_at);

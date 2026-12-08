-- req: ADR-005 #2, NFR-PERF-03, S4-T09 — found by the month-end score load test (S4-T09).
-- Every audited change reads the last entry of its school's chain for the day (AuditService.previousHash). Without
-- an index on the chain key that scanned the whole month partition and sorted the school's day (16 ms for 82,000
-- rows on the load database; tens of millions of rows a month at national scale), while the school's chain lock
-- was held. The nightly chain check (verifyDay) reads the same key and range.
-- H2 copy: src/test/resources/db/h2/V72__audit_chain_index.sql
create index ix_audit_logs_chain on audit_logs ((coalesce(school_id, 0)), created_at desc, id desc);

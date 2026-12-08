-- req: ADR-005 #2, S4-T09 — H2 copy of V72 (H2 has no expression indexes: a plain index on the same columns).
create index ix_audit_logs_chain on audit_logs (school_id, created_at, id);

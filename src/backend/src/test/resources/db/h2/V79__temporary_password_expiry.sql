-- req: S7-T03 (RA-5-06), FR-AUTH-003, BR-054 — H2 copy of db/migration/V79
alter table users add column temporary_password_expires_at timestamp with time zone;

-- a login with an expired temporary password is recorded with its own reason
alter table login_history drop constraint ck_login_history_reason;
alter table login_history add constraint ck_login_history_reason check (failure_reason in
    ('WRONG_PASSWORD', 'LOCKED', 'DISABLED', 'UNKNOWN_USER', 'TEMP_PASSWORD_EXPIRED'));

-- req: S7-T03 (RA-5-06), FR-AUTH-003, BR-054
-- Temporary passwords (new logins, resets by an administrator or a school) stop working after a set time
-- (app.security.password.temporary-ttl, default 72 h); the school or administrator issues a new one. Empty: no
-- limit (the first super admin from the environment; temporary passwords issued before this migration).
-- H2 copy: src/test/resources/db/h2/V79__temporary_password_expiry.sql
alter table users add column temporary_password_expires_at timestamptz;

-- a login with an expired temporary password is recorded with its own reason
alter table login_history drop constraint ck_login_history_reason;
alter table login_history add constraint ck_login_history_reason check (failure_reason in
    ('WRONG_PASSWORD', 'LOCKED', 'DISABLED', 'UNKNOWN_USER', 'TEMP_PASSWORD_EXPIRED'));

-- req: MN-08 (release review)
-- Students whose class S fields (ID Poor, disability) could not be decrypted during a report refresh, for example
-- after a bad key rotation. A run with any of them is FAILED, so national counts never drop silently.
alter table report_refresh_runs add column sensitive_unreadable integer not null default 0;

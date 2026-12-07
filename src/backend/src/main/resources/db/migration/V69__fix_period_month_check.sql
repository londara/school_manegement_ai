-- req: FR-ADM-005, S3-T01 — fix found by the first PostgreSQL test run in CI.
-- V62's check let a MONTHLY_TEST without a month through: "period_month between 1 and 12" is NULL (unknown)
-- when the month is empty, and a CHECK only rejects FALSE. The services always required the month, so no bad
-- rows can exist; this makes the database say the same.
-- H2 copy: src/test/resources/db/h2/V69__fix_period_month_check.sql
alter table assessment_periods drop constraint ck_assessment_periods_month;
alter table assessment_periods add constraint ck_assessment_periods_month check (
    (period_type = 'MONTHLY_TEST' and period_month is not null and period_month between 1 and 12)
    or (period_type = 'SEMESTER_EXAM' and period_month is null));

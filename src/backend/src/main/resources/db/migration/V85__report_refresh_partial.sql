-- req: N-06 (release re-review)
-- A run where a few class S values could not be read (at most 1 % of the students) ends PARTIAL instead of FAILED:
-- the affected schools keep their previous ID Poor and disability counts, and everything else is fresh.
alter table report_refresh_runs drop constraint ck_report_refresh_runs_status;
alter table report_refresh_runs add constraint ck_report_refresh_runs_status
    check (status in ('RUNNING', 'SUCCEEDED', 'PARTIAL', 'FAILED'));

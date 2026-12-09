-- req: S5-T06, S5-T13 — shared report book PDFs, and hardening of the family lookups.
--
-- (1) A student's report book PDF is shared: staff of the school and the family download the same file. A
--     REPORT_BOOK file can be read by whoever can read its report_book_files row (that table has the staff and the
--     family rules); every other file stays owner only (files_owner). ix_report_book_files_file finds the row.
--     (This policy was first appended to V74 after V74 had been pushed; databases that ran V74 would have failed
--     Flyway's checksum check — S5-T13 review. V74 is back to its pushed content and the policy lives here.)
create policy files_report_book_read on files for select
    using (purpose = 'REPORT_BOOK' and exists (select 1 from report_book_files b where b.file_id = files.id));

-- (2) Owner-rights functions resolve names in public first, never in a session's temporary schema (pg_temp is
--     otherwise searched first for tables): a temporary table called "guardians" can never stand in for the real one.
alter function app_family_student_ids() set search_path = public, pg_temp;
alter function app_family_enrollment_ids() set search_path = public, pg_temp;
alter function app_family_class_ids() set search_path = public, pg_temp;
alter function app_family_school_ids() set search_path = public, pg_temp;
alter function app_family_sees_score(bigint, bigint, integer) set search_path = public, pg_temp;
alter function app_homeroom_name(bigint) set search_path = public, pg_temp;

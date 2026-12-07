-- req: NFR-PERF-01, NFR-SCALE (keyset paging), Sprint 2 code review finding 8
-- School lists page with "where school_id = ? and id > ? order by id": an index on (school_id, id) reads one
-- page directly instead of sorting the whole school on every page.
-- H2 copy: src/test/resources/db/h2/V67__list_paging_indexes.sql
drop index if exists ix_students_school;
create index ix_students_school_id on students (school_id, id);

drop index if exists ix_school_staff_current;
create index ix_school_staff_current on school_staff (school_id, id) where end_date is null;

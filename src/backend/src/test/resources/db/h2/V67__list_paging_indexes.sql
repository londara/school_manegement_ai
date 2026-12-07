-- req: NFR-PERF-01 — H2 copy of V67 (H2 has no partial indexes: the staff index covers all rows).
drop index if exists ix_students_school;
create index ix_students_school_id on students (school_id, id);
create index ix_school_staff_current on school_staff (school_id, id);

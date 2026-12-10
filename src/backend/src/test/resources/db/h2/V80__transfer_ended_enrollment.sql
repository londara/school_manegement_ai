-- req: S7-T04 — H2 copy of db/migration/V80 (no trigram index in H2)
alter table student_transfers add column ended_enrollment boolean not null default false;

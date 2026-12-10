-- req: S7-T04, FR-TRF-001..004, BR-010..014
-- H2 copy: src/test/resources/db/h2/V80__transfer_ended_enrollment.sql (without the trigram index)
--
-- A transfer request ends the student's ACTIVE enrollment (TRANSFERRED_OUT, or COMPLETED for a level change). When
-- the transfer is cancelled or rejected, that enrollment becomes ACTIVE again — but only if this transfer ended it:
-- a request made between school years points at an enrollment that had already ended (COMPLETED by promotion), and
-- that one must stay as it is.
alter table student_transfers add column ended_enrollment boolean not null default false;

-- The sending school picks the receiving school from all schools of the country by name (Khmer or English) or EMIS
-- code: the Khmer name already has a trigram index (V3), the English one gets it here (10,000+ schools).
create index ix_schools_name_en_trgm on schools using gin (name_en gin_trgm_ops);

-- The transfer lists page newest first by ID ("where to_school_id = ? and id < ? order by id desc"): indexes in that
-- order, so a page reads only its rows (V78 had them by requested_at).
drop index if exists ix_student_transfers_incoming;
drop index if exists ix_student_transfers_from;
drop index if exists ix_student_transfers_to;
create index ix_student_transfers_incoming on student_transfers (to_school_id, id desc) where status = 'REQUESTED';
create index ix_student_transfers_from on student_transfers (from_school_id, id desc);
create index ix_student_transfers_to on student_transfers (to_school_id, id desc);

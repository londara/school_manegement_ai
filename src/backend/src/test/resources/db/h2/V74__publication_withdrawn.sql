-- H2 copy of V74 (tables only; row-level security is PostgreSQL only).
alter table result_publications add column withdrawn_at timestamp with time zone;
create index ix_student_results_id on student_results (id);
-- app_homeroom_name: an owner-rights function on PostgreSQL; here a Java stand-in
create alias app_homeroom_name for 'kh.sms.support.H2Functions.homeroomName';

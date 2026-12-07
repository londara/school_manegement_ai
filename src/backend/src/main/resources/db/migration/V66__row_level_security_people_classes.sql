-- req: NFR-SEC-ACCESS (layer 3), ADR-004 §2.2 #1, BR-050 — row-level security for the Sprint 2 tables.
-- Same model as V61: the app sets app.scope / app.school_ids / app.district_ids / app.province_ids /
-- app.user_id per transaction; the owner role (migrations) and superusers bypass RLS.
-- PostgreSQL only (no H2 copy). National data (calendar, curriculum, subjects) has no RLS: everybody reads
-- it and only nationwide roles may write it (checked by the services).

-- Can the current user see this school? Reads schools, whose own RLS policy already applies the
-- district / province scope, so the check stays in one place.
create or replace function app_can_see_school_id(p_school_id bigint)
returns boolean
language sql
stable
as $$
    select app_scope_all()
        or p_school_id = any (app_ids('app.school_ids'))
        or exists (select 1 from schools s where s.id = p_school_id)
$$;

create or replace function app_user_id()
returns bigint
language sql
stable
as $$
    select nullif(current_setting('app.user_id', true), '')::bigint
$$;

-- Tables owned by a school -------------------------------------------------
alter table school_staff enable row level security;
create policy school_staff_scope on school_staff
    using (app_can_see_school_id(school_id)) with check (app_can_see_school_id(school_id));

alter table students enable row level security;
create policy students_scope on students
    using (app_can_see_school_id(school_id)) with check (app_can_see_school_id(school_id));

alter table classes enable row level security;
create policy classes_scope on classes
    using (app_can_see_school_id(school_id)) with check (app_can_see_school_id(school_id));

alter table enrollments enable row level security;
create policy enrollments_scope on enrollments
    using (app_can_see_school_id(school_id)) with check (app_can_see_school_id(school_id));

alter table teaching_assignments enable row level security;
create policy teaching_assignments_scope on teaching_assignments
    using (app_can_see_school_id(school_id)) with check (app_can_see_school_id(school_id));

-- Staff: visible when registered by a visible school, assigned to one, or one's own record.
-- (registered_school_id also lets INSERT ... RETURNING pass before the first assignment exists.)
alter table staff enable row level security;
create policy staff_read on staff for select
    using (app_can_see_school_id(registered_school_id) or user_id = app_user_id()
           or exists (select 1 from school_staff ss where ss.staff_id = staff.id));
create policy staff_insert on staff for insert
    with check (app_can_see_school_id(registered_school_id));
create policy staff_update on staff for update
    using (app_can_see_school_id(registered_school_id)
           or exists (select 1 from school_staff ss where ss.staff_id = staff.id));

-- Student-owned rows follow the student (the subquery only sees students the user may see).
alter table student_guardians enable row level security;
create policy student_guardians_scope on student_guardians
    using (exists (select 1 from students s where s.id = student_id))
    with check (exists (select 1 from students s where s.id = student_id));

alter table student_code_changes enable row level security;
create policy student_code_changes_scope on student_code_changes
    using (exists (select 1 from students s where s.id = student_id))
    with check (exists (select 1 from students s where s.id = student_id));

-- Guardians: visible when registered by a visible school, linked to a visible student, or own record
-- (parent login, Sprint 5).
alter table guardians enable row level security;
create policy guardians_read on guardians for select
    using (app_can_see_school_id(registered_school_id) or user_id = app_user_id()
           or exists (select 1 from student_guardians sg where sg.guardian_id = guardians.id));
create policy guardians_insert on guardians for insert
    with check (app_can_see_school_id(registered_school_id));
create policy guardians_update on guardians for update
    using (app_can_see_school_id(registered_school_id)
           or exists (select 1 from student_guardians sg where sg.guardian_id = guardians.id));

-- Jobs and files: the requester (or a system / nationwide session) only.
alter table jobs enable row level security;
create policy jobs_owner on jobs
    using (app_scope_all() or requested_by = app_user_id())
    with check (app_scope_all() or requested_by = app_user_id());

alter table files enable row level security;
create policy files_owner on files
    using (app_scope_all() or owner_user_id = app_user_id())
    with check (app_scope_all() or owner_user_id = app_user_id());

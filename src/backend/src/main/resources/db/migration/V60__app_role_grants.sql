-- req: ADR-004 §2.2 #1, ADR-005 #4 — least privilege for the application role.
-- Migrations run as the owner role (sms_owner). The app connects as sms_app with data access only:
--   * no DDL, no access to the Flyway history table
--   * audit_logs and login_history: INSERT + SELECT only (append-only), also on every partition
-- When sms_app does not exist (e.g. a throw-away test database) nothing happens.

do $$
declare
    part record;
begin
    if exists (select 1 from pg_roles where rolname = 'sms_app') then
        grant usage on schema public to sms_app;
        grant select, insert, update, delete on all tables in schema public to sms_app;
        grant usage, select on all sequences in schema public to sms_app;

        revoke update, delete, truncate on audit_logs, login_history from sms_app;
        for part in
            select c.relname
            from pg_inherits i
            join pg_class c on c.oid = i.inhrelid
            join pg_class p on p.oid = i.inhparent
            where p.relname in ('audit_logs', 'login_history')
        loop
            execute format('revoke update, delete, truncate on %I from sms_app', part.relname);
        end loop;

        revoke all on flyway_schema_history from sms_app;

        -- Tables created by later migrations get data access automatically.
        alter default privileges in schema public grant select, insert, update, delete on tables to sms_app;
        alter default privileges in schema public grant usage, select on sequences to sms_app;
    end if;
end
$$;

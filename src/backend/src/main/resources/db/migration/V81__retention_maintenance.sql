-- req: S7-T09, NFR-OPS-RET, ADR-005 #4 — retention of the append-only login history and partitions made ahead.
-- The application role may not delete from login_history (append-only, V60) nor run DDL. Two narrow functions,
-- owned by the migration owner, do exactly this and nothing else; the nightly retention job calls them.

-- Login history older than the cutoff: whole monthly partitions ending at or before it are dropped, and old rows
-- that fell into the default partition are deleted. Returns the number of rows removed.
create or replace function app_purge_login_history(cutoff timestamptz)
returns bigint
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
    part    record;
    upper_b timestamptz;
    n       bigint;
    total   bigint := 0;
begin
    for part in
        select c.relname
        from pg_inherits i
        join pg_class c on c.oid = i.inhrelid
        join pg_class p on p.oid = i.inhparent
        where p.relname = 'login_history' and c.relname ~ '^login_history_p[0-9]{6}$'
    loop
        upper_b := (to_date(substring(part.relname from '[0-9]{6}$'), 'YYYYMM') + interval '1 month')::timestamptz;
        if upper_b <= cutoff then
            execute format('select count(*) from %I', part.relname) into n;
            execute format('drop table %I', part.relname);
            total := total + n;
        end if;
    end loop;
    delete from login_history_default where created_at < cutoff;
    get diagnostics n = row_count;
    return total + n;
end
$$;

-- Monthly partitions three months ahead for the audit log and the login history (rows otherwise fall into the
-- default partition once the months made at install time run out).
create or replace function app_ensure_partitions()
returns void
language plpgsql
security definer
set search_path = public, pg_temp
as $$
begin
    -- a month whose rows already sit in the default partition cannot get its own partition: warn, go on
    begin
        perform ensure_monthly_partitions('audit_logs', 3);
    exception when others then
        raise warning 'audit_logs partitions: %', sqlerrm;
    end;
    begin
        perform ensure_monthly_partitions('login_history', 3);
    exception when others then
        raise warning 'login_history partitions: %', sqlerrm;
    end;
end
$$;

revoke all on function app_purge_login_history(timestamptz) from public;
revoke all on function app_ensure_partitions() from public;
do $$
begin
    if exists (select 1 from pg_roles where rolname = 'sms_app') then
        grant execute on function app_purge_login_history(timestamptz) to sms_app;
        grant execute on function app_ensure_partitions() to sms_app;
    end if;
end
$$;

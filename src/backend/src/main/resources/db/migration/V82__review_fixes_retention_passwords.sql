-- req: S7-T14 security review — S7-SEC-03 (login history purge bounded), S7-SEC-05 (old temporary passwords expire).

-- S7-SEC-03: the purge may never remove login history younger than one year (PM 2026-12-10: login history kept
-- 365 days), whatever cutoff the caller passes. The application role cannot delete login history itself (V60);
-- this function is its only way, so it must not be able to wipe recent evidence.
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
    cutoff := least(cutoff, now() - interval '365 days');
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
    raise log 'app_purge_login_history: % rows before %', total + n, cutoff;
    return total + n;
end
$$;

-- S7-SEC-05: temporary passwords given out before V79 had no end. Accounts still waiting for their first change get
-- the 72 hours from now. Nationwide (SYSTEM) accounts are left alone: the first super admin has no limit (S7-T03).
update users u
set temporary_password_expires_at = now() + interval '72 hours'
where u.must_change_password
  and u.temporary_password_expires_at is null
  and not exists (select 1 from user_roles r where r.user_id = u.id and r.scope_type = 'SYSTEM');

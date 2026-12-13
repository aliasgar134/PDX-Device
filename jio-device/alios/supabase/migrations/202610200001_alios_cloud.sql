begin;

create table if not exists public.alios_apk_releases (
  id uuid primary key default gen_random_uuid(),
  owner_id uuid not null references auth.users(id) on delete cascade,
  storage_path text not null unique,
  idempotency_key uuid not null,
  version_code integer not null check (version_code between 1 and 1000000),
  version_name text not null check (version_name ~ '^[0-9][A-Za-z0-9.+_-]{0,31}$'),
  sha256 text not null check (sha256 ~ '^[0-9a-f]{64}$'),
  size_bytes bigint not null check (size_bytes between 1024 and 262144000),
  min_api integer not null check (min_api between 23 and 100),
  status text not null default 'pending' check (status in ('pending', 'published', 'revoked')),
  created_at timestamptz not null default now(),
  published_at timestamptz,
  unique (owner_id, idempotency_key),
  unique (owner_id, version_code)
);

create table if not exists public.alios_commands (
  id uuid primary key default gen_random_uuid(),
  owner_id uuid not null references auth.users(id) on delete cascade,
  action text not null check (action in ('publish_release', 'revoke_release')),
  release_id uuid not null references public.alios_apk_releases(id) on delete cascade,
  idempotency_key uuid not null,
  status text not null default 'pending' check (status in ('pending', 'executed', 'expired', 'rejected')),
  issued_at timestamptz not null default now(),
  expires_at timestamptz not null default (now() + interval '60 seconds'),
  executed_at timestamptz,
  result jsonb,
  unique (owner_id, idempotency_key),
  check (expires_at <= issued_at + interval '60 seconds')
);

create table if not exists public.alios_audit_log (
  id bigint generated always as identity primary key,
  owner_id uuid not null references auth.users(id) on delete cascade,
  action text not null check (length(action) between 1 and 80),
  subject_type text not null check (length(subject_type) between 1 and 40),
  subject_id uuid,
  details jsonb not null default '{}'::jsonb check (jsonb_typeof(details) = 'object'),
  created_at timestamptz not null default now()
);

create table if not exists public.alios_rate_limits (
  owner_id uuid not null references auth.users(id) on delete cascade,
  bucket text not null check (length(bucket) between 1 and 80),
  window_started_at timestamptz not null,
  request_count integer not null check (request_count >= 0),
  primary key (owner_id, bucket)
);

alter table public.alios_apk_releases enable row level security;
alter table public.alios_commands enable row level security;
alter table public.alios_audit_log enable row level security;
alter table public.alios_rate_limits enable row level security;

drop policy if exists alios_releases_owner_select on public.alios_apk_releases;
create policy alios_releases_owner_select on public.alios_apk_releases
  for select to authenticated using (owner_id = auth.uid());

grant select on public.alios_apk_releases to authenticated;
grant select, insert, update on public.alios_apk_releases, public.alios_commands to service_role;
grant select, insert on public.alios_audit_log to service_role;
grant usage, select on sequence public.alios_audit_log_id_seq to service_role;
grant select, insert, update on public.alios_rate_limits to service_role;

insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values ('alios-apks', 'alios-apks', false, 262144000,
        array['application/vnd.android.package-archive', 'application/octet-stream'])
on conflict (id) do update set
  name = excluded.name,
  public = false,
  file_size_limit = excluded.file_size_limit,
  allowed_mime_types = excluded.allowed_mime_types;

create or replace function public.alios_take_rate_limit(
  p_owner_id uuid,
  p_bucket text,
  p_limit integer,
  p_window_seconds integer
) returns boolean
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  v_count integer;
  v_now timestamptz := clock_timestamp();
begin
  if p_owner_id is null or p_bucket is null or length(p_bucket) < 1 or length(p_bucket) > 80
     or p_limit is null or p_limit < 1 or p_limit > 1000
     or p_window_seconds is null or p_window_seconds < 1 or p_window_seconds > 3600 then
    raise exception 'invalid rate limit arguments';
  end if;

  insert into public.alios_rate_limits as rl (owner_id, bucket, window_started_at, request_count)
  values (p_owner_id, p_bucket, v_now, 1)
  on conflict (owner_id, bucket) do update set
    window_started_at = case
      when rl.window_started_at <= v_now - make_interval(secs => p_window_seconds)
      then v_now else rl.window_started_at end,
    request_count = case
      when rl.window_started_at <= v_now - make_interval(secs => p_window_seconds)
      then 1 else rl.request_count + 1 end
  returning request_count into v_count;

  return v_count <= p_limit;
end;
$$;

create or replace function public.alios_issue_command(
  p_owner_id uuid,
  p_action text,
  p_release_id uuid,
  p_idempotency_key uuid
) returns jsonb
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  v_command public.alios_commands%rowtype;
  v_release public.alios_apk_releases%rowtype;
  v_issued timestamptz;
begin
  if p_owner_id is null or p_release_id is null or p_idempotency_key is null or p_action is null
     or p_action not in ('publish_release', 'revoke_release') then
    raise exception 'command is not allowlisted';
  end if;

  select * into v_command from public.alios_commands
    where owner_id = p_owner_id and idempotency_key = p_idempotency_key;
  if found then
    if v_command.action <> p_action or v_command.release_id <> p_release_id then
      raise exception 'idempotency key conflicts with an earlier command';
    end if;
    return to_jsonb(v_command);
  end if;

  select * into v_release from public.alios_apk_releases
    where id = p_release_id and owner_id = p_owner_id;
  if not found or v_release.status = 'revoked' then
    raise exception 'release is unavailable';
  end if;
  if not public.alios_take_rate_limit(p_owner_id, 'cloud-commands', 10, 60) then
    raise exception 'command rate limit exceeded';
  end if;

  v_issued := clock_timestamp();
  insert into public.alios_commands (owner_id, action, release_id, idempotency_key, issued_at, expires_at)
    values (p_owner_id, p_action, p_release_id, p_idempotency_key, v_issued, v_issued + interval '60 seconds')
    returning * into v_command;

  insert into public.alios_audit_log (owner_id, action, subject_type, subject_id, details)
    values (p_owner_id, 'command.issued', 'cloud_command', v_command.id,
            jsonb_build_object('command', p_action, 'release_id', p_release_id, 'expires_at', v_command.expires_at));

  return to_jsonb(v_command);
end;
$$;

create or replace function public.alios_execute_command(
  p_owner_id uuid,
  p_command_id uuid
) returns jsonb
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  v_command public.alios_commands%rowtype;
  v_release public.alios_apk_releases%rowtype;
  v_result jsonb;
begin
  select * into v_command from public.alios_commands
    where id = p_command_id and owner_id = p_owner_id for update;
  if not found then return jsonb_build_object('status', 'rejected'); end if;
  if v_command.status = 'executed' then return v_command.result; end if;
  if v_command.status = 'expired' then return jsonb_build_object('id', v_command.id, 'status', 'expired'); end if;
  if v_command.status <> 'pending' then return jsonb_build_object('id', v_command.id, 'status', 'rejected'); end if;

  if v_command.expires_at <= clock_timestamp() then
    update public.alios_commands set status = 'expired' where id = v_command.id;
    insert into public.alios_audit_log (owner_id, action, subject_type, subject_id, details)
      values (p_owner_id, 'command.expired', 'cloud_command', v_command.id,
              jsonb_build_object('command', v_command.action, 'release_id', v_command.release_id));
    return jsonb_build_object('id', v_command.id, 'status', 'expired');
  end if;

  select * into v_release from public.alios_apk_releases
    where id = v_command.release_id and owner_id = p_owner_id for update;
  if not found then
    update public.alios_commands set status = 'rejected' where id = v_command.id;
    insert into public.alios_audit_log (owner_id, action, subject_type, subject_id, details)
      values (p_owner_id, 'command.rejected', 'cloud_command', v_command.id,
              jsonb_build_object('reason', 'release_missing'));
    return jsonb_build_object('id', v_command.id, 'status', 'rejected');
  end if;

  if v_command.action = 'publish_release' then
    if v_release.status = 'pending' then
      update public.alios_apk_releases set status = 'published', published_at = clock_timestamp()
        where id = v_release.id and owner_id = p_owner_id;
    elsif v_release.status <> 'published' then
      update public.alios_commands set status = 'rejected' where id = v_command.id;
      insert into public.alios_audit_log (owner_id, action, subject_type, subject_id, details)
        values (p_owner_id, 'command.rejected', 'cloud_command', v_command.id,
                jsonb_build_object('reason', 'release_not_publishable'));
      return jsonb_build_object('id', v_command.id, 'status', 'rejected');
    end if;
  elsif v_command.action = 'revoke_release' then
    update public.alios_apk_releases set status = 'revoked'
      where id = v_release.id and owner_id = p_owner_id and status <> 'revoked';
  else
    update public.alios_commands set status = 'rejected' where id = v_command.id;
    return jsonb_build_object('id', v_command.id, 'status', 'rejected');
  end if;

  v_result := jsonb_build_object('id', v_command.id, 'status', 'executed', 'action', v_command.action,
                                 'release_id', v_command.release_id);
  update public.alios_commands set status = 'executed', executed_at = clock_timestamp(), result = v_result
    where id = v_command.id;
  insert into public.alios_audit_log (owner_id, action, subject_type, subject_id, details)
    values (p_owner_id, 'command.executed', 'cloud_command', v_command.id,
            jsonb_build_object('command', v_command.action, 'release_id', v_command.release_id));
  return v_result;
end;
$$;

revoke all on function public.alios_take_rate_limit(uuid, text, integer, integer) from public, anon, authenticated;
revoke all on function public.alios_issue_command(uuid, text, uuid, uuid) from public, anon, authenticated;
revoke all on function public.alios_execute_command(uuid, uuid) from public, anon, authenticated;
grant execute on function public.alios_take_rate_limit(uuid, text, integer, integer) to service_role;
grant execute on function public.alios_issue_command(uuid, text, uuid, uuid) to service_role;
grant execute on function public.alios_execute_command(uuid, uuid) to service_role;

commit;

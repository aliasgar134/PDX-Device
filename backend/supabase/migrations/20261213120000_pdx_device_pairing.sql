-- PDX Session 1 (device backend): additive pairing + device-token + cloud
-- file-sync layer on top of the JARVIS core schema
-- (20261212181437_jarvis_core.sql). Nothing existing is altered or dropped:
--   * devices remain public.device_nodes (device_key = agent's pdx-<hex> id)
--   * heartbeats remain public.device_heartbeats (full payload in `payload`)
--   * dashboard requests remain public.sync_jobs / tool_executions
--   * audit remains public.activity_logs
-- New: pdx_pairing_codes, pdx_device_credentials (hashes only, no browser
-- grants), pdx_files, pdx_sync_events, private `shared-files` bucket and
-- service-role-only RPCs used by the Edge Functions in
-- backend/supabase/functions/. Apply AFTER jarvis_core on fresh projects;
-- on the live `perjarvis` project apply once via the Supabase integration.

create extension if not exists pgcrypto with schema extensions;

-- Same helper as jarvis_core (re-declared so this file is safe standalone).
create or replace function public.set_updated_at()
returns trigger language plpgsql set search_path = '' as $$
begin new.updated_at = pg_catalog.now(); return new; end;
$$;

-- ---------------------------------------------------------------- pairing
-- One-time codes: dashboard generates the plain code, stores only its
-- SHA-256 hash, shows the plain code once. No UPDATE policy/grant for
-- authenticated: consumption happens only inside the register RPC.
create table public.pdx_pairing_codes (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  code_hash text not null unique,
  expires_at timestamptz not null,
  used_at timestamptz,
  used_by_device_id uuid references public.device_nodes(id) on delete set null,
  created_at timestamptz not null default now()
);
create index pdx_pairing_codes_user_idx on public.pdx_pairing_codes(user_id, created_at desc);
alter table public.pdx_pairing_codes enable row level security;
create policy pdx_pairing_select_own on public.pdx_pairing_codes for select to authenticated
  using (user_id = (select auth.uid()));
create policy pdx_pairing_insert_own on public.pdx_pairing_codes for insert to authenticated
  with check (user_id = (select auth.uid()));
create policy pdx_pairing_delete_own on public.pdx_pairing_codes for delete to authenticated
  using (user_id = (select auth.uid()));
revoke all on public.pdx_pairing_codes from authenticated, anon;
-- code_hash is deliberately NOT selectable by the browser role.
grant select (id, expires_at, used_at, used_by_device_id, created_at) on public.pdx_pairing_codes to authenticated;
grant insert (user_id, code_hash, expires_at) on public.pdx_pairing_codes to authenticated;
grant delete on public.pdx_pairing_codes to authenticated;

-- ------------------------------------------------------------ credentials
-- Per-device token hashes. RLS on, no policies, no grants to browser roles:
-- only the service role (Edge Functions) can read/write this table.
create table public.pdx_device_credentials (
  device_node_id uuid primary key references public.device_nodes(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  device_key text not null unique,
  token_hash text not null unique,
  created_at timestamptz not null default now(),
  last_used_at timestamptz,
  revoked_at timestamptz
);
create index pdx_credentials_user_idx on public.pdx_device_credentials(user_id);
alter table public.pdx_device_credentials enable row level security;
revoke all on public.pdx_device_credentials from authenticated, anon;
grant all on public.pdx_device_credentials to service_role;

-- ------------------------------------------------------------------- files
-- Cloud record for shared-folder files. Identity is (user, relative path):
-- folder_path + name. storage_path is server-issued by issue-signed-url:
-- <user_id>/<device_node_id>/<uuid>-<filename>. Version increments on update.
create table public.pdx_files (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  owner_device_id uuid references public.device_nodes(id) on delete set null,
  name text not null check (char_length(name) between 1 and 200),
  folder_path text not null default '' check (char_length(folder_path) <= 500),
  relative_path text not null,
  storage_path text not null unique,
  size_bytes bigint not null default 0 check (size_bytes >= 0),
  sha256 text check (sha256 is null or sha256 ~ '^[0-9a-fA-F]{64}$'),
  version integer not null default 1 check (version >= 1),
  deleted_at timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  constraint pdx_files_storage_path_tenant check (
    storage_path like (user_id::text || '/%')
    and position('..' in storage_path) = 0
    and position(chr(92) in storage_path) = 0
    and storage_path not like '%//%'
    and storage_path not like '%/'
  )
);
create index pdx_files_user_updated_idx on public.pdx_files(user_id, updated_at desc) where deleted_at is null;
create unique index pdx_files_user_path_active on public.pdx_files(user_id, folder_path, name) where deleted_at is null;
alter table public.pdx_files enable row level security;
create policy pdx_files_owner_all on public.pdx_files for all to authenticated
  using (user_id = (select auth.uid())) with check (user_id = (select auth.uid()));
grant select, insert, update, delete on public.pdx_files to authenticated;
create trigger pdx_files_updated before update on public.pdx_files
  for each row execute function public.set_updated_at();

-- ------------------------------------------------------------- sync events
-- Server mirror of the agents' local queues. idempotency_key is the
-- Session-2 key "{device_key}:{relative_path}:{sha256}"; client_event_id is
-- the agent queue event uuid. Either one dedupes a retry.
create table public.pdx_sync_events (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  device_node_id uuid not null references public.device_nodes(id) on delete cascade,
  device_key text not null,
  file_id uuid references public.pdx_files(id) on delete set null,
  client_event_id text,
  idempotency_key text,
  action text not null check (action in ('upload','update','download','delete','status','sync')),
  status text not null default 'pending' check (status in ('pending','processing','completed','failed','conflict')),
  relative_path text,
  sha256 text,
  size_bytes bigint check (size_bytes is null or size_bytes >= 0),
  base_version integer,
  result_version integer,
  error text,
  attempts integer not null default 0 check (attempts >= 0),
  next_retry_at timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
create unique index pdx_sync_events_client_event_uidx on public.pdx_sync_events(device_node_id, client_event_id) where client_event_id is not null;
create unique index pdx_sync_events_idempotency_uidx on public.pdx_sync_events(idempotency_key) where idempotency_key is not null;
create index pdx_sync_events_user_status_idx on public.pdx_sync_events(user_id, status, created_at desc);
alter table public.pdx_sync_events enable row level security;
create policy pdx_sync_events_owner_all on public.pdx_sync_events for all to authenticated
  using (user_id = (select auth.uid())) with check (user_id = (select auth.uid()));
grant select, insert, update, delete on public.pdx_sync_events to authenticated;
create trigger pdx_sync_events_updated before update on public.pdx_sync_events
  for each row execute function public.set_updated_at();

-- ------------------------------------------------------------------ storage
insert into storage.buckets (id, name, public) values ('shared-files', 'shared-files', false)
on conflict (id) do nothing;
update storage.buckets set file_size_limit = 524288000 where id = 'shared-files';

-- Browser (dashboard, signed-in owner) access only, under the owner's prefix.
-- Devices never use these policies: they upload/download via short-lived
-- signed URLs issued by the service-role Edge Functions.
drop policy if exists pdx_shared_files_select_own on storage.objects;
drop policy if exists pdx_shared_files_insert_own on storage.objects;
drop policy if exists pdx_shared_files_update_own on storage.objects;
drop policy if exists pdx_shared_files_delete_own on storage.objects;
create policy pdx_shared_files_select_own on storage.objects for select to authenticated
  using (bucket_id = 'shared-files' and (storage.foldername(name))[1] = (select auth.uid())::text);
create policy pdx_shared_files_insert_own on storage.objects for insert to authenticated
  with check (bucket_id = 'shared-files' and (storage.foldername(name))[1] = (select auth.uid())::text);
create policy pdx_shared_files_update_own on storage.objects for update to authenticated
  using (bucket_id = 'shared-files' and (storage.foldername(name))[1] = (select auth.uid())::text)
  with check (bucket_id = 'shared-files' and (storage.foldername(name))[1] = (select auth.uid())::text);
create policy pdx_shared_files_delete_own on storage.objects for delete to authenticated
  using (bucket_id = 'shared-files' and (storage.foldername(name))[1] = (select auth.uid())::text);

-- --------------------------------------------------------------------- RPCs
-- Atomic pairing claim (service-role only): lock the code row, verify unused
-- + unexpired, create-or-update the device node + credential, mark used,
-- record capabilities + audit — all in one transaction.
create or replace function public.pdx_register_device_from_pairing(
  p_code_hash text, p_device_key text, p_display_name text, p_platform text,
  p_os_version text, p_agent_version text, p_token_hash text,
  p_capabilities text[]
) returns jsonb language plpgsql security definer set search_path = '' as $$
declare
  v_pair public.pdx_pairing_codes%rowtype;
  v_node_id uuid;
  v_cap text;
begin
  select * into v_pair from public.pdx_pairing_codes where code_hash = p_code_hash for update;
  if not found then raise exception 'pairing_invalid' using errcode = 'P0001'; end if;
  if v_pair.used_at is not null then raise exception 'pairing_used' using errcode = 'P0001'; end if;
  if v_pair.expires_at < now() then raise exception 'pairing_expired' using errcode = 'P0001'; end if;

  if p_device_key is not null and char_length(p_device_key) >= 4 then
    select id into v_node_id from public.device_nodes
     where user_id = v_pair.user_id and device_key = p_device_key;
  end if;

  if v_node_id is null then
    insert into public.device_nodes (user_id, display_name, platform, os_version, agent_version, device_key, enrolled_at)
    values (v_pair.user_id, p_display_name, coalesce(nullif(p_platform,''),'unknown'),
            p_os_version, p_agent_version, p_device_key, now())
    returning id into v_node_id;
  else
    -- Re-pairing the same physical device: refresh identity fields, un-revoke,
    -- and rotate the credential below.
    update public.device_nodes
       set display_name = p_display_name,
           platform = coalesce(nullif(p_platform,''), platform),
           os_version = coalesce(p_os_version, os_version),
           agent_version = coalesce(p_agent_version, agent_version),
           revoked_at = null
     where id = v_node_id;
  end if;

  insert into public.pdx_device_credentials (device_node_id, user_id, device_key, token_hash)
  values (v_node_id, v_pair.user_id, coalesce(p_device_key, 'node:' || v_node_id::text), p_token_hash)
  on conflict (device_node_id) do update
    set token_hash = excluded.token_hash, revoked_at = null, created_at = now();

  if p_capabilities is not null and coalesce(array_length(p_capabilities, 1), 0) > 0 then
    foreach v_cap in array p_capabilities loop
      if char_length(v_cap) between 1 and 80 then
        insert into public.device_capabilities (device_id, capability, supported, details)
        values (v_node_id, v_cap, true, '{}'::jsonb)
        on conflict (device_id, capability) do update
          set supported = true, updated_at = now();
      end if;
    end loop;
  end if;

  update public.pdx_pairing_codes set used_at = now(), used_by_device_id = v_node_id where id = v_pair.id;
  insert into public.activity_logs (user_id, event_type, summary, metadata)
  values (v_pair.user_id, 'device.registered', 'Device paired: ' || p_display_name,
          jsonb_build_object('device_node_id', v_node_id, 'device_key', p_device_key, 'platform', p_platform));
  return jsonb_build_object('device_node_id', v_node_id, 'device_key', p_device_key);
end;
$$;

-- Atomic file upsert (service-role only). Dedupe order: client_event_id, then
-- idempotency_key; target file by explicit id (with optional base_version
-- check) else by (user, folder_path, name). One transaction: file row,
-- sync event, audit.
create or replace function public.pdx_file_upsert_tx(
  p_user_id uuid, p_device_node_id uuid, p_device_key text, p_file_id uuid,
  p_name text, p_folder_path text, p_relative_path text, p_storage_path text,
  p_size_bytes bigint, p_sha256 text, p_base_version integer,
  p_client_event_id text, p_idempotency_key text
) returns jsonb language plpgsql security definer set search_path = '' as $$
declare
  v_existing public.pdx_sync_events%rowtype;
  v_file public.pdx_files%rowtype;
  v_file_id uuid;
  v_new_version integer;
  v_event_id uuid;
  v_action text;
begin
  if p_client_event_id is not null then
    select * into v_existing from public.pdx_sync_events
     where device_node_id = p_device_node_id and client_event_id = p_client_event_id;
    if found then
      return jsonb_build_object('outcome','duplicate','event_id',v_existing.id,'file_id',v_existing.file_id,'version',v_existing.result_version);
    end if;
  end if;
  if p_idempotency_key is not null then
    select * into v_existing from public.pdx_sync_events
     where idempotency_key = p_idempotency_key and status = 'completed';
    if found then
      return jsonb_build_object('outcome','duplicate','event_id',v_existing.id,'file_id',v_existing.file_id,'version',v_existing.result_version);
    end if;
  end if;

  if p_file_id is not null then
    select * into v_file from public.pdx_files where id = p_file_id and user_id = p_user_id for update;
    if not found or v_file.deleted_at is not null then
      return jsonb_build_object('outcome','not_found');
    end if;
    if p_base_version is not null and v_file.version <> p_base_version then
      insert into public.pdx_sync_events (user_id, device_node_id, device_key, file_id, client_event_id, idempotency_key, action, status, relative_path, sha256, size_bytes, base_version, result_version, error)
      values (p_user_id, p_device_node_id, p_device_key, p_file_id, p_client_event_id, p_idempotency_key, 'update', 'conflict', p_relative_path, p_sha256, p_size_bytes, p_base_version, v_file.version,
              'base_version mismatch: server is v' || v_file.version)
      returning id into v_event_id;
      insert into public.activity_logs (user_id, event_type, summary, metadata)
      values (p_user_id, 'sync.conflict', 'Sync conflict on file ' || p_name,
              jsonb_build_object('device_node_id', p_device_node_id, 'file_id', p_file_id));
      return jsonb_build_object('outcome','conflict','event_id',v_event_id,'file_id',p_file_id,'version',v_file.version);
    end if;
    v_file_id := p_file_id;
  else
    select * into v_file from public.pdx_files
     where user_id = p_user_id and folder_path = p_folder_path and name = p_name and deleted_at is null
     for update;
    if found then v_file_id := v_file.id; end if;
  end if;

  if v_file_id is not null then
    v_new_version := v_file.version + 1;
    v_action := 'update';
    update public.pdx_files
       set storage_path = p_storage_path, size_bytes = p_size_bytes, sha256 = p_sha256,
           version = v_new_version, owner_device_id = p_device_node_id
     where id = v_file_id;
  else
    v_new_version := 1;
    v_action := 'upload';
    insert into public.pdx_files (user_id, owner_device_id, name, folder_path, relative_path, storage_path, size_bytes, sha256, version)
    values (p_user_id, p_device_node_id, p_name, p_folder_path, p_relative_path, p_storage_path, p_size_bytes, p_sha256, 1)
    returning id into v_file_id;
  end if;

  insert into public.pdx_sync_events (user_id, device_node_id, device_key, file_id, client_event_id, idempotency_key, action, status, relative_path, sha256, size_bytes, base_version, result_version, attempts)
  values (p_user_id, p_device_node_id, p_device_key, v_file_id, p_client_event_id, p_idempotency_key, v_action, 'completed', p_relative_path, p_sha256, p_size_bytes, p_base_version, v_new_version, 1)
  returning id into v_event_id;
  insert into public.activity_logs (user_id, event_type, summary, metadata)
  values (p_user_id, case when v_action = 'upload' then 'file.uploaded' else 'file.updated' end,
          'File ' || v_action || 'd: ' || p_relative_path,
          jsonb_build_object('device_node_id', p_device_node_id, 'device_key', p_device_key, 'file_id', v_file_id, 'version', v_new_version));

  return jsonb_build_object('outcome', case when v_action = 'upload' then 'created' else 'updated' end,
                            'event_id', v_event_id, 'file_id', v_file_id, 'version', v_new_version);
end;
$$;

revoke all on function public.pdx_register_device_from_pairing(text,text,text,text,text,text,text,text[]) from public, anon, authenticated;
grant execute on function public.pdx_register_device_from_pairing(text,text,text,text,text,text,text,text[]) to service_role;
revoke all on function public.pdx_file_upsert_tx(uuid,uuid,text,uuid,text,text,text,text,bigint,text,integer,text,text) from public, anon, authenticated;
grant execute on function public.pdx_file_upsert_tx(uuid,uuid,text,uuid,text,text,text,text,bigint,text,integer,text,text) to service_role;

-- ------------------------------------------------------------------ realtime
do $$
begin alter publication supabase_realtime add table public.pdx_pairing_codes;
exception when others then null; end $$;
do $$
begin alter publication supabase_realtime add table public.pdx_files;
exception when others then null; end $$;
do $$
begin alter publication supabase_realtime add table public.pdx_sync_events;
exception when others then null; end $$;

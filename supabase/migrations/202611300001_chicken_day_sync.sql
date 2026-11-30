begin;

create table public.chicken_sync_heads (
    user_id uuid primary key references auth.users(id) on delete cascade,
    cursor bigint not null default 0 check (cursor >= 0)
);

create table public.chicken_sync_devices (
    user_id uuid not null references auth.users(id) on delete cascade,
    device_id uuid not null,
    last_seen timestamptz not null default now(),
    primary key (user_id, device_id)
);

create table public.chicken_sync_records (
    user_id uuid not null references auth.users(id) on delete cascade,
    kind text not null check (kind in ('course_tables', 'courses', 'course_weeks', 'time_slots',
        'course_table_config', 'time_tables', 'course_time_bindings', 'time_table_combos',
        'time_table_combo_rules', 'todo_items', 'sub_todo_items', 'repeat_rules', 'todo_groups',
        'course_preference', 'course_style', 'wallpaper')),
    id uuid not null,
    version bigint not null check (version > 0),
    body jsonb check (body is null or jsonb_typeof(body) = 'object'),
    deleted_at timestamptz,
    primary key (user_id, kind, id),
    check ((body is null) = (deleted_at is not null))
);

create table public.chicken_sync_changes (
    user_id uuid not null references auth.users(id) on delete cascade,
    cursor bigint not null,
    kind text not null,
    id uuid not null,
    version bigint not null,
    body jsonb,
    device_id uuid not null,
    changed_at timestamptz not null default now(),
    conflict jsonb,
    primary key (user_id, cursor)
);

create table public.chicken_sync_receipts (
    user_id uuid not null references auth.users(id) on delete cascade,
    batch_id uuid not null,
    device_id uuid not null,
    primary key (user_id, batch_id)
);

alter table public.chicken_sync_heads enable row level security;
alter table public.chicken_sync_devices enable row level security;
alter table public.chicken_sync_records enable row level security;
alter table public.chicken_sync_changes enable row level security;
alter table public.chicken_sync_receipts enable row level security;

revoke all on public.chicken_sync_heads, public.chicken_sync_devices, public.chicken_sync_records,
    public.chicken_sync_changes, public.chicken_sync_receipts from public, anon, authenticated;
grant select on public.chicken_sync_heads, public.chicken_sync_devices,
    public.chicken_sync_records, public.chicken_sync_changes to authenticated;

create policy chicken_own_head on public.chicken_sync_heads for select to authenticated
    using ((select auth.uid()) = user_id);
create policy chicken_own_device on public.chicken_sync_devices for select to authenticated
    using ((select auth.uid()) = user_id);
create policy chicken_own_record on public.chicken_sync_records for select to authenticated
    using ((select auth.uid()) = user_id);
create policy chicken_own_change on public.chicken_sync_changes for select to authenticated
    using ((select auth.uid()) = user_id);

alter publication supabase_realtime add table public.chicken_sync_heads;

create function public.chicken_sync_pull(p_after bigint, p_limit integer)
returns table (cursor bigint, kind text, id uuid, version bigint, body jsonb, device_id uuid, conflict jsonb)
language sql stable security invoker set search_path = '' as $$
    select c.cursor, c.kind, c.id, c.version, c.body, c.device_id, c.conflict
      from public.chicken_sync_changes as c
      where c.user_id = (select auth.uid()) and c.cursor > p_after
      order by c.cursor
      limit least(greatest(p_limit, 1), 500);
$$;

create function public.chicken_sync_push(p_device uuid, p_batch uuid, p_changes jsonb)
returns boolean
language plpgsql security definer set search_path = '' as $$
declare
    uid uuid := auth.uid();
    head bigint;
    item record;
    previous_version bigint;
begin
    if uid is null or p_device is null or p_batch is null then
        raise exception 'Authentication and sync identifiers required' using errcode = '42501';
    end if;
    if jsonb_typeof(p_changes) is distinct from 'array' then
        raise exception 'Invalid sync batch' using errcode = '22023';
    end if;
    if jsonb_array_length(p_changes) not between 1 and 100 or octet_length(p_changes::text) > 8388608 then
        raise exception 'Invalid sync batch size' using errcode = '22023';
    end if;
    if exists (select 1 from jsonb_to_recordset(p_changes) as r(kind text, id uuid)
               group by r.kind, r.id having count(*) > 1) then
        raise exception 'Duplicate sync record' using errcode = '22023';
    end if;

    insert into public.chicken_sync_heads (user_id) values (uid) on conflict do nothing;
    select h.cursor into head from public.chicken_sync_heads as h where h.user_id = uid for update;

    if exists (select 1 from public.chicken_sync_receipts as r
               where r.user_id = uid and r.batch_id = p_batch and r.device_id = p_device) then
        return true;
    end if;

    for item in select * from jsonb_to_recordset(p_changes)
        as r(kind text, id uuid, base_version bigint, body jsonb, conflict jsonb)
    loop
        if item.kind is null or item.id is null or item.base_version is null or item.base_version < 0
            or (item.body is not null and jsonb_typeof(item.body) <> 'object')
            or (item.conflict is not null and jsonb_typeof(item.conflict) <> 'object') then
            raise exception 'Invalid sync record' using errcode = '22023';
        end if;
        select r.version into previous_version from public.chicken_sync_records as r
            where r.user_id = uid and r.kind = item.kind and r.id = item.id;
        if coalesce(previous_version, 0) <> item.base_version then
            return false;
        end if;
    end loop;

    insert into public.chicken_sync_devices (user_id, device_id) values (uid, p_device)
        on conflict (user_id, device_id) do update set last_seen = now();
    for item in select * from jsonb_to_recordset(p_changes)
        as r(kind text, id uuid, base_version bigint, body jsonb, conflict jsonb)
    loop
        head := head + 1;
        insert into public.chicken_sync_records (user_id, kind, id, version, body, deleted_at)
        values (uid, item.kind, item.id, item.base_version + 1, item.body,
                case when item.body is null then now() end)
        on conflict (user_id, kind, id) do update set
            version = excluded.version, body = excluded.body, deleted_at = excluded.deleted_at;
        insert into public.chicken_sync_changes (user_id, cursor, kind, id, version, body, device_id, conflict)
        values (uid, head, item.kind, item.id, item.base_version + 1, item.body, p_device, item.conflict);
    end loop;
    update public.chicken_sync_heads set cursor = head where user_id = uid;
    insert into public.chicken_sync_receipts (user_id, batch_id, device_id) values (uid, p_batch, p_device);
    return true;
end;
$$;

revoke all on function public.chicken_sync_pull(bigint, integer),
    public.chicken_sync_push(uuid, uuid, jsonb) from public, anon, authenticated;
grant execute on function public.chicken_sync_pull(bigint, integer),
    public.chicken_sync_push(uuid, uuid, jsonb) to authenticated;

insert into storage.buckets (id, name, public, file_size_limit)
values ('chicken-day-files', 'chicken-day-files', false, 16777216);

create policy chicken_read_own_wallpaper on storage.objects for select to authenticated
    using (bucket_id = 'chicken-day-files' and (storage.foldername(name))[1] = (select auth.uid())::text);
create policy chicken_insert_own_wallpaper on storage.objects for insert to authenticated
    with check (bucket_id = 'chicken-day-files'
        and name ~ '^[0-9a-f-]{36}/wallpaper/[0-9a-f]{64}$'
        and (storage.foldername(name))[1] = (select auth.uid())::text);

commit;

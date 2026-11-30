-- Run after the migration on an isolated Supabase database with psql -v ON_ERROR_STOP=1.
begin;

insert into auth.users (id) values
    ('aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa'), ('bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb');

set local role authenticated;
select set_config('request.jwt.claim.sub', 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa', true);

do $$
declare
    device uuid := '11111111-1111-4111-8111-111111111111';
    other_device uuid := '22222222-2222-4222-8222-222222222222';
    batch uuid := '33333333-3333-4333-8333-333333333333';
    initial jsonb := '[{"kind":"courses","id":"12345678-1234-4234-8234-123456789abc","base_version":0,"body":{"name":"数学"}}]';
    removed jsonb := '[{"kind":"courses","id":"12345678-1234-4234-8234-123456789abc","base_version":1,"body":null,"conflict":{"local":{"name":"微积分"}}}]';
begin
    assert public.chicken_sync_push(device, batch, initial), 'first insert';
    assert public.chicken_sync_push(device, batch, initial), 'lost-response retry';
    assert not public.chicken_sync_push(other_device, batch, initial), 'receipt is device-specific';
    assert (select count(*) from public.chicken_sync_pull(0, 100)) = 1, 'retry appended duplicate';
    assert not public.chicken_sync_push(other_device, gen_random_uuid(), jsonb_build_array(
        '{"kind":"courses","id":"22345678-1234-4234-8234-123456789abc","base_version":0,"body":{"name":"物理"}}'::jsonb,
        initial->0)), 'stale version accepted';
    assert (select count(*) from public.chicken_sync_records) = 1, 'partially applied a rejected batch';
    assert public.chicken_sync_push(other_device, gen_random_uuid(), removed), 'delete failed';
    assert (select count(*) from public.chicken_sync_pull(1, 100)) = 1, 'incremental paging';
    assert (select body is null and cursor = 2 and version = 2 and conflict is not null
        from public.chicken_sync_pull(1, 1)), 'tombstone or conflict history missing';
    assert (select cursor from public.chicken_sync_heads) = 2, 'notification head mismatch';
    assert (select count(*) from public.chicken_sync_devices) = 2, 'second device missing';
    begin
        update public.chicken_sync_records set version = 999;
        raise exception 'client bypassed versioned RPC';
    exception when insufficient_privilege then null;
    end;
end $$;

insert into storage.objects (bucket_id, name)
values ('chicken-day-files', 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa/wallpaper/' || repeat('1', 64));

select set_config('request.jwt.claim.sub', 'bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb', true);
do $$ begin
    assert (select count(*) from public.chicken_sync_pull(0, 100)) = 0, 'pull leaked another account';
    assert (select count(*) from public.chicken_sync_heads) = 0, 'notification head leaked';
    assert (select count(*) from public.chicken_sync_devices) = 0, 'device list leaked';
    assert (select count(*) from public.chicken_sync_records) = 0, 'record leaked';
    assert (select count(*) from public.chicken_sync_changes) = 0, 'history leaked';
    assert (select count(*) from storage.objects where bucket_id = 'chicken-day-files') = 0, 'wallpaper leaked';
    begin
        insert into storage.objects (bucket_id, name)
            values ('chicken-day-files', 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa/wallpaper/' || repeat('2', 64));
        raise exception 'storage allowed writing another account';
    exception when insufficient_privilege then null;
    end;
end $$;

set local role anon;
select set_config('request.jwt.claim.sub', '', true);
do $$ begin
    assert not has_function_privilege('public.chicken_sync_pull(bigint,integer)', 'execute');
    assert not has_function_privilege('public.chicken_sync_push(uuid,uuid,jsonb)', 'execute');
end $$;

rollback;

-- Run as a migration administrator. Preserve data and historical cursors in place.
begin;
revoke execute on function public.chicken_sync_push(uuid, uuid, jsonb),
    public.chicken_sync_pull(bigint, integer) from authenticated;
alter publication supabase_realtime drop table public.chicken_sync_heads;
commit;

-- After verification, resume with a transaction containing:
-- grant execute on function public.chicken_sync_push(uuid, uuid, jsonb),
--     public.chicken_sync_pull(bigint, integer) to authenticated;
-- alter publication supabase_realtime add table public.chicken_sync_heads;

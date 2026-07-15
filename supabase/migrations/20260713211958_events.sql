-- Remote replica of the domain event log.
--
-- One row per domain event. `payload` is the event verbatim and is the only thing replay reads;
-- every other column is a generated projection of it, so the two cannot drift, and SQL can still
-- index and audit the log.
--
-- The tablet is write-only: it may append and nothing else. It cannot read the log back, cannot
-- amend it, and cannot delete from it — there is no policy for any of those, and under RLS the
-- absence of a policy is denial. Dumping and auditing happen out of band as admin (service_role /
-- psql), which bypasses RLS.

-- A generated column must be immutable, and `text::timestamptz` is only *stable*: in general it
-- reads the server's TimeZone setting, so the same input could yield different instants.
--
-- It is immutable for our input, though, and the check constraint below is what makes that true
-- rather than merely likely: :event/timestamp comes from JS .toISOString(), which always carries
-- an explicit `Z`. With the offset spelled out, the parse is a fixed instant and TimeZone cannot
-- reach it. Reject anything without the Z and the guarantee holds by construction.
create function public.iso_to_timestamptz(iso text) returns timestamptz
  language sql immutable parallel safe
  as $$ select iso::timestamptz $$;

create table public.events (
  tenant_id   uuid        not null default auth.uid()
                          references auth.users (id) on delete cascade,
  payload     jsonb       not null,

  -- transport metadata: which tablet sent this. Not domain facts, so not in the payload.
  -- The design assumes a single writer; these columns are what make a second one *detectable*:
  --   select device_id, device_name, count(*) from events where tenant_id = :t group by 1, 2;
  -- more than one row means two devices have been writing and the ledger is suspect.
  device_id   uuid        not null,
  device_name text        not null,

  -- :event/id is a client-generated UUIDv7.
  event_id    uuid        generated always as ((payload ->> 'event/id')::uuid) stored,
  type        text        generated always as (payload ->> 'event/type') stored,
  actor       text        generated always as (payload ->> 'event/actor') stored,
  subject     text        generated always as (payload ->> 'event/subject') stored,
  occurred_at timestamptz generated always as (public.iso_to_timestamptz(payload ->> 'event/timestamp')) stored,

  -- when we received it, not when it happened. The tablet's clock is not trustworthy; this one is.
  synced_at   timestamptz not null default now(),

  -- makes the push idempotent: retries and double-sends collide and are ignored, so the client
  -- never needs a transaction spanning IndexedDB and Postgres.
  primary key (tenant_id, event_id)
);

create index events_replay_idx on public.events (tenant_id, event_id);
create index events_actor_idx  on public.events (tenant_id, actor, occurred_at desc);
create index events_type_idx   on public.events (tenant_id, type, occurred_at desc);

alter table public.events add constraint events_payload_is_event check (
  payload ? 'event/id' and payload ? 'event/type' and
  payload ? 'event/actor' and payload ? 'event/timestamp'
);

-- what makes iso_to_timestamptz's immutability real rather than merely usually-true
alter table public.events add constraint events_timestamp_is_utc check (
  payload ->> 'event/timestamp' like '%Z'
);

-- RLS on, and deliberately with no policies for anon or authenticated: nothing they can do to
-- this table is permitted. Combined with the revoke below, the tablet's role cannot touch it at
-- all — not read, not append, not amend. Its only door is append_events().
--
-- Enabled even though the grants alone would suffice, so that a grant added by accident later
-- still opens nothing.
alter table public.events enable row level security;

-- Privileges, stated outright rather than inherited from the project's defaults for `public`.
-- This table's point is that its privileges are unusual, so they must not depend on what a
-- default happens to be — on this project today, or on the hosted one later.
revoke all on public.events from anon, authenticated;
grant all on public.events to service_role;  -- the admin path: dumps, auditing, Studio

-- The tablet's only way in.
--
-- Why a function rather than an INSERT grant plus an RLS policy — which is what you would write
-- first, and what I did write first: PostgREST's upsert (?on_conflict=, resolution=ignore-
-- duplicates) requires the SELECT privilege, and SELECT is exactly what a write-only tablet must
-- never have. Without upsert there is no ON CONFLICT DO NOTHING, and without that a re-pushed
-- batch — after a crash between a push and its watermark write — fails on the duplicate key and
-- wedges the queue forever.
--
-- security definer resolves it, and tightens things while it is at it. The caller needs no table
-- privileges whatsoever, and tenant_id is stamped from the JWT inside the function rather than
-- taken from the request, so it cannot be spoofed even in principle.
create function public.append_events(events jsonb)
  returns integer
  language plpgsql
  security definer
  set search_path = public
as $$
declare
  inserted integer;
begin
  if auth.uid() is null then
    raise exception 'not authenticated' using errcode = '42501';
  end if;

  insert into public.events (tenant_id, device_id, device_name, payload)
  select auth.uid(),
         (e ->> 'device_id')::uuid,
         (e ->> 'device_name'),
         (e -> 'payload')
  from jsonb_array_elements(events) as e
  on conflict (tenant_id, event_id) do nothing;

  get diagnostics inserted = row_count;
  return inserted;
end;
$$;

revoke all    on function public.append_events(jsonb) from public, anon;
grant  execute on function public.append_events(jsonb) to authenticated;

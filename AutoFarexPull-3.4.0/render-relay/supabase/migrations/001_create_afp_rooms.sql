-- AutoFarexPull persistent Relay room registry
-- Run once in Supabase SQL Editor for the project used by Render.
-- The Relay stores only room metadata and a one-way hash of the Host owner token.
-- Minecraft login/passwords are never stored here.

create table if not exists public.afp_rooms (
  room_code text primary key
    check (room_code ~ '^[A-Z0-9]{4,16}$'),
  owner_hash text not null
    check (owner_hash ~ '^[a-f0-9]{64}$'),
  display_name text not null default 'Host',
  created_at timestamptz not null default now()
);

alter table public.afp_rooms enable row level security;

-- No client-facing policies are created. The Relay accesses this table
-- server-side using the Supabase Secret key stored only in Render env vars.
revoke all on table public.afp_rooms from anon, authenticated;
grant all on table public.afp_rooms to service_role;

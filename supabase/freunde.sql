-- wesmal: Streaks & Freunde
-- Einmal komplett im Supabase SQL-Editor ausführen.
-- Geteilt wird nur: Name, Streak, Rekord-Streak und Anzahl Scans heute. Kein Essen, keine Fotos.

create table if not exists public.profiles (
  id uuid primary key references auth.users(id) on delete cascade,
  name text not null default 'wesmal-Fan' check (char_length(name) between 1 and 24),
  code text not null unique default upper(substr(md5(random()::text || clock_timestamp()::text), 1, 6)),
  streak int not null default 0 check (streak between 0 and 100000),
  best int not null default 0 check (best between 0 and 100000),
  today int not null default 0 check (today between 0 and 10000),
  day date,
  updated_at timestamptz not null default now()
);

create table if not exists public.friends (
  a uuid not null references public.profiles(id) on delete cascade,
  b uuid not null references public.profiles(id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key (a, b),
  check (a <> b)
);

alter table public.profiles enable row level security;
alter table public.friends enable row level security;

-- Profile: sehen darf man sich selbst und seine Freunde
drop policy if exists "profil lesen" on public.profiles;
create policy "profil lesen" on public.profiles for select to authenticated
  using (id = auth.uid() or exists (select 1 from public.friends f where f.a = auth.uid() and f.b = profiles.id));
drop policy if exists "profil anlegen" on public.profiles;
create policy "profil anlegen" on public.profiles for insert to authenticated with check (id = auth.uid());
drop policy if exists "profil ändern" on public.profiles;
create policy "profil ändern" on public.profiles for update to authenticated
  using (id = auth.uid()) with check (id = auth.uid());

-- Freundesliste: nur die eigene sehen. Hinzufügen/Entfernen nur über die Funktionen unten
drop policy if exists "freunde lesen" on public.friends;
create policy "freunde lesen" on public.friends for select to authenticated using (a = auth.uid());

-- Code darf man nicht selbst ändern (sonst könnte man fremde Codes "kapern")
revoke update on public.profiles from authenticated, anon;
grant select, insert on public.profiles to authenticated;
grant update (name, streak, best, today, day, updated_at) on public.profiles to authenticated;
grant select on public.friends to authenticated;
revoke all on public.profiles, public.friends from anon;

-- Freund per Code hinzufügen (beidseitig)
create or replace function public.add_friend(friend_code text)
returns json language plpgsql security definer set search_path = public as $$
declare me uuid := auth.uid(); other public.profiles;
begin
  if me is null then raise exception 'nicht angemeldet'; end if;
  select * into other from public.profiles where code = upper(trim(friend_code));
  if other.id is null then return json_build_object('ok', false, 'err', 'Code nicht gefunden'); end if;
  if other.id = me then return json_build_object('ok', false, 'err', 'Das ist dein eigener Code'); end if;
  if (select count(*) from public.friends where a = me) >= 100 then return json_build_object('ok', false, 'err', 'Zu viele Freunde'); end if;
  insert into public.friends(a, b) values (me, other.id), (other.id, me) on conflict do nothing;
  return json_build_object('ok', true, 'name', other.name);
end $$;

create or replace function public.remove_friend(friend uuid)
returns void language plpgsql security definer set search_path = public as $$
begin
  delete from public.friends where (a = auth.uid() and b = friend) or (a = friend and b = auth.uid());
end $$;

revoke all on function public.add_friend(text), public.remove_friend(uuid) from public, anon;
grant execute on function public.add_friend(text), public.remove_friend(uuid) to authenticated;

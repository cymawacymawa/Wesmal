-- wesmal: Rangliste mit allen Nutzern (einmal im SQL-Editor ausführen)
-- Zeigt die Top 50 mit aktiver Streak: Name, Profilbild, Streak, Scans heute. Codes bleiben geheim.
create or replace function public.leaderboard()
returns table (id uuid, name text, avatar text, streak int, today int, day date)
language sql stable security definer set search_path = public as $$
  select p.id, p.name, p.avatar, p.streak, p.today, p.day
  from public.profiles p
  where p.streak > 0 and p.day >= current_date - 2
  order by p.streak desc, p.updated_at desc
  limit 50
$$;
revoke all on function public.leaderboard() from public, anon;
grant execute on function public.leaderboard() to authenticated;

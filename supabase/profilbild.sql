-- wesmal: Profilbilder (nach freunde.sql einmal im SQL-Editor ausführen)
alter table public.profiles add column if not exists avatar text
  check (avatar is null or (char_length(avatar) < 40000 and avatar like 'data:image/jpeg;base64,%'));
grant update (avatar) on public.profiles to authenticated;

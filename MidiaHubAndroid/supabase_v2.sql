-- Rode DEPOIS do supabase.sql (pode rodar mais de uma vez). Adiciona categorias e NSFW por item.
create table if not exists public.categories (
  user_id uuid not null default auth.uid() references auth.users(id) on delete cascade,
  name text not null, nsfw boolean not null default false,
  primary key (user_id, name)
);
alter table public.items add column if not exists category text;
alter table public.items add column if not exists updated_ms bigint not null default 0;
alter table public.categories enable row level security;
drop policy if exists "so o dono" on public.categories;
create policy "so o dono" on public.categories for all using (auth.uid() = user_id) with check (auth.uid() = user_id);

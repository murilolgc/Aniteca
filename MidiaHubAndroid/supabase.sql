-- Cole TUDO isto no SQL Editor do Supabase e clique em Run.
create table if not exists public.sources (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null default auth.uid() references auth.users(id) on delete cascade,
  name text not null, base_url text not null, search_template text,
  kind text not null, adult boolean not null default false,
  unique (user_id, base_url)
);
create table if not exists public.items (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null default auth.uid() references auth.users(id) on delete cascade,
  source_base_url text not null, title text not null, page_url text not null,
  thumb text, kind text not null, adult boolean not null default false,
  unique (user_id, page_url)
);
create table if not exists public.progress (
  user_id uuid not null default auth.uid() references auth.users(id) on delete cascade,
  page_url text not null, position_ms bigint not null default 0,
  page_index int not null default 0, updated_ms bigint not null default 0,
  primary key (user_id, page_url)
);
alter table public.sources  enable row level security;
alter table public.items    enable row level security;
alter table public.progress enable row level security;
create policy "so o dono" on public.sources  for all using (auth.uid() = user_id) with check (auth.uid() = user_id);
create policy "so o dono" on public.items    for all using (auth.uid() = user_id) with check (auth.uid() = user_id);
create policy "so o dono" on public.progress for all using (auth.uid() = user_id) with check (auth.uid() = user_id);

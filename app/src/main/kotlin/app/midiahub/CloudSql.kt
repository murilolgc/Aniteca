package app.midiahub

/** Cópia do supabase_completo.sql: Ajustes → Conta e nuvem → Copiar SQL da nuvem. Mantenha igual ao arquivo. */
const val CLOUD_SQL = """-- Aniteca: esquema completo da nuvem. Cole TUDO no SQL Editor do Supabase e clique em Run.
-- Pode rodar quantas vezes quiser (não apaga nada). Substitui o supabase.sql e o supabase_v2.sql antigos.
-- IMPORTANTE: o Supabase não libera mais tabelas novas para a API sozinho. Sem os GRANT no fim deste arquivo,
-- o app recebe "HTTP 403: permission denied for table ...". As linhas de segurança (RLS) continuam valendo:
-- cada pessoa só enxerga e altera as próprias linhas.
-- ESQUECI A SENHA (por e-mail): faça este passo UMA vez no PAINEL do Supabase (não é SQL, este arquivo não muda por causa dele):
--   Authentication > URL Configuration > em "Redirect URLs" clique em Add URL, escreva   aniteca://reset   e clique em Save.
-- Sem isso o link do e-mail não abre o app. (Não precisa mexer em Email Templates nem em SMTP.)
-- (Em um celular que já entrou na conta, a troca de senha com a digital funciona sem esse passo.)
create table if not exists public.sources (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null default auth.uid() references auth.users(id) on delete cascade,
  name text not null, base_url text not null, search_template text,
  kind text not null default 'VIDEO', adult boolean not null default false,
  unique (user_id, base_url)
);
alter table public.sources add column if not exists browser_search boolean not null default false;
alter table public.sources add column if not exists favorite boolean not null default false;

create table if not exists public.categories (
  user_id uuid not null default auth.uid() references auth.users(id) on delete cascade,
  name text not null, nsfw boolean not null default false,
  primary key (user_id, name)
);

create table if not exists public.items (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null default auth.uid() references auth.users(id) on delete cascade,
  source_base_url text not null, title text not null, page_url text not null,
  thumb text, kind text not null, adult boolean not null default false,
  unique (user_id, page_url)
);
alter table public.items add column if not exists category text;
alter table public.items add column if not exists categories text not null default '[]';
alter table public.items add column if not exists updated_ms bigint not null default 0;
alter table public.items add column if not exists added_ms bigint not null default 0;
alter table public.items add column if not exists author text;
alter table public.items add column if not exists base_count int not null default 0;
alter table public.items add column if not exists live_count int not null default 0;
alter table public.items add column if not exists tags text;
alter table public.items add column if not exists descr text;
alter table public.items add column if not exists fav boolean not null default false;

create table if not exists public.progress (
  user_id uuid not null default auth.uid() references auth.users(id) on delete cascade,
  page_url text not null, position_ms bigint not null default 0,
  page_index int not null default 0, updated_ms bigint not null default 0,
  primary key (user_id, page_url)
);
alter table public.progress add column if not exists duration_ms bigint not null default 0;
alter table public.progress add column if not exists total int not null default 0;
alter table public.progress add column if not exists done boolean not null default false;
alter table public.progress add column if not exists parent text not null default '';
alter table public.progress add column if not exists label text not null default '';

-- Preferências da conta (por enquanto: a aparência escolhida em Ajustes)
create table if not exists public.prefs (
  user_id uuid not null default auth.uid() references auth.users(id) on delete cascade,
  key text not null, value text not null default '', updated_ms bigint not null default 0,
  primary key (user_id, key)
);

alter table public.sources    enable row level security;
alter table public.categories enable row level security;
alter table public.items      enable row level security;
alter table public.progress   enable row level security;
alter table public.prefs      enable row level security;
drop policy if exists "so o dono" on public.sources;
drop policy if exists "so o dono" on public.categories;
drop policy if exists "so o dono" on public.items;
drop policy if exists "so o dono" on public.progress;
drop policy if exists "so o dono" on public.prefs;
create policy "so o dono" on public.sources    for all using (auth.uid() = user_id) with check (auth.uid() = user_id);
create policy "so o dono" on public.categories for all using (auth.uid() = user_id) with check (auth.uid() = user_id);
create policy "so o dono" on public.items      for all using (auth.uid() = user_id) with check (auth.uid() = user_id);
create policy "so o dono" on public.progress   for all using (auth.uid() = user_id) with check (auth.uid() = user_id);
create policy "so o dono" on public.prefs      for all using (auth.uid() = user_id) with check (auth.uid() = user_id);

-- Permissões da API: só quem entrou na conta (authenticated). Quem não está logado (anon) não recebe nada.
grant usage on schema public to authenticated;
grant select, insert, update, delete on public.sources    to authenticated;
grant select, insert, update, delete on public.categories to authenticated;
grant select, insert, update, delete on public.items      to authenticated;
grant select, insert, update, delete on public.progress   to authenticated;
grant select, insert, update, delete on public.prefs      to authenticated;

-- Apelido (nickname) único por conta e pedidos/ideias enviados ao admin.
create table if not exists public.profiles (
  user_id uuid primary key default auth.uid() references auth.users(id) on delete cascade,
  nick text not null, email text
);
create unique index if not exists profiles_nick_unico on public.profiles (lower(nick));
create table if not exists public.ideas (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null default auth.uid() references auth.users(id) on delete cascade,
  nick text not null default '', email text, text text not null,
  created_at timestamptz not null default now()
);
alter table public.profiles enable row level security;
alter table public.ideas enable row level security;
drop policy if exists "so o dono" on public.profiles;
drop policy if exists "enviar" on public.ideas;
drop policy if exists "ver" on public.ideas;
drop policy if exists "apagar" on public.ideas;
create policy "so o dono" on public.profiles for all using (auth.uid() = user_id) with check (auth.uid() = user_id);
-- qualquer conta logada envia; só o admin (e-mail abaixo) lê e apaga as ideias recebidas; cada um vê as próprias
create policy "enviar" on public.ideas for insert with check (auth.uid() = user_id);
create policy "ver" on public.ideas for select using (auth.uid() = user_id or lower(auth.jwt() ->> 'email') = 'murilolgc@gmail.com');
create policy "apagar" on public.ideas for delete using (lower(auth.jwt() ->> 'email') = 'murilolgc@gmail.com');
grant select, insert, update, delete on public.profiles to authenticated;
grant select, insert, delete on public.ideas to authenticated;

notify pgrst, 'reload schema';
"""

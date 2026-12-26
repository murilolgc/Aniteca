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

-- ===================== AMIGOS =====================
-- Ícone do perfil visível para os amigos (emoji e cor; a foto fica só no aparelho de cada um)
alter table public.profiles add column if not exists avatar_emoji text not null default '';
alter table public.profiles add column if not exists avatar_color bigint not null default 0;

create table if not exists public.friend_requests (
  id uuid primary key default gen_random_uuid(),
  from_id uuid not null references auth.users(id) on delete cascade,
  to_id uuid not null references auth.users(id) on delete cascade,
  status text not null default 'pending',            -- pending | accepted | declined
  notified_to boolean not null default false,        -- quem recebeu já foi avisado (notificação)
  notified_from boolean not null default false,      -- quem enviou já foi avisado da resposta
  seen boolean not null default false,               -- quem enviou já viu a resposta na lista (depois ela some)
  created_at timestamptz not null default now(),
  unique (from_id, to_id), check (from_id <> to_id)
);
create table if not exists public.friendships (
  a uuid not null references auth.users(id) on delete cascade,
  b uuid not null references auth.users(id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key (a, b), check (a < b)
);
alter table public.friend_requests enable row level security;
alter table public.friendships enable row level security;
-- sem políticas de leitura/escrita direta: tudo passa pelas funções abaixo, que só mostram o que é seu ou de um amigo.

-- Buscar por apelido (começo do nome) ou por e-mail completo. Só devolve id, apelido e ícone (nunca o e-mail).
create or replace function public.friends_search(q text)
returns table (user_id uuid, nick text, avatar_emoji text, avatar_color bigint)
language sql security definer set search_path = public as $$
  select p.user_id, p.nick, p.avatar_emoji, p.avatar_color from public.profiles p
  where auth.uid() is not null and p.user_id <> auth.uid() and length(trim(q)) >= 2 and (
        (position('@' in q) > 0 and lower(p.email) = lower(trim(q)))
     or (position('@' in q) = 0 and lower(p.nick) like lower(trim(q)) || '%'))
  order by lower(p.nick) limit 10
$$;

create or replace function public.friend_request_send(target uuid) returns text
language plpgsql security definer set search_path = public as $$
declare me uuid := auth.uid(); r record;
begin
  if me is null then return 'login'; end if;
  if not exists (select 1 from public.profiles where user_id = me) then return 'nonick'; end if;   -- sem apelido o pedido não aparece para a outra pessoa
  if target = me then return 'self'; end if;
  if not exists (select 1 from public.profiles where user_id = target) then return 'notfound'; end if;
  if exists (select 1 from public.friendships where a = least(me, target) and b = greatest(me, target)) then return 'friends'; end if;
  select * into r from public.friend_requests where from_id = target and to_id = me and status = 'pending';
  if found then   -- a outra pessoa já tinha enviado para você: vira amizade na hora
    update public.friend_requests set status = 'accepted', notified_to = true where id = r.id;
    insert into public.friendships (a, b) values (least(me, target), greatest(me, target)) on conflict do nothing;
    return 'accepted';
  end if;
  if exists (select 1 from public.friend_requests where from_id = me and to_id = target and status = 'pending') then return 'pending'; end if;
  insert into public.friend_requests (from_id, to_id) values (me, target)
    on conflict (from_id, to_id) do update set status = 'pending', notified_to = false, notified_from = false, seen = false, created_at = now();
  return 'sent';
end $$;

create or replace function public.friend_requests_list()
returns table (id uuid, direction text, other_id uuid, nick text, avatar_emoji text, avatar_color bigint,
               status text, notified_to boolean, notified_from boolean, seen boolean, created_at timestamptz)
language sql security definer set search_path = public as $$
  select r.id, case when r.to_id = auth.uid() then 'in' else 'out' end, o.user_id, o.nick, o.avatar_emoji, o.avatar_color,
         r.status, r.notified_to, r.notified_from, r.seen, r.created_at
  from public.friend_requests r
  join public.profiles o on o.user_id = case when r.to_id = auth.uid() then r.from_id else r.to_id end
  where (r.to_id = auth.uid() and r.status = 'pending')
     or (r.from_id = auth.uid() and (r.status = 'pending' or r.seen = false))
  order by r.created_at desc
$$;

create or replace function public.friend_request_respond(req uuid, accept boolean) returns text
language plpgsql security definer set search_path = public as $$
declare r record;
begin
  select * into r from public.friend_requests where id = req and to_id = auth.uid() and status = 'pending';
  if not found then return 'none'; end if;
  update public.friend_requests set status = case when accept then 'accepted' else 'declined' end, notified_to = true where id = req;
  if accept then
    insert into public.friendships (a, b) values (least(r.from_id, r.to_id), greatest(r.from_id, r.to_id)) on conflict do nothing;
  end if;
  return 'ok';
end $$;

-- what: 'notified_to' (recebeu o aviso) · 'notified_from' (quem enviou foi avisado) · 'seen' (quem enviou viu a resposta: ela some da lista)
create or replace function public.friend_request_mark(req uuid, what text) returns void
language plpgsql security definer set search_path = public as $$
begin
  if what = 'notified_to' then update public.friend_requests set notified_to = true where id = req and to_id = auth.uid();
  elsif what = 'notified_from' then update public.friend_requests set notified_from = true where id = req and from_id = auth.uid();
  elsif what = 'seen' then update public.friend_requests set seen = true, notified_from = true where id = req and from_id = auth.uid();
  end if;
end $$;

create or replace function public.friends_list()
returns table (user_id uuid, nick text, avatar_emoji text, avatar_color bigint)
language sql security definer set search_path = public as $$
  select o.user_id, o.nick, o.avatar_emoji, o.avatar_color
  from public.friendships f
  join public.profiles o on o.user_id = case when f.a = auth.uid() then f.b else f.a end
  where f.a = auth.uid() or f.b = auth.uid()
  order by lower(o.nick)
$$;

create or replace function public.friend_remove(friend uuid) returns void
language plpgsql security definer set search_path = public as $$
begin
  delete from public.friendships where a = least(auth.uid(), friend) and b = greatest(auth.uid(), friend);
  delete from public.friend_requests where (from_id = auth.uid() and to_id = friend) or (from_id = friend and to_id = auth.uid());
end $$;

-- Favoritos de um amigo (só se vocês são amigos)
create or replace function public.friend_favs(friend uuid)
returns table (title text, page_url text, thumb text, kind text, adult boolean, source_base_url text, author text)
language sql security definer set search_path = public as $$
  select i.title, i.page_url, i.thumb, i.kind, i.adult, i.source_base_url, i.author
  from public.items i
  where i.user_id = friend and i.fav = true
    and exists (select 1 from public.friendships f where f.a = least(auth.uid(), friend) and f.b = greatest(auth.uid(), friend))
  order by i.updated_ms desc limit 80
$$;

-- O que os amigos estão assistindo/lendo (últimos 60 dias). friend = null: todos os amigos; senão só aquele.
create or replace function public.friend_activity(friend uuid default null)
returns table (friend_id uuid, nick text, avatar_emoji text, avatar_color bigint, title text, page_url text, thumb text,
               kind text, adult boolean, source_base_url text, label text, updated_ms bigint)
language sql security definer set search_path = public as $$
  with fr as (
    select o.user_id, o.nick, o.avatar_emoji, o.avatar_color
    from public.friendships f
    join public.profiles o on o.user_id = case when f.a = auth.uid() then f.b else f.a end
    where (f.a = auth.uid() or f.b = auth.uid()) and (friend is null or o.user_id = friend)),
  act as (
    select p.user_id, case when p.parent <> '' then p.parent else p.page_url end as item_url,
           max(p.updated_ms) as upd, (array_agg(p.label order by p.updated_ms desc))[1] as label
    from public.progress p join fr on fr.user_id = p.user_id
    where p.updated_ms > (extract(epoch from now()) * 1000)::bigint - 5184000000
    group by p.user_id, case when p.parent <> '' then p.parent else p.page_url end)
  select fr.user_id, fr.nick, fr.avatar_emoji, fr.avatar_color, i.title, i.page_url, i.thumb, i.kind, i.adult,
         i.source_base_url, coalesce(a.label, ''), a.upd
  from act a join fr on fr.user_id = a.user_id
  join public.items i on i.user_id = a.user_id and i.page_url = a.item_url
  order by a.upd desc limit 200
$$;

grant execute on function public.friends_search(text), public.friend_request_send(uuid), public.friend_requests_list(),
  public.friend_request_respond(uuid, boolean), public.friend_request_mark(uuid, text), public.friends_list(),
  public.friend_remove(uuid), public.friend_favs(uuid), public.friend_activity(uuid) to authenticated;

-- Foto de perfil: fica no Storage (pasta avatars/<id da conta>/avatar.jpg). Só a própria pessoa envia e apaga;
-- quem lê é a própria pessoa e os amigos dela. Limite de 512 KB e só JPEG.
insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
  values ('avatars', 'avatars', false, 524288, array['image/jpeg'])
  on conflict (id) do update set public = false, file_size_limit = 524288, allowed_mime_types = array['image/jpeg'];

create or replace function public.is_friend_of_me(other uuid) returns boolean
language sql security definer stable set search_path = public as $$
  select exists (select 1 from public.friendships f where (f.a = auth.uid() and f.b = other) or (f.b = auth.uid() and f.a = other))
$$;
revoke execute on function public.is_friend_of_me(uuid) from public, anon;
grant execute on function public.is_friend_of_me(uuid) to authenticated;

drop policy if exists "avatars: dono e amigos leem" on storage.objects;
drop policy if exists "avatars: dono envia" on storage.objects;
drop policy if exists "avatars: dono troca" on storage.objects;
drop policy if exists "avatars: dono apaga" on storage.objects;
create policy "avatars: dono e amigos leem" on storage.objects for select to authenticated using (
  bucket_id = 'avatars' and (
    (storage.foldername(name))[1] = auth.uid()::text
    or case when (storage.foldername(name))[1] ~ '^[0-9a-f-]{36}$' then public.is_friend_of_me(((storage.foldername(name))[1])::uuid) else false end));
create policy "avatars: dono envia" on storage.objects for insert to authenticated
  with check (bucket_id = 'avatars' and (storage.foldername(name))[1] = auth.uid()::text);
create policy "avatars: dono troca" on storage.objects for update to authenticated
  using (bucket_id = 'avatars' and (storage.foldername(name))[1] = auth.uid()::text)
  with check (bucket_id = 'avatars' and (storage.foldername(name))[1] = auth.uid()::text);
create policy "avatars: dono apaga" on storage.objects for delete to authenticated
  using (bucket_id = 'avatars' and (storage.foldername(name))[1] = auth.uid()::text);

-- Erros e anomalias do app (busca sem resultado, página sem capítulos...): cada pessoa só enxerga os próprios.
create table if not exists public.app_errors (
  id bigint generated always as identity primary key,
  user_id uuid not null default auth.uid() references auth.users(id) on delete cascade,
  created_at timestamptz not null default now(),
  app_version text,
  kind text not null,
  source_url text,
  page_url text,
  query text,
  detail text
);
create index if not exists app_errors_user_time on public.app_errors (user_id, created_at desc);
alter table public.app_errors enable row level security;
drop policy if exists "app_errors: dono insere" on public.app_errors;
drop policy if exists "app_errors: dono le" on public.app_errors;
drop policy if exists "app_errors: dono apaga" on public.app_errors;
create policy "app_errors: dono insere" on public.app_errors for insert to authenticated with check (user_id = auth.uid());
create policy "app_errors: dono le" on public.app_errors for select to authenticated using (user_id = auth.uid());
create policy "app_errors: dono apaga" on public.app_errors for delete to authenticated using (user_id = auth.uid());
revoke all on public.app_errors from anon;

-- Envio de diagnósticos (faltava a permissão, por isso nada chegava).
grant select, insert, delete on public.app_errors to authenticated;

-- Estrutura das páginas lidas pelo app: só entra assinatura nova. Sem texto de conteúdo.
create table if not exists public.page_structures (
  id bigint generated always as identity primary key,
  user_id uuid not null default auth.uid() references auth.users(id) on delete cascade,
  created_at timestamptz not null default now(),
  app_version text,
  host text not null,
  page_shape text not null,
  signature text not null unique,
  structure text not null check (length(structure) <= 8000)
);
alter table public.page_structures enable row level security;
drop policy if exists "page_structures: dono insere" on public.page_structures;
drop policy if exists "page_structures: dono le" on public.page_structures;
create policy "page_structures: dono insere" on public.page_structures for insert to authenticated with check (user_id = auth.uid());
create policy "page_structures: dono le" on public.page_structures for select to authenticated using (user_id = auth.uid());
revoke all on public.page_structures from anon;
grant select, insert on public.page_structures to authenticated;

notify pgrst, 'reload schema';
"""

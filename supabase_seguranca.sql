-- Aniteca: reforço de segurança da nuvem (rode UMA vez no SQL Editor do Supabase, depois do supabase_completo.sql).
-- Pode rodar de novo sem problema. Não muda dados e não muda nada que o app use quando está logado.
--
-- O que já estava certo: todas as tabelas têm RLS ligado, com política "só o dono" (auth.uid() = user_id).
-- O que este arquivo fecha:
--  1) quem NÃO está logado (papel "anon", que qualquer pessoa com a chave pública do app tem) não pode tocar em tabela nenhuma;
--  2) funções do Postgres são executáveis por todos por padrão: aqui só quem está logado (authenticated) pode chamar as do app;
--  3) tabelas e funções criadas no futuro já nascem sem acesso para anon.
-- NÃO ligamos FORCE ROW LEVEL SECURITY de propósito: as funções de amigos (security definer) leem linhas de outros usuários
-- como dono da tabela e deixariam de funcionar.

-- 1) tabelas e sequências: anon sem acesso
revoke all on all tables    in schema public from anon;
revoke all on all sequences in schema public from anon;

-- 2) funções do app: tira de "public" e de anon, devolve só para authenticated
revoke execute on function
  public.friends_search(text), public.friend_request_send(uuid), public.friend_requests_list(),
  public.friend_request_respond(uuid, boolean), public.friend_request_mark(uuid, text), public.friends_list(),
  public.friend_remove(uuid), public.friend_favs(uuid), public.friend_activity(uuid)
from public, anon;
grant execute on function
  public.friends_search(text), public.friend_request_send(uuid), public.friend_requests_list(),
  public.friend_request_respond(uuid, boolean), public.friend_request_mark(uuid, text), public.friends_list(),
  public.friend_remove(uuid), public.friend_favs(uuid), public.friend_activity(uuid)
to authenticated;

-- 3) o que for criado daqui para frente já nasce fechado para anon
alter default privileges in schema public revoke all on tables    from anon;
alter default privileges in schema public revoke all on sequences from anon;
alter default privileges in schema public revoke execute on functions from public, anon;

notify pgrst, 'reload schema';

-- Conferência (opcional): deve voltar vazio. Lista tabelas do app SEM RLS ligado.
-- select tablename from pg_tables where schemaname = 'public' and not rowsecurity;

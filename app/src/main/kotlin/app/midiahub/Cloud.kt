package app.midiahub
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder

interface SecretStore { fun get(k: String): String?; fun put(k: String, v: String?) }

open class CloudException(msg: String) : Exception(msg)
/** O login expirou e não deu para renovar. */
class SessionExpired : CloudException("Sessão expirada. Saia da conta e entre de novo.")
/** HTTP 403 "permission denied for table": a tabela existe, mas o Supabase não liberou o acesso (faltam os GRANT do supabase_completo.sql). */
class Denied(val table: String) : CloudException("sem permissão na tabela $table")

/** Resposta de uma foto de perfil na nuvem: 200 = bytes novos, 304 = a que você já tem vale, 404 = a pessoa não tem foto. */
class AvatarFetch(val code: Int, val bytes: ByteArray?, val etag: String?)

/** Nuvem (Supabase): login e sincronização de fontes, biblioteca, categorias e progresso. */
class Cloud(private val secrets: SecretStore) {
    class Report(val remote: Remote, val done: List<String>, val warnings: List<String>)

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private var access: String? get() = secrets.get("access"); set(v) = secrets.put("access", v)
    private var refreshTok: String? get() = secrets.get("refresh"); set(v) = secrets.put("refresh", v)
    var email: String? get() = secrets.get("email"); private set(v) { secrets.put("email", v); Gate.setEmail(v) }
    var nick: String? get() = secrets.get("nick"); private set(v) = secrets.put("nick", v)
    fun loggedIn() = access != null
    fun logout() { access = null; refreshTok = null; email = null; nick = null }

    private fun raw(method: String, path: String, body: String?, token: String?, extra: Map<String, String> = emptyMap()): Pair<Int, String> {
        val b = Request.Builder().url(Config.SUPABASE_URL + path).header("apikey", Config.ANON_KEY)
        token?.let { b.header("Authorization", "Bearer $it") }
        extra.forEach { (k, v) -> b.header(k, v) }
        b.method(method, body?.toRequestBody("application/json".toMediaType()))
        Net.http.newCall(b.build()).execute().use { return it.code to (it.body?.string() ?: "") }
    }
    // ---------- erros e anomalias (tabela app_errors) ----------
    suspend fun sendErrors(items: List<ErrorLog.Entry>, appVersion: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val rows = items.map { e -> buildJsonObject {
                put("app_version", appVersion); put("kind", e.kind)
                // todas as linhas com as MESMAS chaves: senão a nuvem recusa o lote inteiro (erro 400)
                put("source_url", e.source); put("page_url", e.page); put("query", e.query); put("detail", e.detail)
            } }
            val r = authed("POST", "/rest/v1/app_errors", JsonArray(rows).toString(), mapOf("Prefer" to "return=minimal"))
            r.first in 200..299
        } catch (e: Exception) { false }
    }

    // ---------- estrutura das páginas (tabela page_structures): só entra o que a nuvem ainda não tem ----------
    suspend fun sendPages(items: List<PageMap.Entry>, appVersion: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val rows = items.map { e -> buildJsonObject { put("app_version", appVersion); put("host", e.host); put("page_shape", e.shape); put("signature", e.signature); put("structure", e.structure) } }
            val r = authed("POST", "/rest/v1/page_structures?on_conflict=signature", JsonArray(rows).toString(), mapOf("Prefer" to "resolution=ignore-duplicates,return=minimal"))
            r.first in 200..299
        } catch (e: Exception) { false }
    }

    // ---------- foto de perfil (Storage: avatars/<id da conta>/avatar.jpg) ----------
    private class Bin(val code: Int, val bytes: ByteArray, val headers: okhttp3.Headers)
    private fun rawBin(method: String, path: String, body: ByteArray?, type: String?, token: String, extra: Map<String, String>): Bin {
        val b = Request.Builder().url(Config.SUPABASE_URL + path).header("apikey", Config.ANON_KEY).header("Authorization", "Bearer $token")
        extra.forEach { (k, v) -> b.header(k, v) }
        b.method(method, body?.toRequestBody(type?.toMediaType()))
        Net.http.newCall(b.build()).execute().use { return Bin(it.code, it.body?.bytes() ?: ByteArray(0), it.headers) }
    }
    private fun authedBin(method: String, path: String, body: ByteArray? = null, type: String? = null, extra: Map<String, String> = emptyMap()): Bin {
        val t = access ?: throw SessionExpired()
        var r = rawBin(method, path, body, type, t, extra)
        if (r.code == 401) {
            if (!refresh()) throw SessionExpired()
            r = rawBin(method, path, body, type, access ?: throw SessionExpired(), extra)
            if (r.code == 401) throw SessionExpired()
        }
        return r
    }
    /** Id da conta (campo "sub" do login). */
    fun myId(): String? = try {
        val p = access?.split('.')?.getOrNull(1) ?: return null
        json.parseToJsonElement(String(java.util.Base64.getUrlDecoder().decode(p))).jsonObject["sub"]?.jsonPrimitive?.contentOrNull
    } catch (e: Exception) { null }
    /** Envia a foto (JPEG já reduzida). Devolve null se deu certo, ou o motivo. */
    suspend fun uploadAvatar(jpeg: ByteArray): String? = withContext(Dispatchers.IO) {
        try {
            val id = myId() ?: return@withContext "Entre na conta."
            val r = authedBin("POST", "/storage/v1/object/avatars/$id/avatar.jpg", jpeg, "image/jpeg", mapOf("x-upsert" to "true"))
            if (r.code in 200..299) null else if (r.code == 400 || r.code == 403 || r.code == 404) "A nuvem ainda não está pronta para fotos: rode o supabase_completo.sql de novo (HTTP ${r.code})." else "HTTP ${r.code}"
        } catch (e: SessionExpired) { "Sessão expirada." } catch (e: Exception) { e.message ?: "erro" }
    }
    suspend fun deleteAvatar() { withContext(Dispatchers.IO) { try { val id = myId() ?: return@withContext; authedBin("DELETE", "/storage/v1/object/avatars/$id/avatar.jpg") } catch (e: Exception) { } } }
    /** Baixa a foto de uma conta (a sua ou de um amigo). [etag] = a versão que você já tem: o servidor responde 304 se não mudou. */
    suspend fun fetchAvatar(uid: String, etag: String?): AvatarFetch? = withContext(Dispatchers.IO) {
        try {
            val r = authedBin("GET", "/storage/v1/object/authenticated/avatars/$uid/avatar.jpg", extra = if (etag != null) mapOf("If-None-Match" to etag) else emptyMap())
            when (r.code) { 200 -> AvatarFetch(200, r.bytes, r.headers["ETag"]); 304 -> AvatarFetch(304, null, etag); 400, 404 -> AvatarFetch(404, null, null); else -> null }
        } catch (e: Exception) { null }
    }

    // ---------- chamadas com login e tradução de erros ----------
    private val FIX_DENIED = "Abra o Supabase > SQL Editor, cole o supabase_completo.sql inteiro e clique em Run (ele libera as permissões)."

    /** Chamada com o login atual. Se o servidor disser que o login venceu (401), renova uma vez e repete; se não der, lança SessionExpired. */
    private fun authed(method: String, path: String, body: String? = null, extra: Map<String, String> = emptyMap()): Pair<Int, String> {
        val t = access ?: throw SessionExpired()
        var r = raw(method, path, body, t, extra)
        if (r.first == 401) {
            if (!refresh()) throw SessionExpired()
            r = raw(method, path, body, access ?: throw SessionExpired(), extra)
            if (r.first == 401) throw SessionExpired()
        }
        return r
    }
    /** Texto curto do erro: "HTTP 403: mensagem do servidor". */
    private fun errText(r: Pair<Int, String>): String {
        val msg = try {
            val j = json.parseToJsonElement(r.second).jsonObject
            listOf("message", "msg", "error_description", "error", "hint").firstNotNullOfOrNull { k -> j[k]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } }
        } catch (e: Exception) { null }
        return "HTTP ${r.first}: " + (msg ?: r.second.take(160).ifBlank { "sem resposta" })
    }
    /** 403 / "permission denied": a tabela existe, mas faltam os GRANT do supabase_completo.sql. */
    private fun isDenied(r: Pair<Int, String>): Boolean =
        r.first == 403 || r.second.contains("permission denied", true) || r.second.contains("42501")
    /** Troca mensagens comuns do Supabase por texto em português. */
    private fun friendly(m: String): String = when {
        m.contains("Invalid login credentials", true) -> "E-mail ou senha incorretos."
        m.contains("already registered", true) -> "Esse e-mail já tem conta. Toque em Entrar."
        m.contains("Email not confirmed", true) -> "Confirme o e-mail (veja a caixa de entrada) e tente de novo."
        m.contains("rate limit", true) || m.contains("security purposes", true) -> "Muitas tentativas. Espere um pouco e tente de novo."
        m.contains("should be different", true) -> "A senha nova precisa ser diferente da atual."
        m.contains("at least", true) && m.contains("characters", true) -> "A senha precisa ter pelo menos 6 caracteres."
        else -> m
    }

    private fun store(j: JsonObject) {
        access = j["access_token"]?.jsonPrimitive?.contentOrNull; refreshTok = j["refresh_token"]?.jsonPrimitive?.contentOrNull
    }
    private fun refresh(): Boolean {
        val rt = refreshTok ?: return false
        val r = raw("POST", "/auth/v1/token?grant_type=refresh_token", buildJsonObject { put("refresh_token", rt) }.toString(), null)
        if (r.first != 200) return false
        store(json.parseToJsonElement(r.second).jsonObject); keepRecoveryKey(); return true
    }

    // ---------- "Esqueci a senha" ----------
    private fun norm(m: String) = m.trim().lowercase()
    private fun vaultKey(m: String) = "rec|" + norm(m)
    /** Guarda, no cofre criptografado deste aparelho, a chave de recuperação da conta atual (acompanha a renovação do login). Só é usada depois da digital. */
    private fun keepRecoveryKey() { val m = email ?: return; refreshTok?.let { secrets.put(vaultKey(m), it) } }
    /** Este aparelho já entrou nessa conta e guardou a chave de recuperação? */
    fun hasRecoveryKey(mail: String): Boolean = secrets.get(vaultKey(mail)) != null

    /** Troca a senha usando a chave deste aparelho (o app já pediu a digital). Se der certo, a conta já fica conectada. */
    suspend fun recoverWithKey(mail: String, newPass: String): String? = withContext(Dispatchers.IO) {
        if (newPass.length < 6) return@withContext "A senha precisa ter pelo menos 6 caracteres."
        val rt = secrets.get(vaultKey(mail)) ?: return@withContext "Este celular não tem a chave dessa conta. Use o código por e-mail."
        try {
            val r = raw("POST", "/auth/v1/token?grant_type=refresh_token", buildJsonObject { put("refresh_token", rt) }.toString(), null)
            if (r.first != 200) { secrets.put(vaultKey(mail), null); return@withContext "A chave guardada neste celular venceu. Use o código por e-mail." }
            store(json.parseToJsonElement(r.second).jsonObject); email = mail.trim(); keepRecoveryKey()
            val u = authed("PUT", "/auth/v1/user", buildJsonObject { put("password", newPass) }.toString())
            if (u.first in 200..299) null else friendly(errText(u))
        } catch (e: java.io.IOException) { "Sem conexão com a nuvem." } catch (e: Exception) { "Erro: ${e.message}" }
    }
    /** Chama uma função do banco (amizades): devolve o código HTTP e o texto da resposta. */
    suspend fun rpc(name: String, args: String): Pair<Int, String> = withContext(Dispatchers.IO) {
        try { authed("POST", "/rest/v1/rpc/$name", args) } catch (e: java.io.IOException) { 0 to "Sem conexão com a nuvem." } catch (e: Exception) { 0 to (e.message ?: "erro") }
    }
    /** Guarda emoji e cor do ícone no perfil da conta, para os amigos verem. */
    suspend fun setAvatar(emoji: String, color: Long) { withContext(Dispatchers.IO) {
        try { authed("PATCH", "/rest/v1/profiles?nick=not.is.null", buildJsonObject { put("avatar_emoji", emoji); put("avatar_color", color) }.toString(), mapOf("Prefer" to "return=minimal")) } catch (e: Exception) { }
    } }

    /** Manda para o e-mail da conta um link que abre o Aniteca (aniteca://reset) para escolher a senha nova. */
    suspend fun recoverSend(mail: String): String? = withContext(Dispatchers.IO) {
        try {
            val r = raw("POST", "/auth/v1/recover?redirect_to=" + URLEncoder.encode("aniteca://reset", "UTF-8"), buildJsonObject { put("email", mail.trim()) }.toString(), null)
            if (r.first in 200..299) null else friendly(errText(r))
        } catch (e: java.io.IOException) { "Sem conexão com a nuvem." } catch (e: Exception) { "Erro: ${e.message}" }
    }
    /** O link do e-mail abriu o app com um login temporário: usa esse login para trocar a senha e deixa a conta conectada. */
    suspend fun recoverFromLink(at: String, rt: String?, newPass: String): String? = withContext(Dispatchers.IO) {
        if (newPass.length < 6) return@withContext "A senha precisa ter pelo menos 6 caracteres."
        if (at.isBlank()) return@withContext "O link não trouxe o acesso. Peça outro em \"Esqueci a senha\"."
        try {
            access = at; if (rt != null) refreshTok = rt
            val me = raw("GET", "/auth/v1/user", null, at)
            if (me.first !in 200..299) { access = null; refreshTok = null; return@withContext "O link venceu ou já foi usado. Peça outro em \"Esqueci a senha\"." }
            json.parseToJsonElement(me.second).jsonObject["email"]?.jsonPrimitive?.contentOrNull?.let { email = it }
            val u = authed("PUT", "/auth/v1/user", buildJsonObject { put("password", newPass) }.toString())
            if (u.first in 200..299) { keepRecoveryKey(); null } else friendly(errText(u))
        } catch (e: java.io.IOException) { "Sem conexão com a nuvem." } catch (e: Exception) { "Erro: ${e.message}" }
    }

    /** Retorna mensagem de erro ou null se deu certo. */
    suspend fun auth(mail: String, pass: String, signUp: Boolean): String? = withContext(Dispatchers.IO) {
        try {
            val path = if (signUp) "/auth/v1/signup" else "/auth/v1/token?grant_type=password"
            val r = raw("POST", path, buildJsonObject { put("email", mail); put("password", pass) }.toString(), null)
            val j = json.parseToJsonElement(r.second).jsonObject
            if (j["access_token"] != null) { store(j); email = mail; keepRecoveryKey(); null }
            else if (signUp && r.first in 200..299) "Conta criada. Confirme o e-mail (se o Supabase pedir) e depois toque em Entrar."
            else friendly(listOf("msg", "error_description", "message").firstNotNullOfOrNull { j[it]?.jsonPrimitive?.contentOrNull } ?: "Falha ao entrar (${r.first}).")
        } catch (e: java.io.IOException) { "Sem conexão com a nuvem. Verifique a internet e tente de novo." }
        catch (e: Exception) { "Erro: ${e.message}" }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    private inline fun <reified T> fetch(table: String): List<T> {
        // a nuvem devolve no máximo 1000 linhas por pedido: lê em páginas até acabar
        val order = when (table) { "sources" -> "base_url"; "categories" -> "name"; "prefs" -> "key"; else -> "page_url" }
        val all = ArrayList<T>()
        while (true) {
            val r = authed("GET", "/rest/v1/$table?select=*&order=$order&limit=1000&offset=${all.size}")
            if (isDenied(r)) throw Denied(table)
            if (r.first != 200) throw CloudException("Baixar $table: ${errText(r)}")
            val part: List<T> = json.decodeFromString(r.second)
            all.addAll(part)
            if (part.size < 1000) return all
        }
    }
    /** Baixa uma tabela sem derrubar as outras: se falhar, anota o motivo e devolve lista vazia. Só a sessão expirada interrompe tudo. */
    private inline fun <reified T> fetchOrEmpty(table: String, warn: MutableList<String>, denied: MutableSet<String>): List<T> =
        try { fetch<T>(table) }
        catch (e: SessionExpired) { throw e }
        catch (e: Denied) { denied += e.table; emptyList() }
        catch (e: CloudException) { warn += (e.message ?: "Baixar $table: erro"); emptyList() }
        catch (e: kotlinx.serialization.SerializationException) { warn += "Baixar $table: resposta inesperada da nuvem."; emptyList() }
    /** Envia linhas. Se a nuvem ainda não tem as colunas novas, reenvia só o básico e avisa. Retorna aviso ou null. */
    private fun upsert(table: String, conflict: String, full: List<JsonObject>, core: List<JsonObject>, denied: MutableSet<String>): String? {
        if (full.isEmpty()) return null
        if (full.size > 300) {   // em lotes, para o banco não estourar o tempo
            var warning: String? = null
            for (i in full.indices step 300) {
                val to = minOf(i + 300, full.size)
                upsert(table, conflict, full.subList(i, to), core.subList(i, to), denied)?.let { warning = it }
                if (table in denied) break
            }
            return warning
        }
        fun post(rows: List<JsonObject>) = authed("POST", "/rest/v1/$table?on_conflict=$conflict", JsonArray(rows).toString(),
            mapOf("Prefer" to "resolution=merge-duplicates,return=minimal"))
        var r = post(full)
        if (r.first in 200..299) return null
        if (isDenied(r)) { denied += table; return null }
        if (r.first == 400 && Regex("column|schema cache|PGRST204", RegexOption.IGNORE_CASE).containsMatchIn(r.second)) {
            val r2 = post(core)
            if (r2.first in 200..299) return "$table: a nuvem está desatualizada (rode o supabase_completo.sql); salvei só o básico."
            if (isDenied(r2)) { denied += table; return null }
            r = r2
        }
        return "Enviar $table: ${errText(r)}"
    }

    /** 1) apaga o que você apagou, 2) baixa a nuvem, 3) envia o que é novo/mais recente. Cada tabela falha sozinha, sem derrubar as outras. */
    suspend fun exchange(lib: Library): Report = withContext(Dispatchers.IO) {
        val warn = mutableListOf<String>(); val done = mutableListOf<String>(); val denied = linkedSetOf<String>()
        var prefsOk = true   // a tabela de preferências (aparência) é opcional: se faltar, o app segue sem avisar
        for (d in lib.pendingDeletes) {
            val t = d.substringBefore("|"); val k = d.substringAfter("|")
            val col = when (t) { "items" -> "page_url"; "sources" -> "base_url"; else -> "name" }
            val r = authed("DELETE", "/rest/v1/$t?$col=eq.${enc(k)}", null, mapOf("Prefer" to "return=minimal"))
            if (r.first in 200..299) done += d else if (isDenied(r)) denied += t else warn += "Apagar em $t: ${errText(r)}"
        }
        val remote = Remote(fetchOrEmpty("sources", warn, denied), fetchOrEmpty("items", warn, denied),
            fetchOrEmpty("categories", warn, denied), fetchOrEmpty("progress", warn, denied),
            try { fetch<CPref>("prefs") } catch (e: SessionExpired) { throw e } catch (e: Exception) { prefsOk = false; emptyList() })
        // links repetidos na nuvem: grava o que fica e só então apaga as cópias
        val cl = Links.clean(lib, remote, System.currentTimeMillis())
        val lib = Links.relink(lib, cl.remote)
        fun drop(table: String, col: String, urls: List<String>) { for (u in urls) authed("DELETE", "/rest/v1/$table?$col=eq.${enc(u)}", null, mapOf("Prefer" to "return=minimal")) }
        val keep = cl.keepers.map { buildJsonObject { put("source_base_url", it.source_base_url); put("title", it.title); put("page_url", it.page_url); put("thumb", it.thumb); put("kind", it.kind); put("adult", it.adult)
            put("category", it.category); put("categories", it.categories); put("updated_ms", it.updated_ms); put("added_ms", it.added_ms); put("author", it.author ?: ""); put("base_count", it.base_count); put("live_count", it.live_count); put("tags", it.tags); put("descr", it.descr); put("fav", it.fav) } }
        val keepWarn = upsert("items", "user_id,page_url", keep, keep, denied)
        if (keepWarn == null && "items" !in denied) drop("items", "page_url", cl.dropItems) else keepWarn?.let { warn += it }
        drop("sources", "base_url", cl.dropSources)
        val rItems = cl.remote.items.associateBy { it.page_url }; val rProg = remote.progress.associateBy { it.page_url }
        fun add(w: String?) { if (w != null) warn += w }
        add(upsert("sources", "user_id,base_url",
            lib.sources.map { buildJsonObject { put("name", it.name); put("base_url", it.baseUrl); put("search_template", it.searchTemplate); put("kind", it.kindList.joinToString(",") { k -> k.name }); put("adult", it.adult); put("browser_search", it.browserSearch); put("favorite", it.favorite) } },
            lib.sources.map { buildJsonObject { put("name", it.name); put("base_url", it.baseUrl); put("search_template", it.searchTemplate); put("kind", it.kindList.joinToString(",") { k -> k.name }); put("adult", it.adult) } }, denied))
        add(upsert("categories", "user_id,name",
            lib.categories.map { buildJsonObject { put("name", it.name); put("nsfw", it.nsfw) } },
            lib.categories.map { buildJsonObject { put("name", it.name); put("nsfw", it.nsfw) } }, denied))
        val newItems = lib.items.filter { it.epOf.isEmpty() && ((rItems[it.pageUrl]?.updated_ms ?: -1) < it.updatedMs || it.pageUrl !in rItems) }
        add(upsert("items", "user_id,page_url",
            newItems.map { buildJsonObject { put("source_base_url", it.sourceUrl); put("title", it.title); put("page_url", it.pageUrl); put("thumb", it.thumb?.takeUnless { t -> t.startsWith("file:") }); put("kind", it.kind.name)
                put("adult", it.adult); put("category", it.categories.firstOrNull()); put("categories", JsonArray(it.categories.map { c -> JsonPrimitive(c) }).toString()); put("updated_ms", it.updatedMs); put("added_ms", it.addedMs)
                put("author", it.author); put("base_count", it.baseCount); put("live_count", it.liveCount)
                put("tags", tagsJson(it.tags)); put("descr", it.desc); put("fav", it.fav) } },
            newItems.map { buildJsonObject { put("source_base_url", it.sourceUrl); put("title", it.title); put("page_url", it.pageUrl); put("thumb", it.thumb?.takeUnless { t -> t.startsWith("file:") }); put("kind", it.kind.name); put("adult", it.adult) } }, denied))
        val newProg = lib.progress.filter { (rProg[it.pageUrl]?.updated_ms ?: -1) < it.updatedMs }
        add(upsert("progress", "user_id,page_url",
            newProg.map { buildJsonObject { put("page_url", it.pageUrl); put("position_ms", it.positionMs); put("page_index", it.pageIndex); put("updated_ms", it.updatedMs)
                put("duration_ms", it.durationMs); put("total", it.total); put("done", it.done); put("parent", it.parent); put("label", it.label) } },
            newProg.map { buildJsonObject { put("page_url", it.pageUrl); put("position_ms", it.positionMs); put("page_index", it.pageIndex); put("updated_ms", it.updatedMs) } }, denied))
        val rTheme = remote.prefs.firstOrNull { it.key == "theme" }
        if (prefsOk && lib.settings.themeMs > 0 && (rTheme == null || rTheme.updated_ms < lib.settings.themeMs)) {
            val row = buildJsonObject { put("key", "theme"); put("value", lib.settings.theme); put("updated_ms", lib.settings.themeMs) }
            upsert("prefs", "user_id,key", listOf(row), listOf(row), linkedSetOf())   // falha aqui não derruba a sincronização
        }
        if (denied.isNotEmpty()) warn.add(0, "Sem permissão no Supabase (tabelas: ${denied.joinToString()}). $FIX_DENIED")
        Report(cl.remote, done, warn)
    }

    // ---- apelido, senha e ideias ----
    suspend fun loadNick(): String? = withContext(Dispatchers.IO) {
        try {
            val r = authed("GET", "/rest/v1/profiles?select=nick&limit=1")
            if (r.first != 200) return@withContext nick
            val n = json.parseToJsonElement(r.second).jsonArray.firstOrNull()?.jsonObject?.get("nick")?.jsonPrimitive?.contentOrNull
            if (n != null) nick = n
            nick
        } catch (e: Exception) { nick }
    }
    suspend fun setNick(n: String): String? = withContext(Dispatchers.IO) {
        val v = n.trim()
        if (!Regex("[A-Za-z0-9_.-]{3,20}").matches(v)) return@withContext "O apelido precisa ter de 3 a 20 caracteres: letras, números, ponto, hífen ou _ (sem espaço)."
        try {
            val body = JsonArray(listOf(buildJsonObject { put("nick", v); put("email", email ?: "") })).toString()
            val r = authed("POST", "/rest/v1/profiles?on_conflict=user_id", body, mapOf("Prefer" to "resolution=merge-duplicates,return=minimal"))
            when {
                r.first in 200..299 -> { nick = v; null }
                r.first == 409 || r.second.contains("23505") || r.second.contains("duplicate", true) -> "Esse apelido já está em uso. Escolha outro."
                isDenied(r) || r.second.contains("relation", true) -> "A nuvem ainda não tem a tabela de apelidos: rode o supabase_completo.sql no Supabase."
                else -> "Não consegui salvar o apelido: ${errText(r)}"
            }
        } catch (e: java.io.IOException) { "Sem conexão com a nuvem." } catch (e: Exception) { "Erro: ${e.message}" }
    }
    suspend fun changePassword(p: String): String? = withContext(Dispatchers.IO) {
        if (p.length < 6) return@withContext "A senha precisa ter pelo menos 6 caracteres."
        try {
            val r = authed("PUT", "/auth/v1/user", buildJsonObject { put("password", p) }.toString())
            if (r.first in 200..299) null else friendly(errText(r))
        } catch (e: java.io.IOException) { "Sem conexão com a nuvem." } catch (e: Exception) { "Erro: ${e.message}" }
    }
    suspend fun sendIdea(text: String): String? = withContext(Dispatchers.IO) {
        try {
            val body = JsonArray(listOf(buildJsonObject { put("nick", nick ?: (email ?: "").substringBefore('@')); put("email", email ?: ""); put("text", text.trim()) })).toString()
            val r = authed("POST", "/rest/v1/ideas", body, mapOf("Prefer" to "return=minimal"))
            if (r.first in 200..299) null
            else if (isDenied(r) || r.second.contains("relation", true)) "A nuvem ainda não tem a tabela de ideias: rode o supabase_completo.sql no Supabase."
            else "Não consegui enviar: ${errText(r)}"
        } catch (e: java.io.IOException) { "Sem conexão com a nuvem." } catch (e: Exception) { "Erro: ${e.message}" }
    }
    suspend fun ideas(): Pair<List<Idea>, String?> = withContext(Dispatchers.IO) {
        try {
            val r = authed("GET", "/rest/v1/ideas?select=*&order=created_at.desc")
            if (r.first != 200) emptyList<Idea>() to "Não consegui carregar: ${errText(r)}"
            else json.decodeFromString<List<Idea>>(r.second) to null
        } catch (e: java.io.IOException) { emptyList<Idea>() to "Sem conexão com a nuvem." } catch (e: Exception) { emptyList<Idea>() to "Erro: ${e.message}" }
    }
    suspend fun deleteIdea(id: String): String? = withContext(Dispatchers.IO) {
        try {
            val r = authed("DELETE", "/rest/v1/ideas?id=eq.${enc(id)}", null, mapOf("Prefer" to "return=minimal"))
            if (r.first in 200..299) null else "Não consegui apagar: ${errText(r)}"
        } catch (e: Exception) { "Erro: ${e.message}" }
    }

    /** Diagnóstico: o que está funcionando na nuvem e o que não está. */
    suspend fun test(): String = withContext(Dispatchers.IO) {
        val sb = StringBuilder()
        try {
            val r = raw("GET", "/auth/v1/settings", null, null)
            sb.appendLine(if (r.first == 200) "✓ Servidor da nuvem acessível" else "✗ Servidor respondeu ${errText(r)}")
        } catch (e: Exception) { return@withContext "✗ Sem conexão com a nuvem (${e.javaClass.simpleName}). Confira a internet do celular." }
        if (!loggedIn()) sb.appendLine("✗ Sem conta conectada") else try {
            val okTables = mutableListOf<String>(); val denied = mutableListOf<String>()
            for (t in listOf("sources", "items", "categories", "progress", "prefs", "profiles", "ideas")) {
                val r = authed("GET", "/rest/v1/$t?select=*&limit=1")
                when {
                    r.first == 200 -> { okTables += t; sb.appendLine("✓ Tabela $t") }
                    isDenied(r) -> { denied += t; sb.appendLine("✗ Tabela $t: sem permissão (faltam os GRANT)") }
                    else -> sb.appendLine("✗ Tabela $t: ${errText(r)}")
                }
            }
            if (denied.isNotEmpty()) sb.appendLine("➜ $FIX_DENIED")
            // colunas novas: só faz sentido conferir nas tabelas que responderam; erro de permissão não é coluna faltando
            val cols = mapOf("sources" to "browser_search,favorite", "items" to "category,categories,updated_ms,added_ms,author,base_count,live_count,tags,descr,fav", "progress" to "duration_ms,total,done,parent,label")
            val missing = cols.filter { (t, c) -> t in okTables && authed("GET", "/rest/v1/$t?select=$c&limit=1").first == 400 }.keys
            if (missing.isNotEmpty()) sb.appendLine("✗ Faltam colunas novas em: ${missing.joinToString()}. Rode o supabase_completo.sql no Supabase.")
            else if (okTables.size == 7) sb.appendLine("✓ Colunas novas presentes")
            val absent = listOf("prefs", "profiles", "ideas").filter { it !in okTables && it !in denied }
            if (absent.isNotEmpty() || missing.isNotEmpty()) sb.appendLine("➜ Toque em Copiar SQL da nuvem, abra Supabase > SQL Editor, cole e clique em Run. Depois toque em Testar a nuvem de novo.")
        } catch (e: CloudException) { sb.appendLine("✗ ${e.message}") }
        sb.toString().trim()
    }
}

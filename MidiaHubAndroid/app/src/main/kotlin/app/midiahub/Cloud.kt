package app.midiahub
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder

interface SecretStore { fun get(k: String): String?; fun put(k: String, v: String?) }

class Cloud(private val secrets: SecretStore) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private var access: String? get() = secrets.get("access"); set(v) = secrets.put("access", v)
    private var refreshTok: String? get() = secrets.get("refresh"); set(v) = secrets.put("refresh", v)
    var email: String? get() = secrets.get("email"); private set(v) = secrets.put("email", v)
    fun loggedIn() = access != null
    fun logout() { access = null; refreshTok = null; email = null }

    private fun raw(method: String, path: String, body: String?, token: String?, extra: Map<String, String> = emptyMap()): Pair<Int, String> {
        val b = Request.Builder().url(Config.SUPABASE_URL + path).header("apikey", Config.ANON_KEY)
        token?.let { b.header("Authorization", "Bearer $it") }
        extra.forEach { (k, v) -> b.header(k, v) }
        b.method(method, body?.toRequestBody("application/json".toMediaType()))
        Net.http.newCall(b.build()).execute().use { return it.code to (it.body?.string() ?: "") }
    }
    private fun store(j: JsonObject) {
        access = j["access_token"]?.jsonPrimitive?.contentOrNull; refreshTok = j["refresh_token"]?.jsonPrimitive?.contentOrNull
    }
    private fun refresh(): Boolean {
        val rt = refreshTok ?: return false
        val r = raw("POST", "/auth/v1/token?grant_type=refresh_token", buildJsonObject { put("refresh_token", rt) }.toString(), null)
        if (r.first != 200) return false
        store(json.parseToJsonElement(r.second).jsonObject); return true
    }
    private fun authed(method: String, path: String, body: String? = null, extra: Map<String, String> = emptyMap()): Pair<Int, String> {
        var r = raw(method, path, body, access, extra)
        if (r.first == 401 && refresh()) r = raw(method, path, body, access, extra)
        return r
    }

    /** Retorna mensagem de erro ou null se deu certo. */
    suspend fun auth(mail: String, pass: String, signUp: Boolean): String? = withContext(Dispatchers.IO) {
        try {
            val path = if (signUp) "/auth/v1/signup" else "/auth/v1/token?grant_type=password"
            val r = raw("POST", path, buildJsonObject { put("email", mail); put("password", pass) }.toString(), null)
            val j = json.parseToJsonElement(r.second).jsonObject
            if (j["access_token"] != null) { store(j); email = mail; null }
            else if (signUp && r.first in 200..299) "Conta criada. Confirme o e-mail (se o Supabase pedir) e depois toque em Entrar."
            else j["msg"]?.jsonPrimitive?.contentOrNull ?: j["error_description"]?.jsonPrimitive?.contentOrNull ?: "Falha ao entrar (${r.first})."
        } catch (e: Exception) { "Sem conexão: ${e.message}" }
    }

    private inline fun <reified T> upsert(table: String, conflict: String, rows: List<T>) {
        if (rows.isEmpty()) return
        val r = authed("POST", "/rest/v1/$table?on_conflict=$conflict", json.encodeToString(rows),
            mapOf("Prefer" to "resolution=merge-duplicates,return=minimal"))
        if (r.first !in 200..299) error("Falha ao enviar $table: ${r.first} ${r.second}")
    }
    private inline fun <reified T> fetch(table: String): List<T> {
        val r = authed("GET", "/rest/v1/$table?select=*")
        if (r.first != 200) error("Falha ao baixar $table: ${r.first} ${r.second}")
        return json.decodeFromString(r.second)
    }
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    /** 1) apaga o que você apagou, 2) baixa a nuvem, 3) envia o que é novo/mais recente. Devolve a nuvem e as exclusões feitas. */
    suspend fun exchange(lib: Library): Pair<Remote, List<String>> = withContext(Dispatchers.IO) {
        val done = mutableListOf<String>()
        for (d in lib.pendingDeletes) {
            val t = d.substringBefore("|"); val k = d.substringAfter("|")
            val col = when (t) { "items" -> "page_url"; "sources" -> "base_url"; else -> "name" }
            val r = authed("DELETE", "/rest/v1/$t?$col=eq.${enc(k)}", null, mapOf("Prefer" to "return=minimal"))
            if (r.first in 200..299) done += d else error("Falha ao apagar $t: ${r.first}")
        }
        val remote = Remote(fetch("sources"), fetch("items"), fetch("categories"), fetch("progress"))
        val rItems = remote.items.associateBy { it.page_url }; val rProg = remote.progress.associateBy { it.page_url }
        upsert("sources", "user_id,base_url", lib.sources.map { CSource(it.name, it.baseUrl, it.searchTemplate, it.kind.name, it.adult) })
        upsert("categories", "user_id,name", lib.categories.map { CCategory(it.name, it.nsfw) })
        upsert("items", "user_id,page_url", lib.items.filter { (rItems[it.pageUrl]?.updated_ms ?: -1) < it.updatedMs || it.pageUrl !in rItems }
            .map { CItem(it.sourceUrl, it.title, it.pageUrl, it.thumb, it.kind.name, it.adult, it.category, it.updatedMs) })
        upsert("progress", "user_id,page_url", lib.progress.filter { (rProg[it.pageUrl]?.updated_ms ?: -1) < it.updatedMs }
            .map { CProgress(it.pageUrl, it.positionMs, it.pageIndex, it.updatedMs) })
        remote to done
    }
}

package app.midiahub

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.text.Normalizer

/** A obra da biblioteca ligada ao MyAnimeList e/ou ao IMDb, com as notas. Sem os ids = "não reconhecida": fica sem informação. */
data class Ref(
    val key: String = "",                       // nome da obra já "limpo" (serve para achar a mesma obra pelo nome em outras telas)
    val malId: Long = 0, val malTitle: String = "", val malMean: Double = 0.0, val malUsers: Int = 0, val malYear: Int = 0,
    val imdbId: String = "", val imdbRating: Double = 0.0, val imdbVotes: String = "", val metascore: Int = 0, val tomato: Int = 0,
    val imdbSeasons: Int = 0, val imdbYear: Int = 0,
    val myMal: Int = 0,                         // a sua nota no MyAnimeList (enviada para lá)
    val myScore: Int = 0,                       // a sua nota guardada só no Aniteca (o IMDb não deixa apps enviarem nota)
    val checked: Long = 0)

class MalHit(val id: Long, val titles: List<String>, val mean: Double, val users: Int, val year: Int, val episodes: Int, val type: String)
class MalEntry(val id: Long, val title: String, val status: String, val score: Int, val watched: Int, val total: Int, val pic: String?)
class EpRating(val ep: Int, val title: String, val rating: Double, val released: String)

/** Comparação de nomes: tira acentos, "dublado", "2ª temporada", números de episódio etc. para achar a mesma obra com outro nome. */
object Names {
    private val diac = Regex("\\p{M}+")
    private val brackets = Regex("\\[[^\\]]*]|\\([^)]*\\)")
    private val seasonRx = Regex("(\\d+)(?:st|nd|rd|th)\\s+season|\\b(?:season|temporada)\\s+(\\d+)|\\b(\\d+)\\s*(?:a|o|ª|º)?\\s*temporada")
    private val epRx = Regex("\\b(?:episodio|episode|ep)\\s*\\d+\\b")
    private val junkRx = Regex("\\b(?:dublado|legendado|dub|sub|todos os episodios|completo|online|assistir|hd|720p|1080p|4k|bd|bluray)\\b")
    private val nonAlnum = Regex("[^a-z0-9]+")
    private val spaces = Regex("\\s+")

    fun fold(s: String): String = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(diac, "")

    fun seasonNo(s: String): Int {
        val m = seasonRx.find(fold(s)) ?: return 1
        return m.groupValues.drop(1).firstOrNull { it.isNotEmpty() }?.toIntOrNull() ?: 1
    }

    /** Palavras que os sites põem no fim do título ("Naruto - Animes Online", "Todos os Episodios Gratis"): não fazem parte do nome da obra. */
    private val siteTail = setOf("animes", "online", "gratis", "gratuito", "gratuita", "hd", "todos", "episodios", "episodio", "completo", "completos")

    fun base(s: String): String {
        var t = fold(s).replace(brackets, " ")
        t = t.replace(seasonRx, " ").replace(epRx, " ").replace(junkRx, " ")
        var parts = t.replace(nonAlnum, " ").replace(spaces, " ").trim().split(' ')
        while (parts.size > 1 && parts.last() in siteTail) parts = parts.dropLast(1)
        return parts.joinToString(" ")
    }

    private fun lev(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1); cur[0] = i
            for (j in 1..b.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            prev = cur
        }
        return prev[b.length]
    }

    /** 0..1: quanto os dois nomes (já limpos) são parecidos. */
    fun sim(a: String, b: String): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        if (a == b) return 1.0
        val ratio = 1.0 - lev(a.take(80), b.take(80)).toDouble() / maxOf(minOf(a.length, 80), minOf(b.length, 80))
        val ta = a.split(' ').toSet(); val tb = b.split(' ').toSet()
        val dice = 2.0 * ta.intersect(tb).size / (ta.size + tb.size)
        val contain = if (minOf(a.length, b.length) >= 5 && (a.contains(b) || b.contains(a))) 0.88 else 0.0
        return maxOf(ratio, dice, contain)
    }
}

private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

/** MyAnimeList: API oficial (precisa do Client ID, que você cria em myanimelist.net/apiconfig). Sem Client ID, as notas públicas vêm do Jikan. */
object Mal {
    const val REDIRECT = "aniteca://mal"
    private const val API = "https://api.myanimelist.net/v2"
    private val rnd = java.security.SecureRandom()
    private const val CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"
    private fun rand(n: Int): String = (1..n).map { CHARS[rnd.nextInt(CHARS.length)] }.joinToString("")

    /** Último motivo da API oficial ter recusado (Client ID errado, por exemplo). Vazio = está tudo certo. */
    @Volatile var officialError: String = ""

    fun clientId(): String = Ratings.get("mal_client_id").orEmpty().trim()
    fun loggedIn(): Boolean = !Ratings.get("mal_refresh").isNullOrBlank()

    /** Endereço da página de login do MyAnimeList (o MAL só aceita PKCE "plain": o código de verificação vai igual nos dois passos). */
    fun authUrl(): String? {
        val cid = clientId(); if (cid.isBlank()) return null
        val v = rand(64); val s = rand(16)
        Ratings.put("mal_verifier", v); Ratings.put("mal_state", s)
        return "https://myanimelist.net/v1/oauth2/authorize?response_type=code&client_id=" + enc(cid) + "&code_challenge=" + v +
            "&code_challenge_method=plain&state=" + s + "&redirect_uri=" + enc(REDIRECT)
    }

    /** Volta do navegador: aniteca://mal?code=...&state=... */
    fun handle(data: android.net.Uri?) {
        if (data == null || data.scheme != "aniteca" || data.host != "mal") return
        val code = data.getQueryParameter("code")
        if (code == null) { Ratings.message = "MyAnimeList: " + (data.getQueryParameter("error") ?: "login cancelado") + "."; return }
        if (data.getQueryParameter("state") != Ratings.get("mal_state")) { Ratings.message = "MyAnimeList: resposta inválida. Tente entrar de novo."; return }
        Ratings.launch { exchange(code) }
    }

    private fun tokenCall(body: FormBody): Pair<Int, JSONObject?> {
        val rq = Request.Builder().url("https://myanimelist.net/v1/oauth2/token").post(body).header("Accept", "application/json").build()
        val (code, txt) = Net.http.newCall(rq).execute().use { r -> r.code to r.body?.string().orEmpty() }
        return code to (try { JSONObject(txt) } catch (e: Exception) { null })
    }

    private fun saveTokens(j: JSONObject) {
        Ratings.put("mal_access", j.optString("access_token"))
        j.optString("refresh_token").takeIf { it.isNotBlank() }?.let { Ratings.put("mal_refresh", it) }
        Ratings.put("mal_exp", (System.currentTimeMillis() + j.optLong("expires_in", 3600) * 1000).toString())
    }

    private fun exchange(code: String) {
        try {
            val body = FormBody.Builder().add("client_id", clientId()).add("grant_type", "authorization_code").add("code", code)
                .add("redirect_uri", REDIRECT).add("code_verifier", Ratings.get("mal_verifier").orEmpty()).build()
            val (c, j) = tokenCall(body)
            if (j == null || c !in 200..299 || j.optString("access_token").isBlank()) {
                Ratings.message = "MyAnimeList: não consegui entrar (${j?.optString("message").orEmpty().ifBlank { "código $c" }})."; return
            }
            saveTokens(j)
            val me = call("GET", "$API/users/@me")
            Ratings.put("mal_user", me.optString("name"))
            Ratings.malUser = me.optString("name")
            Ratings.message = "MyAnimeList: conectado como ${me.optString("name")}."
        } catch (e: Exception) { Ratings.message = "MyAnimeList: erro ao entrar (${e.message})." }
    }

    fun logout() {
        for (k in listOf("mal_access", "mal_refresh", "mal_exp", "mal_user", "mal_verifier", "mal_state")) Ratings.put(k, null)
        Ratings.malUser = null
    }

    private fun token(): String? {
        val rt = Ratings.get("mal_refresh") ?: return null
        val exp = Ratings.get("mal_exp")?.toLongOrNull() ?: 0L
        val at = Ratings.get("mal_access")
        if (!at.isNullOrBlank() && System.currentTimeMillis() < exp - 60_000) return at
        val body = FormBody.Builder().add("client_id", clientId()).add("grant_type", "refresh_token").add("refresh_token", rt).build()
        val (c, j) = tokenCall(body)
        if (j != null && c in 200..299 && j.optString("access_token").isNotBlank()) { saveTokens(j); return Ratings.get("mal_access") }
        if (c == 400 || c == 401) { logout(); Ratings.message = "MyAnimeList: o login venceu. Entre de novo." }
        return null
    }

    private fun call(method: String, url: String, form: FormBody? = null, retry: Boolean = true): JSONObject {
        val tk = token()
        val rb = Request.Builder().url(url).header("Accept", "application/json")
        if (tk != null) rb.header("Authorization", "Bearer $tk") else rb.header("X-MAL-CLIENT-ID", clientId())
        when (method) { "PUT" -> rb.put(form ?: FormBody.Builder().build()); else -> rb.get() }
        val (code, txt) = Net.http.newCall(rb.build()).execute().use { r -> r.code to r.body?.string().orEmpty() }
        if (code == 401 && retry && tk != null) { Ratings.put("mal_exp", "0"); return call(method, url, form, false) }
        if (code == 429) { Thread.sleep(3000); throw java.io.IOException("MAL: muitos pedidos") }
        if (code !in 200..299) throw java.io.IOException("MAL $code")
        return JSONObject(txt.ifBlank { "{}" })
    }

    private fun official(n: JSONObject): MalHit {
        val alt = n.optJSONObject("alternative_titles")
        val titles = ArrayList<String>()
        alt?.optString("en")?.takeIf { it.isNotBlank() }?.let { titles.add(it) }
        titles.add(n.optString("title"))
        alt?.optJSONArray("synonyms")?.let { a -> for (k in 0 until a.length()) a.optString(k).takeIf { it.isNotBlank() }?.let { titles.add(it) } }
        alt?.optString("ja")?.takeIf { it.isNotBlank() }?.let { titles.add(it) }
        return MalHit(n.optLong("id"), titles.filter { it.isNotBlank() }.distinct(), n.optDouble("mean", 0.0), n.optInt("num_scoring_users"),
            n.optJSONObject("start_season")?.optInt("year") ?: 0, n.optInt("num_episodes"), n.optString("media_type"))
    }

    // ---- Jikan: espelho público do MyAnimeList (sem login nem chave), usado enquanto não há Client ID ----
    private fun jikan(path: String): JSONObject {
        val rq = Request.Builder().url("https://api.jikan.moe/v4$path").header("Accept", "application/json").build()
        val (code, txt) = Net.http.newCall(rq).execute().use { r -> r.code to r.body?.string().orEmpty() }
        if (code == 429) { Thread.sleep(3000); throw java.io.IOException("Jikan: muitos pedidos") }
        if (code !in 200..299) throw java.io.IOException("Jikan $code")
        return JSONObject(txt.ifBlank { "{}" })
    }

    private fun jikanHit(n: JSONObject): MalHit {
        val titles = ArrayList<String>()
        n.optString("title_english").takeIf { it.isNotBlank() && it != "null" }?.let { titles.add(it) }
        titles.add(n.optString("title"))
        n.optJSONArray("titles")?.let { a -> for (k in 0 until a.length()) a.optJSONObject(k)?.optString("title")?.takeIf { it.isNotBlank() }?.let { titles.add(it) } }
        val year = n.optInt("year").takeIf { it > 0 } ?: n.optJSONObject("aired")?.optJSONObject("prop")?.optJSONObject("from")?.optInt("year") ?: 0
        return MalHit(n.optLong("mal_id"), titles.filter { it.isNotBlank() }.distinct(), n.optDouble("score", 0.0), n.optInt("scored_by"),
            year, n.optInt("episodes"), n.optString("type").lowercase())
    }

    fun search(q: String): List<MalHit> {
        if (clientId().isNotBlank()) {
            try {
                val j = call("GET", "$API/anime?q=${enc(q)}&limit=10&fields=alternative_titles,mean,num_scoring_users,start_season,num_episodes,media_type")
                officialError = ""
                val arr = j.optJSONArray("data") ?: return emptyList()
                return (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.optJSONObject("node")?.let { official(it) } }
            } catch (e: java.io.IOException) {
                officialError = e.message ?: "erro de rede"      // Client ID errado ou API fora do ar: não deixa a biblioteca sem nota, usa o Jikan
            }
        }
        val arr = jikan("/anime?q=${enc(q)}&limit=10").optJSONArray("data") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let { jikanHit(it) } }
    }

    fun byId(id: Long): MalHit? {
        if (clientId().isNotBlank()) {
            try {
                val h = official(call("GET", "$API/anime/$id?fields=alternative_titles,mean,num_scoring_users,start_season,num_episodes,media_type"))
                officialError = ""
                return h
            } catch (e: java.io.IOException) { officialError = e.message ?: "erro de rede" }
        }
        return jikan("/anime/$id").optJSONObject("data")?.let { jikanHit(it) }
    }

    /** A melhor correspondência para o nome da obra, ou null se nenhuma for parecida o bastante. */
    fun best(title: String): MalHit? {
        val want = Names.base(title)
        if (want.length < 3) return null
        val sn = Names.seasonNo(title)
        // se o nome inteiro não achar, tenta só o começo dele (os sites escrevem o nome de outro jeito, com subtítulo etc.)
        val words = want.split(' ')
        val queries = LinkedHashSet<String>()
        queries.add(want.take(60))
        if (words.size > 4) queries.add(words.take(4).joinToString(" "))
        if (words.size > 2) queries.add(words.take(2).joinToString(" "))
        var top: MalHit? = null; var topS = 0.0
        var first = true
        for (q in queries) {
            if (!first) Thread.sleep(600)      // o Jikan aceita poucos pedidos por segundo
            first = false
            for (h in search(q)) {
                var s = 0.0
                for (t in h.titles) s = maxOf(s, Names.sim(want, Names.base(t)))
                val hs = h.titles.maxOfOrNull { Names.seasonNo(it) } ?: 1
                s += if (sn == hs) 0.04 else if (sn > 1 || hs > 1) -0.12 else 0.0
                if (s > topS) { topS = s; top = h }
            }
            if (topS >= 0.88) break
        }
        return if (topS >= 0.85) top else null
    }

    // ---- precisa de login ----
    fun myStatus(id: Long): Int? {
        if (!loggedIn()) return null
        val st = call("GET", "$API/anime/$id?fields=my_list_status").optJSONObject("my_list_status") ?: return 0
        return st.optInt("score")
    }

    fun setScore(id: Long, score: Int): Boolean {
        call("PUT", "$API/anime/$id/my_list_status", FormBody.Builder().add("score", score.toString()).build())
        return true
    }

    fun me(): String? = if (loggedIn()) call("GET", "$API/users/@me").optString("name") else null

    /** A sua lista inteira (com a nota e o andamento de cada anime). */
    fun myList(): List<MalEntry> {
        val out = ArrayList<MalEntry>()
        var url: String? = "$API/users/@me/animelist?fields=list_status,num_episodes&limit=100&nsfw=true&sort=list_updated_at"
        var pages = 0
        while (url != null && pages < 30) {
            val j = call("GET", url)
            val arr = j.optJSONArray("data") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val n = o.optJSONObject("node") ?: continue
                val ls = o.optJSONObject("list_status")
                out.add(MalEntry(n.optLong("id"), n.optString("title"), ls?.optString("status").orEmpty(), ls?.optInt("score") ?: 0,
                    ls?.optInt("num_episodes_watched") ?: 0, n.optInt("num_episodes"), n.optJSONObject("main_picture")?.optString("medium")))
            }
            url = j.optJSONObject("paging")?.optString("next")?.takeIf { it.isNotBlank() }
            pages++
        }
        return out
    }
}

/** IMDb: o IMDb não tem API aberta nem login para apps; as notas vêm do OMDb (chave grátis em omdbapi.com), que traz IMDb, Metascore e Rotten Tomatoes. */
object Omdb {
    fun key(): String = Ratings.get("omdb_key").orEmpty().trim()

    private fun call(q: String): JSONObject? {
        val k = key(); if (k.isBlank()) return null
        val (code, txt) = Net.http.newCall(Request.Builder().url("https://www.omdbapi.com/?apikey=${enc(k)}&$q").build()).execute()
            .use { r -> r.code to r.body?.string().orEmpty() }
        if (code == 401) { Ratings.message = "OMDb: chave inválida ou limite diário atingido."; return null }
        if (code !in 200..299) throw java.io.IOException("OMDb $code")
        val j = JSONObject(txt.ifBlank { "{}" })
        return if (j.optString("Response") == "True") j else null
    }

    fun byTitle(title: String, year: Int, movie: Boolean): JSONObject? =
        call("t=${enc(title)}&type=${if (movie) "movie" else "series"}" + (if (year > 0) "&y=$year" else ""))

    fun season(imdbId: String, n: Int): List<EpRating> {
        val arr = call("i=${enc(imdbId)}&Season=$n")?.optJSONArray("Episodes") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let { e -> EpRating(e.optString("Episode").toIntOrNull() ?: (i + 1), e.optString("Title"), e.optString("imdbRating").toDoubleOrNull() ?: 0.0, e.optString("Released")) }
        }
    }
}

/** Guarda os vínculos e as notas, procura obras novas aos poucos (sem estourar o limite dos sites) e avisa a tela quando algo muda. */
object Ratings {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var backend: Backend? = null
    private val map = mutableStateMapOf<String, Ref>()          // pageUrl da obra na biblioteca -> vínculo
    private val titleIdx = HashMap<String, Ref>()                // nome limpo -> vínculo (para achar a mesma obra pelo nome, ex.: na busca)
    var rev by mutableStateOf(0)
    val busy = mutableStateListOf<String>()                      // obras sendo procuradas agora
    var autoOn by mutableStateOf(true)
    var malUser by mutableStateOf<String?>(null)
    var hasOmdb by mutableStateOf(false)
    var message by mutableStateOf("")
    var pending by mutableStateOf(0)
    // diagnóstico mostrado em Notas e listas: por que nenhuma obra foi reconhecida
    var tried by mutableStateOf(0)
    var missed by mutableStateOf(0)
    var lastError by mutableStateOf("")
    var lastMiss by mutableStateOf("")
    var testResult by mutableStateOf("")
    private val requested = HashSet<String>()
    private val queue = Channel<Item>(Channel.UNLIMITED)
    private val gate = Mutex()
    private var saveJob: Job? = null
    private const val DAY = 24L * 3600 * 1000

    fun launch(block: suspend CoroutineScope.() -> Unit) { scope.launch(block = block) }

    fun get(k: String): String? = backend?.secretGet(k)
    fun put(k: String, v: String?) { backend?.secretPut(k, v) }

    fun attach(b: Backend) {
        if (backend != null) return
        backend = b
        autoOn = get("ratings_auto") != "0"
        hasOmdb = !get("omdb_key").isNullOrBlank()
        malUser = get("mal_user")?.takeIf { it.isNotBlank() }
        load()
        scope.launch {
            for (item in queue) {
                try { link(item, false) } catch (e: Exception) { }
                pending = maxOf(0, pending - 1)
            }
        }
    }

    fun setAuto(on: Boolean) { autoOn = on; put("ratings_auto", if (on) "1" else "0") }
    fun setOmdbKey(k: String) { put("omdb_key", k.trim().ifBlank { null }); hasOmdb = k.isNotBlank() }
    fun setMalClientId(k: String) { put("mal_client_id", k.trim().ifBlank { null }) }

    // ---------- guardar no aparelho ----------
    private fun file(): File? = backend?.appDir()?.let { File(it, "ratings.json") }

    private fun toJson(r: Ref) = JSONObject().put("k", r.key).put("mi", r.malId).put("mt", r.malTitle).put("mm", r.malMean).put("mu", r.malUsers).put("my", r.malYear)
        .put("ii", r.imdbId).put("ir", r.imdbRating).put("iv", r.imdbVotes).put("ms", r.metascore).put("rt", r.tomato).put("is", r.imdbSeasons).put("iy", r.imdbYear)
        .put("sm", r.myMal).put("sl", r.myScore).put("ck", r.checked)

    private fun fromJson(o: JSONObject) = Ref(o.optString("k"), o.optLong("mi"), o.optString("mt"), o.optDouble("mm", 0.0), o.optInt("mu"), o.optInt("my"),
        o.optString("ii"), o.optDouble("ir", 0.0), o.optString("iv"), o.optInt("ms"), o.optInt("rt"), o.optInt("is"), o.optInt("iy"),
        o.optInt("sm"), o.optInt("sl"), o.optLong("ck"))

    private fun load() {
        try {
            val f = file() ?: return
            if (!f.exists()) return
            val j = JSONObject(f.readText())
            for (k in j.keys()) map[k] = fromJson(j.getJSONObject(k))
            // a comparação de nomes foi melhorada (v2): as obras que ficaram "sem nota" antes são procuradas de novo
            if (get("ratings_ver") != "2") {
                for ((k, v) in map.toMap()) if (v.malId == 0L && v.imdbId.isEmpty()) map[k] = v.copy(checked = 0)
                put("ratings_ver", "2"); saveSoon()
            }
            reindex()
        } catch (e: Exception) { }
    }

    private fun saveSoon() {
        saveJob?.cancel()
        saveJob = scope.launch {
            delay(1500)
            try {
                val j = JSONObject()
                for ((k, v) in map.toMap()) j.put(k, toJson(v))
                val f = file() ?: return@launch
                val tmp = File(f.parentFile, "ratings.json.tmp")
                tmp.writeText(j.toString()); tmp.copyTo(f, overwrite = true); tmp.delete()
            } catch (e: Exception) { }
        }
    }

    private fun reindex() {
        synchronized(titleIdx) {
            titleIdx.clear()
            for (r in map.values) if (r.key.isNotEmpty() && (r.malMean > 0 || r.imdbRating > 0)) titleIdx.putIfAbsent(r.key, r)
        }
        rev++
    }

    private fun store(pageUrl: String, r: Ref) { map[pageUrl] = r; reindex(); saveSoon() }

    // ---------- consultas das telas ----------
    fun ref(i: Item): Ref? = map[i.pageUrl]

    private fun scoreText(r: Ref): String? {
        val s = if (r.malMean > 0) r.malMean else if (r.imdbRating > 0) r.imdbRating else return null
        return "⭐ " + String.format(java.util.Locale.US, "%.1f", s)
    }

    /** "⭐ 7.8" da obra da biblioteca (nota da comunidade do MyAnimeList; se não houver, a do IMDb). */
    fun badge(i: Item): String? { rev; return map[i.pageUrl]?.let { scoreText(it) } }

    /** Mesma coisa a partir do NOME: serve na busca/início, onde o item pode ainda não estar na biblioteca. */
    fun badgeFor(title: String): String? {
        rev
        val r = synchronized(titleIdx) { titleIdx[Names.base(title)] } ?: return null
        return scoreText(r)
    }

    fun linkedCount(): Pair<Int, Int> = map.values.count { it.malId != 0L } to map.values.count { it.imdbId.isNotEmpty() }

    fun itemByMal(items: List<Item>, malId: Long): Item? = items.firstOrNull { map[it.pageUrl]?.malId == malId }

    // ---------- pedidos de vínculo ----------
    private fun throttle(): Long = if (Mal.clientId().isNotBlank()) 700L else 1200L   // o Jikan aceita ~1 pedido por segundo

    private fun fresh(r: Ref?): Boolean {
        if (r == null || r.checked <= 0) return false
        val age = System.currentTimeMillis() - r.checked
        return age < (if (r.malId != 0L || r.imdbId.isNotEmpty()) 3 * DAY else 7 * DAY)
    }

    /** Pede o vínculo de uma obra. Em segundo plano (fila) ou, se for a obra aberta na tela, com pressa. */
    fun request(item: Item, urgent: Boolean = false) {
        if (item.kind != Kind.VIDEO) return
        if (!urgent && !autoOn) return
        if (fresh(map[item.pageUrl])) return
        if (urgent) { launch { try { link(item, false) } catch (e: Exception) { } }; return }
        if (requested.add(item.pageUrl)) { pending++; queue.trySend(item) }
    }

    /** [retryMisses]: procura de novo também as obras que já tinham sido tentadas e não foram reconhecidas. */
    fun requestAll(items: List<Item>, retryMisses: Boolean = false) {
        for (i in items) {
            if (i.kind != Kind.VIDEO) continue
            val r = map[i.pageUrl]
            if (retryMisses && r != null && r.malId == 0L && r.imdbId.isEmpty()) { map[i.pageUrl] = r.copy(checked = 0); requested.remove(i.pageUrl) }
            if (!fresh(map[i.pageUrl]) && requested.add(i.pageUrl)) { pending++; queue.trySend(i) }
        }
    }

    /** Teste da internet com o MyAnimeList: busca um anime conhecido e diz de onde veio a resposta (API oficial ou Jikan) ou o erro. */
    fun testConnection() {
        testResult = "Testando…"
        launch {
            testResult = try {
                val hits = Mal.search("Komi san")
                val via = if (Mal.clientId().isNotBlank() && Mal.officialError.isBlank()) "API oficial" else "Jikan"
                val warn = if (Mal.officialError.isNotBlank()) " A API oficial recusou (${Mal.officialError}); confira o Client ID." else ""
                if (hits.isEmpty()) "Conectou pelo $via, mas a busca voltou vazia.$warn"
                else "Conectou pelo $via: achei «${hits.first().titles.firstOrNull().orEmpty()}» (nota ${hits.first().mean}).$warn"
            } catch (e: Exception) { "Não consegui conectar: ${e.message ?: e.javaClass.simpleName}" }
        }
    }

    fun relink(item: Item) { requested.remove(item.pageUrl); launch { try { link(item, true) } catch (e: Exception) { message = "Não consegui atualizar agora: ${e.message}" } } }

    suspend fun link(item: Item, force: Boolean) {
        if (item.kind != Kind.VIDEO) return
        val old = map[item.pageUrl]
        if (!force && fresh(old)) return
        gate.withLock {
            busy.add(item.pageUrl)
            try {
                val r = withContext(Dispatchers.IO) { lookup(item, old) }
                store(item.pageUrl, r)
                tried++
                if (r.malId == 0L && r.imdbId.isEmpty()) { missed++; lastMiss = item.title } else lastError = ""
            } catch (e: Exception) {
                requested.remove(item.pageUrl)   // falha de rede ou limite: tenta de novo mais tarde, sem marcar como "não reconhecida"
                lastError = (e.message ?: e.javaClass.simpleName) + " (obra: " + item.title.take(40) + ")"
                if (force) throw e
            } finally { busy.remove(item.pageUrl) }
            delay(throttle())
        }
    }

    private fun yearOf(s: String): Int = Regex("(\\d{4})").find(s)?.groupValues?.get(1)?.toIntOrNull() ?: 0

    private fun lookup(item: Item, old: Ref?): Ref {
        val base = Names.base(item.title)
        var r = (old ?: Ref()).copy(key = base, checked = System.currentTimeMillis())
        if (base.length < 3) return r
        // 1) MyAnimeList (fonte oficial dos animes)
        var hit: MalHit? = if (r.malId != 0L) (try { Mal.byId(r.malId) } catch (e: java.io.IOException) { null }) else null
        if (hit == null) hit = Mal.best(item.title)
        if (hit != null) {
            r = r.copy(malId = hit.id, malTitle = hit.titles.firstOrNull { it.isNotBlank() }.orEmpty(), malMean = hit.mean, malUsers = hit.users, malYear = hit.year)
            if (Mal.loggedIn()) try { Mal.myStatus(hit.id)?.let { r = r.copy(myMal = it) } } catch (e: Exception) { }
        }
        // 2) IMDb (via OMDb), usando os nomes do MyAnimeList (o inglês primeiro) e conferindo o ano
        if (Omdb.key().isNotBlank()) {
            val names = LinkedHashSet<String>()
            hit?.titles?.take(3)?.let { names.addAll(it) }
            names.add(base)
            val movie = hit?.type == "movie"
            val sn = Names.seasonNo(item.title)
            for (n in names.take(4)) {
                val j = Omdb.byTitle(n, hit?.year ?: 0, movie) ?: Omdb.byTitle(n, 0, movie) ?: continue
                val sameName = Names.sim(Names.base(j.optString("Title")), Names.base(n)) >= 0.8
                val iy = yearOf(j.optString("Year"))
                val sameYear = sn > 1 || (hit?.year ?: 0) == 0 || iy == 0 || Math.abs(iy - (hit?.year ?: 0)) <= 1
                if (!sameName || !sameYear) continue
                var tomato = 0
                j.optJSONArray("Ratings")?.let { a -> for (k in 0 until a.length()) a.optJSONObject(k)?.let { o -> if (o.optString("Source").contains("Rotten")) tomato = o.optString("Value").filter { it.isDigit() }.toIntOrNull() ?: 0 } }
                r = r.copy(imdbId = j.optString("imdbID"), imdbRating = j.optString("imdbRating").toDoubleOrNull() ?: 0.0, imdbVotes = j.optString("imdbVotes").takeIf { it != "N/A" }.orEmpty(),
                    metascore = j.optString("Metascore").toIntOrNull() ?: 0, tomato = tomato, imdbSeasons = j.optString("totalSeasons").toIntOrNull() ?: 0, imdbYear = iy)
                break
            }
        }
        return r
    }

    /** Atualiza a sua nota do MyAnimeList (quando entrou na conta). */
    fun refreshMine(item: Item) {
        val r = map[item.pageUrl] ?: return
        if (r.malId == 0L || !Mal.loggedIn()) return
        launch { try { Mal.myStatus(r.malId)?.let { s -> map[item.pageUrl]?.let { store(item.pageUrl, it.copy(myMal = s)) } } } catch (e: Exception) { } }
    }

    /** Envia a sua nota para o MyAnimeList e guarda aqui. Devolve o texto para mostrar na tela. */
    suspend fun setMalScore(item: Item, score: Int): String {
        val r = map[item.pageUrl] ?: return "Obra sem vínculo com o MyAnimeList."
        return withContext(Dispatchers.IO) {
            try { Mal.setScore(r.malId, score); store(item.pageUrl, r.copy(myMal = score)); "Nota $score enviada ao MyAnimeList." }
            catch (e: Exception) { "Não consegui enviar a nota: ${e.message}" }
        }
    }

    /** Nota só do Aniteca (o IMDb não deixa apps enviarem notas). */
    fun setLocalScore(item: Item, score: Int) { map[item.pageUrl]?.let { store(item.pageUrl, it.copy(myScore = score)) } }
}

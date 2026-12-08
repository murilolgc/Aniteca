package app.midiahub
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import java.io.File
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/** Backend único para Android e PC: dados em JSON local (funciona offline), nuvem opcional. */
class JvmBackend(private val dir: File, private val secrets: SecretStore) : Backend {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val file = File(dir, "library.json")
    /** Ao abrir o app: aplica a opção "Ao abrir" (ocultar, mostrar ou manter) antes da primeira tela. */
    private fun policy(l: Library): Library = when (l.settings.adultOnStart) {
        "HIDE" -> l.copy(settings = l.settings.copy(showAdult = false))
        "SHOW" -> l.copy(settings = l.settings.copy(showAdult = true))
        else -> l
    }
    private val _lib = MutableStateFlow(policy(runCatching { json.decodeFromString<Library>(file.readText()) }.getOrDefault(Library())))
    override val lib: StateFlow<Library> = _lib
    private val mutex = Mutex()
    private val cloud = Cloud(secrets)

    override suspend fun mutate(f: (Library) -> Library): Unit = mutex.withLock {
        val n = f(_lib.value); _lib.value = n
        withContext(Dispatchers.IO) {
            val tmp = File(dir, "library.json.tmp"); tmp.writeText(json.encodeToString(n))
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }
    override fun nowMs() = System.currentTimeMillis()

    // ---- cookies de login por site (guardados no cofre, não no JSON) ----
    private fun host(u: String) = runCatching { URI(u).host?.removePrefix("www.") }.getOrNull()
    private fun cookieKey(baseUrl: String) = "cookie|" + (host(baseUrl) ?: baseUrl)
    override fun setCookie(baseUrl: String, cookie: String) = secrets.put(cookieKey(baseUrl), cookie.ifBlank { null })
    override fun hasCookie(baseUrl: String) = secrets.get(cookieKey(baseUrl)) != null
    private fun credKey(baseUrl: String) = "cred|" + (host(baseUrl) ?: baseUrl)
    override fun hasCreds(baseUrl: String) = secrets.get(credKey(baseUrl)) != null
    /** Usuário e senha ficam no cofre do aparelho (criptografado no Android) só para entrar de novo quando a sessão expirar. */
    override suspend fun login(s: Source, user: String, pass: String): String = io {
        val r = Net.login(s.baseUrl, user, pass)
        if (r.ok) { secrets.put(cookieKey(s.baseUrl), r.cookie); secrets.put(credKey(s.baseUrl), user + "\u0000" + pass) }
        r.msg
    }
    override suspend fun relogin(s: Source): String {
        val c = secrets.get(credKey(s.baseUrl)) ?: return "Não tem conta salva para esse site."
        return login(s, c.substringBefore('\u0000'), c.substringAfter('\u0000'))
    }
    override fun logout(baseUrl: String) { secrets.put(cookieKey(baseUrl), null); secrets.put(credKey(baseUrl), null) }
    override suspend fun recommended(s: Source) = io { Net.recommended(s.baseUrl, cookieFor(s.baseUrl)) }
    private fun cookieFor(url: String): String {
        val h = host(url) ?: return ""
        val s = _lib.value.sources.firstOrNull { host(it.baseUrl)?.let { sh -> h == sh || h.endsWith(".$sh") } == true }
        return secrets.get(cookieKey(s?.baseUrl ?: url)) ?: ""
    }

    private suspend fun <T> io(b: () -> T): T = withContext(Dispatchers.IO) { b() }
    override suspend fun check(url: String) = io { Net.check(url, cookieFor(url)) }
    override suspend fun discoverSearch(base: String) = io { Net.discoverSearch(base, cookieFor(base)) }
    override suspend fun pageLooksAdult(url: String) = io { Net.pageLooksAdult(url, cookieFor(url)) }
    /** Digita a pesquisa na barra do site e lê a página de resultados. */
    private suspend fun viaBrowser(s: Source, q: String, ck: String): SearchOut? {
        val w = WebSearch.search(s.baseUrl, q, ck) ?: return null
        val d = org.jsoup.Jsoup.parse(w.html, w.url)
        val hits = io { Net.cards(d) }
        if (hits.isEmpty()) return null
        return SearchOut(PageResult(hits, Net.nextPage(d, w.url)), Net.templateFrom(w.url, q) ?: s.searchTemplate)
    }
    override suspend fun search(s: Source, q: String): SearchOut {
        val ck = cookieFor(s.baseUrl)
        if (s.browserSearch) viaBrowser(s, q, ck)?.let { return it }
        val (p, t) = io { Net.smartSearch(s.searchTemplate, s.baseUrl, q, ck) }
        if (s.browserSearch || p.hits.any { Rel.score(q, it.title) > 0 }) return SearchOut(p, t)
        return viaBrowser(s, q, ck) ?: SearchOut(p, t)
    }
    override suspend fun resolveVideos(pageUrl: String) = io { Net.resolveVideos(pageUrl, cookieFor(pageUrl)) }
    override suspend fun itemLooksAdult(url: String) = io { Net.itemLooksAdult(url, cookieFor(url)) }
    override suspend fun episodes(pageUrl: String) = io { Net.episodes(pageUrl, cookieFor(pageUrl)) }
    override suspend fun analyze(base: String) = io { Net.analyze(base, cookieFor(base)) }
    override suspend fun collectPaged(pageUrl: String) = io { Net.collectPaged(pageUrl, cookieFor(pageUrl)) }
    override suspend fun renderedHtml(url: String): String? = WebSearch.render(url, cookieFor(url))?.html
    override suspend fun resolveImages(pageUrl: String) = io { Net.resolveImages(pageUrl, cookieFor(pageUrl)) }
    override fun cookieHeader(url: String) = cookieFor(url)
    override suspend fun browse(url: String) = io { Net.browse(url, cookieFor(url)) }
    override suspend fun loadPage(url: String) = io { Net.page(url, cookieFor(url)) }
    override suspend fun discoverCategories(base: String) = io { Net.discoverCategories(base, cookieFor(base)) }
    override suspend fun resolveVideo(pageUrl: String) = io { Net.resolveVideo(pageUrl, cookieFor(pageUrl)) }
    override suspend fun resolvePages(pageUrl: String) = io { Net.resolvePages(pageUrl, cookieFor(pageUrl)) }

    // ---- downloads (armazenamento privado do app, sem pastas para configurar) ----
    private fun sha(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)
    private fun ext(u: String) = u.substringBefore('?').substringAfterLast('.', "jpg").take(4)
    private fun get(url: String, out: File, referer: String) {
        try {
            Net.http.newCall(Net.req(url, cookieFor(referer), referer)).execute().use { r ->
                if (!r.isSuccessful) error("HTTP ${r.code}")
                r.body!!.byteStream().use { i -> out.outputStream().use { o -> i.copyTo(o) } }
            }
        } catch (e: Exception) { out.delete(); throw e }
    }
    override suspend fun download(item: Item): String = io {
        val root = File(dir, "media").apply { mkdirs() }; val key = sha(item.pageUrl)
        if (item.kind == Kind.VIDEO) {
            val all = Net.resolveVideos(item.pageUrl, cookieFor(item.pageUrl))
            if (all.isEmpty()) error("Não achei o vídeo nessa página.")
            val url = all.firstOrNull { !it.contains(".m3u8", true) && !it.contains(".mpd", true) }
                ?: error("Esse vídeo é HLS (.m3u8): por enquanto só dá para assistir online.")
            val out = File(root, "$key.mp4"); get(url, out, item.pageUrl); out.absolutePath
        } else {
            val d = File(root, key).apply { mkdirs() }
            val pages = if (isDirectImage(item.pageUrl)) listOf(item.pageUrl) else Net.resolvePages(item.pageUrl, cookieFor(item.pageUrl))
            if (pages.isEmpty()) error("Não achei imagens nessa página.")
            pages.forEachIndexed { i, u -> get(u, File(d, "p%04d.%s".format(i, ext(u))), item.pageUrl) }
            d.absolutePath
        }
    }
    override fun deleteLocal(path: String) { File(path).deleteRecursively() }
    override fun localExists(path: String) = File(path).exists()
    override fun localPages(path: String): List<Any> = File(path).let { if (it.isDirectory) it.listFiles()!!.sortedBy { f -> f.name } else listOf(it) }
    override fun firstLocalImage(path: String): Any? = File(path).let { if (it.isDirectory) it.listFiles()?.minByOrNull { f -> f.name } else it }

    // ---- nuvem ----
    override fun loggedIn() = cloud.loggedIn()
    override fun email() = cloud.email
    override suspend fun cloudAuth(email: String, pass: String, signUp: Boolean) = cloud.auth(email, pass, signUp)
    override fun cloudLogout() = cloud.logout()
    override suspend fun cloudSync(): String {
        val (remote, done) = cloud.exchange(_lib.value)
        mutate { l -> l.merge(remote).let { m -> m.copy(pendingDeletes = m.pendingDeletes - done.toSet()) } }
        return "Sincronizado ✓"
    }
    override suspend fun onLeave() {
        if (_lib.value.settings.adultOnStart == "HIDE" && _lib.value.settings.showAdult)
            mutate { it.copy(settings = it.settings.copy(showAdult = false)) }
    }
    override suspend fun checkUpdate(): String? = io {
        if (Config.GITHUB_REPO.startsWith("SEU-")) return@io null
        runCatching {
            val body = Net.http.newCall(okhttp3.Request.Builder().url("https://api.github.com/repos/${Config.GITHUB_REPO}/releases/latest")
                .header("Accept", "application/vnd.github+json").build()).execute().use { it.body!!.string() }
            val tag = Json.parseToJsonElement(body).jsonObject["tag_name"]?.jsonPrimitive?.content?.removePrefix("v") ?: return@runCatching null
            if (tag != Config.APP_VERSION) "Versão nova disponível: $tag (você tem ${Config.APP_VERSION}). Baixe em github.com/${Config.GITHUB_REPO}/releases/latest" else null
        }.getOrNull()
    }
}

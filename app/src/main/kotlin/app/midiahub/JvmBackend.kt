package app.midiahub
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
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
    private val stored = runCatching { json.decodeFromString<Library>(file.readText()) }.getOrDefault(Library()).migrated()
    private val _lib = MutableStateFlow(policy(stored.safe()))
    override val lib: StateFlow<Library> = _lib
    private val mutex = Mutex()
    private val cloud = Cloud(secrets)
    private fun syncAdBlock(l: Library) { AdBlock.enabled = l.settings.adBlock; AdBlock.protect(l.sources.mapNotNull { host(it.baseUrl) }) }   // sites cadastrados nunca são bloqueados
    init { syncAdBlock(_lib.value); AdBlock.start(dir) }

    // Antes, cada mudança regravava a biblioteca INTEIRA no disco na hora (com 3000 itens, cada download que terminava custava um arquivo de MBs).
    // Agora a tela atualiza na hora e o arquivo é gravado em segundo plano, no máximo uma vez por segundo.
    private val ioScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)
    private val wLock = Any()
    private var wJob: kotlinx.coroutines.Job? = null
    private var wDirty = false
    private fun writeNow() {
        val n = _lib.value
        val tmp = File(dir, "library.json.tmp"); tmp.writeText(json.encodeToString(n))
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }
    private fun scheduleWrite() {
        synchronized(wLock) {
            wDirty = true
            if (wJob != null) return
            wJob = ioScope.launch {
                while (true) {
                    kotlinx.coroutines.delay(1000)
                    synchronized(wLock) { if (!wDirty) { wJob = null; return@launch }; wDirty = false }
                    try { writeNow() } catch (e: Exception) { synchronized(wLock) { wDirty = true } }
                }
            }
        }
    }
    /** Grava já o que estiver pendente (ao sair do app). */
    private fun flushWrite() {
        val need = synchronized(wLock) { val d = wDirty; wDirty = false; d }
        if (need) try { writeNow() } catch (e: Exception) { synchronized(wLock) { wDirty = true } }
    }
    // arquivos baixados do que foi bloqueado são apagados do aparelho, e a biblioteca limpa é gravada
    init {
        val gone = stored.items.filter { Safety.item(it) }
        if (stored.safe() !== stored) ioScope.launch { gone.forEach { i -> i.localPath?.let { p -> try { deleteLocal(p) } catch (e: Exception) { } } }; try { writeNow() } catch (e: Exception) { } }
    }
    override suspend fun mutate(f: (Library) -> Library): Unit = mutex.withLock {
        val before = _lib.value
        val raw = withContext(Dispatchers.Default) { f(before) }
        val next = withContext(Dispatchers.Default) { raw.safe() }
        if (next !== raw) withContext(Dispatchers.IO) { raw.items.filter { Safety.item(it) }.forEach { i -> i.localPath?.let { p -> try { deleteLocal(p) } catch (e: Exception) { } } } }
        _lib.value = next   // a conta fica fora da thread da tela
        syncAdBlock(_lib.value)
        scheduleWrite()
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
        PageMap.observe(d)
        val hits = io { if (Engines.isXh(w.url)) Engines.xhList(d, w.url) else Engines.profile(w.url)?.let { Engines.cards(it, d) }?.takeIf { it.isNotEmpty() } ?: Net.cards(d) }   // seletores do site, quando conhecidos
        if (hits.isEmpty()) return null
        return SearchOut(PageResult(hits, Net.nextPage(d, w.url)), Net.templateFrom(w.url, q) ?: s.searchTemplate)
    }
    /** Roda a ação e anota na nuvem (ErrorLog) quando dá erro ou volta vazia, para o problema poder ser lido depois. */
    private inline fun <T> watch(kind: String, source: String?, page: String?, query: String?, isEmpty: (T) -> Boolean, detail: String? = null, block: () -> T): T = try {
        block().also { if (isEmpty(it)) ErrorLog.report(kind + "_vazio", source, page, query, detail) }
    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { ErrorLog.report(kind + "_erro", source, page, query, e.javaClass.simpleName + ": " + (e.message ?: "")); throw e }

    override suspend fun search(s: Source, q: String): SearchOut = watch("busca", s.baseUrl, null, q, { it: SearchOut -> it.page.hits.isEmpty() },
        "modelo=${s.searchTemplate}; navegador=${s.browserSearch}; tipo=${s.kind}") { searchInner(s, q) }
    private suspend fun searchInner(s: Source, q: String): SearchOut {
        val ck = cookieFor(s.baseUrl)
        fun relevant(o: SearchOut?) = o != null && o.page.hits.any { Rel.score(q, it.title) > 0 }
        var failure: Exception? = null
        val direct = try { io { Net.smartSearch(s.searchTemplate, s.baseUrl, q, ck) }.let { SearchOut(it.first, it.second) } }
            catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { failure = e; null }
        val typed = try { viaBrowser(s, q, ck) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
        return when {
            relevant(direct) && relevant(typed) -> SearchOut(PageResult(Engines.mergeHits(direct!!.page.hits, typed!!.page.hits), direct.page.next ?: typed.page.next), direct.template)
            relevant(typed) -> typed!!
            direct != null && direct.page.hits.isNotEmpty() -> direct
            typed != null -> typed
            else -> direct ?: throw failure!!
        }
    }
    override suspend fun resolveVideos(pageUrl: String): List<String> = watch("video", null, pageUrl, null, { it: List<String> -> it.isEmpty() }) { io { Net.resolveVideos(pageUrl, cookieFor(pageUrl), full = true) } }
    override suspend fun videoQualities(pageUrl: String): List<Int> = io { Net.qualities(pageUrl, cookieFor(pageUrl)) }
    override suspend fun issueChapters(pageUrl: String): List<Episode> = io { runCatching { Net.issueEpisodes(pageUrl, cookieFor(pageUrl)) }.getOrDefault(emptyList()) }
    override suspend fun guard(hits: List<Hit>, referer: String): List<Hit> = io { NsfwGuard.analyzeHits(hits, referer) }
    override suspend fun verifyThumbs(hits: List<Hit>, referer: String): List<Hit> = io { Thumbs.verify(hits, referer) { cookieFor(it) } }
    override suspend fun thumbHash(url: String, referer: String): Long? = io { Similar.hashOf(url, referer) }
    override suspend fun countContent(item: Item): Int = io { Net.countContent(item.pageUrl, item.kind, cookieFor(item.pageUrl)) }
    override suspend fun guardImage(url: String, referer: String): Boolean = io { NsfwGuard.imageAdult(url, referer) }
    override suspend fun itemLooksAdult(url: String) = io { Net.itemLooksAdult(url, cookieFor(url)) }
    override suspend fun episodes(pageUrl: String): List<Episode> = watch("episodios", null, pageUrl, null, { it: List<Episode> -> it.isEmpty() }) {
        val ck = cookieFor(pageUrl)
        var failure: Exception? = null
        val stat = io { try { Net.episodes(pageUrl, ck) } catch (e: Exception) { failure = e; emptyList() } }
        val r = WebSearch.render(pageUrl, ck, expand = true)
        val js = if (r == null) emptyList() else io { runCatching { Net.episodesFromHtml(r.html, r.url.ifBlank { pageUrl }) }.getOrDefault(emptyList()) }
        if (stat.isEmpty() && js.isEmpty()) failure?.let { throw it }
        val all = LinkedHashMap<String, Episode>()
        (js + stat).forEach { all.putIfAbsent(it.url, it) }
        if (all.size == stat.size) stat else all.values.sortedWith(compareBy({ it.number == null }, { it.number ?: 0.0 }))
    }
    override suspend fun analyze(base: String) = io { Net.analyze(base, cookieFor(base)) }
    override suspend fun collectPaged(pageUrl: String) = io { Net.collectPaged(pageUrl, cookieFor(pageUrl)) }
    override suspend fun renderedHtml(url: String): String? = WebSearch.render(url, cookieFor(url), expand = true)?.html   // sempre abre "View All / Ver tudo / Carregar mais" antes de ler
    override suspend fun resolveImages(pageUrl: String): List<String> = watch("imagens", null, pageUrl, null, { it: List<String> -> it.isEmpty() }) { io { Net.resolveImages(pageUrl, cookieFor(pageUrl)) } }
    override fun cookieHeader(url: String) = cookieFor(url)
    override suspend fun browse(url: String) = io { Net.browse(url, cookieFor(url)) }
    override suspend fun loadPage(url: String): PageResult = watch("pagina", null, url, null, { it: PageResult -> it.hits.isEmpty() }) { io { Net.page(url, cookieFor(url)) } }
        .also { if (it.hits.size in 1..16 && it.next == null) ErrorLog.report("pagina_curta", null, url, null, "itens=${it.hits.size}; sem próxima página") }
    override suspend fun discoverCategories(base: String) = io { Net.discoverCategories(base, cookieFor(base)) }
    override suspend fun resolveVideo(pageUrl: String) = io { Net.resolveVideo(pageUrl, cookieFor(pageUrl)) }
    override suspend fun resolvePages(pageUrl: String): List<String> = watch("paginas", null, pageUrl, null, { it: List<String> -> it.isEmpty() }) { io { Net.resolvePages(pageUrl, cookieFor(pageUrl), full = true) } }
    override suspend fun thumbLoads(url: String, referer: String): Boolean = io { Thumbs.loads(url, referer) }
    override suspend fun findCover(item: Item): CoverFound = try { Covers.find(item, dir, cookieFor(item.pageUrl)) } catch (e: Exception) { CoverFound(null, false) }
    override suspend fun chapters(pageUrl: String): List<Episode> {
        val ck = cookieFor(pageUrl)
        val stat = io { runCatching { Net.episodes(pageUrl, ck, loose = true) }.getOrDefault(emptyList()) }
        // a lista está escondida atrás de "Ver mais"/"Ver tudo" (botão com JavaScript) ou veio curta: abre no navegador interno, clicando nos botões
        val r = WebSearch.render(pageUrl, ck, expand = true) ?: return stat
        val dyn = io { runCatching { Net.episodesFromHtml(r.html, r.url.ifBlank { pageUrl }, loose = true) }.getOrDefault(emptyList()) }
        val all = LinkedHashMap<String, Episode>()
        (dyn + stat).forEach { all.putIfAbsent(it.url, it) }
        return all.values.sortedWith(compareBy({ it.number == null }, { it.number ?: 0.0 }))
    }
    override suspend fun fullPages(pageUrl: String): List<String> {
        val ck = cookieFor(pageUrl)
        val stat = io { runCatching { Net.resolvePages(pageUrl, ck, full = true) }.getOrDefault(emptyList()) }
        val r = WebSearch.render(pageUrl, ck, expand = true) ?: return stat
        val dyn = io { runCatching { Net.pagesFromHtml(r.html, r.url.ifBlank { pageUrl }) }.getOrDefault(emptyList()) }
        return if (dyn.size > stat.size) dyn else stat
    }

    // ---- downloads (armazenamento privado do app, sem pastas para configurar) ----
    private fun sha(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)
    private fun ext(u: String) = u.substringBefore('?').substringAfterLast('.', "jpg").take(4)
    /**
     * Baixa para "arquivo.part" e só então renomeia: se a conexão cair, o pedaço fica e o download RETOMA de onde parou (Range).
     * Se o arquivo final já existe (página de quadrinho baixada antes), pula.
     */
    private fun get(url: String, out: File, referer: String, cookie: String, onBytes: (Long, Long) -> Unit = { _, _ -> }) {
        if (out.exists() && out.length() > 0) { onBytes(out.length(), out.length()); return }
        val part = File(out.path + ".part")
        val strat = Net.dlStrategy(url)
        var have = if (part.exists()) part.length() else 0L
        if (have > 0 && strat != 0) { part.delete(); have = 0L }   // com o disfarce trocado o pedido vai sem "Range": este arquivo recomeça
        Net.dlHttp.newCall(Net.dlReq(url, cookie, referer, strat, have)).execute().use { r ->
            if (r.code == 416) { part.renameTo(out); return }   // o pedaço já era o arquivo inteiro
            if (!r.isSuccessful) {
                if (r.code == 401 || r.code == 403 || r.code == 429) Net.dlDenied(url, strat)   // a próxima tentativa já vai com outro disfarce
                throw Net.HttpFail(r.code, r.request.url.host)   // host FINAL (depois dos redirecionamentos): mostra de qual servidor veio a recusa
            }
            Net.dlWorked(url, strat)
            val body = r.body!!
            val resumed = have > 0 && r.code == 206
            val start = if (resumed) have else 0L
            val len = body.contentLength()
            val total = if (len < 0) -1L else start + len
            java.io.FileOutputStream(part, resumed).use { o -> body.byteStream().use { i ->
                val buf = ByteArray(64 * 1024); var done = start; var n: Int
                while (i.read(buf).also { n = it } >= 0) { o.write(buf, 0, n); done += n; onBytes(done, total) }
            } }
        }
        if (out.exists()) out.delete()
        if (!part.renameTo(out)) error("Não consegui gravar o arquivo baixado.")
    }
    override suspend fun download(item: Item, maxHeight: Int, onProgress: (Float) -> Unit): String = runDownload(item, prepareDownload(item, maxHeight), onProgress)

    /** [alts] = versões em OUTROS servidores (ex.: "Player 2"): se o principal recusar, o app tenta esses antes de desistir. */
    private class VideoPlan(val v: Net.VVar, val ref: String, val ck: String, val alts: List<Net.VVar> = emptyList())

    override suspend fun prepareDownload(item: Item, maxHeight: Int): DlPlan {
        var ck = cookieFor(item.pageUrl)
        if (item.kind == Kind.VIDEO) {
            // 1) acha o vídeo na página (2 tentativas, entrando nos players embutidos); 2) HTML já montado pelo navegador interno;
            // 3) se for uma série, baixa os episódios; 4) por último faz o que o player faz: navegador invisível, fecha pop-up, clica no player e espera o vídeo aparecer
            var all = io { Net.resolveVideos(item.pageUrl, ck) }
            if (all.isEmpty()) { kotlinx.coroutines.delay(1200); all = io { Net.resolveVideos(item.pageUrl, ck) } }
            if (all.isEmpty()) {
                val eps = io { runCatching { Net.episodes(item.pageUrl, ck) }.getOrDefault(emptyList()) }
                if (eps.size >= 2) throw NeedsExpand(eps)
                // anúncio por cima do vídeo (o vídeo só aparece depois de fechar o anúncio / esperar): faz o que o player faz, com paciência
                val sn = WebSearch.sniff(item.pageUrl, ck)
                if (sn.isNotEmpty()) { sn.forEach { Net.streamRef[it.url] = it.referer }; all = sn.map { it.url }; sn.firstOrNull { it.cookie.isNotBlank() }?.let { ck = it.cookie } }
            }
            if (all.isEmpty()) all = WebSearch.render(item.pageUrl, ck)?.let { w -> io { Net.resolveVideosFromHtml(w.html, w.url.ifBlank { item.pageUrl }, ck) } } ?: emptyList()
            if (all.isEmpty()) reportMissing("nao_achou_video_download", item.sourceUrl, item.pageUrl, item.title)
        if (all.isEmpty()) error("Não achei o vídeo nessa página (nem abrindo como o player). Abra o episódio no app e toque em ▶ uma vez; se ele tocar, o download volta a funcionar")
            return io {
                val vs = Net.variants(all.filter { !it.contains(".mpd", true) }, item.pageUrl, ck)
                val v = Net.pickVariant(vs, maxHeight) ?: error("Não achei uma versão do vídeo que o app consiga baixar.")
                val ref = Net.streamRef[v.url] ?: item.pageUrl      // Referer = a página/player onde o vídeo apareceu (não só a página do episódio)
                fun hostOf(u: String) = try { java.net.URI(u).host?.removePrefix("www.") } catch (e: Exception) { null }
                val alts = vs.filter { hostOf(it.url) != hostOf(v.url) }.distinctBy { hostOf(it.url) }.take(2)
                DlPlan(Net.estimateBytes(v, ref, ck), VideoPlan(v, ref, ck, alts))
            }
        }
        val pages = io { if (isDirectImage(item.pageUrl)) listOf(item.pageUrl) else if (item.kind == Kind.IMAGE) Net.resolveImages(item.pageUrl, ck) else Net.resolvePages(item.pageUrl, ck) }
        if (!isDirectImage(item.pageUrl) && item.kind != Kind.IMAGE && pages.size < 6) {      // poucas páginas: pode ser uma obra com vários capítulos
            val eps = io { runCatching { Net.episodes(item.pageUrl, ck, loose = true) }.getOrDefault(emptyList()) }
            if (eps.size >= 3) throw NeedsExpand(eps)
        }
        if (pages.isEmpty()) error("Não achei imagens nessa página.")
        return DlPlan(pages.size * 350_000L, pages)
    }

    @Suppress("UNCHECKED_CAST")
    override suspend fun runDownload(item: Item, plan: DlPlan, onProgress: (Float) -> Unit): String {
        var last = -1f
        fun report(f: Float) { val v = f.coerceIn(0f, 1f); if (v - last >= 0.01f || v >= 1f) { last = v; onProgress(v) } }
        val root = File(dir, "media").apply { mkdirs() }; val key = sha(item.pageUrl)
        val vp = plan.payload as? VideoPlan
        if (vp != null) return io {
            fun one(v: Net.VVar, ref: String): String =
                if (v.hls) {
                    val out = File(root, "$key.ts"); Net.downloadHls(v.url, out, ref, vp.ck) { report(it) }; out.absolutePath
                } else {
                    val out = File(root, if (v.url.substringBefore('?').trimEnd('/').endsWith(".webm", true)) "$key.webm" else "$key.mp4")
                    get(v.url, out, ref, vp.ck) { done, total -> if (total > 0) report(done.toFloat() / total) }; out.absolutePath
                }
            try { one(vp.v, vp.ref) }
            catch (x: Net.HttpFail) {
                // o servidor principal recusou (403/404/410): tenta o mesmo vídeo em outro servidor/player da página, sempre do zero
                if (x.code !in setOf(401, 403, 404, 410)) throw x
                for (a in vp.alts) {
                    root.listFiles { f -> f.name.startsWith(key) && (f.name.endsWith(".part") || f.name.endsWith(".n")) }?.forEach { it.delete() }
                    try { return@io one(a, Net.streamRef[a.url] ?: vp.ref) } catch (y: java.io.IOException) { }
                }
                throw x
            }
        }
        val pages = plan.payload as List<String>
        val ck = cookieFor(item.pageUrl)
        return io {
            val d = File(root, key).apply { mkdirs() }
            pages.forEachIndexed { i, u -> get(u, File(d, "p%04d.%s".format(i, ext(u))), item.pageUrl, ck) { done, total ->
                report((i + (if (total > 0) done.toFloat() / total else 0f)) / pages.size) } }
            d.absolutePath
        }
    }
    override suspend fun details(pageUrl: String): PageDetails = io { Net.details(pageUrl, cookieFor(pageUrl)) }
    override suspend fun discardDownload(item: Item) { io {
        val key = sha(item.pageUrl)
        File(dir, "media").listFiles { f -> f.name.startsWith(key) }?.forEach { it.deleteRecursively() }
    } }
    override fun appDir(): File? = dir
    override fun secretGet(k: String): String? = secrets.get(k)
    override fun secretPut(k: String, v: String?) { secrets.put(k, v) }
    override fun deleteLocal(path: String) { File(path).deleteRecursively(); File(File(dir, "covers"), sha(path) + ".jpg").delete() }
    override fun localExists(path: String) = File(path).exists()
    override fun localPages(path: String): List<Any> = File(path).let { if (it.isDirectory) it.listFiles()!!.sortedBy { f -> f.name } else listOf(it) }
    private val imgExt = setOf("jpg", "jpeg", "png", "webp", "gif", "avif", "bmp", "heic")
    private fun isImg(f: File) = f.isFile && f.extension.lowercase() in imgExt
    /** Só devolve imagem de verdade: vídeo (.mp4/.ts/.webm) e outros arquivos não servem de capa (antes a capa ficava em branco). */
    override fun firstLocalImage(path: String): Any? = try {
        File(path).let { f ->
            if (f.isDirectory) f.walkTopDown().maxDepth(3).filter { isImg(it) }.minByOrNull { it.absolutePath }
            else f.takeIf { isImg(it) }
        }
    } catch (e: Exception) { null }
    /** Um quadro do vídeo baixado (aos ~3 s), salvo em /covers para não refazer a conta. */
    override fun videoFrame(path: String): Any? = try {
        val v = File(path)
        if (!v.isFile || isImg(v)) null else {
            val out = File(File(dir, "covers").apply { mkdirs() }, sha(path) + ".jpg")
            if (out.exists() && out.length() > 500) out else {
                val r = android.media.MediaMetadataRetriever()
                try {
                    r.setDataSource(v.absolutePath)
                    val bmp = r.getFrameAtTime(3_000_000L, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: r.getFrameAtTime(0L)
                    if (bmp == null) null else { out.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, it) }; out }
                } finally { try { r.release() } catch (e: Exception) { } }
            }
        }
    } catch (e: Throwable) { null }

    // ---- nuvem ----
    override fun loggedIn() = cloud.loggedIn()
    override fun email() = cloud.email
    override suspend fun cloudAuth(email: String, pass: String, signUp: Boolean) = cloud.auth(email, pass, signUp)
    override fun cloudLogout() = cloud.logout()
    override fun nick() = cloud.nick
    override suspend fun cloudSetNick(nick: String) = cloud.setNick(nick)
    override suspend fun cloudLoadNick() = cloud.loadNick()
    override suspend fun cloudChangePassword(newPass: String) = cloud.changePassword(newPass)
    override fun cloudHasRecoveryKey(email: String) = cloud.hasRecoveryKey(email)
    override suspend fun cloudRecoverWithKey(email: String, newPass: String) = cloud.recoverWithKey(email, newPass)
    override suspend fun cloudRecoverSend(email: String) = cloud.recoverSend(email)
    override suspend fun cloudRpc(name: String, args: String) = cloud.rpc(name, args)
    override suspend fun cloudSetAvatar(emoji: String, color: Long) = cloud.setAvatar(emoji, color)
    override suspend fun cloudSendErrors(items: List<ErrorLog.Entry>): Boolean = cloud.sendErrors(items, try { WebSearch.appCtx.packageManager.getPackageInfo(WebSearch.appCtx.packageName, 0).versionName ?: "" } catch (e: Exception) { "" })
    override suspend fun reportMissing(kind: String, source: String, url: String, title: String) {
        val detail = io {
            try {
                val d = Net.html(url, cookieFor(url))
                val frames = d.select("iframe[src], iframe[data-src]").map { PageMap.host(it.absUrl("src").ifBlank { it.absUrl("data-src") }) }.filter { it.isNotBlank() }.distinct().take(5)
                "titulo=${title.take(90)}; pagina=${d.title().take(90)}; iframes=$frames; videos=${d.select("video, source").size}; " + Net.fingerprint(d)
            } catch (e: Exception) { "titulo=${title.take(90)}; a página não abriu: ${e.javaClass.simpleName}: ${e.message}" }
        }
        ErrorLog.report(kind, source, url, null, detail, always = true)
    }
    override suspend fun cloudSendPages(items: List<PageMap.Entry>): Boolean = cloud.sendPages(items, try { WebSearch.appCtx.packageManager.getPackageInfo(WebSearch.appCtx.packageName, 0).versionName ?: "" } catch (e: Exception) { "" })
    override suspend fun cloudUploadAvatar(jpeg: ByteArray): String? = cloud.uploadAvatar(jpeg)
    override suspend fun cloudDeleteAvatar() = cloud.deleteAvatar()
    override suspend fun cloudFetchAvatar(uid: String, etag: String?): AvatarFetch? = cloud.fetchAvatar(uid, etag)
    override fun cloudMyId(): String? = cloud.myId()
    override suspend fun cloudRecoverFromLink(access: String, refresh: String?, newPass: String) = cloud.recoverFromLink(access, refresh, newPass)
    override suspend fun cloudSendIdea(text: String) = cloud.sendIdea(text)
    override suspend fun cloudIdeas() = cloud.ideas()
    override suspend fun cloudDeleteIdea(id: String) = cloud.deleteIdea(id)
    override suspend fun cloudTest(): String = cloud.test()
    override suspend fun wipeLocal() {
        for (src in _lib.value.sources) { secrets.put(cookieKey(src.baseUrl), null); secrets.put(credKey(src.baseUrl), null) }
        withContext(Dispatchers.IO) { File(dir, "media").deleteRecursively(); serCache.clear(); serMiss.clear(); serFile.delete() }
        mutate { Library() }
    }
    override fun biometricEnabled() = secrets.get("bio") == "1"
    override fun setBiometric(b: Boolean) = secrets.put("bio", if (b) "1" else null)
    override fun guest() = secrets.get("guest") == "1"
    override fun setGuest(b: Boolean) = secrets.put("guest", if (b) "1" else null)
    override suspend fun cloudSync(): SyncResult {
        val rep = cloud.exchange(_lib.value)
        mutate { l -> Links.relink(l, rep.remote).merge(rep.remote).let { m -> m.copy(pendingDeletes = m.pendingDeletes - rep.done.toSet()) } }
        return if (rep.warnings.isEmpty()) SyncResult("Sincronizado ✓", true)
        else SyncResult("Nem tudo foi para a nuvem:\n" + rep.warnings.joinToString("\n"), false)
    }
    override suspend fun onLeave() {
        if (_lib.value.settings.adultOnStart == "HIDE" && _lib.value.settings.showAdult)
            mutate { it.copy(settings = it.settings.copy(showAdult = false)) }
        withContext(Dispatchers.IO) { flushWrite() }
    }
    // ---- série de origem de um episódio (Central): guardada em arquivo para não procurar de novo ----
    private val serFile = File(dir, "series_cache.json")
    private val serCache = java.util.concurrent.ConcurrentHashMap<String, SeriesRef>().also { m ->
        runCatching { json.decodeFromString<Map<String, SeriesRef>>(serFile.readText()) }.getOrNull()?.let { m.putAll(it) } }
    private val serMiss = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private fun saveSeriesCache() = runCatching {
        if (serCache.size > 500) serCache.keys.take(serCache.size - 500).forEach { serCache.remove(it) }
        serFile.writeText(json.encodeToString(serCache.toMap()))
    }
    override suspend fun seriesOf(s: Source, h: Hit): SeriesRef? {
        val base = parseEpisodeStrict(h.title)?.first ?: return null
        val nb = normTitle(base)
        val key = s.baseUrl + "|" + nb
        serCache[key]?.let { return it }
        if (System.currentTimeMillis() - (serMiss[key] ?: 0L) < 30 * 60_000L) return null
        var found: SeriesRef? = io { runCatching { SeriesFinder.find(h.pageUrl, h.title, h.thumb, cookieFor(h.pageUrl)) }.getOrNull() }
        if (found == null) found = runCatching {   // plano B: pesquisa o nome da série na própria fonte
            val out = kotlinx.coroutines.withTimeoutOrNull(60_000) { search(s, base) }
            val hit = out?.page?.hits?.firstOrNull { parseEpisodeStrict(it.title) == null && normTitle(it.title) == nb && it.pageUrl != h.pageUrl }
            if (hit != null && io { Net.episodesFromHtml(Net.html(hit.pageUrl, cookieFor(hit.pageUrl)).outerHtml(), hit.pageUrl).size >= 2 })
                SeriesRef(hit.pageUrl, hit.title, hit.thumb ?: h.thumb) else null
        }.getOrNull()
        if (found != null) { serCache[key] = found; io { saveSeriesCache() } } else serMiss[key] = System.currentTimeMillis()
        return found
    }
    override suspend fun taxonomyPage(url: String): PageResult? = io { Taxonomy.expand(url, cookieFor(url)) }
    override suspend fun checkUpdate(): UpdateInfo? = io {
        if (Config.GITHUB_REPO.startsWith("SEU-")) return@io null
        runCatching {
            val resp = Net.http.newCall(okhttp3.Request.Builder().url("https://api.github.com/repos/${Config.GITHUB_REPO}/releases/latest")
                .header("Accept", "application/vnd.github+json").build()).execute()
            val body = resp.use { if (it.isSuccessful) it.body?.string() else null } ?: return@runCatching null
            val o = Json.parseToJsonElement(body).jsonObject
            val ver = o["tag_name"]?.jsonPrimitive?.content?.removePrefix("v") ?: return@runCatching null
            if (!isNewer(ver, Config.APP_VERSION)) return@runCatching null
            val apk = o["assets"]?.jsonArray?.map { it.jsonObject }
                ?.firstOrNull { it["name"]?.jsonPrimitive?.content?.endsWith(".apk") == true } ?: return@runCatching null
            UpdateInfo(ver, o["body"]?.jsonPrimitive?.contentOrNull ?: "", apk["browser_download_url"]!!.jsonPrimitive.content,
                apk["size"]?.jsonPrimitive?.longOrNull ?: 0L)
        }.getOrNull()
    }
    override suspend fun downloadUpdate(info: UpdateInfo, onProgress: (Float) -> Unit): String = io {
        val up = File(dir, "updates").apply { mkdirs() }
        up.listFiles()?.forEach { it.delete() }                       // apaga APKs de atualizações antigas
        val out = File(up, "Aniteca-${info.version}.apk"); val part = File(up, "Aniteca-${info.version}.part")
        var done = 0L; var expected = -1L
        val client = Net.http.newBuilder().readTimeout(60, java.util.concurrent.TimeUnit.SECONDS).build()
        client.newCall(okhttp3.Request.Builder().url(info.apkUrl).build()).execute().use { r ->
            if (!r.isSuccessful) error("HTTP ${r.code}")
            val body = r.body ?: error("resposta vazia")
            val total = if (body.contentLength() > 0) body.contentLength() else info.sizeBytes
            var last = 0f; expected = body.contentLength()
            body.byteStream().use { ins -> part.outputStream().use { os ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = ins.read(buf); if (n < 0) break
                    os.write(buf, 0, n); done += n
                    if (total > 0) { val pr = done.toFloat() / total; if (pr - last >= 0.01f) { last = pr; onProgress(pr) } }
                }
            } }
        }
        if (expected > 0 && done != expected) { part.delete(); error("o download veio incompleto ($done de $expected bytes). Tente de novo com uma internet estável") }
        if (part.length() < 100_000) { part.delete(); error("arquivo muito pequeno (link errado?)") }
        if (!part.renameTo(out)) error("não consegui salvar o arquivo")
        out.absolutePath
    }
}

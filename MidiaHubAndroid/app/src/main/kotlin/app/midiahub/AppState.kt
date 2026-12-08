package app.midiahub
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

class AppState(val backend: Backend, private val scope: CoroutineScope) {
    var alert by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false)
    var results by mutableStateOf<List<Pair<Source, Hit>>>(emptyList())
    var downloading by mutableStateOf<Set<String>>(emptySet())
    var viewing by mutableStateOf<Item?>(null)
    var syncMsg by mutableStateOf("")
    var updateMsg by mutableStateOf<String?>(null)
    var catMatches by mutableStateOf<List<Pair<Source, SiteCat>>>(emptyList())
    var resultsLabel by mutableStateOf("")
    var groupKey by mutableStateOf<String?>(null)   // série (continuações) aberta na biblioteca
    var picker by mutableStateOf<((String?) -> Unit)?>(null)   // seletor de categoria aberto
    private val sem = Semaphore(2)
    private var syncJob: Job? = null
    val lib: Library get() = backend.lib.value

    suspend fun startup() { if (backend.loggedIn()) doSync(); updateMsg = backend.checkUpdate() }

    fun mutate(sync: Boolean = true, f: (Library) -> Library) { scope.launch { backend.mutate(f); if (sync) scheduleSync() } }
    private fun scheduleSync() { if (!backend.loggedIn()) return; syncJob?.cancel(); syncJob = scope.launch { delay(2500); doSync() } }
    private suspend fun doSync() {
        syncMsg = "Sincronizando…"
        syncMsg = try { backend.cloudSync() } catch (e: Exception) { "Sem conexão ou erro: as alterações ficam pendentes e sobem depois (${e.message})" }
    }
    fun sync() { scope.launch { doSync() } }

    private fun warn(m: String) { alert = (alert?.let { "$it\n\n" } ?: "") + m }

    suspend fun verify(s: Source): Boolean {
        val (st, msg) = when (val h = backend.check(s.baseUrl)) {
            is Health.Ok -> "OK" to ""
            is Health.Dead -> "DEAD" to h.why
            is Health.Moved -> "MOVED" to "Agora redireciona para ${h.to}"
        }
        backend.mutate { l -> l.copy(sources = l.sources.map { if (it.baseUrl == s.baseUrl) it.copy(status = st, note = msg) else it }) }
        if (st != "OK") warn("⚠ O link de \"${s.name}\" pode estar obsoleto.\n$msg\nEdite ou remova essa fonte e cole o link novo.")
        return st == "OK"
    }
    fun verifyAsync(s: Source) { scope.launch { verify(s) } }

    fun addSource(name: String, rawUrl: String, kind: Kind?, adult: Boolean, cookie: String, user: String = "", pass: String = "") {
        scope.launch {
            busy = true
            val url = rawUrl.trim().let { if (it.startsWith("http")) it else "https://$it" }
            val hasQ = "{q}" in url
            val scheme = url.substringBefore("://"); val host = url.substringAfter("://").substringBefore("/")
            val base = if (hasQ) "$scheme://$host" else url
            if (lib.sources.any { it.baseUrl == base }) { warn("Essa fonte já existe."); busy = false; return@launch }
            val auto = lib.settings.autoDetect
            var isAdult = adult || (auto && Nsfw.detect(url, name))
            if (cookie.isNotBlank()) backend.setCookie(base, cookie)
            if (auto && !isAdult && backend.pageLooksAdult(base)) isAdult = true
            // olha os primeiros resultados da página para decidir o tipo (vídeo/quadrinho/imagem) e se é conteúdo adulto
            val an = if (kind == null || (auto && !isAdult)) (try { backend.analyze(base) } catch (e: Exception) { Analysis(null, false) }) else Analysis(null, false)
            if (auto && an.adult) isAdult = true
            val finalKind: Kind = kind ?: an.kind ?: Kind.VIDEO
            val tpl = if (hasQ) url else backend.discoverSearch(base)
            val src = Source(base, name.ifBlank { host }, tpl, finalKind, isAdult, cats = backend.discoverCategories(base))
            backend.mutate { it.copy(sources = it.sources + src) }; scheduleSync()
            verify(src)
            if (tpl == null) warn("Não achei a busca automática desse site. Cole a URL de busca com {q}, ex.: https://site.com/?s={q}")
            if (user.isNotBlank() && pass.isNotBlank()) { warn(backend.login(src, user.trim(), pass)); loginTick++ }
            busy = false
        }
    }
    /** Edita nome, link, tipo (null = detectar) e se é conteúdo adulto de uma fonte já cadastrada. */
    fun editSource(old: Source, name: String, rawUrl: String, kind: Kind?, adult: Boolean) {
        scope.launch {
            busy = true
            val url = rawUrl.trim().let { if (it.startsWith("http")) it else "https://$it" }
            val changed = url != old.baseUrl
            val an = if (kind == null) (try { backend.analyze(url) } catch (e: Exception) { Analysis(null, false) }) else Analysis(null, false)
            val kk: Kind = kind ?: an.kind ?: old.kind
            val tpl = if (changed) backend.discoverSearch(url) else old.searchTemplate
            val cats = if (changed) backend.discoverCategories(url) else old.cats
            val nu = old.copy(baseUrl = url, name = name.ifBlank { old.name }, kind = kk, adult = adult, searchTemplate = tpl, cats = cats, status = "UNKNOWN", note = "")
            val now = backend.nowMs()
            backend.mutate { l -> l.copy(
                sources = l.sources.map { if (it.baseUrl == old.baseUrl) nu else it },
                items = l.items.map { if (it.sourceUrl == old.baseUrl) it.copy(sourceUrl = url, kind = kk, updatedMs = now) else it },
                pendingDeletes = if (changed) l.pendingDeletes + "sources|${old.baseUrl}" else l.pendingDeletes) }
            scheduleSync(); verify(nu); busy = false
        }
    }
    /** Muda o tipo da fonte (vídeo, quadrinho ou imagem) e dos itens já salvos dela. */
    fun setSourceKind(s: Source, k: Kind) = mutate { l -> l.copy(
        sources = l.sources.map { if (it.baseUrl == s.baseUrl) it.copy(kind = k) else it },
        items = l.items.map { if (it.sourceUrl == s.baseUrl) it.copy(kind = k, updatedMs = backend.nowMs()) else it }) }
    fun setSourceBrowser(s: Source) = mutate(sync = false) { l -> l.copy(sources = l.sources.map { if (it.baseUrl == s.baseUrl) it.copy(browserSearch = !it.browserSearch) else it }) }
    fun toggleSourceAdult(s: Source) = mutate { l -> l.copy(sources = l.sources.map { if (it.baseUrl == s.baseUrl) it.copy(adult = !it.adult) else it }) }
    fun removeSource(s: Source) = mutate { l -> l.copy(sources = l.sources.filter { it.baseUrl != s.baseUrl }, pendingDeletes = l.pendingDeletes + "sources|${s.baseUrl}") }

    private val cursors = mutableMapOf<String, String>()   // fonte -> endereço da próxima página
    private var curQuery: String? = null
    private var strictMode = false
    var loadingMore by mutableStateOf(false)
    var searchInfo by mutableStateOf("")   // quantos resultados cada fonte devolveu (ajuda a achar o problema)
    var loginTick by mutableStateOf(0)   // muda quando alguém entra/sai de uma conta, para a tela atualizar

    fun search(q: String, kind: Kind?, only: String? = null) {
        scope.launch {
            busy = true; results = emptyList(); cursors.clear(); curQuery = q; searchInfo = ""; strictMode = lib.settings.filterByName
            val pool = lib.sources.filter { (lib.settings.showAdult || !it.adult) && (only == null || it.baseUrl == only) }
            catMatches = pool.flatMap { s -> s.cats.filter { it.name.contains(q, true) }.map { s to it } }
            resultsLabel = "Resultados para \"$q\""
            val raw = mutableListOf<Pair<Source, Hit>>()
            val learned = mutableMapOf<String, String>()
            val info = mutableListOf<String>()
            for (s in pool) {
                if (!verify(s)) continue
                try {
                    searchInfo = "Pesquisando em ${s.name}…"
                    val o = backend.search(s, q); val p = o.page
                    raw += p.hits.map { s to it }; p.next?.let { cursors[s.baseUrl] = it }
                    info += "${s.name}: ${p.hits.size}"
                    if (o.template != null && o.template != s.searchTemplate) learned[s.baseUrl] = o.template
                }
                catch (e: Exception) { warn("Falha ao buscar em ${s.name}: ${e.message}"); info += "${s.name}: erro" }
            }
            searchInfo = if (info.isEmpty()) "" else "Buscado em " + info.joinToString(" · ")
            if (learned.isNotEmpty()) backend.mutate { l -> l.copy(sources = l.sources.map { src -> learned[src.baseUrl]?.let { t -> src.copy(searchTemplate = t) } ?: src }) }
            val ranked = raw.filter { Rel.score(q, it.second.title) > 0 }.sortedByDescending { Rel.score(q, it.second.title) }
            if (strictMode && ranked.isNotEmpty()) results = ranked
            else {
                if (strictMode && raw.isNotEmpty()) resultsLabel += " · nenhum título combinou; mostrando o que o site devolveu"
                strictMode = false; results = raw
            }
            busy = false
        }
    }

    fun browse(s: Source, c: SiteCat) {
        scope.launch {
            busy = true; results = emptyList(); cursors.clear(); curQuery = null; strictMode = false; catMatches = emptyList()
            resultsLabel = "📂 ${c.name} — ${s.name}"
            if (verify(s)) {
                try { val p = backend.browse(c.url); results = p.hits.map { s to it }; p.next?.let { cursors[s.baseUrl] = it } }
                catch (e: Exception) { warn("Falha ao abrir a categoria: ${e.message}") }
            }
            busy = false
        }
    }

    /** Chamado quando você chega no fim da lista: busca a próxima página de cada site e acrescenta. */
    fun loadMore() {
        if (busy || loadingMore || cursors.isEmpty()) return
        scope.launch {
            loadingMore = true
            val q = curQuery; val strict = strictMode
            val known = results.map { it.second.pageUrl }.toMutableSet()
            val add = mutableListOf<Pair<Source, Hit>>()
            var rounds = 0
            while (add.size < 6 && cursors.isNotEmpty() && rounds++ < 5) {
                for ((base, url) in cursors.toMap()) {
                    val s = lib.sources.firstOrNull { it.baseUrl == base }
                    if (s == null) { cursors.remove(base); continue }
                    try {
                        val p = backend.loadPage(url)
                        val fresh = p.hits.filter { known.add(it.pageUrl) }
                        add += fresh.filter { !strict || q == null || Rel.score(q, it.title) > 0 }.map { s to it }
                        val nx = p.next
                        if (nx != null && nx != url && fresh.isNotEmpty()) cursors[base] = nx else cursors.remove(base)
                    } catch (e: Exception) { cursors.remove(base) }
                }
            }
            results = results + add
            loadingMore = false
        }
    }
    fun login(s: Source, user: String, pass: String, cookie: String = "") {
        scope.launch {
            busy = true
            if (cookie.isNotBlank()) { backend.setCookie(s.baseUrl, cookie.trim()); loginTick++; if (user.isBlank()) warn("Cookie salvo para \"${s.name}\".") }
            if (user.isNotBlank() && pass.isNotBlank()) { warn(backend.login(s, user.trim(), pass)); loginTick++ }
            busy = false
        }
    }
    fun relogin(s: Source) { scope.launch { busy = true; warn(backend.relogin(s)); loginTick++; busy = false } }
    fun logout(s: Source) { backend.logout(s.baseUrl); loginTick++ }

    /** Mostra os recomendados das contas em que você está logado. */
    fun recommended(pool: List<Source>) {
        scope.launch {
            busy = true; results = emptyList(); cursors.clear(); curQuery = null; strictMode = false; catMatches = emptyList()
            resultsLabel = "⭐ Recomendados para você"
            val out = mutableListOf<Pair<Source, Hit>>()
            for (s in pool) {
                try { out += backend.recommended(s).hits.map { s to it } } catch (e: Exception) { warn("Falha em ${s.name}: ${e.message}") }
                results = out.toList()
            }
            busy = false
        }
    }
    fun setLibraryGrid(b: Boolean) = mutate(sync = false) { it.copy(settings = it.settings.copy(libraryGrid = b)) }
    fun setFilterByName(b: Boolean) = mutate(sync = false) { it.copy(settings = it.settings.copy(filterByName = b)) }
    fun refreshSearch(s: Source) {
        scope.launch {
            val t = backend.discoverSearch(s.baseUrl)
            if (t == null) warn("Não achei a busca desse site. Remova a fonte e cole a URL de busca com {q}, ex.: https://site.com/?s={q}")
            else backend.mutate { l -> l.copy(sources = l.sources.map { if (it.baseUrl == s.baseUrl) it.copy(searchTemplate = t) else it }) }
        }
    }
    fun refreshCats(s: Source) {
        scope.launch {
            val c = backend.discoverCategories(s.baseUrl)
            backend.mutate { l -> l.copy(sources = l.sources.map { if (it.baseUrl == s.baseUrl) it.copy(cats = c) else it }) }
            if (c.isEmpty()) warn("Não achei categorias em \"${s.name}\". O site pode não ter um menu de categorias.")
        }
    }
    fun setGridView(b: Boolean) = mutate(sync = false) { it.copy(settings = it.settings.copy(gridView = b)) }
    fun saveHit(s: Source, h: Hit, cat: String?) {
        val adult = s.adult || h.adult || (lib.settings.autoDetect && Nsfw.detect(h.pageUrl, h.title))
        mutate { l -> if (l.items.any { it.pageUrl == h.pageUrl }) l
            else l.copy(items = l.items + Item(h.pageUrl, s.baseUrl, h.title, h.thumb, h.kind ?: s.kind, adult, cat, null, backend.nowMs(), backend.nowMs())) }
    }

    fun download(item: Item) {
        if (item.pageUrl in downloading) return
        scope.launch {
            downloading = downloading + item.pageUrl
            try {
                sem.withPermit {
                    val path = backend.download(item)
                    backend.mutate { l -> l.copy(items = l.items.map { if (it.pageUrl == item.pageUrl) it.copy(localPath = path) else it }) }
                }
            } catch (e: Exception) { warn("Falha no download de \"${item.title}\": ${e.message}") }
            finally { downloading = downloading - item.pageUrl }
        }
    }
    /** Apaga só a mídia baixada; o link continua na biblioteca. */
    fun deleteDownload(item: Item) {
        item.localPath?.let { backend.deleteLocal(it) }
        mutate(sync = false) { l -> l.copy(items = l.items.map { if (it.pageUrl == item.pageUrl) it.copy(localPath = null) else it }) }
    }
    fun removeItem(item: Item) {
        item.localPath?.let { backend.deleteLocal(it) }
        mutate { l -> l.copy(items = l.items.filter { it.pageUrl != item.pageUrl }, pendingDeletes = l.pendingDeletes + "items|${item.pageUrl}") }
    }
    fun setCategory(item: Item, cat: String?) = mutate { l ->
        l.copy(items = l.items.map { if (it.pageUrl == item.pageUrl) it.copy(category = cat, updatedMs = backend.nowMs()) else it }) }
    fun toggleItemAdult(item: Item) = mutate { l ->
        l.copy(items = l.items.map { if (it.pageUrl == item.pageUrl) it.copy(adult = !it.adult, updatedMs = backend.nowMs()) else it }) }
    fun addCategory(name: String, nsfw: Boolean) {
        val n = name.trim(); if (n.isEmpty()) return
        mutate { l -> if (l.categories.any { it.name == n }) l else l.copy(categories = l.categories + Category(n, nsfw)) }
    }
    fun deleteCategory(name: String) = mutate { l -> l.copy(
        categories = l.categories.filter { it.name != name },
        items = l.items.map { if (it.category == name) it.copy(category = null, updatedMs = backend.nowMs()) else it },
        pendingDeletes = l.pendingDeletes + "categories|$name") }

    fun setShowAdult(b: Boolean) = mutate(sync = false) { it.copy(settings = it.settings.copy(showAdult = b)) }
    fun setAdultOnStart(m: String) = mutate(sync = false) { it.copy(settings = it.settings.copy(adultOnStart = m)) }
    fun setAutoDetect(b: Boolean) = mutate(sync = false) { it.copy(settings = it.settings.copy(autoDetect = b)) }
    /** Marca o item como conteúdo adulto (vai para a categoria NSFW e some quando o +18 está oculto). */
    fun flagAdult(url: String) = mutate { l ->
        if (l.items.none { it.pageUrl == url && !it.adult }) l
        else l.copy(items = l.items.map { if (it.pageUrl == url) it.copy(adult = true, updatedMs = backend.nowMs()) else it }) }
    fun setLibrarySort(v: String) = mutate(sync = false) { it.copy(settings = it.settings.copy(librarySort = v)) }
    /** Guarda onde você parou (minuto do vídeo ou página) e marca como concluído ao chegar ao fim. */
    fun saveProgress(url: String, posMs: Long, page: Int, durMs: Long = 0, total: Int = 0, parent: String = "", label: String = "") = mutate { l ->
        val old = l.progress.firstOrNull { it.pageUrl == url }
        val d = if (durMs > 0) durMs else old?.durationMs ?: 0L
        val t = if (total > 0) total else old?.total ?: 0
        val finished = (d > 0 && posMs > 0 && (posMs >= d * 0.93 || d - posMs < 45_000)) || (total > 0 && page >= total - 1)
        val p = Progress(url, posMs, page, backend.nowMs(), d, t, (old?.done == true) || finished, parent.ifBlank { old?.parent ?: "" }, label.ifBlank { old?.label ?: "" })
        l.copy(progress = l.progress.filter { it.pageUrl != url } + p) }
    fun setDone(url: String, done: Boolean) = mutate { l ->
        val old = l.progress.firstOrNull { it.pageUrl == url } ?: Progress(url)
        val p = old.copy(done = done, updatedMs = backend.nowMs(), positionMs = if (done) old.positionMs else 0L, pageIndex = if (done) old.pageIndex else 0)
        l.copy(progress = l.progress.filter { it.pageUrl != url } + p) }
}

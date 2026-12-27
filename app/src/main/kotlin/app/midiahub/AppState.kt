package app.midiahub
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Pergunta "já tenho isso na biblioteca; adicionar mesmo assim?" */
class DupPrompt(val s: Source, val h: Hit, val cats: List<String>, val existing: Item, val origin: String, val why: String = "")
/** Pergunta "em que qualidade baixar?" para um ou vários vídeos (numa série, vale para todos). */
class QualityReq(val items: List<Item>, val heights: List<Int> = emptyList())
/** Pedido para escolher categorias (várias ao mesmo tempo): [initial] já marcadas, [onDone] recebe as escolhidas. */
/** Endereços de sites de quadrinhos que são listas de OUTRAS obras (tag, categoria, série, artista...), não uma obra. */
val collectionUrl = Regex("/(tags?|categor(?:y|ies)|artists?|groups?|parod(?:y|ies)|characters?|series|collections?|genres?|labels?|circles?)/", RegexOption.IGNORE_CASE)

class PickerReq(val initial: List<String>, val kind: Kind? = null, val onDone: (List<String>) -> Unit)   // kind: só mostra as categorias desse tipo

/** Um bloco de recomendação: itens da MESMA fonte com as mesmas tags do que você viu. */
class RecGroup(val source: Source, val reason: String, val hits: List<Hit>)
private class Pick(val url: String, val title: String, val tags: List<Tag>, val at: Long, val kind: Kind = Kind.VIDEO)

class AppState(val backend: Backend, private val scope: CoroutineScope) {
    init { Ratings.attach(backend) }
    /** Amizades: pedidos, amigos e o que eles estão vendo/lendo. */
    val fr = FriendsState(backend, scope)
    var alert by mutableStateOf<String?>(null)
    /** Página que pede "não sou robô": aparece na tela para a pessoa tocar no botão. */
    var humanCheck by mutableStateOf<String?>(null)
    init { Net.onHumanCheck = { url -> if (humanCheck == null) humanCheck = url } }
    var busy by mutableStateOf(false)
    var results by mutableStateOf<List<Pair<Source, Hit>>>(emptyList())
    val downloading: Set<String> get() = DownloadCenter.running           // downloads em andamento (rodam em segundo plano, num serviço)
    val dlProgress: Map<String, Float> get() = DownloadCenter.progress    // 0..1 de cada download em andamento (alimenta o botão que enche)
    var loginSource by mutableStateOf<Source?>(null)                      // fonte aberta no navegador para fazer login
    var showRatings by mutableStateOf(false)                              // tela "Notas e listas" (MyAnimeList e IMDb)
    var showProfile by mutableStateOf(false)                              // tela de perfil aberta
    val feeds = mutableStateMapOf<String, List<Hit>>()                    // Central: novidades da primeira página de cada fonte
    var recs by mutableStateOf<List<RecGroup>>(emptyList())               // Central: recomendações por tags
    var viewing by mutableStateOf<Item?>(null)
    var syncMsg by mutableStateOf("")
    // Central: série de origem de cada episódio achado nas novidades/recomendações
    val epSeries = mutableStateMapOf<String, SeriesRef>()      // link do episódio → série
    val epFailed = mutableStateMapOf<String, Boolean>()        // episódios cuja série não foi achada (aparecem como episódio mesmo)
    private val epResolving = HashSet<String>()
    private val epSem = Semaphore(3)
    /** Procura, em segundo plano, a série de cada episódio da lista (3 de cada vez). */
    fun resolveEpisodes(s: Source, hits: List<Hit>) {
        for (h in hits) {
            if (parseEpisodeStrict(h.title) == null || epSeries.containsKey(h.pageUrl) || epFailed.containsKey(h.pageUrl) || !epResolving.add(h.pageUrl)) continue
            scope.launch {
                try {
                    val r = epSem.withPermit { withTimeoutOrNull(30_000) { backend.seriesOf(s, h) } }
                    if (r != null) epSeries[h.pageUrl] = r else epFailed[h.pageUrl] = true
                } catch (e: Exception) { epFailed[h.pageUrl] = true } finally { epResolving.remove(h.pageUrl) }
            }
        }
    }

    var update by mutableStateOf<UpdateInfo?>(null)       // versão nova achada nas Releases do GitHub
    var updProgress by mutableStateOf<Float?>(null)       // 0..1 enquanto baixa o APK (null = não está baixando)
    var updFile by mutableStateOf<String?>(null)          // APK já baixado, pronto para instalar
    var updMsg by mutableStateOf<String?>(null)           // aviso ou erro da atualização
    var updChecking by mutableStateOf(false)
    var updPrompt by mutableStateOf(false)                // janela "Nova versão" ao abrir o app
    var catMatches by mutableStateOf<List<Pair<Source, SiteCat>>>(emptyList())
    var resultsLabel by mutableStateOf("")
    var groupKey by mutableStateOf<String?>(null)   // série (continuações) aberta na biblioteca
    var picker by mutableStateOf<PickerReq?>(null)   // seletor de categoria aberto
    var session by mutableStateOf(backend.loggedIn())          // conta conectada
    var guest by mutableStateOf(backend.guest())               // usando sem conta (só neste aparelho)
    var bio by mutableStateOf(backend.biometricEnabled())
    var nick by mutableStateOf(backend.nick())                  // apelido da conta (único)
    val isAdmin: Boolean get() = session && backend.email()?.trim()?.lowercase() == Config.ADMIN_EMAIL
    var ideas by mutableStateOf<List<Idea>>(emptyList())        // só o admin carrega
    var ideasMsg by mutableStateOf("")
    var testMsg by mutableStateOf("")
    var logoutStage by mutableStateOf(0)                       // 1 = confirmar saída, 2 = não deu para salvar na nuvem
    var dupPrompt by mutableStateOf<DupPrompt?>(null)
    var kindFilter by mutableStateOf<Kind?>(null)              // tipo escolhido na busca (usado para continuar carregando páginas)
    var moreTick by mutableStateOf(0)
    var searchQ by mutableStateOf("")                          // texto da barra de pesquisa (guardado aqui para não sumir ao trocar de aba)
    var searchKind by mutableStateOf(Kind.VIDEO)               // Anime ou Mangá escolhido na busca
    var searchTagMode by mutableStateOf(false)                 // pesquisar só pela tag
    var expanded by mutableStateOf<String?>(null)              // fonte aberta em tela cheia na busca (baseUrl); null = linhas de todas as fontes
    val rowPos = HashMap<String, Pair<Int, Int>>()             // onde cada roleta (linha de fonte) parou
    var rowsPos by mutableStateOf(0 to 0)                      // onde a lista de linhas parou
    var qualityReq by mutableStateOf<QualityReq?>(null)
    var editing by mutableStateOf<Item?>(null)                 // item em edição
    var toast by mutableStateOf<String?>(null)                 // aviso rápido
    var analysisMsg by mutableStateOf("")
    private var checking = false
    private var analyzing = false
    private fun resetRows(keep: String? = null) { expanded = keep; rowPos.clear(); rowsPos = 0 to 0; if (keep == null) snap = null }

    // ---- busca DENTRO de uma fonte aberta (como no Aniyomi): fica na tela da fonte até você sair; ao sair, a busca geral volta como estava ----
    private class Snap(val results: List<Pair<Source, Hit>>, val cursors: Map<String, String>, val label: String, val searched: List<Source>, val done: Set<String>,
                       val query: String?, val info: String, val strict: Boolean, val cats: List<Pair<Source, SiteCat>>, val pages: Int, val taxHits: Set<String>)
    private var snap: Snap? = null
    /** Pesquisa só na fonte [base] (a que está aberta) e continua na tela dela. */
    fun searchInSource(base: String, q: String, kind: Kind?, tag: Boolean) {
        if (snap == null) snap = Snap(results, cursors.toMap(), resultsLabel, searchedSources, doneSources, curQuery, searchInfo, strictMode, catMatches, pagesLoaded, taxHits.toSet())
        if (tag) searchTag(q, setOf(base), kind, keep = base) else search(q, kind, setOf(base), keep = base)
    }
    /** Sai da tela da fonte (botão Voltar). Se dentro dela houve uma busca própria, devolve a busca geral de antes. */
    fun closeExpanded() {
        val s = snap; snap = null
        if (s != null) {
            searchJob?.cancel(); moreJob?.cancel(); loadingMore = false; busy = false
            cursors.clear(); cursors.putAll(s.cursors); taxHits.clear(); taxHits.addAll(s.taxHits)
            results = s.results; resultsLabel = s.label; searchedSources = s.searched; doneSources = s.done; curQuery = s.query
            searchInfo = s.info; strictMode = s.strict; catMatches = s.cats; pagesLoaded = s.pages
        }
        expanded = null
    }
    private val authorOn get() = lib.settings.searchAuthor
    private var dirty = false                                  // há alterações ainda não enviadas
    private var pagesLoaded = 0
    private var syncJob: Job? = null
    val lib: Library get() = backend.lib.value

    private var fixingCovers = false
    /** Itens sem capa (ou com capa que não abre mais): acha uma, guarda no item e, se não há como e o link morreu, marca "Obsoleto". */
    fun fixCoversSoon(delayMs: Long = 4000) {
        if (fixingCovers) return
        fixingCovers = true
        scope.launch {
            try {
                delay(delayMs)
                val now = System.currentTimeMillis()
                val retryMs = 3L * 24 * 3600 * 1000
                val todo = ArrayList<Item>(); var checked = 0
                for (it in lib.items) {
                    if (todo.size >= 12 || checked >= 30) break
                    if (it.epOf.isNotEmpty() || now - it.coverTry <= retryMs) continue
                    val t = it.thumb
                    if (t.isNullOrBlank()) { todo += it; continue }
                    if (it.thumbHash == 0L && t.startsWith("http")) { checked++; if (!backend.thumbLoads(t, it.pageUrl)) todo += it }
                }
                for (i in todo) {
                    val f = withTimeoutOrNull(40_000) { backend.findCover(i) } ?: CoverFound(null, false)
                    mutate { l -> l.copy(items = l.items.map {
                        if (it.pageUrl != i.pageUrl) it else it.copy(thumb = f.thumb ?: it.thumb,
                            thumbHash = if (f.thumb != null) 0L else it.thumbHash, dead = f.thumb == null && f.dead, coverTry = now,
                            updatedMs = if (f.thumb?.startsWith("http") == true) now else it.updatedMs) }) }
                }
            } finally { fixingCovers = false }
        }
    }

    suspend fun startup() {
        AvatarCache.backend = backend
        Gate.setEmail(backend.email())   // Imagens só na conta liberada: precisa vir antes de qualquer limpeza
        Net.adultOk = lib.settings.showAdult
        fixCoversSoon()
        val live = DownloadCenter.running
        backend.mutate { l -> if (l.items.none { it.dlStatus == "RUN" && it.pageUrl !in live }) l
            else l.copy(items = l.items.map { if (it.dlStatus == "RUN" && it.pageUrl !in live) it.copy(dlStatus = "INT") else it }) }
        // downloads incompletos da última vez voltam para a lista de downloads, esperando
        lib.items.filter { it.dlStatus == "INT" && it.localPath == null }.takeIf { it.isNotEmpty() }?.let { waiting ->
            DownloadCenter.restore(backend, waiting, { h -> { p: Item, eps: List<Episode> -> expandSeries(p, eps, h) } }) { i, m -> dlWarn(i, m) }
        }
        // a parte de Imagens foi removida do app: apaga o que existia (itens, downloads, categorias) e converte as fontes de imagem em quadrinho
        val imgs = lib.items.filter { it.kind == Kind.IMAGE }
        if (!Gate.images && (imgs.isNotEmpty() || lib.categories.any { it.kind == Kind.IMAGE } || lib.sources.any { it.kind == Kind.IMAGE || Kind.IMAGE in it.extraKinds } || lib.settings.libraryType > 1)) {
            kotlinx.coroutines.withContext(Dispatchers.IO) { imgs.forEach { i -> i.localPath?.let { p -> backend.deleteLocal(p) } } }
            backend.mutate { l -> l.purgeImages() }
            if (imgs.isNotEmpty()) toast = "A parte de Imagens foi removida do app (${imgs.size} item(ns) apagado(s))"
            dirty = true
        }
        if (lib.settings.scanVer < SCAN_VER) {   // releitura única da biblioteca depois da atualização
            backend.mutate { l -> l.reanalyze() }
            toast = "Biblioteca relida: tipos, +18 e novidades serão conferidos de novo"
            dirty = true
            fixCoversSoon(); checkNew()
        }
        backend.mutate { l -> l.assignCatKinds() }
        if (backend.loggedIn()) { doSync(); if (nick == null) nick = backend.cloudLoadNick() }; checkUpdate(false)
    }

    /** Procura versão nova. [manual] = botão em Ajustes → Versões (mostra o resultado mesmo quando não há nada). */
    fun checkUpdate(manual: Boolean) { scope.launch { checkUpdateNow(manual) } }
    private suspend fun checkUpdateNow(manual: Boolean) {
        if (Config.GITHUB_REPO.startsWith("SEU-")) { if (manual) updMsg = "Falta configurar o repositório: troque GITHUB_REPO em Backend.kt."; return }
        updChecking = true; if (manual) updMsg = null
        val u = try { backend.checkUpdate() } catch (e: Exception) { null }
        updChecking = false
        if (u == null) { if (manual) updMsg = "Nenhuma versão nova (ou sem internet). Você está na ${Config.APP_VERSION}."; return }
        if (update?.version != u.version) { update = u; updFile = null; updProgress = null }
        updPrompt = true
    }
    fun downloadUpdate() {
        val u = update ?: return
        if (updProgress != null) return
        scope.launch {
            updMsg = null; updProgress = 0f
            try { updFile = backend.downloadUpdate(u) { p -> updProgress = p } } catch (e: Exception) { updMsg = "Falha ao baixar: ${e.message}" }
            updProgress = null
        }
    }

    fun mutate(sync: Boolean = true, f: (Library) -> Library) { scope.launch { backend.mutate(f); if (sync) { dirty = true; scheduleSync() } } }
    private fun scheduleSync() { if (!backend.loggedIn()) return; syncJob?.cancel(); syncJob = scope.launch { delay(2500); doSync() } }
    private var avatarTried = false
    private suspend fun doSync() {
        if (!backend.loggedIn()) return
        if (!avatarTried) { avatarTried = true; restoreAvatarPhoto() }   // uma vez por abertura do app
        val errs = ErrorLog.drain()   // problemas de busca/leitura desde a última rodada: sobem para a nuvem (tabela app_errors)
        if (errs.isNotEmpty()) { val ok = try { backend.cloudSendErrors(errs) } catch (e: Exception) { false }; if (!ok) ErrorLog.requeue(errs) }
        val pages = PageMap.drain()
        if (pages.isNotEmpty()) { val ok = try { backend.cloudSendPages(pages) } catch (e: Exception) { false }; if (!ok) PageMap.requeue(pages) }
        syncMsg = "Sincronizando…"
        syncMsg = try { val r = backend.cloudSync(); dirty = false; r.msg }   // o que falhou é reenviado na próxima rodada (a cada ~2 min ou ao mexer em algo)
        catch (e: java.io.IOException) { "Sem conexão com a nuvem (${e.javaClass.simpleName}): as alterações ficam pendentes e sobem sozinhas quando a conexão voltar." }
        catch (e: Exception) { "Erro na nuvem: ${e.message}" }
    }
    fun sync() { scope.launch { doSync() } }

    // ---- conta ----
    fun authenticate(mail: String, pass: String, signUp: Boolean, done: (String?) -> Unit) {
        scope.launch {
            busy = true
            val err = backend.cloudAuth(mail.trim(), pass, signUp)
            if (err == null) { session = true; guest = false; backend.setGuest(false); nick = backend.cloudLoadNick(); doSync() }
            busy = false
            done(err)
        }
    }
    fun setNick(n: String, done: (String?) -> Unit) { scope.launch { busy = true; val e = backend.cloudSetNick(n); if (e == null) nick = backend.nick(); busy = false; done(e) } }
    /** "Esqueci a senha" pela digital: define a senha nova com a chave guardada neste aparelho e já entra na conta. */
    fun recoverPassword(mail: String, newPass: String, done: (String?) -> Unit) {
        scope.launch {
            busy = true
            val err = backend.cloudRecoverWithKey(mail.trim(), newPass)
            if (err == null) { session = true; guest = false; backend.setGuest(false); nick = backend.cloudLoadNick(); doSync() }
            busy = false
            done(err)
        }
    }
    /** "Esqueci a senha" pelo link do e-mail: o link abriu o app; aqui escolhe a senha nova e entra na conta. */
    fun finishRecovery(link: ResetLink, newPass: String, done: (String?) -> Unit) {
        scope.launch {
            busy = true
            val err = backend.cloudRecoverFromLink(link.access ?: "", link.refresh, newPass)
            if (err == null) { session = true; guest = false; backend.setGuest(false); nick = backend.cloudLoadNick(); doSync(); toast = "Senha trocada ✓" }
            busy = false
            done(err)
        }
    }
    /** Adiciona à biblioteca algo que um amigo favoritou ou está vendo/lendo. */
    fun addFriendItem(i: Item, cats: List<String>) {
        scope.launch {
            val now = backend.nowMs()
            backend.mutate { l -> if (l.items.any { it.pageUrl == i.pageUrl }) l else l.copy(items = l.items + i.copy(categories = cats, updatedMs = now, addedMs = now)) }
            dirty = true; scheduleSync()
            toast = "Adicionado à biblioteca ✓"
            if (i.thumb.isNullOrBlank()) fixCoversSoon(1500)
        }
    }
    fun recoverSend(mail: String, done: (String?) -> Unit) { scope.launch { busy = true; val e = backend.cloudRecoverSend(mail.trim()); busy = false; done(e) } }
    fun changePassword(p: String, done: (String?) -> Unit) { scope.launch { busy = true; val e = backend.cloudChangePassword(p); busy = false; done(e) } }
    fun sendIdea(text: String, done: (String?) -> Unit) { scope.launch { busy = true; val e = backend.cloudSendIdea(text); busy = false; done(e) } }
    fun loadIdeas() { scope.launch { ideasMsg = "Carregando…"; val (l, e) = backend.cloudIdeas(); ideas = l; ideasMsg = e ?: (if (l.isEmpty()) "Nenhuma ideia recebida ainda." else "") } }
    fun deleteIdea(id: String) { scope.launch { val e = backend.cloudDeleteIdea(id); if (e == null) ideas = ideas.filter { it.id != id } else ideasMsg = e } }
    fun continueAsGuest() { backend.setGuest(true); guest = true }
    fun showGate() { backend.setGuest(false); guest = false }
    fun changeBio(b: Boolean) { backend.setBiometric(b); bio = b }
    fun testCloud() { scope.launch { testMsg = "Testando…"; testMsg = try { backend.cloudTest() } catch (e: Exception) { "Falhou: ${e.message}" } } }
    /** Sair da conta: envia o que falta para a nuvem (se não der, pergunta) e depois apaga os dados deste aparelho. */
    fun confirmLogout(force: Boolean) {
        scope.launch {
            busy = true
            if (!force) {
                val ok = try { withTimeout(20_000) { backend.cloudSync() }.ok } catch (e: Exception) { false }   // só sai sem perguntar se TUDO foi para a nuvem
                if (!ok) { logoutStage = 2; busy = false; return@launch }
            }
            DownloadCenter.cancelAll()
            backend.cloudLogout(); backend.wipeLocal(); backend.setGuest(false)
            session = false; guest = false; nick = null; ideas = emptyList(); logoutStage = 0; syncMsg = ""; testMsg = ""
            results = emptyList(); cursors.clear(); viewing = null; groupKey = null; resetRows()
            feeds.clear(); recs = emptyList(); recCache.clear(); showProfile = false
            busy = false
        }
    }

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

    fun addSource(name: String, rawUrl: String, kind: Kind?, adult: Boolean, cookie: String, user: String = "", pass: String = "", extra: List<Kind> = emptyList()) {
        scope.launch {
            busy = true
            val url = rawUrl.trim().let { t -> if (t.startsWith("http://", true) || t.startsWith("https://", true)) t else "https://" + t }
            val hasQ = "{q}" in url
            if (Safety.url(url) || Safety.text(name, adult)) { toast = Safety.MESSAGE; busy = false; return@launch }
            val scheme = url.substringBefore("://"); val host = url.substringAfter("://").substringBefore("/")
            val base = if (hasQ) "$scheme://$host" else url
            if (lib.sources.any { Links.key(it.baseUrl) == Links.key(base) }) { warn("Essa fonte já existe."); busy = false; return@launch }
            val auto = lib.settings.autoDetect
            var isAdult = adult || (auto && Nsfw.detect(url, name))
            if (cookie.isNotBlank()) backend.setCookie(base, cookie)
            if (auto && !isAdult && backend.pageLooksAdult(base)) isAdult = true
            // olha os primeiros resultados da página para decidir o tipo (vídeo/quadrinho/imagem) e se é conteúdo adulto
            val an = if (kind == null || (auto && !isAdult)) (try { backend.analyze(base) } catch (e: Exception) { Analysis(null, false) }) else Analysis(null, false)
            if (auto && an.adult) isAdult = true
            val finalKind: Kind = (kind ?: an.kind ?: Kind.VIDEO).noImage()
            val tpl = if (hasQ) url else backend.discoverSearch(base)
            val src = Source(base, name.ifBlank { host }, tpl, finalKind, isAdult, cats = backend.discoverCategories(base), extraKinds = extra.map { it.noImage() }.filter { it != finalKind }.distinct())
            backend.mutate { it.copy(sources = it.sources + src) }; scheduleSync()
            verify(src)
            if (tpl == null) warn("Não achei a busca automática desse site. Cole a URL de busca com {q}, ex.: https://site.com/?s={q}")
            if (user.isNotBlank() && pass.isNotBlank()) { warn(backend.login(src, user.trim(), pass)); loginTick++ }
            busy = false
            if (aniEntries.isNotEmpty()) applyAniyomi()   // itens que estavam esperando essa fonte (importação do Aniyomi) passam a abrir
        }
    }
    /** Edita nome, link, tipo (null = detectar) e se é conteúdo adulto de uma fonte já cadastrada. */
    fun editSource(old: Source, name: String, rawUrl: String, kind: Kind?, adult: Boolean) {
        scope.launch {
            busy = true
            val url = rawUrl.trim().let { t -> if (t.startsWith("http://", true) || t.startsWith("https://", true)) t else "https://" + t }
            val changed = url != old.baseUrl
            val an = if (kind == null) (try { backend.analyze(url) } catch (e: Exception) { Analysis(null, false) }) else Analysis(null, false)
            val kk: Kind = (kind ?: an.kind ?: old.kind).noImage()
            val tpl = if (changed) backend.discoverSearch(url) else old.searchTemplate
            val cats = if (changed) backend.discoverCategories(url) else old.cats
            val nu = old.copy(baseUrl = url, name = name.ifBlank { old.name }, kind = kk, adult = adult, searchTemplate = tpl, cats = cats, status = "UNKNOWN", note = "")
            val now = backend.nowMs()
            backend.mutate { l -> l.copy(
                sources = l.sources.map { if (it.baseUrl == old.baseUrl) nu else it },
                items = l.items.map { if (it.sourceUrl == old.baseUrl) it.copy(sourceUrl = url, kind = if (old.extraKinds.isNotEmpty()) it.kind else kk, updatedMs = now) else it },
                pendingDeletes = if (changed) l.pendingDeletes + "sources|${old.baseUrl}" else l.pendingDeletes) }
            scheduleSync(); verify(nu); busy = false
        }
    }
    /** Define os tipos da fonte (anime, mangá ou os dois). Fonte de um tipo só que muda de tipo leva os itens já salvos dela junto. */
    fun setSourceKinds(s: Source, kinds: List<Kind>) {
        val ks = kinds.map { it.noImage() }.distinct().ifEmpty { listOf(Kind.VIDEO) }
        val primary = if (s.kind.noImage() in ks) s.kind.noImage() else ks.first()
        val extra = ks.filter { it != primary }
        val retag = s.kindList.size == 1 && ks.size == 1
        mutate { l -> l.copy(
            sources = l.sources.map { if (it.baseUrl == s.baseUrl) it.copy(kind = primary, extraKinds = extra) else it },
            items = if (retag) l.items.map { if (it.sourceUrl == s.baseUrl && it.kind != primary) it.copy(kind = primary, updatedMs = backend.nowMs()) else it } else l.items) }
    }
    fun setSourceKind(s: Source, k: Kind) = setSourceKinds(s, listOf(k))
    /** Liga/desliga um tipo da fonte (pelo menos um fica sempre ligado). */
    fun toggleSourceKind(s: Source, k: Kind) { val cur = s.kindList; val next = if (k in cur) cur - k else cur + k; if (next.isNotEmpty()) setSourceKinds(s, next) }
    fun setSourceBrowser(s: Source) = mutate(sync = false) { l -> l.copy(sources = l.sources.map { if (it.baseUrl == s.baseUrl) it.copy(browserSearch = !it.browserSearch) else it }) }
    fun toggleSourceAdult(s: Source) = mutate { l -> l.copy(sources = l.sources.map { if (it.baseUrl == s.baseUrl) it.copy(adult = !it.adult) else it }) }
    /** Quantos itens da biblioteca vêm dessa fonte e quantos deles estão baixados (para avisar antes de remover). */
    fun sourceFootprint(s: Source): Pair<Int, Int> { val l = lib.items.filter { it.sourceUrl == s.baseUrl }; return l.size to l.count { it.localPath != null } }
    /** Remove a fonte E tudo que veio dela: itens da biblioteca, progresso e os arquivos baixados (apagados do celular). */
    fun removeSource(s: Source) {
        val victims = lib.items.filter { it.sourceUrl == s.baseUrl }
        val urls = victims.map { it.pageUrl }.toHashSet()
        victims.forEach { if (DownloadCenter.has(it.pageUrl)) DownloadCenter.cancel(backend, it) }
        scope.launch {
            kotlinx.coroutines.withContext(Dispatchers.IO) { victims.forEach { i -> i.localPath?.let { backend.deleteLocal(it) }; try { backend.discardDownload(i) } catch (e: Exception) { } } }
            backend.mutate { l -> l.copy(
                sources = l.sources.filter { it.baseUrl != s.baseUrl },
                items = l.items.filter { it.pageUrl !in urls },
                progress = l.progress.filter { it.pageUrl !in urls && it.parent !in urls },
                pendingDeletes = l.pendingDeletes + "sources|${s.baseUrl}" + urls.map { "items|$it" }) }
            dirty = true; scheduleSync()
            if (victims.isNotEmpty()) toast = "Fonte removida com ${victims.size} item(ns)" + (victims.count { it.localPath != null }.let { if (it > 0) " ($it baixado(s) apagado(s))" else "" })
        }
    }
    /** Descobre o tipo (vídeo, quadrinho ou imagem) olhando os primeiros resultados do site. */
    fun detectKind(s: Source) {
        scope.launch {
            toast = "Analisando ${s.name}…"
            val an = try { backend.analyze(s.baseUrl) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { Analysis(null, false) }
            val k = an.kind
            if (k == null) toast = "Não consegui descobrir o tipo de ${s.name}. Escolha você mesmo nos botões."
            else { setSourceKind(s, k); toast = "${s.name}: ${kindName(k)} ✓" }
        }
    }

    // ---- uma busca por vez: começar outra cancela a anterior (e o "carregar mais" dela) de vez ----
    private var searchJob: Job? = null
    private var moreJob: Job? = null
    private var searchGen = 0
    var doneSources by mutableStateOf<Set<String>>(emptySet())            // fontes que já terminaram a busca atual (com ou sem resultado)
    var searchedSources by mutableStateOf<List<Source>>(emptyList())      // fontes que estão sendo pesquisadas agora (aparecem como linhas, mesmo sem resultado)
    private fun startSearch(block: suspend () -> Unit) {
        searchJob?.cancel(); moreJob?.cancel(); loadingMore = false
        val my = ++searchGen
        doneSources = emptySet(); searchedSources = emptyList()
        searchJob = scope.launch {
            busy = true
            try { block() } finally { if (my == searchGen) busy = false }
        }
    }

    private val cursors = mutableMapOf<String, String>()   // fonte -> endereço da próxima página
    private var curQuery: String? = null
    private var strictMode = false
    var loadingMore by mutableStateOf(false)
    var searchInfo by mutableStateOf("")   // quantos resultados cada fonte devolveu (ajuda a achar o problema)
    var loginTick by mutableStateOf(0)   // muda quando alguém entra/sai de uma conta, para a tela atualizar

    // ---- categoria/personagem que a busca devolveu como se fosse um quadrinho: vira os itens da categoria ----
    private val TAX = "#cat#"                          // cursors: "fonte#cat#link-da-categoria" = próximas páginas daquela categoria
    private val taxHits = HashSet<String>()           // itens vindos de uma categoria: não são cortados pelo filtro de nome
    private val taxOpened = mutableListOf<String>()
    private fun relScore(q: String, h: Hit): Int = if (h.pageUrl in taxHits) 1000 else Rel.hit(q, h, authorOn)
    private suspend fun expandTax(s: Source, hits: List<Hit>): List<Hit> {
        val tax = hits.filter { Taxonomy.looksLikeListing(it.pageUrl) }.take(4)
        if (tax.isEmpty()) return hits
        val known = hits.filter { it !in tax }.map { it.pageUrl }.toMutableSet()
        val out = ArrayList<Hit>()
        for (h in hits) {
            if (h !in tax) { out += h; continue }
            val r = try { backend.taxonomyPage(h.pageUrl) } catch (e: Exception) { null }
            if (r == null) { out += h; continue }                       // não era listagem: fica como estava
            taxOpened += h.title
            for (x in r.hits) if (known.add(x.pageUrl)) { taxHits += x.pageUrl; out += x }
            r.next?.let { cursors[s.baseUrl + TAX + h.pageUrl] = it }
        }
        return out
    }

    fun search(q: String, kind: Kind?, only: Set<String> = emptySet(), keep: String? = null) {   // only vazio = todas as fontes (do tipo escolhido)
        if (Safety.term(q, lib.settings.showAdult)) { toast = Safety.MESSAGE; return }
        startSearch {
            busy = true; results = emptyList(); cursors.clear(); taxHits.clear(); taxOpened.clear(); curQuery = q; pagesLoaded = 0; searchInfo = ""; strictMode = lib.settings.filterByName; resetRows(keep)
            val pool = lib.sources.filter { (lib.settings.showAdult || !it.adult) && (kind == null || it.has(kind)) && (only.isEmpty() || it.baseUrl in only) }
            searchedSources = pool
            catMatches = pool.flatMap { s -> s.cats.filter { it.name.contains(q, true) }.map { s to it } }
            resultsLabel = "Resultados para \"$q\""
            val raw = mutableListOf<Pair<Source, Hit>>()
            val learned = mutableMapOf<String, String>()
            val info = mutableListOf<String>()
            for (s in pool) {
                if (!verify(s)) { doneSources = doneSources + s.baseUrl; continue }
                try {
                    searchInfo = "Pesquisando em ${s.name}…"
                    val o = backend.search(s, q); val p = o.page
                    val hits0 = expandTax(s, p.hits)
                    val all = if (authorOn) hits0 + authorHits(s, q, p.hits) else hits0
                    val good = vetted(backend.guard(all, s.baseUrl), s.baseUrl, true)
                    raw += good.map { s to it }; p.next?.let { cursors[s.baseUrl] = it }
                    // este link terminou: já mostra o que veio dele enquanto os outros ainda pesquisam
                    results = if (strictMode) raw.filter { relScore(q, it.second) > 0 }.sortedByDescending { relScore(q, it.second) } else raw.toList()
                    info += "${s.name}: ${good.size}" + (if (good.size < all.size) " (${all.size - good.size} sem miniatura)" else "")
                    if (o.template != null && o.template != s.searchTemplate) learned[s.baseUrl] = o.template
                }
                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Exception) { warn("Falha ao buscar em ${s.name}: ${e.message}"); info += "${s.name}: erro" }
                doneSources = doneSources + s.baseUrl
            }
            searchInfo = (if (info.isEmpty()) "" else "Buscado em " + info.joinToString(" · ")) + (if (taxOpened.isEmpty()) "" else " · Abri a categoria: " + taxOpened.distinct().joinToString(", "))
            if (learned.isNotEmpty()) backend.mutate { l -> l.copy(sources = l.sources.map { src -> learned[src.baseUrl]?.let { t -> src.copy(searchTemplate = t) } ?: src }) }
            val ranked = raw.filter { relScore(q, it.second) > 0 }.sortedByDescending { relScore(q, it.second) }
            if (strictMode && ranked.isNotEmpty()) results = ranked
            else {
                if (strictMode && raw.isNotEmpty()) resultsLabel += " · nenhum título combinou; mostrando o que o site devolveu"
                strictMode = false; results = raw
            }
            busy = false
        }
    }

    /** Só deixa passar resultados com miniatura que realmente abre. Se NENHUMA abrir (site que bloqueia), mostra tudo mesmo assim ([fallback]). */
    private suspend fun vetted(hits: List<Hit>, base: String, fallback: Boolean): List<Hit> {
        if (hits.isEmpty()) return hits
        val v = backend.verifyThumbs(hits, base)
        return if (v.isEmpty() && fallback) hits else v
    }
    /** Achou um autor que combina com o que você digitou? Pesquisa o nome dele no site para trazer todas as obras do mesmo autor. */
    private suspend fun authorHits(s: Source, q: String, hits: List<Hit>): List<Hit> {
        val qn = Rel.norm(q).trim()
        val names = hits.mapNotNull { it.author }.filter { Rel.score(q, it) > 0 && Rel.norm(it).trim() != qn }.distinct().take(2)
        val known = hits.map { it.pageUrl }.toMutableSet(); val out = mutableListOf<Hit>()
        for (a in names) try {
            out += backend.search(s, a).page.hits.filter { h -> known.add(h.pageUrl) && (Rel.score(a, h.title) > 0 || (h.author?.let { Rel.score(a, it) } ?: 0) > 0) }
        } catch (e: Exception) { }
        return out
    }

    fun browse(s: Source, c: SiteCat) {
        startSearch {
            busy = true; results = emptyList(); cursors.clear(); curQuery = null; pagesLoaded = 0; strictMode = false; catMatches = emptyList(); resetRows()
            resultsLabel = "📂 ${c.name} — ${s.name}"
            if (verify(s)) {
                try { val p = backend.browse(c.url); results = vetted(backend.guard(p.hits, s.baseUrl), s.baseUrl, true).map { s to it }; p.next?.let { cursors[s.baseUrl] = it } }
                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Exception) { warn("Falha ao abrir a categoria: ${e.message}") }
            }
            busy = false
        }
    }

    var goTab by mutableStateOf<Int?>(null)    // pedido para trocar de aba (2 = busca)
    /** O resultado aberto era uma coleção (tag, categoria, série...): mostra na busca só as obras que estão dentro dela. */
    fun openCollection(from: Item, p: PageResult) {
        val s = lib.sources.firstOrNull { it.baseUrl == from.sourceUrl } ?: return
        startSearch {
            busy = true; results = emptyList(); cursors.clear(); curQuery = null; pagesLoaded = 0; strictMode = false; catMatches = emptyList(); resetRows()
            resultsLabel = "📂 ${from.title} — ${s.name}"
            results = vetted(backend.guard(p.hits, s.baseUrl), s.baseUrl, true).map { s to it }
            p.next?.let { cursors[s.baseUrl] = it }
            searchKind = s.kindList.first(); searchQ = ""; searchTagMode = false
            expanded = s.baseUrl; goTab = 2; busy = false
        }
    }

    /** Chamado quando você chega no fim da lista: busca a próxima página de cada site e acrescenta. */
    fun loadMore(only: String? = null) {   // only = baseUrl: carrega só as páginas dessa fonte (roleta ou tela ampliada)
        if (busy || loadingMore || cursors.isEmpty()) return
        if (only != null && cursors.keys.none { it.substringBefore(TAX) == only }) return
        moreJob = scope.launch {
            loadingMore = true
            val q = curQuery; val strict = strictMode
            val known = results.map { it.second.pageUrl }.toMutableSet()
            val add = mutableListOf<Pair<Source, Hit>>()
            var visibleNew = 0; var rounds = 0
            val showAdult = lib.settings.showAdult; val kf = kindFilter
            // continua passando as páginas dos sites até aparecerem resultados na tela, ou até o site não ter mais páginas
            while (visibleNew < 8 && cursors.keys.any { only == null || it.substringBefore(TAX) == only } && rounds++ < 30 && pagesLoaded < 300) {
                for ((base, url) in cursors.toMap()) {
                    val srcKey = base.substringBefore(TAX); val inCat = TAX in base
                    if (only != null && srcKey != only) continue
                    val s = lib.sources.firstOrNull { it.baseUrl == srcKey }
                    if (s == null) { cursors.remove(base); continue }
                    try {
                        pagesLoaded++
                        val p = backend.loadPage(url)
                        val pageHits = if (inCat) p.hits else expandTax(s, p.hits)   // numa categoria já aberta não abre outras
                        val newHits = pageHits.filter { known.add(it.pageUrl) }
                        val fresh = vetted(backend.guard(newHits, s.baseUrl), s.baseUrl, false)
                        val keep = fresh.filter { !strict || q == null || inCat || relScore(q, it) > 0 }
                        add += keep.map { s to it }
                        visibleNew += keep.count { (showAdult || !it.adult) && (kf == null || effKind(s, it) == kf) }
                        val nx = p.next
                        if (nx != null && nx != url && newHits.isNotEmpty()) cursors[base] = nx else cursors.remove(base)
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e
                    } catch (e: Exception) { cursors.remove(base) }
                }
            }
            results = results + add
            loadingMore = false
            if (cursors.isNotEmpty()) moreTick++   // ainda há páginas: a tela pede de novo se continuar no fim da lista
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
            busy = true; results = emptyList(); cursors.clear(); curQuery = null; strictMode = false; catMatches = emptyList(); resetRows()
            resultsLabel = "⭐ Recomendados para você"
            val out = mutableListOf<Pair<Source, Hit>>()
            for (s in pool) {
                try { out += vetted(backend.guard(backend.recommended(s).hits, s.baseUrl), s.baseUrl, true).map { s to it } } catch (e: Exception) { warn("Falha em ${s.name}: ${e.message}") }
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
    /** Adiciona à biblioteca. Antes, a mini IA compara nome e capa com o que você já tem e avisa se já existe (números ao lado do nome = continuação, não conta). */
    fun saveHit(s: Source, h: Hit, cats: List<String>, force: Boolean = false) {
        val kind = effKind(s, h)
        scope.launch {
            val hash = h.thumb?.let { withTimeoutOrNull(8000) { backend.thumbHash(it, h.pageUrl) } } ?: 0L
            if (!force) {
                val need = Similar.needsHash(lib, h.title, kind)
                if (need.isNotEmpty()) {
                    val got = withTimeoutOrNull(10_000) { coroutineScope { need.map { i -> async { i.pageUrl to backend.thumbHash(i.thumb!!, i.pageUrl) } }.awaitAll() } }
                    val m = got.orEmpty().mapNotNull { (u, hh) -> hh?.let { u to it } }.toMap()
                    if (m.isNotEmpty()) backend.mutate { l -> l.copy(items = l.items.map { i -> m[i.pageUrl]?.let { i.copy(thumbHash = it) } ?: i }) }
                }
                val dup = Similar.findDup(lib, h.title, h.pageUrl, kind, hash)
                if (dup != null) {
                    val origin = lib.sources.firstOrNull { it.baseUrl == dup.item.sourceUrl }?.name ?: dup.item.sourceUrl
                    dupPrompt = DupPrompt(s, h, cats, dup.item, origin, dup.why); return@launch
                }
            }
            val now = backend.nowMs()
            val adult = s.adult || h.adult || (lib.settings.autoDetect && Nsfw.detect(h.pageUrl, h.title))
            val item = Item(h.pageUrl, s.baseUrl, h.title, h.thumb, kind, adult, updatedMs = now, addedMs = now, categories = cats, author = h.author ?: "", thumbHash = hash)
            var added = false
            backend.mutate { l -> if (l.items.any { it.pageUrl == h.pageUrl }) l else { added = true; l.copy(items = l.items + item) } }
            if (added) {
                if (h.thumb.isNullOrBlank()) fixCoversSoon(1500)
                dirty = true; scheduleSync()
                toast = if (force) "Adicionado à biblioteca ✓" else "Não achei nada parecido na biblioteca: adicionado ✓"
                checkNew(listOf(item))
            }
        }
    }

    // ---- novidades (fitinha "Novo") ----
    /** Olha se há episódios/capítulos/páginas novos. Sem [only], confere (aos poucos) os itens da biblioteca que não foram vistos nas últimas 6 horas. */
    fun checkNew(only: List<Item>? = null) {
        if (only == null && checking) return
        scope.launch {
            if (only == null) checking = true
            try {
                val now = backend.nowMs()
                val targets = only ?: lib.items.filter { lib.visible(it) && !it.pageUrl.startsWith("aniyomi://") && now - it.checkedMs > 2 * 3600_000L }.sortedBy { it.checkedMs }.take(25)
                if (targets.isEmpty()) return@launch
                val res = java.util.concurrent.ConcurrentHashMap<String, Int>()
                val gate = Semaphore(3)
                coroutineScope { targets.map { t -> async { gate.withPermit { res[t.pageUrl] = try { withTimeout(20_000) { backend.countContent(t) } } catch (e: Exception) { -1 } } } }.awaitAll() }
                var changed = false
                backend.mutate { l -> l.copy(items = l.items.map { i ->
                    val c = res[i.pageUrl] ?: return@map i
                    when {
                        c < 0 -> i                                                                       // falhou: tenta de novo depois
                        c == 0 -> i.copy(checkedMs = now)
                        i.baseCount == 0 -> { changed = true; i.copy(baseCount = c, liveCount = c, checkedMs = now, updatedMs = now) }   // primeira medida = ponto de partida
                        else -> { if (c != i.liveCount) changed = true; i.copy(liveCount = c, checkedMs = now, updatedMs = if (c != i.liveCount) now else i.updatedMs) }
                    } }) }
                if (changed) { dirty = true; scheduleSync() }
            } finally { if (only == null) checking = false }
        }
    }
    /** Abriu o item: o "Novo" some (o ponto de partida passa a ser o que existe agora). */
    fun markSeen(url: String) {
        if (lib.items.none { it.pageUrl == url && it.hasNew() }) return
        mutate { l -> l.copy(items = l.items.map { if (it.pageUrl == url && it.hasNew()) it.copy(baseCount = it.liveCount, updatedMs = backend.nowMs()) else it }) }
    }

    // ---- agrupar semelhantes ----
    fun setAvatarLook(emoji: String, color: Long) { if (session) scope.launch { fr.pushAvatar(emoji, color) }; mutate(sync = false) { it.copy(settings = it.settings.copy(avatarEmoji = emoji, avatarColor = color)) } }
    /** Manda a foto de perfil para a nuvem (os amigos passam a ver) ou apaga de lá quando [file] é null. */
    fun pushAvatarPhoto(file: java.io.File?) { if (!session) return; scope.launch { try { if (file == null) backend.cloudDeleteAvatar() else { val err = backend.cloudUploadAvatar(file.readBytes()); if (err != null) toast = "Foto salva só neste aparelho: $err" } } catch (e: Exception) { } } }
    /** Em outro aparelho (ou depois de reinstalar): se a conta tem foto na nuvem e aqui não há, baixa e usa. */
    fun restoreAvatarPhoto() {
        if (!session || lib.settings.avatarVer > 0) return
        scope.launch {
            try {
                val id = backend.cloudMyId() ?: return@launch
                val dir = WebSearch.appCtx.filesDir
                val r = backend.cloudFetchAvatar(id, null) ?: return@launch
                if (r.code != 200 || r.bytes == null) return@launch
                val ver = System.currentTimeMillis()
                java.io.File(dir, "avatar_$ver.jpg").writeBytes(r.bytes)
                setAvatarVer(ver)
            } catch (e: Exception) { }
        }
    }
    fun setAvatarVer(ver: Long) { mutate(sync = false) { it.copy(settings = it.settings.copy(avatarVer = ver)) } }
    fun setLibCat(v: String) { if (lib.settings.libraryCat != v) mutate(sync = false) { it.copy(settings = it.settings.copy(libraryCat = v)) } }
    fun rememberQuery(q: String) { val t = q.trim(); if (t.length < 2) return
        mutate(sync = false) { l -> l.copy(settings = l.settings.copy(searchHistory = (listOf(t) + l.settings.searchHistory.filter { !it.equals(t, true) }).take(60))) } }
    fun setLibType(i: Int) { mutate(sync = false) { it.copy(settings = it.settings.copy(libraryType = i)) } }
    fun setGroupSimilar(b: Boolean) { mutate(sync = false) { it.copy(settings = it.settings.copy(groupSimilar = b)) }; if (b) analyzeLibrary() }
    fun setSearchAuthor(b: Boolean) = mutate(sync = false) { it.copy(settings = it.settings.copy(searchAuthor = b)) }
    /** Calcula a "impressão digital" das capas que ainda não têm, para a mini IA comparar. */
    fun analyzeLibrary() {
        if (analyzing) return
        scope.launch {
            analyzing = true
            try {
                val todo = lib.items.filter { it.epOf.isEmpty() && it.thumbHash == 0L && !it.thumb.isNullOrBlank() }
                val gate = Semaphore(4); var n = 0
                for (chunk in todo.chunked(12)) {
                    val got = coroutineScope { chunk.map { i -> async { gate.withPermit { i.pageUrl to (try { withTimeoutOrNull(8000) { backend.thumbHash(i.thumb!!, i.pageUrl) } } catch (e: Exception) { null }) } } }.awaitAll() }
                    val m = got.mapNotNull { (u, hh) -> hh?.let { u to it } }.toMap()
                    if (m.isNotEmpty()) backend.mutate { l -> l.copy(items = l.items.map { i -> m[i.pageUrl]?.let { i.copy(thumbHash = it) } ?: i }) }
                    n += chunk.size; analysisMsg = "Analisando capas… $n/${todo.size}"
                }
            } finally { analysisMsg = ""; analyzing = false }
        }
    }

    // ---- editar ----
    fun editItem(item: Item, title: String, author: String, thumb: String, adult: Boolean) = mutate { l ->
        l.copy(items = l.items.map { if (it.pageUrl != item.pageUrl) it else it.copy(title = title.trim().ifBlank { it.title }, author = author.trim(),
            thumb = thumb.trim().ifBlank { null }, adult = adult, thumbHash = if (thumb.trim() != (it.thumb ?: "")) 0L else it.thumbHash, updatedMs = backend.nowMs()) }) }
    fun renameCategory(old: String, new: String, nsfw: Boolean): Boolean {
        val n = new.trim(); if (n.isEmpty()) return false
        if (n != old && lib.categories.any { it.name == n }) { warn("Já existe uma categoria chamada \"$n\"."); return false }
        mutate { l -> l.copy(
            categories = l.categories.map { if (it.name == old) it.copy(name = n, nsfw = nsfw) else it },
            items = l.items.map { if (old in it.categories && n != old) it.copy(categories = it.categories.map { c -> if (c == old) n else c }.distinct(), updatedMs = backend.nowMs()) else it },
            pendingDeletes = if (n != old) l.pendingDeletes + "categories|$old" else l.pendingDeletes) }
        return true
    }

    // ---- download com qualidade ----
    /** Vídeos: pergunta a qualidade (uma vez para todos os da lista). Quadrinhos/imagens baixam direto. */
    fun askDownload(items: List<Item>) {
        val todo = items.filter { it.localPath == null && it.pageUrl !in downloading }
        if (todo.isEmpty()) return
        todo.filter { it.kind != Kind.VIDEO }.let { if (it.isNotEmpty()) downloadMany(it, 0) }
        val vids = todo.filter { it.kind == Kind.VIDEO }
        if (vids.isEmpty()) return
        // só pergunta a qualidade se a página oferece mais de uma (como os botões 1080p/720p/480p de alguns sites); senão baixa direto
        toast = "Verificando as qualidades disponíveis…"
        scope.launch {
            val hs = try { backend.videoQualities(vids.first().pageUrl) } catch (e: Exception) { emptyList() }
            if (hs.size >= 2) qualityReq = QualityReq(vids, hs) else downloadMany(vids, 0)
        }
    }
    fun confirmQuality(maxHeight: Int) { val r = qualityReq ?: return; qualityReq = null; downloadMany(r.items, maxHeight) }

    private var dlFails = 0
    /** Mostra só os 3 primeiros erros por rodada (com milhares de downloads, uma janela por erro travava o app). */
    private fun dlWarn(item: Item, msg: String) {
        dlFails++
        if (dlFails <= 3) warn("Download interrompido: \"${item.title}\" — $msg\nO botão ficou azul: toque nele para retomar.")
        else if (dlFails == 4) toast = "Vários downloads foram interrompidos. Os botões azuis retomam de onde pararam."
    }
    fun download(item: Item, maxHeight: Int = 0) {
        if (item.pageUrl in downloading) return
        if (downloading.isEmpty()) dlFails = 0
        DownloadCenter.startMany(backend, listOf(item), maxHeight, { p, eps -> expandSeries(p, eps, maxHeight) }) { i, m -> dlWarn(i, m) }
    }
    /** O item baixado era uma série (anime/mangá com lista de episódios/capítulos): os episódios entram na fila de downloads. */
    private fun expandSeries(parent: Item, eps: List<Episode>, maxHeight: Int) {
        toast = "«${parent.title}»: ${eps.size} " + (if (parent.kind == Kind.VIDEO) "episódios" else "capítulos") + " entraram na fila de downloads"
        downloadMany(eps.map { epItemOf(lib, parent, it) }, maxHeight)
    }
    /** Botão azul (interrompido): retoma do ponto onde parou, na mesma qualidade. */
    fun resumeDownload(item: Item) = download(item, item.dlHeight)
    /** Tocou enquanto baixava (ou segurou o botão azul): cancela e apaga o que já tinha sido baixado. */
    fun cancelDownload(item: Item) { DownloadCenter.cancel(backend, item); toast = "Download cancelado e apagado do celular" }
    /** Baixa vários de uma vez (episódios de uma série): os que ainda não estão na biblioteca entram nela, e os downloads correm 2 por vez. */
    fun downloadMany(items: List<Item>, maxHeight: Int = 0) {
        val now = backend.nowMs()
        mutate { l -> val have = l.items.map { it.pageUrl }.toSet()
            val fresh = items.filter { it.pageUrl !in have }.map { it.copy(updatedMs = now, addedMs = now) }
            // episódios ficam dentro da série (epOf) e não aparecem soltos; se a série ainda não está na biblioteca, ela entra (é nela que o episódio baixado fica)
            val parents = fresh.filter { it.epOf.isNotEmpty() && it.epOf !in have }.distinctBy { it.epOf }
                .map { Item(it.epOf, it.sourceUrl, it.title.substringBefore(" · "), it.thumb, it.kind, it.adult, categories = it.categories, updatedMs = now, addedMs = now) }
            l.copy(items = l.items + parents + fresh) }
        val todo = items.filter { it.localPath == null && it.pageUrl !in downloading }
        if (todo.isEmpty()) return
        if (downloading.isEmpty()) dlFails = 0
        DownloadCenter.startMany(backend, todo, maxHeight, { p, eps -> expandSeries(p, eps, maxHeight) }) { i, m -> dlWarn(i, m) }
    }
    /** Arrastou as categorias: [names] = a nova ordem das que aparecem na tela (as outras ficam onde estavam). */
    fun reorderCategories(names: List<String>) = mutate { l ->
        val set = names.toSet()
        val slots = l.categories.indices.filter { l.categories[it].name in set }
        val byName = l.categories.associateBy { it.name }
        if (slots.size != names.size || names.any { it !in byName }) l
        else { val out = l.categories.toMutableList(); names.forEachIndexed { i, n -> out[slots[i]] = byName.getValue(n) }; l.copy(categories = out) } }
    /** Apaga só a mídia baixada; o link continua na biblioteca. */
    fun deleteDownload(item: Item) {
        item.localPath?.let { backend.deleteLocal(it) }
        mutate(sync = false) { l -> l.copy(items = l.items.map { if (it.pageUrl == item.pageUrl) it.copy(localPath = null) else it }) }
    }
    fun removeItem(item: Item) = removeItems(listOf(item))
    fun setCategories(item: Item, cats: List<String>) = mutate { l ->
        l.copy(items = l.items.map { if (it.pageUrl == item.pageUrl) it.copy(categories = cats.distinct(), updatedMs = backend.nowMs()) else it }) }
    fun setLibraryDl(v: String) = mutate(sync = false) { it.copy(settings = it.settings.copy(libraryDl = v)) }
    fun toggleSourceFavorite(s: Source) = mutate { l ->
        l.copy(sources = l.sources.map { if (it.baseUrl == s.baseUrl) it.copy(favorite = !it.favorite) else it }) }
    fun toggleItemAdult(item: Item) = mutate { l ->
        l.copy(items = l.items.map { if (it.pageUrl == item.pageUrl) it.copy(adult = !it.adult, updatedMs = backend.nowMs()) else it }) }
    fun addCategory(name: String, nsfw: Boolean, kind: Kind? = null) {
        val n = name.trim(); if (n.isEmpty()) return
        mutate { l -> if (l.categories.any { it.name == n }) l else l.copy(categories = l.categories + Category(n, nsfw, kind)) }
    }
    fun setCategoryKind(name: String, kind: Kind?) = mutate { l -> l.copy(categories = l.categories.map { if (it.name == name) it.copy(kind = kind) else it }) }
    /** Passa todos os itens da categoria [from] para [to] (e, se pedido, apaga [from]). */
    fun moveCategoryItems(from: String, to: String, deleteFrom: Boolean) {
        if (from == to) return
        val now = backend.nowMs()
        mutate { l -> l.copy(
            items = l.items.map { if (from in it.categories) it.copy(categories = (it.categories - from + to).distinct(), updatedMs = now) else it },
            categories = if (deleteFrom) l.categories.filter { it.name != from } else l.categories,
            pendingDeletes = if (deleteFrom) l.pendingDeletes + "categories|$from" else l.pendingDeletes) }
    }
    /** Define exatamente quais itens (do tipo da categoria) estão em [name]: marca os de [members] e desmarca os outros. */
    fun setCategoryMembers(name: String, kind: Kind, members: Set<String>) {
        val now = backend.nowMs()
        mutate { l -> l.copy(items = l.items.map { i ->
            if (i.kind != kind) i
            else { val has = name in i.categories; val want = i.pageUrl in members
                if (has == want) i else i.copy(categories = if (want) (i.categories + name).distinct() else i.categories - name, updatedMs = now) } }) }
    }
    /** Várias obras de uma vez: tira [remove] e põe [add] nas categorias de cada uma (as outras categorias ficam como estavam). */
    fun setCategoriesBulk(urls: Set<String>, remove: Set<String>, add: List<String>) {
        val now = backend.nowMs()
        mutate { l -> l.copy(items = l.items.map { i -> if (i.pageUrl !in urls) i else i.copy(categories = (i.categories.filter { it !in remove } + add).distinct(), updatedMs = now) }) }
    }
    fun removeItems(chosen: List<Item>) {
        // remover uma série leva junto os episódios baixados que ficam dentro dela
        val parents = chosen.map { it.pageUrl }.toHashSet()
        val items = chosen + lib.items.filter { it.epOf in parents && it.pageUrl !in parents }
        val urls = items.map { it.pageUrl }.toHashSet()
        items.forEach { if (DownloadCenter.has(it.pageUrl)) DownloadCenter.cancel(backend, it) }
        scope.launch {
            kotlinx.coroutines.withContext(Dispatchers.IO) { items.forEach { i -> i.localPath?.let { backend.deleteLocal(it) } } }
            backend.mutate { l -> l.copy(items = l.items.filter { it.pageUrl !in urls }, pendingDeletes = l.pendingDeletes + urls.map { "items|$it" }) }
            dirty = true; scheduleSync()
        }
    }
    fun setDoneMany(urls: Set<String>, done: Boolean) = mutate { l ->
        val now = backend.nowMs(); val byUrl = l.progress.associateBy { it.pageUrl }
        val upd = urls.map { u -> val old = byUrl[u] ?: Progress(u); old.copy(done = done, updatedMs = now, positionMs = if (done) old.positionMs else 0L, pageIndex = if (done) old.pageIndex else 0) }
        l.copy(progress = l.progress.filter { it.pageUrl !in urls } + upd) }
    fun deleteCategory(name: String) = mutate { l -> l.copy(
        categories = l.categories.filter { it.name != name },
        items = l.items.map { if (name in it.categories) it.copy(categories = it.categories - name, updatedMs = backend.nowMs()) else it },
        pendingDeletes = l.pendingDeletes + "categories|$name") }

    fun setShowAdult(b: Boolean) = mutate(sync = false) { Net.adultOk = b; it.copy(settings = it.settings.copy(showAdult = b)) }
    fun setAdultOnStart(m: String) = mutate(sync = false) { it.copy(settings = it.settings.copy(adultOnStart = m)) }
    fun setAutoDetect(b: Boolean) = mutate(sync = false) { it.copy(settings = it.settings.copy(autoDetect = b)) }
    /** Marca o item como conteúdo adulto (vai para a categoria NSFW e some quando o +18 está oculto). */
    fun flagAdult(url: String) = mutate { l ->
        if (l.items.none { it.pageUrl == url && !it.adult }) l
        else l.copy(items = l.items.map { if (it.pageUrl == url) it.copy(adult = true, updatedMs = backend.nowMs()) else it }) }
    fun setAdBlock(b: Boolean) { AdBlock.enabled = b; mutate(sync = false) { it.copy(settings = it.settings.copy(adBlock = b)) } }
    fun setGuardStrict(b: Boolean) = mutate(sync = false) { it.copy(settings = it.settings.copy(guardStrict = b)) }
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

    // ---- Central: novidades de cada fonte e recomendações por tags ----
    private var feedsBusy = false
    private val feedAt = HashMap<String, Long>()
    /** Lê a primeira página do link de cada fonte (novidades). Repete só depois de 20 minutos, a não ser com [force]. */
    fun loadFeeds(force: Boolean) {
        if (feedsBusy) return
        if (force) epFailed.clear()                                // ↻: tenta de novo achar a série dos episódios que falharam
        scope.launch {
            feedsBusy = true
            try {
                val pool = lib.sources.filter { lib.settings.showAdult || !it.adult }
                for (s in pool) {
                    val now = backend.nowMs()
                    if (!force && feeds.containsKey(s.baseUrl) && now - (feedAt[s.baseUrl] ?: 0L) < 20 * 60_000L) continue
                    try {
                        val p = backend.loadPage(s.baseUrl)
                        feeds[s.baseUrl] = backend.guard(p.hits.take(24), s.baseUrl)
                        feedAt[s.baseUrl] = now
                        resolveEpisodes(s, feeds[s.baseUrl].orEmpty())
                    } catch (e: Exception) { if (!feeds.containsKey(s.baseUrl)) feeds[s.baseUrl] = emptyList() }
                }
            } finally { feedsBusy = false }
        }
    }

    private var recsBusy = false
    private val recCache = HashMap<String, Pair<Long, RecGroup?>>()
    private fun tagKey(s: String) = Rel.norm(s).replace(Regex("[^a-z0-9]+"), "")
    /**
     * Recomendação por tags, SEMPRE dentro da mesma fonte do que você viu. Até 5 itens vistos numa fonte: usa as tags do último.
     * Com mais de 5: acha as tags em comum entre eles e ignora as que você viu pouco.
     */
    fun loadRecs(force: Boolean = false) {
        if (recsBusy) return
        scope.launch {
            recsBusy = true
            try {
                val l = lib
                val out = mutableListOf<RecGroup>()
                for (s in l.sources.filter { l.settings.showAdult || !it.adult }) {
                    val picks0 = (l.seen.filter { it.sourceUrl == s.baseUrl && it.tags.isNotEmpty() }.map { Pick(it.pageUrl, it.title, it.tags, it.atMs, it.kind) } +
                        l.items.filter { it.sourceUrl == s.baseUrl && it.tags.isNotEmpty() && lastSeen(l, it) > 0 }.map { Pick(it.pageUrl, it.title, it.tags, lastSeen(l, it), it.kind) })
                        .groupBy { it.url }.map { e -> e.value.maxByOrNull { p -> p.at }!! }.sortedByDescending { it.at }
                    if (picks0.isEmpty()) continue
                    // o tipo da recomendação é o do que você viu por último nesta fonte (anime recomenda anime): evita vídeo aparecer como mangá
                    val recKind = picks0.first().kind.noImage()
                    val picks = picks0.filter { it.kind.noImage() == recKind }
                    var chosen: List<Tag> = picks.first().tags.take(4)
                    var reason = "Porque você viu «" + picks.first().title + "»"
                    if (picks.size > 5) {
                        val counts = LinkedHashMap<String, Int>(); val names = HashMap<String, Tag>()
                        for (p in picks) for (t in p.tags.distinctBy { tagKey(it.name) }) {
                            val k = tagKey(t.name); counts[k] = (counts[k] ?: 0) + 1
                            if (t.url.isNotBlank() || k !in names) names[k] = t
                        }
                        val min = maxOf(2, (picks.size * 0.3).toInt())   // tag vista pouco não conta
                        val top = counts.entries.filter { it.value >= min }.sortedByDescending { it.value }.take(3)
                        if (top.isNotEmpty()) {
                            chosen = top.mapNotNull { names[it.key] }
                            reason = "Tags em comum no que você viu: " + chosen.joinToString(" · ") { it.name }
                        }
                    }
                    val sig = s.baseUrl + "|" + chosen.joinToString(",") { tagKey(it.name) } + "|" + picks.first().url
                    val cached = recCache[sig]
                    if (!force && cached != null && backend.nowMs() - cached.first < 30 * 60_000L) { cached.second?.let { out += it }; recs = out.toList(); continue }
                    val urls = chosen.mapNotNull { t -> (t.url.ifBlank { s.cats.firstOrNull { c -> tagKey(c.name) == tagKey(t.name) }?.url ?: "" }).takeIf { it.isNotBlank() } }.take(3)
                    if (urls.isEmpty()) { recCache[sig] = backend.nowMs() to null; continue }
                    val score = LinkedHashMap<String, Int>(); val byUrl = HashMap<String, Hit>()
                    for (u in urls) try {
                        for (h in backend.browse(u).hits) { byUrl.putIfAbsent(h.pageUrl, h); score[h.pageUrl] = (score[h.pageUrl] ?: 0) + 1 }
                    } catch (e: Exception) { }
                    val have = l.items.map { it.pageUrl }.toSet() + picks.map { it.url }
                    val ranked = score.entries.sortedByDescending { it.value }.mapNotNull { byUrl[it.key] }.filter { it.pageUrl !in have }.take(24)
                    val shown = if (ranked.isEmpty()) ranked else backend.guard(ranked, s.baseUrl).filter { l.settings.showAdult || !it.adult }
                    resolveEpisodes(s, shown)
                    val grp = if (shown.isEmpty()) null else RecGroup(s, reason, shown.map { it.copy(kind = recKind) })
                    recCache[sig] = backend.nowMs() to grp
                    if (grp != null) { out += grp; recs = out.toList() }
                }
                recs = out.toList()
            } finally { recsBusy = false }
        }
    }

    /** Guarda o item que você abriu (com as tags do site) para as recomendações; se ele está na biblioteca, guarda também a descrição e as tags nele. */
    fun noteSeen(i: Item, d: PageDetails) {
        if (d.tags.isEmpty() && d.desc.isBlank()) return
        val inLib = lib.items.any { it.pageUrl == i.pageUrl }
        mutate(sync = inLib) { l ->
            val now = backend.nowMs()
            val seen = if (d.tags.isEmpty()) l.seen else (listOf(Seen(i.pageUrl, i.sourceUrl, i.title, i.thumb, i.kind, d.tags, now)) + l.seen.filter { it.pageUrl != i.pageUrl }).take(80)
            val items = l.items.map { x ->
                if (x.pageUrl != i.pageUrl || (x.tags == d.tags && x.desc == d.desc)) x
                else x.copy(tags = if (d.tags.isNotEmpty()) d.tags else x.tags, desc = if (d.desc.isNotBlank()) d.desc else x.desc, updatedMs = now)
            }
            l.copy(seen = seen, items = items)
        }
    }

    /** Coração: favorita (se o item ainda não está na biblioteca, entra nela já favoritado). */
    fun toggleFav(item: Item) = mutate { l ->
        val now = backend.nowMs()
        if (l.items.any { it.pageUrl == item.pageUrl }) l.copy(items = l.items.map { if (it.pageUrl == item.pageUrl) it.copy(fav = !it.fav, updatedMs = now) else it })
        else l.copy(items = l.items + item.copy(fav = true, updatedMs = now, addedMs = now))
    }
    /** Adiciona à biblioteca um item aberto (sem a checagem de repetidos, que é feita ao adicionar pela busca). */
    fun addItem(item: Item, cats: List<String>) {
        val now = backend.nowMs()
        var added = false
        scope.launch {
            backend.mutate { l -> if (l.items.any { Links.key(it.pageUrl) == Links.key(item.pageUrl) }) l else { added = true; l.copy(items = l.items + item.copy(categories = cats, updatedMs = now, addedMs = now)) } }
            if (added) { dirty = true; scheduleSync(); toast = "Adicionado à biblioteca ✓"; checkNew(listOf(item)) }
        }
    }
    /** Aparência: TOMATO (nova) ou ORIGINAL. Vai para a nuvem junto com a conta. */
    fun setTheme(v: String) = mutate { l -> l.copy(settings = l.settings.copy(theme = v, themeMs = backend.nowMs())) }
    /** Qualidade das páginas dos quadrinhos: OFF, AUTO ou STRONG. Fica só neste aparelho. */
    fun setPageEnhance(v: String) = mutate { l -> l.copy(settings = l.settings.copy(pageEnhance = v)) }

    // ---- importar o backup do Aniyomi ----
    var aniEntries by mutableStateOf<List<AniEntry>>(emptyList())   // obras lidas do backup (ficam aqui para "Importar de novo" depois de cadastrar fontes)
    var aniReport by mutableStateOf<AniReport?>(null)
    var aniInfo by mutableStateOf("")   // resumo do que o app achou dentro do arquivo
    var aniMsg by mutableStateOf("")
    fun loadAniyomi(bytes: ByteArray) {
        scope.launch {
            aniMsg = "Lendo o backup…"; aniReport = null; aniInfo = ""
            val full = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { try { Aniyomi.parseFull(bytes) } catch (e: Throwable) { null } }
            if (full == null) { aniMsg = "Não consegui ler esse arquivo. Use o backup do Aniyomi (.tachibk ou .proto.gz), feito em Mais → Backup e restauração."; return@launch }
            aniInfo = full.info
            if (full.entries.isEmpty()) { aniMsg = "O backup não tem nenhuma obra na biblioteca."; return@launch }
            val parsed = full.entries
            aniEntries = parsed; aniMsg = ""
            applyAniyomi()
        }
    }
    private fun aniPendingUrl(e: AniEntry): String =
        if (e.url.startsWith("http")) e.url else "aniyomi://" + Aniyomi.key(e.sourceName) + "/" + e.url.trimStart('/')
    /**
     * Adiciona à biblioteca TODAS as obras do backup. As que têm fonte aqui entram normais; as que não têm entram como "pendentes"
     * (aparecem com capa e nome, mas só abrem depois que a fonte for cadastrada). Ao cadastrar a fonte, elas são ligadas sozinhas.
     * Pode ser repetido sem duplicar.
     */
    fun applyAniyomi() {
        scope.launch {
            val entries = aniEntries; if (entries.isEmpty()) return@launch
            val now = backend.nowMs()
            var added = 0; var already = 0; var relinked = 0; val missing = ArrayList<AniEntry>()
            backend.mutate { l ->
                added = 0; already = 0; relinked = 0; missing.clear()
                val byKey = HashMap<String, Int>()
                l.items.forEachIndexed { idx, it -> byKey[Aniyomi.urlKey(it.pageUrl)] = idx }
                val items = l.items.toMutableList(); val fresh = ArrayList<Item>(); val newCats = LinkedHashSet<String>()
                val gone = HashSet<Int>()
                for (e in entries) {
                    if (e.url.isBlank()) { missing += e; continue }
                    val s = Aniyomi.findSource(l.sources, e.sourceName)
                    val pend = aniPendingUrl(e); val pendKey = Aniyomi.urlKey(pend)
                    if (s == null) {
                        missing += e
                        if (byKey.containsKey(pendKey)) { already++; continue }
                        val adult = l.settings.autoDetect && Nsfw.detect(pend, e.title)
                        fresh += Item(pend, "aniyomi:" + e.sourceName, e.title, e.thumb, e.kind, adult, updatedMs = now, addedMs = now, categories = e.categories, author = e.author)
                        byKey[pendKey] = -1; newCats.addAll(e.categories); added++
                        continue
                    }
                    val pageUrl = Aniyomi.pageUrl(s, e.url); val realKey = Aniyomi.urlKey(pageUrl)
                    val pi = byKey[pendKey]
                    if (pi != null && pi >= 0 && pendKey != realKey) {      // estava pendente: liga à fonte recém-cadastrada
                        if (byKey.containsKey(realKey)) gone += pi
                        else { items[pi] = items[pi].copy(pageUrl = pageUrl, sourceUrl = s.baseUrl, updatedMs = now); byKey[realKey] = pi }
                        relinked++; continue
                    }
                    if (byKey.containsKey(realKey)) { already++; continue }
                    val adult = s.adult || (l.settings.autoDetect && Nsfw.detect(pageUrl, e.title))
                    fresh += Item(pageUrl, s.baseUrl, e.title, e.thumb, e.kind, adult, updatedMs = now, addedMs = now, categories = e.categories, author = e.author)
                    byKey[realKey] = -1; newCats.addAll(e.categories); added++
                }
                val kept = if (gone.isEmpty()) items else items.filterIndexed { i, _ -> i !in gone }
                // categorias novas já nascem com o tipo das obras que vieram nelas
                val catKind = HashMap<String, Kind?>()
                for (i in fresh) for (c in i.categories) { val k = catKind[c]; catKind[c] = if (catKind.containsKey(c) && k != i.kind) null else i.kind }
                val addCats = newCats.filter { n -> l.categories.none { it.name == n } }.map { Category(it, false, catKind[it]) }
                l.copy(items = kept + fresh, categories = l.categories + addCats)
            }
            aniReport = AniReport(added, already, missing.toList())
            if (added > 0 || relinked > 0) { dirty = true; scheduleSync(); toast = (if (added > 0) "$added obra(s) importada(s)" else "") + (if (added > 0 && relinked > 0) " · " else "") + (if (relinked > 0) "$relinked ligada(s) à fonte" else "") + " ✓" }
        }
    }

    /** Pesquisa só por TAG: acha, em cada fonte, a tag com esse nome (as do menu do site e as que o app já viu nos itens) e lista o que tem nela. */
    fun searchTag(q: String, only: Set<String>, kind: Kind? = null, keep: String? = null) {
        if (Safety.term(q, lib.settings.showAdult)) { toast = Safety.MESSAGE; return }
        startSearch {
            busy = true; results = emptyList(); cursors.clear(); curQuery = null; pagesLoaded = 0; strictMode = false; catMatches = emptyList(); searchInfo = ""; resetRows(keep)
            resultsLabel = "🏷 Tag \"$q\""
            val pool = lib.sources.filter { (lib.settings.showAdult || !it.adult) && (kind == null || it.has(kind)) && (only.isEmpty() || it.baseUrl in only) }
            searchedSources = pool
            val nq = tagKey(q)
            val out = mutableListOf<Pair<Source, Hit>>(); val info = mutableListOf<String>()
            for (s in pool) {
                if (!verify(s)) { doneSources = doneSources + s.baseUrl; continue }
                var cats = s.cats
                if (cats.isEmpty()) {
                    cats = try { backend.discoverCategories(s.baseUrl) } catch (e: Exception) { emptyList() }
                    if (cats.isNotEmpty()) backend.mutate { l -> l.copy(sources = l.sources.map { if (it.baseUrl == s.baseUrl) it.copy(cats = cats) else it }) }
                }
                val known = (lib.items.filter { it.sourceUrl == s.baseUrl }.flatMap { it.tags } + lib.seen.filter { it.sourceUrl == s.baseUrl }.flatMap { it.tags })
                    .filter { it.url.isNotBlank() }.map { SiteCat(it.name, it.url) }
                val all = (cats + known).distinctBy { it.url }
                val m = all.filter { tagKey(it.name) == nq }.ifEmpty { all.filter { nq.isNotEmpty() && tagKey(it.name).contains(nq) } }.take(2)
                if (m.isEmpty()) { info += "${s.name}: sem essa tag"; doneSources = doneSources + s.baseUrl; continue }
                searchInfo = "Pesquisando a tag em ${s.name}…"
                for (c in m) try {
                    val p = backend.browse(c.url)
                    val g = vetted(backend.guard(p.hits, s.baseUrl), s.baseUrl, true)
                    val seenUrls = out.filter { it.first.baseUrl == s.baseUrl }.map { it.second.pageUrl }.toSet()
                    out += g.filter { it.pageUrl !in seenUrls }.map { s to it }
                    p.next?.let { if (!cursors.containsKey(s.baseUrl)) cursors[s.baseUrl] = it }
                    info += "${s.name}: ${g.size} (${c.name})"
                    doneSources = doneSources + s.baseUrl
                } catch (e: kotlinx.coroutines.CancellationException) { throw e
                } catch (e: Exception) { info += "${s.name}: erro" }
                results = out.toList()
            }
            searchInfo = "Tag em " + info.joinToString(" · ")
            results = out.toList()
            busy = false
        }
    }

    init {
        scope.launch { var n = 0; while (true) { delay(30_000); n++; if (backend.loggedIn() && (dirty || n % 4 == 0 || ErrorLog.pending() || PageMap.pending())) doSync() } }
    }
}

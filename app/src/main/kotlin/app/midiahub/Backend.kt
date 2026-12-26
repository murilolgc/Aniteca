package app.midiahub
import kotlinx.coroutines.flow.StateFlow

object Config {
    const val SUPABASE_URL = "https://wyztmxuhccjoekdijezy.supabase.co"
    const val ANON_KEY = "sb_publishable_OXHY6A5UYrpEU_47Ibq_qQ_AePwHrHD"   // chave publishable: pode ficar no app
    const val GITHUB_REPO = "murilolgc/Aniteca"                               // TROQUE: "seu-usuario-github/nome-do-repositorio" (de onde saem as atualizações)
    /** Versão instalada: lida do próprio APK ao abrir o app (MidiaApp), então nunca fica desatualizada. */
    @Volatile var APP_VERSION = "0"
    const val ADMIN_EMAIL = "murilolgc@gmail.com"                          // conta admin (recebe as ideias dos usuários)
}

/** Versão nova encontrada nas Releases do GitHub. */
class UpdateInfo(val version: String, val notes: String, val apkUrl: String, val sizeBytes: Long)

/** true se a versão [a] é mais nova que [b] (compara número por número: 0.10.0 > 0.9.1). */
fun isNewer(a: String, b: String): Boolean {
    fun parts(v: String) = v.trim().removePrefix("v").split('.', '-').map { it.takeWhile { c -> c.isDigit() }.toIntOrNull() ?: 0 }
    val x = parts(a); val y = parts(b)
    for (i in 0 until maxOf(x.size, y.size)) { val p = x.getOrElse(i) { 0 }; val q = y.getOrElse(i) { 0 }; if (p != q) return p > q }
    return false
}

/** Resultado de uma sincronização: [ok] só é true quando nada falhou (nem avisos). */
class SyncResult(val msg: String, val ok: Boolean)

/** Tudo que depende de rede/arquivos fica atrás desta interface (implementada em JvmBackend). */
interface Backend {
    val lib: StateFlow<Library>
    suspend fun mutate(f: (Library) -> Library)
    fun nowMs(): Long
    suspend fun check(url: String): Health
    suspend fun discoverSearch(base: String): String?
    suspend fun pageLooksAdult(url: String): Boolean
    suspend fun search(s: Source, q: String): SearchOut
    suspend fun browse(url: String): PageResult
    suspend fun loadPage(url: String): PageResult
    suspend fun discoverCategories(base: String): List<SiteCat>
    suspend fun resolveVideo(pageUrl: String): String?
    suspend fun resolveVideos(pageUrl: String): List<String>
    /** Capítulos chamados "Issue N"/"Edição N" na página da obra (3 ou mais), senão vazio: evita tratar as capas dos issues como páginas do mangá. */
    suspend fun issueChapters(pageUrl: String): List<Episode>
    /** Qualidades (p) que a página do vídeo oferece, da maior para a menor; vazio = uma só (ou não deu para saber): aí o download não pergunta qualidade. */
    suspend fun videoQualities(pageUrl: String): List<Int>
    suspend fun resolveImages(pageUrl: String): List<String>
    suspend fun episodes(pageUrl: String): List<Episode>
    /** Capítulos de um mangá: segue "Ver tudo", clica em "Ver mais" no navegador interno e aceita capítulos com nome livre. */
    suspend fun chapters(pageUrl: String): List<Episode>
    /** Páginas de um capítulo, completas: se a página tem "Ver mais"/"Carregar mais", abre isso e junta tudo. */
    suspend fun fullPages(pageUrl: String): List<String>
    suspend fun itemLooksAdult(url: String): Boolean
    /** Mini IA +18: marca os resultados que parecem conteúdo adulto (texto e miniatura). */
    suspend fun guard(hits: List<Hit>, referer: String): List<Hit>
    suspend fun guardImage(url: String, referer: String): Boolean
    suspend fun analyze(base: String): Analysis
    suspend fun collectPaged(pageUrl: String): List<String>
    suspend fun renderedHtml(url: String): String?
    fun cookieHeader(url: String): String
    suspend fun resolvePages(pageUrl: String): List<String>
    /** Procura uma capa para um item sem imagem (capa da página, imagem do mangá ou quadro do vídeo). */
    suspend fun findCover(item: Item): CoverFound
    suspend fun thumbLoads(url: String, referer: String): Boolean
    /** [maxHeight]: 0 = qualidade original; senão a maior versão que não passe dessa altura (p). */
    suspend fun download(item: Item, maxHeight: Int, onProgress: (Float) -> Unit): String
    /**
     * Primeira etapa do download, igual ao que o player faz para assistir: abre a página, acha o vídeo (iframes, navegador invisível clicando no player)
     * ou as páginas do capítulo, e estima o tamanho. Se a página for uma série (lista de episódios/capítulos), lança [NeedsExpand].
     */
    suspend fun prepareDownload(item: Item, maxHeight: Int): DlPlan
    /** Segunda etapa: baixa de fato o que a primeira etapa achou. */
    suspend fun runDownload(item: Item, plan: DlPlan, onProgress: (Float) -> Unit): String
    /** Mini IA de capa: impressão digital da imagem (null se não abrir). */
    suspend fun thumbHash(url: String, referer: String): Long?
    /** Só deixa passar resultados cuja miniatura realmente abre (tenta as alternativas). */
    suspend fun verifyThumbs(hits: List<Hit>, referer: String): List<Hit>
    /** Quantos episódios/capítulos/páginas a página do item tem hoje (0 = não deu para medir). */
    suspend fun countContent(item: Item): Int
    /** Descrição, tags (com o link de cada tag no site) e autor lidos da página do item. */
    suspend fun details(pageUrl: String): PageDetails
    /** Apaga o que sobrou de um download cancelado ou parcial (arquivo e pasta), sem mexer na biblioteca. */
    suspend fun discardDownload(item: Item)
    fun deleteLocal(path: String)
    fun localExists(path: String): Boolean
    fun localPages(path: String): List<Any>
    fun firstLocalImage(path: String): Any?      // primeira IMAGEM de verdade do download (null se for um vídeo ou não houver imagem)
    fun appDir(): java.io.File? = null                       // pasta de dados do app (guarda o arquivo das notas)
    fun secretGet(k: String): String? = null                 // cofre criptografado: chaves e logins do MyAnimeList/OMDb
    fun secretPut(k: String, v: String?) { }
    fun videoFrame(path: String): Any? = null    // quadro do vídeo baixado, guardado como imagem (para itens sem capa)
    fun setCookie(baseUrl: String, cookie: String)
    fun hasCookie(baseUrl: String): Boolean
    fun hasCreds(baseUrl: String): Boolean
    suspend fun login(s: Source, user: String, pass: String): String
    suspend fun relogin(s: Source): String
    fun logout(baseUrl: String)
    suspend fun recommended(s: Source): PageResult
    fun loggedIn(): Boolean
    fun email(): String?
    suspend fun cloudAuth(email: String, pass: String, signUp: Boolean): String?
    fun cloudLogout()
    fun nick(): String?
    /** Apelido: null se deu certo, ou a mensagem de erro (ex.: já em uso). */
    suspend fun cloudSetNick(nick: String): String?
    /** Busca o apelido salvo na conta (e guarda no aparelho). */
    suspend fun cloudLoadNick(): String?
    suspend fun cloudChangePassword(newPass: String): String?
    /** "Esqueci a senha": este aparelho já entrou nessa conta (então a digital libera a troca sem e-mail)? */
    fun cloudHasRecoveryKey(email: String): Boolean
    suspend fun cloudRecoverWithKey(email: String, newPass: String): String?
    suspend fun cloudRecoverSend(email: String): String?
    /** Chama uma função de amizades no banco da nuvem. */
    suspend fun cloudRpc(name: String, args: String): Pair<Int, String>
    suspend fun cloudSetAvatar(emoji: String, color: Long)
    suspend fun cloudSendErrors(items: List<ErrorLog.Entry>): Boolean
    /** Anota na nuvem um item que não abriu, com o título e o formato da página. */
    suspend fun reportMissing(kind: String, source: String, url: String, title: String)
    suspend fun cloudSendPages(items: List<PageMap.Entry>): Boolean
    suspend fun cloudUploadAvatar(jpeg: ByteArray): String?
    suspend fun cloudDeleteAvatar()
    suspend fun cloudFetchAvatar(uid: String, etag: String?): AvatarFetch?
    fun cloudMyId(): String?
    suspend fun cloudRecoverFromLink(access: String, refresh: String?, newPass: String): String?
    suspend fun cloudSendIdea(text: String): String?
    suspend fun cloudIdeas(): Pair<List<Idea>, String?>
    suspend fun cloudDeleteIdea(id: String): String?
    suspend fun cloudTest(): String
    /** Sair da conta: apaga do aparelho fontes, biblioteca, downloads e logins de sites (ficam salvos na nuvem). */
    suspend fun wipeLocal()
    fun biometricEnabled(): Boolean
    fun setBiometric(b: Boolean)
    fun guest(): Boolean
    fun setGuest(b: Boolean)
    suspend fun cloudSync(): SyncResult
    /** Consulta a última Release no GitHub: devolve a versão nova (com o APK) ou null se não há nenhuma / sem internet. */
    /** Descobre a série/anime de origem de um episódio achado na Central (null = não achou). Guarda o resultado para não repetir. */
    suspend fun seriesOf(s: Source, h: Hit): SeriesRef?
    /** Se o link é uma página de categoria/personagem/tag, devolve os itens dela (e a próxima página); senão null. */
    suspend fun taxonomyPage(url: String): PageResult?
    suspend fun checkUpdate(): UpdateInfo?
    /** Baixa o APK da versão nova e devolve o caminho do arquivo (lança exceção se falhar). */
    suspend fun downloadUpdate(info: UpdateInfo, onProgress: (Float) -> Unit): String
    /** Chamado quando o usuário sai do app: no modo "Ocultar", esconde o conteúdo adulto de novo. */
    suspend fun onLeave()
}


/** O que a preparação de um download achou: tamanho estimado em bytes (0 = desconhecido) e os dados internos para baixar. */
class DlPlan(val weight: Long, val payload: Any?)
/** A página é uma série (lista de episódios/capítulos): o download vira um download de cada um. */
class NeedsExpand(val episodes: List<Episode>) : RuntimeException("série com ${episodes.size} itens")

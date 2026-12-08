package app.midiahub
import kotlinx.coroutines.flow.StateFlow

object Config {
    const val SUPABASE_URL = "https://wyztmxuhccjoekdijezy.supabase.co"
    const val ANON_KEY = "sb_publishable_OXHY6A5UYrpEU_47Ibq_qQ_AePwHrHD"   // chave publishable: pode ficar no app
    const val GITHUB_REPO = "SEU-USUARIO/MidiaHub"                           // troque pelo seu repositório
    const val APP_VERSION = "0.5.0"
}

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
    suspend fun resolveImages(pageUrl: String): List<String>
    suspend fun episodes(pageUrl: String): List<Episode>
    suspend fun itemLooksAdult(url: String): Boolean
    suspend fun analyze(base: String): Analysis
    suspend fun collectPaged(pageUrl: String): List<String>
    suspend fun renderedHtml(url: String): String?
    fun cookieHeader(url: String): String
    suspend fun resolvePages(pageUrl: String): List<String>
    suspend fun download(item: Item): String
    fun deleteLocal(path: String)
    fun localExists(path: String): Boolean
    fun localPages(path: String): List<Any>
    fun firstLocalImage(path: String): Any?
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
    suspend fun cloudSync(): String
    suspend fun checkUpdate(): String?
    /** Chamado quando o usuário sai do app: no modo "Ocultar", esconde o conteúdo adulto de novo. */
    suspend fun onLeave()
}


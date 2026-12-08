package app.midiahub
import kotlinx.serialization.Serializable

enum class Kind { VIDEO, COMIC, IMAGE }

@Serializable data class SiteCat(val name: String, val url: String)

/** Fonte = site que você cola. A chave é o baseUrl. O cookie de login fica à parte, no cofre do aparelho. */
@Serializable data class Source(val baseUrl: String, val name: String, val searchTemplate: String? = null,
    val kind: Kind = Kind.VIDEO, val adult: Boolean = false, val status: String = "UNKNOWN", val note: String = "", val cats: List<SiteCat> = emptyList(), val browserSearch: Boolean = false)
/** O link web (pageUrl) é separado do arquivo baixado (localPath). Apagar download só zera localPath. */
@Serializable data class Item(val pageUrl: String, val sourceUrl: String, val title: String, val thumb: String? = null,
    val kind: Kind, val adult: Boolean = false, val category: String? = null, val localPath: String? = null, val updatedMs: Long = 0, val addedMs: Long = 0)
@Serializable data class Category(val name: String, val nsfw: Boolean = false)
/** Onde você parou: minuto (vídeo) ou página (quadrinho), duração/total, se terminou, e a série/episódio a que pertence. */
@Serializable data class Progress(val pageUrl: String, val positionMs: Long = 0, val pageIndex: Int = 0, val updatedMs: Long = 0,
    val durationMs: Long = 0, val total: Int = 0, val done: Boolean = false, val parent: String = "", val label: String = "")
@Serializable data class Settings(val showAdult: Boolean = false, val autoDetect: Boolean = true, val gridView: Boolean = true, val adultOnStart: String = "HIDE", val filterByName: Boolean = true, val libraryGrid: Boolean = true, val librarySort: String = "LAST_SEEN")
@Serializable data class Library(
    val sources: List<Source> = emptyList(), val items: List<Item> = emptyList(),
    val categories: List<Category> = emptyList(), val progress: List<Progress> = emptyList(),
    val settings: Settings = Settings(), val pendingDeletes: List<String> = emptyList())

sealed interface Health {
    object Ok : Health
    data class Dead(val why: String) : Health
    data class Moved(val to: String) : Health
}
/** Resultado da busca. [adult]: o próprio resultado parece conteúdo +18. [kind]: vídeo/quadrinho/imagem, detectado pelo resultado. */
data class Hit(val title: String, val pageUrl: String, val thumb: String?, val adult: Boolean = false, val kind: Kind? = null)
/** Endereço de vídeo achado pelo "modo compatível", com o Referer e o cookie com que a página o pediu. */
data class Sniffed(val url: String, val referer: String, val cookie: String)
/** Episódio/capítulo achado dentro da página de uma série. */
data class Episode(val title: String, val url: String, val number: Double?)
/** Resultado da análise dos primeiros resultados de um site: tipo provável e se parece adulto. */
data class Analysis(val kind: Kind?, val adult: Boolean)

/** Uma página de resultados e o endereço da próxima página (se o site tiver). */
data class PageResult(val hits: List<Hit>, val next: String?)
/** Resultado de uma busca: a página e o modelo de busca que funcionou (para o app lembrar). */
data class SearchOut(val page: PageResult, val template: String?)

fun Library.isAdult(i: Item) = i.adult || categories.any { it.name == i.category && it.nsfw }
fun Library.visible(i: Item) = settings.showAdult || !isAdult(i)
fun isDirectImage(u: String) = Regex(".*\\.(jpg|jpeg|png|gif|webp)(\\?.*)?$", RegexOption.IGNORE_CASE).matches(u)

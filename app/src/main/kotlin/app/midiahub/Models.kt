package app.midiahub
import kotlinx.serialization.Serializable

enum class Kind { VIDEO, COMIC, IMAGE }

@Serializable data class SiteCat(val name: String, val url: String)

/** Fonte = site que você cola. A chave é o baseUrl. O cookie de login fica à parte, no cofre do aparelho. */
@Serializable data class Source(val baseUrl: String, val name: String, val searchTemplate: String? = null,
    val kind: Kind = Kind.VIDEO, val adult: Boolean = false, val status: String = "UNKNOWN", val note: String = "", val cats: List<SiteCat> = emptyList(), val browserSearch: Boolean = false,
    val favorite: Boolean = false,   // favorita: já vem marcada na pesquisa
    val extraKinds: List<Kind> = emptyList())   // outros tipos que o mesmo link também tem (além de [kind]): um site pode ter anime E mangá
/** O link web (pageUrl) é separado do arquivo baixado (localPath). Apagar download só zera localPath. */
@Serializable data class Item(val pageUrl: String, val sourceUrl: String, val title: String, val thumb: String? = null,
    val kind: Kind, val adult: Boolean = false, val category: String? = null, val localPath: String? = null, val updatedMs: Long = 0, val addedMs: Long = 0,
    val categories: List<String> = emptyList(),   // [category] é o campo antigo (uma só); ao abrir vira [categories]
    val author: String = "",          // autor/artista (vem do resultado da busca ou da edição)
    val thumbHash: Long = 0,          // "impressão digital" da capa (mini IA de semelhança); 0 = ainda não calculada; fica só no aparelho
    val baseCount: Int = 0,           // episódios/capítulos/páginas conhecidos quando você adquiriu (ou abriu) o item; 0 = ainda não medido
    val liveCount: Int = 0,           // o que a última checagem encontrou; maior que baseCount = tem coisa nova
    val checkedMs: Long = 0,          // última vez que o app olhou se há novidade
    val desc: String = "",            // descrição que o site dá (guardada para ler offline)
    val tags: List<Tag> = emptyList(), // tags/gêneros do site (com o link da tag no próprio site)
    val fav: Boolean = false,         // favoritado (coração)
    val dlStatus: String = "",        // só no aparelho: "" | "RUN" (baixando) | "INT" (interrompido: toque para retomar)
    val dlHeight: Int = 0,            // qualidade escolhida no download (para retomar igual)
    val dlPct: Float = 0f,            // onde o download parou
    val epOf: String = "",            // episódio/capítulo baixado que fica DENTRO de uma série (link da série): não aparece como item solto na biblioteca
    val dead: Boolean = false,        // sem capa e o link não responde mais: aparece a etiqueta "Obsoleto" (só no aparelho)
    val coverTry: Long = 0L)          // quando o app tentou achar a capa pela última vez (não insiste a toda hora)
/** Tag/gênero de um site. [url] é a página da tag no próprio site (lista os itens com essa tag). */
@Serializable data class Tag(val name: String, val url: String = "")
/** Item aberto alguma vez (mesmo sem estar na biblioteca), com as tags do site. */
@Serializable data class Seen(val pageUrl: String, val sourceUrl: String, val title: String, val thumb: String? = null, val kind: Kind, val tags: List<Tag> = emptyList(), val atMs: Long = 0)
/** Ideia/pedido enviado por um usuário ao admin. */
@Serializable data class Idea(val id: String = "", val nick: String = "", val email: String? = null, val text: String = "", val created_at: String = "")
/** Descrição, tags e autor lidos da página de um item. */
data class PageDetails(val desc: String, val tags: List<Tag>, val author: String?)
fun Item.hasNew() = baseCount > 0 && liveCount > baseCount
@Serializable data class Category(val name: String, val nsfw: Boolean = false, val kind: Kind? = null)   // kind: null = vale para todos os tipos (categorias antigas)
/** Onde você parou: minuto (vídeo) ou página (quadrinho), duração/total, se terminou, e a série/episódio a que pertence. */
@Serializable data class Progress(val pageUrl: String, val positionMs: Long = 0, val pageIndex: Int = 0, val updatedMs: Long = 0,
    val durationMs: Long = 0, val total: Int = 0, val done: Boolean = false, val parent: String = "", val label: String = "")
@Serializable data class Settings(val scanVer: Int = 0, val showAdult: Boolean = false, val autoDetect: Boolean = true, val gridView: Boolean = true, val adultOnStart: String = "HIDE", val filterByName: Boolean = true, val libraryGrid: Boolean = true, val librarySort: String = "LAST_SEEN", val guardStrict: Boolean = false,
    val libraryDl: String = "ALL",
    val searchAuthor: Boolean = true,   // a busca também procura pelo autor
    val groupSimilar: Boolean = false,
    val theme: String = "TOMATO", val themeMs: Long = 0,
    val libraryType: Int = 0,
    val libraryCat: String = "all", val searchHistory: List<String> = emptyList(),   // biblioteca abre na última categoria; pesquisas recentes alimentam o completar (só no aparelho)
    val pageEnhance: String = "AUTO",   // qualidade das páginas dos quadrinhos: OFF, AUTO ou STRONG (só no aparelho)
    val avatarEmoji: String = "", val avatarColor: Long = 0, val avatarVer: Long = 0,
    val adBlock: Boolean = true)   // bloqueador de anúncios (ligado por padrão)   // ícone de perfil: emoji (vazio = inicial do nome), cor (0 = padrão) e foto (versão > 0 = tem foto); só no aparelho   // última aba da biblioteca: 0 vídeos, 1 quadrinhos, 2 imagens (volta nela ao reabrir)   // aparência: TOMATO (nova) ou ORIGINAL; salva na conta  // biblioteca: agrupar semelhantes/continuações (mini IA de nome e capa)   // filtro da biblioteca: ALL (todos), DL (só baixados), NOT (só não baixados)
@Serializable data class Library(
    val sources: List<Source> = emptyList(), val items: List<Item> = emptyList(),
    val categories: List<Category> = emptyList(), val progress: List<Progress> = emptyList(),
    val settings: Settings = Settings(), val pendingDeletes: List<String> = emptyList(),
    val seen: List<Seen> = emptyList())   // últimos itens abertos (com tags): alimenta as recomendações; só no aparelho

sealed interface Health {
    object Ok : Health
    data class Dead(val why: String) : Health
    data class Moved(val to: String) : Health
}
/** Resultado da busca. [adult]: o próprio resultado parece conteúdo +18. [kind]: vídeo/quadrinho/imagem, detectado pelo resultado. */
data class Hit(val title: String, val pageUrl: String, val thumb: String?, val adult: Boolean = false, val kind: Kind? = null,
    val author: String? = null, val alts: List<String> = emptyList())   // [alts]: outros endereços da miniatura, para tentar se o principal falhar
/** Endereço de vídeo achado pelo "modo compatível", com o Referer e o cookie com que a página o pediu. */
data class Sniffed(val url: String, val referer: String, val cookie: String)
/** Episódio/capítulo achado dentro da página de uma série. */
/** [season]: número da temporada quando a página divide a série em temporadas (0 = sem divisão). O número do episódio recomeça em cada temporada. */
data class Episode(val title: String, val url: String, val number: Double?, val season: Int = 0)

/** Nome do episódio para itens, downloads e botões: com mais de uma temporada, "T2 Episodio 1" não se confunde com o "Episodio 1" da temporada 1. */
fun epName(e: Episode): String = if (e.season > 0) "T${e.season} " + e.title else e.title

/** Linha da lista de episódios: o início de uma temporada (divisória) ou um episódio. */
sealed class EpRow { class Season(val n: Int, val count: Int) : EpRow(); class Ep(val e: Episode) : EpRow() }

/** Coloca uma divisória antes do primeiro episódio de cada temporada (na ordem em que a lista já está). Sem temporadas, devolve só os episódios. */
fun epRows(list: List<Episode>): List<EpRow> {
    if (list.none { it.season > 0 }) return list.map { EpRow.Ep(it) }
    val counts = list.groupingBy { it.season }.eachCount()
    val out = ArrayList<EpRow>(); var cur = -1
    for (e in list) { if (e.season != cur) { cur = e.season; out.add(EpRow.Season(cur, counts[cur] ?: 0)) }; out.add(EpRow.Ep(e)) }
    return out
}
/** Resultado da análise dos primeiros resultados de um site: tipo provável e se parece adulto. */
data class Analysis(val kind: Kind?, val adult: Boolean)

/** Uma página de resultados e o endereço da próxima página (se o site tiver). */
data class PageResult(val hits: List<Hit>, val next: String?)
/** Resultado de uma busca: a página e o modelo de busca que funcionou (para o app lembrar). */
data class SearchOut(val page: PageResult, val template: String?)

fun Library.isAdult(i: Item) = i.adult || categories.any { it.nsfw && it.name in i.categories }
/** Converte o campo antigo (uma categoria) para a lista de categorias. */
fun Library.migrated(): Library {
    val a = if (items.none { it.category != null }) this
        else copy(items = items.map { if (it.category == null) it else it.copy(category = null, categories = (it.categories + it.category).distinct()) })
    return a.adoptEpisodes()
}
/**
 * Versões antigas criavam um item solto por episódio baixado ("Série · Episódio", com a mesma capa e o mesmo site da série).
 * Aqui eles passam a ficar dentro da série (epOf): somem da lista da biblioteca, mas o arquivo e o "baixado" continuam valendo.
 */
fun Library.adoptEpisodes(): Library {
    if (items.none { it.epOf.isEmpty() && " · " in it.title }) return this
    val byTitle = HashMap<String, Item>()
    for (i in items) if (i.epOf.isEmpty()) byTitle.putIfAbsent(i.title, i)
    var changed = false
    val out = items.map { i ->
        if (i.epOf.isNotEmpty() || " · " !in i.title) return@map i
        var idx = i.title.indexOf(" · ")
        while (idx > 0) {
            val p = byTitle[i.title.substring(0, idx)]
            if (p != null && p.pageUrl != i.pageUrl && p.kind == i.kind && p.sourceUrl == i.sourceUrl && p.thumb == i.thumb) { changed = true; return@map i.copy(epOf = p.pageUrl) }
            idx = i.title.indexOf(" · ", idx + 1)
        }
        i
    }
    return if (changed) copy(items = out) else this
}
fun Library.visible(i: Item) = i.epOf.isEmpty() && (settings.showAdult || !isAdult(i))
fun isDirectImage(u: String) = Regex(".*\\.(jpg|jpeg|png|gif|webp)(\\?.*)?$", RegexOption.IGNORE_CASE).matches(u)

/** Dica do tipo pelo nome do site (animesonlinecc.to = vídeo; mangalivre = quadrinho). Se o nome servir para os dois ou para nenhum, null. */
fun hostKind(url: String): Kind? {
    Engines.kindOfSite(url)?.let { return it }   // sites conhecidos (perfis e catálogo dos repositórios do Aniyomi: todos de anime)
    val h = url.substringAfter("://").substringBefore("/").lowercase()
    val v = Regex("anime|donghua|dorama|filme|assistir|flix|goyabu|animefire|betteranime|hinata").containsMatchIn(h)
    val c = Regex("manga|manhwa|manhua|hqs?now|hqs\\b|comic|scan|webtoon|toon|leitor").containsMatchIn(h)
    return if (v && !c) Kind.VIDEO else if (c && !v) Kind.COMIC else null
}
/** Tipo que vale para um resultado: o do próprio resultado; senão o da fonte (corrigido se o nome do site deixa claro que é de anime). */
fun effKind(s: Source, h: Hit): Kind {
    val known = hostKind(s.baseUrl)                                   // perfil do site, catálogo do Aniyomi ou nome do site
    if (known != null && s.kindList.size <= 1) return known.noImage()  // site conhecido com um tipo só: o site manda, mesmo que a fonte tenha sido salva errada
    val byTitle = Engines.kindByTitle(h.title)                        // "Episódio 5" = vídeo; "Capítulo 5" = mangá
    if (s.kindList.size <= 1) {
        // fonte de um tipo só: vale o tipo dela; o palpite do cartão (palavras soltas no endereço/título) só vence se o título confirma
        val hk = h.kind
        if (hk != null && hk != s.kind && byTitle == hk) return hk.noImage()
        if (hk == null && byTitle != null && byTitle != s.kind && s.kind != Kind.IMAGE) return byTitle.noImage()
        return s.kind.noImage()
    }
    h.kind?.let { return it.noImage() }                                 // fonte com anime E mangá: o cartão, o título e o endereço decidem
    (byTitle ?: Engines.kindOfUrl(h.pageUrl, s))?.let { return it.noImage() }
    return s.kind.noImage()
}

/** Imagens só existem na conta liberada (veja [Gate]); nas outras, o valor IMAGE vira quadrinho. */
fun Kind.noImage(): Kind = if (this == Kind.IMAGE && !Gate.images) Kind.COMIC else this
/** Todos os tipos da fonte (o principal primeiro). */
val Source.kindList: List<Kind> get() = (listOf(kind) + extraKinds).map { it.noImage() }.distinct()
fun Source.has(k: Kind): Boolean = k in kindList
/** O resultado [h] da fonte [s] vale para a aba do tipo [k]? Fonte de um tipo só: sim. Fonte de vários: só se o resultado é desse tipo ou se não dá para saber. */
fun hitFits(s: Source, h: Hit, k: Kind): Boolean = !Safety.hit(h, s.adult) && s.has(k) && (s.kindList.size < 2 || h.kind == null || h.kind.noImage() == k)

/** Tira do app o que é de Imagens: itens (e downloads), categorias, o que foi visto; as fontes de imagem viram fonte de quadrinho. */
fun Library.purgeImages(): Library {
    val drop = items.filter { it.kind == Kind.IMAGE }.map { it.pageUrl }.toHashSet()
    val imgCats = categories.filter { it.kind == Kind.IMAGE }.map { it.name }.toHashSet()
    val srcImg = sources.any { it.kind == Kind.IMAGE || Kind.IMAGE in it.extraKinds }
    if (drop.isEmpty() && imgCats.isEmpty() && !srcImg && seen.none { it.kind == Kind.IMAGE }) return this
    return copy(
        items = items.filter { it.pageUrl !in drop },
        progress = progress.filter { it.pageUrl !in drop && it.parent !in drop },
        categories = categories.filter { it.name !in imgCats },
        sources = sources.map { if (it.kind == Kind.IMAGE || Kind.IMAGE in it.extraKinds) it.copy(kind = it.kindList.first(), extraKinds = it.kindList.drop(1)) else it },
        seen = seen.filter { it.kind != Kind.IMAGE },
        settings = settings.copy(libraryType = settings.libraryType.coerceIn(0, 1)),
        pendingDeletes = pendingDeletes + drop.map { "items|$it" } + imgCats.map { "categories|$it" })
}

/** Categorias antigas (sem tipo) cujos itens são todos do mesmo tipo passam a ser dessa categoria de tipo (vídeo, quadrinho ou imagem). */
fun Library.assignCatKinds(): Library {
    if (categories.none { it.kind == null }) return this
    val kindsOf = HashMap<String, MutableSet<Kind>>()
    for (i in items) for (c in i.categories) kindsOf.getOrPut(c) { HashSet() }.add(i.kind)
    var changed = false
    val out = categories.map { c ->
        val ks = kindsOf[c.name]
        if (c.kind == null && ks != null && ks.size == 1) { changed = true; c.copy(kind = ks.first()) } else c }
    return if (changed) copy(categories = out) else this
}

/** Versão da "releitura" da biblioteca: quando sobe, o app relê fontes e itens uma vez depois da atualização. */
const val SCAN_VER = 5

/**
 * Releitura da biblioteca após a atualização: corrige o tipo (anime/mangá/imagem) e o +18 das fontes pelo catálogo dos repositórios do Aniyomi
 * e pelos perfis dos sites; corrige o tipo dos itens pelo da fonte (ou pelo endereço, se a fonte tem mais de um tipo);
 * e zera a última checagem para o app contar de novo episódios/capítulos/páginas e buscar de novo as capas que faltam.
 */
fun Library.reanalyze(): Library {
    // limpeza das fontes: endereço corrompido (com espaços/quebras de linha) e fontes repetidas (mesmo endereço) saem; os itens da biblioteca não são tocados
    val sane = sources.filter { it.baseUrl.trim().matches(Regex("^https?://\\S+$")) }.distinctBy { it.baseUrl.trim().lowercase().trimEnd('/') }
    val srcs = sane.map { s ->
        var n = s
        val k = Engines.kindOfSite(s.baseUrl)?.noImage()
        if (k != null && s.kindList.size <= 1 && s.kind.noImage() != k) n = n.copy(kind = k, extraKinds = emptyList())
        if (Engines.adultSite(s.baseUrl) && !n.adult) n = n.copy(adult = true)
        Engines.profile(s.baseUrl)?.let { p ->   // sites com perfil: volta ao modelo de busca do perfil (o antigo, salvo antes, podia não paginar nem achar nada)
            val own = p.search.firstOrNull()?.takeIf { it.startsWith("aniteca-engine://") }
            n = n.copy(searchTemplate = own, browserSearch = false)
        }
        n
    }
    val bySrc = srcs.associateBy { it.baseUrl }
    val its = items.map { i ->
        val s = bySrc[i.sourceUrl]
        var k = i.kind
        if (s != null) {
            val kl = s.kindList
            if (kl.size == 1) k = kl[0]
            else Engines.kindOfUrl(i.pageUrl, s)?.noImage()?.let { if (it in kl) k = it }
        }
        i.copy(kind = k, checkedMs = 0, coverTry = 0, dead = false)
    }
    return copy(sources = srcs, items = its, settings = settings.copy(scanVer = SCAN_VER))
}

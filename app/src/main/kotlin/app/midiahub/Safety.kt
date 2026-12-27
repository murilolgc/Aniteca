package app.midiahub

/**
 * Bloqueio PERMANENTE de conteúdo sexual envolvendo menores, inclusive desenhado. Não há opção para desligar.
 * Vale para rede (páginas, miniaturas, downloads), busca, resultados, categorias, biblioteca, histórico e sincronização.
 */
object Safety {
    const val MESSAGE = "Bloqueado: o app não abre conteúdo sexual envolvendo menores."

    /** Sites centrados em hentai/doujin/rule34, onde esse material é misturado ao resto. */
    private val hosts = listOf("hentai", "doujin", "rule34", "nhentai", "hitomi.la", "pururin", "tsumino", "multporn", "allporncomic",
        "8muses", "luscious.net", "nozomi.la", "oppai.stream", "haho.moe", "hanime", "gelbooru", "danbooru", "konachan", "yande.re",
        "sankakucomplex", "lewdua", "lolicon", "shotacon")

    private fun words(s: String) = Regex("(?<![a-z])(?:$s)(?![a-z])", RegexOption.IGNORE_CASE)
    private val always = words("lolicon|shotacon|toddlercon|jailbait|pre[ _-]?teens?|under[ _-]?aged?|child[ _-]?porn|pedofil\\w*|pedophil\\w*")
    private val marked = words("loli|lolis|lolita|shota")            // em tag, categoria, endereço, busca ou conteúdo +18
    private val school = words("school[ _-]?girls?|school[ _-]?boys?|junior[ _-]?high|elementary[ _-]?school|colegiais|colegial")
    private val cjk = Regex("ロリ|ショタ|幼女|萝莉|蘿莉|正太|小学生|中学生|女子高生|女子高中生|高校生")

    fun host(h: String?): Boolean = h != null && hosts.any { h.contains(it, true) }

    /** Título, nome ou descrição. [adult]: o contexto já é +18, então termos de idade escolar também bloqueiam. */
    fun text(s: String?, adult: Boolean = false): Boolean =
        !s.isNullOrBlank() && (always.containsMatchIn(s) || (adult && (marked.containsMatchIn(s) || school.containsMatchIn(s) || cjk.containsMatchIn(s))))

    /** Tag, categoria ou pesquisa digitada. */
    fun term(s: String?, adult: Boolean = false): Boolean =
        !s.isNullOrBlank() && (marked.containsMatchIn(s) || cjk.containsMatchIn(s) || text(s, adult))

    fun url(u: String?): Boolean {
        if (u.isNullOrBlank() || !u.startsWith("http", true)) return false
        val h = u.substringAfter("://").substringBefore('/').substringBefore('?').substringAfter('@').substringBefore(':')
        if (host(h)) return true
        val rest = u.substringAfter("://").substringAfter('/', "")
        return term(try { java.net.URLDecoder.decode(rest, "UTF-8") } catch (e: Exception) { rest })
    }

    fun hit(h: Hit, adult: Boolean = false) = url(h.pageUrl) || text(h.title, adult || h.adult)
    fun item(i: Item) = url(i.pageUrl) || url(i.sourceUrl) || text(i.title, i.adult) || text(i.desc, i.adult) ||
        i.tags.any { term(it.name, i.adult) || url(it.url) } || i.categories.any { term(it, i.adult) } || term(i.category, i.adult)
    fun source(s: Source) = url(s.baseUrl) || text(s.name, s.adult)

    /** A própria página se declara desse tipo (título, palavras-chave ou tags dela; menus não contam). */
    fun page(d: org.jsoup.nodes.Document): Boolean {
        val head = d.title() + " " + d.select("h1").text() + " " + d.select("meta[name=keywords], meta[property=article:tag]").joinToString(" ") { it.attr("content") }
        return text(head, true) || d.select("a[rel~=(^| )tag( |$)]").any { term(it.text(), true) }
    }
}

/** Tira da biblioteca tudo que é bloqueado e marca para apagar também da nuvem. */
fun Library.safe(): Library {
    val badItems = items.filter { Safety.item(it) }
    val badSources = sources.filter { Safety.source(it) }
    val badCats = categories.filter { Safety.term(it.name, it.nsfw) }
    val badSeen = seen.filter { Safety.url(it.pageUrl) || Safety.url(it.sourceUrl) || Safety.text(it.title, true) || it.tags.any { t -> Safety.term(t.name) } }
    val history = settings.searchHistory.filterNot { Safety.term(it) }
    val gone = (badItems.map { it.pageUrl } + badSeen.map { it.pageUrl }).toSet()
    val badProgress = progress.filter { it.pageUrl in gone || it.parent in gone || Safety.url(it.pageUrl) || Safety.url(it.parent) }
    val dirtyCats = sources.any { s -> s.cats.any { Safety.term(it.name, s.adult) || Safety.url(it.url) } }
    if (badItems.isEmpty() && badSources.isEmpty() && badCats.isEmpty() && badSeen.isEmpty() && badProgress.isEmpty() && !dirtyCats && history.size == settings.searchHistory.size) return this
    return copy(
        sources = (sources - badSources.toSet()).map { s -> s.copy(cats = s.cats.filterNot { Safety.term(it.name, s.adult) || Safety.url(it.url) }) },
        items = items - badItems.toSet(), categories = categories - badCats.toSet(), seen = seen - badSeen.toSet(), progress = progress - badProgress.toSet(),
        settings = settings.copy(searchHistory = history),
        pendingDeletes = (pendingDeletes + badItems.map { "items|${it.pageUrl}" } + badSources.map { "sources|${it.baseUrl}" } + badCats.map { "categories|${it.name}" }).distinct())
}

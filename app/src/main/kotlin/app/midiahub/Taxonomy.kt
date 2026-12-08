package app.midiahub
import java.net.URI

/**
 * Páginas de categoria/personagem/tag/gênero do site. Quando a busca devolve uma delas como se fosse um quadrinho,
 * o app abre a categoria e mostra os itens que ela lista (e não a categoria em si).
 */
object Taxonomy {
    private val word = Regex("/(?:categor(?:y|ies|ia|ias)|tags?|characters?|personagens?|genres?|g[eê]neros?|parod(?:y|ies)|artists?|autor(?:es)?|groups?)/", RegexOption.IGNORE_CASE)
    private val query = Regex("[?&](?:cat|category|tag|character|personagem|genre)=", RegexOption.IGNORE_CASE)

    /** Quantos pedaços de endereço vêm depois da palavra (categoria/batman = 1). 0 = o endereço não parece de categoria. */
    private fun depth(url: String): Int {
        val path = (runCatching { URI(url).path }.getOrNull() ?: return 0).trimEnd('/') + "/"
        val m = word.find(path) ?: return if (query.containsMatchIn(url)) 1 else 0
        val rest = path.substring(m.range.last + 1).trim('/').split('/').filter { it.isNotEmpty() }
        val noPage = if (rest.size >= 2 && rest[rest.size - 2].equals("page", true)) rest.dropLast(2) else rest   // …/batman/page/2/
        return if (noPage.size in 1..3) noPage.size else 0
    }
    fun looksLikeListing(url: String) = depth(url) > 0

    /**
     * Abre a página e confirma que é uma listagem (e não um quadrinho): devolve os itens dela e a próxima página, ou null.
     * Endereço com um só pedaço depois de "categoria/" já basta; categorias dentro de categorias só valem se o site marcar a página como arquivo.
     */
    fun expand(url: String, cookie: String): PageResult? {
        val deep = depth(url)
        if (deep == 0) return null
        val d = Net.html(url, cookie)
        val toks = d.body().className().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (toks.any { it.startsWith("single") }) return null                       // é uma página de conteúdo, não uma listagem
        val archive = "archive" in toks || toks.any { it.startsWith("tax-") }
        if (deep > 1 && !archive) return null
        val here = url.substringBefore('#').trimEnd('/')
        val hits = Net.cards(d).filter { it.pageUrl.substringBefore('#').trimEnd('/') != here }
        if (hits.size < 2) return null
        return PageResult(hits, Net.nextPage(d, d.location().ifBlank { url }))
    }
}

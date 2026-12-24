package app.midiahub

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * Intérprete de conteúdo: separa o que é a OBRA (capítulos, páginas, imagens) do que é só página em volta
 * (semelhantes, recomendados, populares, comentários, menus, compartilhar) e de links que não são obra (autor, tag, categoria).
 * Usado antes de procurar episódios, páginas e imagens, e nos resultados de busca.
 */
object Content {
    private val I = RegexOption.IGNORE_CASE

    /** Títulos de seção que NÃO são a obra. Só vale para título curto que COMEÇA com essas palavras. */
    private val noiseHeading = Regex("^(?:related|similar|semelhantes?|relacionad[oa]s?|recomenda\\w*|recommend\\w*|you may also|you might|more like|mais como|veja tamb[eé]m|popular\\w*|trending|em alta|latest|[uú]ltim[oa]s?|top\\s*\\d*|coment[aá]rios?|comments?|sugest\\w*|suggest\\w*|more (?:from|by)|mais (?:de|da|do)|also (?:read|watched|viewed)|outras? obras|other (?:works|galleries|comics)|galleries? (?:by|from)|new (?:uploads|galleries|releases)|novidades|destaques?|featured)", I)
    /** Palavras em classe/id que marcam bloco de ruído. */
    private val noiseTok = Regex("related|similar|recommend|suggest|more-like|you-may|also-like|popular|trending|comment|sidebar|widget|breadcrumb|share|social|promo|sponsor|newsletter|navbar|toolbar|pagination-wrap", I)

    private fun hasH1(e: Element) = e.selectFirst("h1") != null
    private fun isNoiseBlock(e: Element): Boolean {
        val t = e.tagName()
        if (t in setOf("html", "body", "main", "article", "form", "a", "img", "li", "ul", "ol", "p", "span")) return false
        if (t == "aside" || t == "footer" || t == "nav") return true
        val cls = (e.className() + " " + e.id()).trim(); if (cls.isEmpty()) return false
        if (!noiseTok.containsMatchIn(cls)) return false
        return !hasH1(e)   // bloco com o título da obra (h1) é o miolo da página
    }
    private fun isHeading(e: Element) = e.tagName() in setOf("h2", "h3", "h4", "h5", "h6") ||
        (e.className().contains(Regex("(^|[\\s-_])(title|heading|widget-title|section-title|block-title)([\\s-_]|$)", I)) && e.children().isEmpty() && e.text().length <= 50)

    /** Cópia da página sem as partes que não são a obra. A original não é alterada. */
    fun clean(d: Document): Document {
        val c = Jsoup.parse(d.outerHtml(), d.location())
        // 1) blocos de ruído pela classe/id (semelhantes, popular, comentários, menu, compartilhar...)
        for (e in c.body()?.allElements.orEmpty().toList()) { try { if (e.parent() != null && isNoiseBlock(e)) e.remove() } catch (x: Exception) { } }
        // 2) seções sob um título de ruído ("Semelhantes", "Recomendados", "Related galleries"...): tira o título e o que vem depois dele até o próximo título
        for (h in c.body()?.select("h2, h3, h4, h5, h6, [class*=title], [class*=heading]").orEmpty().toList()) {
            try {
                if (h.parent() == null || !isHeading(h)) continue
                val txt = h.text().trim(); if (txt.length !in 3..40 || !noiseHeading.containsMatchIn(txt)) continue
                val anchor = if (h.parent()!!.childrenSize() == 1 && h.parent()!!.tagName() != "body") h.parent()!! else h
                var n = anchor.nextElementSibling()
                while (n != null) {
                    val next = n.nextElementSibling()
                    if (n.tagName() == "hr" || n.tagName().matches(Regex("h[1-6]")) || (n.selectFirst("h1, h2, h3, h4, h5, h6") != null && n.select("img").size < 3 && n.select("a[href]").size < 4)) break
                    n.remove(); n = next
                }
                anchor.remove()
            } catch (x: Exception) { }
        }
        return c
    }

    /** Palavras de endereço que são LISTA de autor/tag/categoria, não uma obra. */
    private val taxonomy = setOf("author", "authors", "autor", "autores", "artist", "artists", "artista", "artistas", "circle", "circles", "group", "groups", "grupo", "grupos",
        "tag", "tags", "category", "categories", "categoria", "categorias", "genre", "genres", "genero", "generos", "parody", "parodies", "parodia", "character", "characters",
        "personagem", "personagens", "language", "languages", "idioma", "taxonomy", "user", "users", "profile", "uploader", "studio", "studios", "producer", "label", "labels", "year", "ano")
    fun isTaxonomyUrl(url: String): Boolean {
        val path = url.substringAfter("://").substringAfter('/', "").substringBefore('?').substringBefore('#').trim('/').lowercase()
        if (path.isEmpty()) return false
        val segs = path.split('/')
        val head = if (segs.first().length == 2 && segs.size > 1) segs[1] else segs.first()   // "/pt/author/x" também
        return segs.size <= 3 && head in taxonomy
    }
    /** Tira dos resultados o que é lista (autor, tag, categoria); se SÓ há isso, é uma página de listas e fica como está. */
    fun onlyWorks(hits: List<Hit>): List<Hit> { val w = hits.filter { !isTaxonomyUrl(it.pageUrl) }; return if (w.isNotEmpty()) w else hits }

    /** Imagem que é só enfeite de "carregando" (pontinhos, spinner, 1x1) e não a página/capa. */
    private val placeholder = Regex("loader|loading|spinner|dots?[-_.]|lazy[-_.]|placeholder|preload|transparent|spacer|blank|pixel|1x1|ajax-|empty\\.(gif|png)|default\\.(gif|png|jpg)|data:image/(gif|svg)", I)
    fun isPlaceholder(url: String): Boolean = url.isBlank() || url.startsWith("data:") || placeholder.containsMatchIn(url.substringBefore('?'))
}

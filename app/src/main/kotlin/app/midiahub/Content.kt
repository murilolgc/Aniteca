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
    private val noiseHeading = Regex("^(?:more\\s*:?\\s*$|more (?:comics|galleries|like|porn|videos|stories)|you may also like|related|similar|semelhantes?|relacionad[oa]s?|recomenda\\w*|recommend\\w*|you may also|you might|more like|mais como|veja tamb[eé]m|popular\\w*|trending|em alta|latest|[uú]ltim[oa]s?|top\\s*\\d*|coment[aá]rios?|comments?|sugest\\w*|suggest\\w*|more (?:from|by)|mais (?:de|da|do)|also (?:read|watched|viewed)|outras? obras|other (?:works|galleries|comics)|galleries? (?:by|from)|new (?:uploads|galleries|releases)|novidades|destaques?|featured)", I)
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
    fun clean(d: Document, video: Boolean = false): Document {
        val c = Jsoup.parse(d.outerHtml(), d.location())
        c.select("noscript, template").remove()   // cópias da mesma imagem para quem não tem JavaScript: sem isso cada imagem aparecia mais de uma vez
        // anúncios de botão ("UPLOAD PHOTO", "Chat now"...): tira o bloco pequeno onde estão, imagem do anúncio incluída
        val adText = Regex("^(?:upload photo|undress|nudify|chat now|play now|join now|sign up|register now|free trial|try (?:it )?free|get tokens|live cam).{0,12}$", I)
        for (e in c.body()?.select("a, button, div, span").orEmpty().toList()) {
            try {
                if (e.parent() == null || e.text().length > 30 || !adText.containsMatchIn(e.text().trim())) continue
                var box: Element = e; var up = 0
                while (up < 5 && box.parent() != null && box.parent()!!.tagName() !in setOf("body", "main", "article", "html") && box.parent()!!.select("img").size <= 3 && box.parent()!!.text().length < 120) { box = box.parent()!!; up++ }
                box.remove()
            } catch (x: Exception) { }
        }
        // 1) blocos de ruído pela classe/id (semelhantes, popular, comentários, menu, compartilhar...)
        for (e in c.body()?.allElements.orEmpty().toList()) { try { if (e.parent() != null && isNoiseBlock(e)) e.remove() } catch (x: Exception) { } }
        if (video) c.select("[class*=slider], [class*=carousel], [class*=swiper], [class*=destaque], [class*=banner], [class*=trailer-list], [class*=hero]").forEach { if (it.selectFirst("h1") == null) it.remove() }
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

    /**
     * Grade de miniaturas NUMERADAS (1, 2, 3...): é a lista de páginas da obra, qualquer que seja o endereço de cada uma.
     * Vale a maior sequência 1..N (com N >= 3) cujos itens têm imagem e, como legenda, só o número da página.
     */
    fun numberedThumbs(d: Document): List<Element> {
        var best: List<Element> = emptyList()
        for (parent in d.body()?.select("div, ul, ol, section, table, tbody, tr, p").orEmpty()) {
            val items = parent.children().filter { it.selectFirst("img") != null }
            if (items.size < 3 || items.size <= best.size) continue
            val nums = items.map { it.text().trim().takeIf { t -> t.length in 1..4 && t.all { ch -> ch.isDigit() } }?.toInt() }
            if (nums.any { it == null }) continue
            val first = nums[0]!!
            if (first > 1 || !nums.indices.all { nums[it] == first + it }) continue
            best = items
        }
        return best
    }
    /** Total de páginas que a própria página diz ("Pages 17", "Páginas: 17", "Page 1 of 4"). 0 = não diz. */
    fun declaredPages(d: Document): Int {
        val t = d.body()?.text().orEmpty()
        val m = Regex("(?:\\bpages?\\b|\\bp[aá]ginas?\\b)\\s*:?\\s*(\\d{1,4})\\b|\\bpage\\s+\\d+\\s+of\\s+(\\d{1,4})\\b", I).find(t) ?: return 0
        return (m.groupValues[1].ifBlank { m.groupValues[2] }).toIntOrNull()?.takeIf { it in 2..999 } ?: 0
    }
    /** Chave da imagem para achar cópias: mesmo arquivo na mesma pasta, ignorando site, tamanho (-300x200, /styles/x/) e parâmetros. */
    fun imageKey(url: String): String {
        val p = url.substringBefore('?').substringBefore('#').lowercase().replace(Regex("/styles/[^/]+/public/"), "/").replace(Regex("-\\d{2,4}x\\d{2,4}(?=\\.[a-z]+$)"), "").replace(Regex("/(\\d+)t(\\.[a-z]+)$"), "/\$1\$2")
        val segs = p.substringAfter("://").split('/').filter { it.isNotBlank() }
        return segs.takeLast(2).joinToString("/")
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

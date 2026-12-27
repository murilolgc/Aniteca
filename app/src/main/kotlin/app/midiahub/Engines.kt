package app.midiahub

import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONObject
import org.jsoup.nodes.Document
import java.net.URLEncoder
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/**
 * Perfil de um site conhecido: tipo, se é adulto, modelos de busca (testados na ordem) e, quando se sabe, os seletores dos cartões.
 * Os seletores de XVideos, Xnxx e PornHub foram lidos do código das extensões do Aniyomi (repositório Livid96);
 * os demais são palpites de famílias de site (WordPress/Madara etc.) e só valem se acharem resultados: senão o leitor genérico assume.
 */
class SiteProfile(val host: Regex, val kinds: List<Kind>, val adult: Boolean, val search: List<String>,
    val card: String? = null, val link: String? = null, val title: String? = null, val thumb: String? = null, val next: String? = null,
    val render: Boolean = false,
    val entry: String? = null)   // entry: página onde fica o campo de busca quando não é a inicial   // render: site montado por JavaScript (o HTML puro vem vazio): a pesquisa vai direto pela barra do site

object Engines {
    private const val SCHEME = "aniteca-engine://"
    private val I = RegexOption.IGNORE_CASE

    private val wpSearch = listOf("/?s={q}", "/?s={q}&post_type=wp-manga", "/search/{q}")
    private const val WP_CARD = "article, div.post, div.item, div.c-tabs-item__content, div.page-item-detail, li.post"
    private const val WP_LINK = "h1 a, h2 a, h3 a, h4 a, .entry-title a, .post-title a, a[rel=bookmark]"

    val profiles: List<SiteProfile> = listOf(
        // --- lidos das extensões do Aniyomi (Livid96) ---
        SiteProfile(Regex("xvideos|xv-videos", I), listOf(Kind.VIDEO), true, listOf("/?k={q}"),
            card = "div#main div#content div.mozaique > div", link = "div.thumb-inside div.thumb a", title = "div.thumb-under p.title a, div.thumb-under p.title", thumb = "div.thumb-inside div.thumb a img", next = "a.next-page"),
        SiteProfile(Regex("xnxx", I), listOf(Kind.VIDEO), true, listOf("/search/hits/{q}/0", "/search/{q}"),
            card = "div[id*=video_].thumb-block", link = "div.thumb-inside div.thumb > a", title = "div.thumb-under > p > a", thumb = "div.thumb img", next = "#content-thumbs div.pagination ul li a.next"),
        SiteProfile(Regex("pornhub", I), listOf(Kind.VIDEO), true, listOf("/video/search?search={q}"),
            card = "ul.nf-videos.videos.search-video-thumbs li.pcVideoListItem, li.pcVideoListItem", link = "div.phimage a", title = "span.title a", thumb = "div.phimage a img", next = "li.page_next a"),
        // --- sites pedidos pelo usuário ---
        SiteProfile(Regex("xhamster", I), listOf(Kind.VIDEO), true, listOf("/search/{q}"),
            card = "div.thumb-list__item, div.video-thumb", link = "a.video-thumb-info__name, a.video-thumb__image-container, a[href*=/videos/]", title = "a.video-thumb-info__name", thumb = "img",
            next = "a[data-page=next], a.prev-next-list-link--next, a[rel=next]"),
        // --- sites de mangá ---
        SiteProfile(Regex("mangadash", I), listOf(Kind.COMIC), false, listOf(SCHEME + "mangadash/search?q={q}"), entry = "/mangas"),
        SiteProfile(Regex("mangafire", I), listOf(Kind.COMIC), false, listOf("/filter?keyword={q}"),
            card = "div.unit, div.original div.inner", link = "a[href*=/manga/]", render = true),
        SiteProfile(Regex("mangaplus", I), listOf(Kind.COMIC), false, emptyList(), render = true),
        SiteProfile(Regex("pururin", I), listOf(Kind.COMIC), true, listOf("/search?q={q}", "/search/{q}")),
        SiteProfile(Regex("hentaifox", I), listOf(Kind.COMIC), true, listOf("/search/?q={q}", "/?s={q}")),
        SiteProfile(Regex("hentai\\.name", I), listOf(Kind.COMIC), true, listOf("/search/?q={q}", "/?s={q}", "/search?q={q}")),
        SiteProfile(Regex("meuhentai", I), listOf(Kind.COMIC), true, wpSearch,
            card = "div.c-tabs-item__content, div.page-item-detail, article", link = "h3 a, h4 a, h5 a, .post-title a, a[rel=bookmark]", title = null, thumb = "img"),
        SiteProfile(Regex("jav\\.guru", I), listOf(Kind.VIDEO), true, listOf("/?s={q}"), card = "div.inside-article, article, div.imgg", link = WP_LINK + ", a[href]", title = WP_LINK),
        SiteProfile(Regex("fullscatmovies", I), listOf(Kind.VIDEO), true, listOf("/?s={q}"), card = WP_CARD, link = WP_LINK, title = WP_LINK),
        SiteProfile(Regex("hentaileague", I), listOf(Kind.IMAGE), true,
            listOf("/index.php?page=post&s=list&tags={q}", "/posts?tags={q}", "/post?tags={q}", "/?s={q}", "/search?q={q}", "/tags/{q}")),
        SiteProfile(Regex("nozomi\\.la", I), listOf(Kind.IMAGE), true, listOf(SCHEME + "nozomi/search?q={q}")),
        SiteProfile(Regex("hitomi\\.la", I), listOf(Kind.COMIC), true, listOf(SCHEME + "hitomi/search?q={q}"))
    )

    private fun hostOf(url: String): String = url.substringAfter("://").substringBefore('/').substringBefore('?').lowercase().removePrefix("www.")
    /** Como cada TEMA de site faz a busca (lido do código das extensões do Mihon/keiyoushi: lib-multisrc). */
    private class ThemeSpec(val search: List<String>, val card: String?, val link: String?, val title: String? = null, val next: String? = null)
    private val themeSpecs = mapOf(
        "madara" to ThemeSpec(listOf("/?s={q}&post_type=wp-manga"), ".c-tabs-item__content, div.page-item-detail, .manga__item", ".post-title a", ".post-title a", "a.nextpostslink, a.next.page-numbers, div.nav-previous a"),
        "mangathemesia" to ThemeSpec(listOf("/manga/?title={q}", "/?s={q}"), ".utao .uta .imgu, .listupd .bs .bsx, .listo .bs .bsx", "a", "a[title]", "div.pagination .next, div.hpage .r, a.next.page-numbers"),
        "galleryadults" to ThemeSpec(listOf("/search/?q={q}"), "div.thumb, div.gallery", "a", ".caption, .caption a, h2", "li.page-item.next a, a.page-link[rel=next], a[rel=next]"),
        "zmanga" to ThemeSpec(listOf("/advanced-search/?title={q}"), "div.flexbox2-item, div.flexbox3-item, div.animepost", "a", "a[title]", "a.next.page-numbers"),
        "yiimanga" to ThemeSpec(listOf("/search/?s={q}"), null, null),
        "liliana" to ThemeSpec(listOf("/search?keyword={q}"), null, null),
        "mccms" to ThemeSpec(listOf("/search?key={q}"), null, null),
        "mmrcms" to ThemeSpec(listOf("/search?query={q}"), "div.media", "a", null, ".pagination a[rel=next]"),
        "keyoapp" to ThemeSpec(listOf("/series?q={q}"), null, null),
        "wpcomics" to ThemeSpec(listOf("/tim-truyen?keyword={q}"), "div.items div.item", "a", "h3 a", "a.next-page, a[rel=next]"),
        "masonry" to ThemeSpec(listOf("/search/post/?q={q}"), null, null)
    )
    private val themeCache = java.util.concurrent.ConcurrentHashMap<String, SiteProfile>()
    fun profile(url: String): SiteProfile? {
        val h = hostOf(url)
        profiles.firstOrNull { it.host.containsMatchIn(h) }?.let { return it }
        val e = SiteCatalog.find(url) ?: return null
        val spec = themeSpecs[e.theme ?: return null] ?: return null   // site do catálogo do Mihon com tema conhecido
        return themeCache.getOrPut(e.host) { SiteProfile(Regex(Regex.escape(e.host)), listOf(e.kind ?: Kind.COMIC), e.adult, spec.search, spec.card, spec.link, spec.title, null, spec.next) }
    }

    /** Tipo que se sabe pelo site: perfil (um tipo só) ou catálogo dos repositórios do Aniyomi (todos são de anime). */
    fun kindOfSite(url: String): Kind? = profile(url)?.kinds?.singleOrNull() ?: SiteCatalog.find(url)?.kind
    fun adultSite(url: String): Boolean = profile(url)?.adult ?: SiteCatalog.find(url)?.adult ?: false

    /** Modelos de busca: os do perfil primeiro; depois os das famílias de site mais comuns (WordPress, Madara, DLE, Zoro...). */
    fun searchTemplates(origin: String): List<String> {
        val own = profile(origin)?.search.orEmpty().map { if (it.startsWith(SCHEME)) it else origin + it }
        val families = listOf("/?s={q}&post_type=wp-manga", "/?s={q}&post_type=anime", "/index.php?do=search&subaction=search&story={q}",
            "/search?keyword={q}", "/buscar?q={q}", "/busca/{q}", "/pesquisar/{q}", "/search/{q}/", "/find?q={q}").map { origin + it }
        return own + families
    }

    /** Palavras do título que dizem o tipo: "Episódio 12" é vídeo, "Capítulo 12" é mangá (null = o título não diz). */
    fun kindByTitle(title: String): Kind? {
        val t = title.lowercase()
        val v = Regex("\\b(epis[oó]dio|episode|ep\\.?)\\s*#?\\d+|\\b\\d+\\s*(dublado|legendado)\\b|\\b(dublado|legendado)\\b").containsMatchIn(t)
        val c = Regex("\\b(cap[ií]tulo|chapter|cap\\.?)\\s*#?\\d+|\\b(scan|manga|mang[aá]|hq)\\b").containsMatchIn(t)
        return if (v && !c) Kind.VIDEO else if (c && !v) Kind.COMIC else null
    }

    /**
     * Listas montadas aos poucos (XHamster): só os cartões de cima já têm imagem quando a página chega; os de baixo são só o link.
     * Então lê TODO link /videos/<nome> da página, com o título do atributo/texto ou, se não houver, do próprio endereço.
     */
    fun isXh(url: String) = Regex("xhamster|xhms|xhopen|xhvid", I).containsMatchIn(hostOf(url))

    /** Junta duas leituras da mesma lista sem repetir; a primeira manda, a segunda completa a miniatura que faltar. */
    fun mergeHits(a: List<Hit>, b: List<Hit>): List<Hit> {
        val out = LinkedHashMap<String, Hit>()
        for (h in a + b) {
            val k = Links.key(if (isXh(h.pageUrl)) h.pageUrl.substringBefore('?') else h.pageUrl)
            val old = out[k]
            if (old == null) out[k] = h
            else if (old.thumb == null && h.thumb != null) out[k] = Hit(old.title, old.pageUrl, h.thumb, old.adult, old.kind, null, emptyList())
        }
        return out.values.toList()
    }

    /** Só vídeos do próprio site: lives, anúncios e banners (outros endereços) ficam de fora; os já "assistidos" entram. */
    fun xhList(d: Document, base: String): List<Hit> {
        val video = Regex("^https?://[^/]+/videos/[^/?#]+/?(?:[?#].*)?$")
        val byProfile = profile(base)?.let { cards(it, d) }.orEmpty()
        return mergeHits(mergeHits(scriptCards(d, base), byProfile), videoLinkCards(d, base))
            .filter { video.matches(it.pageUrl) && isXh(it.pageUrl) }
    }

    fun videoLinkCards(d: Document, base: String): List<Hit> {
        if (!Regex("xhamster|xhms|xhopen|xhvid", I).containsMatchIn(hostOf(base))) return emptyList()
        val label = Regex("^(?:(?:watched|live|hd|4k|uhd|vr|[0-9:]+|[0-9.,]+\\s*[km]?\\s*views?)\\s*)+$", I)
        class Acc(var title: String?, var thumb: String?)
        val acc = LinkedHashMap<String, Acc>()
        for (a in d.select("a[href*=/videos/]")) {
            val href = a.absUrl("href").substringBefore('#').substringBefore('?').trimEnd('/')
            if (!Regex("^https?://[^/]+/videos/[^/]+$").matches(href)) continue
            val img = a.selectFirst("img") ?: a.parent()?.selectFirst("img")
            val txt = a.text().trim()
            val explicit = a.attr("title").ifBlank { a.attr("aria-label") }.ifBlank { txt.takeIf { it.length >= 4 && !label.matches(it) }.orEmpty() }.ifBlank { img?.attr("alt").orEmpty() }.trim()
            val cur = acc.getOrPut(href) { Acc(null, null) }
            if (cur.title == null && explicit.isNotBlank()) cur.title = explicit
            if (cur.thumb == null) cur.thumb = thumbOf(img)
        }
        return acc.map { (href, v) ->
            val slug = href.substringAfterLast('/').replace(Regex("-xh\\w+$", I), "").replace('-', ' ').trim().replaceFirstChar { it.uppercase() }
            Hit(v.title ?: slug.ifBlank { "Sem título" }, href, v.thumb, true, Kind.VIDEO, null, emptyList())
        }
    }

    /**
     * Sites que trazem a lista num JSON dentro de um script (window.initials...) e mostram só uma parte no HTML:
     * pega cada "pageURL" com o "title" e a "thumbURL" mais próximos. Lista vazia = o site não é assim.
     */
    fun scriptCards(d: Document, base: String): List<Hit> {
        if (!Regex("xhamster|xhms|xhopen|xhvid", I).containsMatchIn(hostOf(base))) return emptyList()   // por ora só para quem se sabe que faz isso
        val str = "\"((?:[^\"\\\\]|\\\\.)*)\""
        val out = LinkedHashMap<String, Hit>()
        for (sc in d.select("script")) {
            val t = sc.data(); if (!t.contains("pageURL")) continue
            for (m in Regex("\"pageURL\"\\s*:\\s*" + str).findAll(t)) {
                val url = m.groupValues[1].replace("\\/", "/"); if (!url.startsWith("http") || !url.contains("/videos/")) continue
                val near = t.substring(maxOf(0, m.range.first - 900), minOf(t.length, m.range.last + 900))
                val title = Regex("\"title\"\\s*:\\s*" + str).findAll(near).lastOrNull()?.groupValues?.get(1)?.replace("\\\"", "\"")?.replace("\\/", "/") ?: continue
                val th = Regex("\"(?:thumbURL|imageURL|thumb)\"\\s*:\\s*" + str).find(near)?.groupValues?.get(1)?.replace("\\/", "/")
                out.putIfAbsent(url, Hit(title, url, th?.takeIf { it.startsWith("http") }, true, Kind.VIDEO, null, emptyList()))
            }
        }
        return out.values.toList()
    }

    /**
     * Próxima página quando o site não mostra link: Gelbooru (pid soma a quantidade da página), Danbooru/Moebooru (page=N+1) e WordPress (/page/2/?s=...).
     * Só chamada quando a página trouxe resultados e nenhum link de próxima foi achado.
     */
    fun guessNext(url: String, count: Int): String? {
        if (count < 6) return null
        val u = url.substringBefore('#')
        fun num(name: String) = Regex("[?&]$name=(\\d+)").find(u)?.groupValues?.get(1)?.toIntOrNull()
        if (u.contains("page=post") && u.contains("s=list")) {
            val pid = num("pid") ?: 0
            return if (Regex("[?&]pid=").containsMatchIn(u)) u.replace(Regex("([?&]pid=)\\d+"), "\$1" + (pid + count)) else "$u&pid=" + (pid + count)
        }
        if (Regex("/posts?(\\?|/|$)|/post/index").containsMatchIn(u)) {
            val pg = num("page") ?: 1
            return if (Regex("[?&]page=").containsMatchIn(u)) u.replace(Regex("([?&]page=)\\d+"), "\$1" + (pg + 1)) else u + (if ('?' in u) "&" else "?") + "page=" + (pg + 1)
        }
        if (Regex("xhamster|xhms|xhopen|xhvid", I).containsMatchIn(hostOf(u))) {   // busca: ?page=N ; listas: /N no fim
            val pg = num("page") ?: 1
            return if (u.contains("/search/")) (if (Regex("[?&]page=").containsMatchIn(u)) u.replace(Regex("([?&]page=)\\d+"), "\$1" + (pg + 1)) else u + (if ('?' in u) "&" else "?") + "page=" + (pg + 1))
            else { val m = Regex("^(.*?)(?:/(\\d+))?(\\?.*)?$").find(u); val cur = m?.groupValues?.get(2)?.toIntOrNull() ?: 1; (m?.groupValues?.get(1) ?: u).trimEnd('/') + "/" + (cur + 1) + (m?.groupValues?.get(3) ?: "") }
        }
        if (Regex("[?&]s=").containsMatchIn(u) && !u.contains("/page/")) {
            val origin = u.substringBefore("://") + "://" + u.substringAfter("://").substringBefore('/')
            return origin + "/page/2/?" + u.substringAfter('?')
        }
        return null
    }

    /** Dica do tipo de um endereço de página, para fontes que têm mais de um tipo (anime E mangá no mesmo site). */
    fun kindOfUrl(url: String, s: Source?): Kind? {
        val u = url.lowercase()
        if (Regex("/(anime|animes|episodio|episodios|episode|assistir|watch|filme|filmes|movie|serie|series-online|video|videos)/").containsMatchIn(u)) return Kind.VIDEO
        if (Regex("/(manga|mangas|manhwa|manhua|capitulo|capitulos|chapter|ler|read|gallery|galeria|g|doujinshi|hq|hqs)/").containsMatchIn(u)) return Kind.COMIC
        if (Gate.images && Regex("/(post|posts|image|images|pic|pics|photo)/").containsMatchIn(u)) return Kind.IMAGE
        return null
    }

    // ---------- cartões por perfil ----------
    private fun thumbOf(img: org.jsoup.nodes.Element?): String? {
        if (img == null) return null
        for (a in listOf("data-src", "data-lazy-src", "data-original", "data-mediumthumb", "src")) {
            val v = img.absUrl(a); if (v.isNotBlank() && !v.startsWith("data:")) return v
        }
        return img.attr("srcset").trim().substringBefore(' ').takeIf { it.startsWith("http") }
    }
    /** Lê os cartões com os seletores do perfil. Lista vazia = o seletor não serviu; quem chama usa o leitor genérico. */
    fun cards(p: SiteProfile, d: Document): List<Hit> {
        val sel = p.card ?: return emptyList()
        val out = ArrayList<Hit>()
        for (e in d.select(sel)) {
            val a = (p.link?.let { e.selectFirst(it) } ?: e.selectFirst("a[href]")) ?: continue
            val href = a.absUrl("href"); if (href.isBlank() || href.startsWith("javascript") || href.endsWith("#")) continue
            val img = p.thumb?.let { e.selectFirst(it) } ?: e.selectFirst("img")
            val t = p.title?.let { e.selectFirst(it) }
            var title = (t?.text()?.trim().orEmpty()).ifBlank { t?.attr("title").orEmpty() }.ifBlank { a.attr("title") }.ifBlank { img?.attr("alt").orEmpty() }.ifBlank { a.text() }.trim()
            if (title.isBlank()) continue
            out += Hit(title, href, thumbOf(img), p.adult, p.kinds.singleOrNull(), null, emptyList())
        }
        return out.distinctBy { it.pageUrl }
    }
    fun nextByProfile(p: SiteProfile, d: Document): String? = p.next?.let { d.selectFirst(it)?.absUrl("href") }?.takeIf { it.isNotBlank() && !it.endsWith("#") }

    /** Troca a miniatura pela imagem inteira: "-300x200.jpg" (WordPress) e "12t.jpg" (galerias de miniaturas). */
    fun fullSize(u: String): String {
        var x = u
        x = x.replace(Regex("/styles/[^/]+/public/"), "/").replace(Regex("\\?itok=[^&]*&?"), "?").trimEnd('?')   // Drupal: troca "miniatura" pelo arquivo original
        x = x.replace(Regex("-\\d{2,4}x\\d{2,4}(?=\\.(?:jpe?g|png|webp|gif)(?:\\?.*)?$)", I), "")
        x = x.replace(Regex("/(\\d+)t\\.(jpe?g|png|webp|gif)(\\?.*)?$", I), "/\$1.\$2")
        return x
    }

    // ---------- motores próprios (sites montados por JavaScript: Hitomi e Nozomi) ----------
    private val pool = Executors.newFixedThreadPool(8)
    private const val LTN = "https://ltn.gold-usergeneratedcontent.net"
    private fun get(url: String, referer: String, range: String? = null): okhttp3.Response {
        val ck = try { Net.cookieProvider?.invoke(url).orEmpty() } catch (e: Exception) { "" }   // cookies que o navegador do app já ganhou do site
        return Net.http.newCall(Request.Builder().url(url).header("User-Agent", Net.UA).header("Referer", referer).apply { if (range != null) header("Range", range); if (ck.isNotBlank()) header("Cookie", ck) }.build()).execute()
    }
    private fun text(url: String, referer: String): String = get(url, referer).use { r -> if (r.isSuccessful) r.body?.string().orEmpty() else "" }
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    /** Índice binário (".nozomi"): lista de números de 4 bytes; cada página pega um pedaço (Range). */
    private fun ids(url: String, page: Int, per: Int, referer: String): List<Long> = try {
        val from = (page - 1) * per * 4
        get(url, referer, "bytes=$from-${from + per * 4 - 1}").use { r ->
            if (!(r.isSuccessful || r.code == 206)) emptyList() else {
                val b = r.body?.bytes() ?: ByteArray(0); val out = ArrayList<Long>(); var i = 0
                while (i + 3 < b.size && out.size < per) { out += ((b[i].toLong() and 255) shl 24) or ((b[i + 1].toLong() and 255) shl 16) or ((b[i + 2].toLong() and 255) shl 8) or (b[i + 3].toLong() and 255); i += 4 }
                out
            }
        }
    } catch (e: Exception) { emptyList() }

    /** true = este endereço é lido por um motor próprio (nunca pelo leitor de HTML genérico). */
    fun handles(url: String): Boolean = url.startsWith(SCHEME) || hitomiList(url) != null || nozomiList(url) != null || mdIsList(url)
    fun page(url: String): PageResult? {
        if (url.startsWith(SCHEME)) {
            val hu = url.replaceFirst(SCHEME, "https://engine.local/").toHttpUrl()
            val name = hu.pathSegments.firstOrNull() ?: return null
            val q = hu.queryParameter("q").orEmpty(); val pg = hu.queryParameter("page")?.toIntOrNull() ?: 1
            return when (name) { "nozomi" -> nozomiPage(q, pg); "hitomi" -> hitomiSearch(q, pg); "mangadash" -> mdPage(q, pg); else -> null }
        }
        hitomiList(url)?.let { (nozomiPath, pg) -> return hitomiPageOf(nozomiPath, pg) { n -> if (Regex("page=\\d+").containsMatchIn(url)) url.replace(Regex("page=\\d+"), "page=$n") else url + (if ('?' in url) "&" else "?") + "page=$n" } }
        nozomiList(url)?.let { (tag, pg) -> return nozomiPage(tag, pg) }
        if (mdIsList(url)) return mdList(url)
        return null
    }

    // ----- MangáDash -----
    // Fatos lidos do próprio site: a lista fica em /mangas?page=N (24 por página, ~18 páginas); cada obra é /manga/ID-slug;
    // o nome do parâmetro de busca não aparece no HTML, então testamos os nomes comuns e, se nenhum filtrar, procuramos no catálogo inteiro.
    private const val MD = "https://mangadash.net"
    @Volatile private var mdParam: String? = null
    @Volatile private var mdCat: Pair<Long, List<Hit>>? = null
    private fun norm(s: String): String = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()
    private fun mdBlocked(d: Document): Boolean = mdCards(d).isEmpty() && d.select("a[href]").size < 15
    /** Lê a página; se o site recusar a requisição simples (verificação/JavaScript), o navegador invisível passa o desafio e os cookies ficam para as próximas. */
    private fun mdGet(url: String): Document? {
        val plain = try { get(url, "$MD/").use { r -> if (!r.isSuccessful) null else org.jsoup.Jsoup.parse(r.body?.string().orEmpty(), url) } } catch (e: Exception) { null }
        if (plain != null && !mdBlocked(plain) && !Net.humanGate(plain)) return plain
        return Net.rendered(url, "")?.takeIf { !mdBlocked(it) }
    }
    private fun mdIsList(url: String): Boolean { if (hostOf(url) != "mangadash.net") return false; val path = url.substringAfter("mangadash.net").substringBefore('?').trimEnd('/'); return path == "" || path == "/mangas" }
    private fun mdMaxPage(d: Document): Int = d.select("a[href*=page=]").mapNotNull { Regex("[?&]page=(\\d+)").find(it.attr("href"))?.groupValues?.get(1)?.toIntOrNull() }.maxOrNull() ?: 1
    private fun mdNext(q: String, n: Int) = SCHEME + "mangadash/search?q=" + enc(q) + "&page=" + n
    private val mdJunk = setOf("ler agora", "ler", "ver detalhes", "ver todos", "ler mais")
    /** Cartões de obra: um link /manga/ID-slug por obra; o título vem do atributo title ("Ler X"), do alt da capa ou do texto do título. */
    private fun mdCards(d: Document): List<Hit> {
        val out = LinkedHashMap<String, Hit>()
        for (a in d.select("a[href*=/manga/]")) {
            val href = a.absUrl("href").substringBefore('#').substringBefore('?').trimEnd('/')
            if (!Regex("^https?://[^/]+/manga/[^/?#]+$").matches(href)) continue
            val img = a.selectFirst("img")
            val fromAlt = img?.attr("alt").orEmpty().removePrefix("Capa do mangá ").substringBefore(" - Acompanhe").substringBefore(" - Ver detalhes").trim()
            val fromTitle = a.attr("title").removePrefix("Ler ").trim()
            val fromText = a.text().trim().takeIf { it.isNotBlank() && it.lowercase() !in mdJunk && !it.startsWith("Capa de") }.orEmpty()
            val title = fromText.ifBlank { fromTitle }.ifBlank { fromAlt }
            val thumb = img?.let { thumbOf(it) }
            val adult = (img?.attr("alt").orEmpty() + " " + (a.parent()?.text()?.takeIf { it.length < 120 }.orEmpty())).contains("+18")
            val old = out[href]
            if (old == null) { if (title.isNotBlank() || thumb != null) out[href] = Hit(title, href, thumb, adult, Kind.COMIC, null, emptyList()) }
            else out[href] = old.copy(title = old.title.ifBlank { title }, thumb = old.thumb ?: thumb, adult = old.adult || adult)
        }
        return out.values.filter { it.title.isNotBlank() }
    }
    private fun mdList(url: String): PageResult {
        val d = mdGet(url) ?: return PageResult(emptyList(), null)
        val hits = mdCards(d); val cur = Regex("[?&]page=(\\d+)").find(url)?.groupValues?.get(1)?.toIntOrNull() ?: 1
        val next = if (hits.isNotEmpty() && mdMaxPage(d) > cur && url.contains("/mangas")) { if (Regex("[?&]page=\\d+").containsMatchIn(url)) url.replace(Regex("([?&]page=)\\d+"), "\$1" + (cur + 1)) else url + (if ('?' in url) "&" else "?") + "page=" + (cur + 1) } else null
        return PageResult(hits, next)
    }
    private fun mdCatalog(): List<Hit> {
        mdCat?.let { if (System.currentTimeMillis() - it.first < 15 * 60_000L) return it.second }
        val d1 = mdGet("$MD/mangas") ?: return emptyList()
        val max = minOf(mdMaxPage(d1), 60)
        val rest = (2..max).map { n -> pool.submit(Callable<List<Hit>> { mdGet("$MD/mangas?page=$n")?.let { mdCards(it) } ?: emptyList() }) }
        val all = (mdCards(d1) + rest.flatMap { f -> try { f.get() } catch (e: Exception) { emptyList<Hit>() } }).distinctBy { it.pageUrl }
        if (all.isNotEmpty()) mdCat = System.currentTimeMillis() to all
        return all
    }
    private class MdTry(val param: String, val hits: List<Hit>, val maxPage: Int)
    private fun mdTry(p: String, q: String, page: Int, toks: List<String>, base: List<String>): MdTry? {
        val d = mdGet("$MD/mangas?$p=" + enc(q) + (if (page > 1) "&page=$page" else "")) ?: return null
        val h = mdCards(d); if (h.isEmpty()) return null
        val relevant = h.any { x -> val n = norm(x.title); toks.all { n.contains(it) } }
        if (!relevant || (base.isNotEmpty() && h.map { it.pageUrl } == base)) return null   // o site ignorou o parâmetro (voltou a lista padrão)
        return MdTry(p, h, mdMaxPage(d))
    }
    private fun mdPage(q: String, page: Int): PageResult {
        val t = q.trim(); if (t.isBlank()) return mdList("$MD/mangas" + if (page > 1) "?page=$page" else "")
        val toks = norm(t).split(' ').filter { it.isNotBlank() }; if (toks.isEmpty()) return PageResult(emptyList(), null)
        // 1) busca do próprio site: parâmetro já descoberto, ou testa os nomes comuns ao mesmo tempo
        val known = mdParam
        val base = if (known == null) mdGet("$MD/mangas")?.let { d -> mdCards(d).map { it.pageUrl } }.orEmpty() else emptyList()
        val win: MdTry? = if (known != null) mdTry(known, t, page, toks, emptyList()) else if (page == 1)
            listOf("q", "busca", "search", "s", "titulo", "nome", "query", "termo", "keyword", "pesquisa").map { p -> pool.submit(Callable<MdTry?> { mdTry(p, t, 1, toks, base) }) }
                .mapNotNull { f -> try { f.get() } catch (e: Exception) { null } }.firstOrNull() else null
        if (win != null) { mdParam = win.param; return PageResult(win.hits, if (win.maxPage > page) mdNext(q, page + 1) else null) }
        // 2) não achou o parâmetro (ou o site não filtra): procura o título no catálogo inteiro, que o app lê e guarda por 15 minutos
        val full = norm(t)
        val need = if (toks.size <= 2) toks.size else (toks.size + 1) / 2   // 1-2 palavras: todas; mais: metade (títulos em inglês/japonês mudam as palavras)
        val cat = mdCatalog()
        val found = cat.map { h -> val n = norm(h.title); h to toks.count { n.contains(it) } }.filter { it.second >= need }
            .sortedWith(compareBy({ p -> val n = norm(p.first.title); if (n == full) 0 else if (n.startsWith(full)) 1 else 2 }, { p -> -p.second })).map { it.first }
        if (found.isEmpty()) ErrorLog.report("mangadash_sem_resultado", MD, null, q, "catalogo=${cat.size}; parametro=$mdParam; palavras=${toks.size}")
        val per = 24; val from = (page - 1) * per
        if (from >= found.size) return PageResult(emptyList(), null)
        return PageResult(found.drop(from).take(per), if (from + per < found.size) mdNext(q, page + 1) else null)
    }

    // ----- Nozomi.la -----
    private fun nozomiList(url: String): Pair<String, Int>? {
        if (hostOf(url) != "nozomi.la") return null
        val path = url.substringAfter("nozomi.la").substringBefore('?')
        if (path.isBlank() || path == "/" || path.startsWith("/index")) return "" to 1
        Regex("^/(?:tag|artist|character|series)/(.+)-(\\d+)\\.html$").find(path)?.let { return java.net.URLDecoder.decode(it.groupValues[1], "UTF-8") to it.groupValues[2].toInt() }
        return null
    }
    private fun nozomiPath(id: Long): String { val s = id.toString().padStart(3, '0'); return s.last() + "/" + s.takeLast(3).take(2) + "/" + s }
    private fun nozomiImage(dataId: String, type: String): String {
        val d = dataId.padStart(3, '0'); val p = d.last() + "/" + d.takeLast(3).take(2) + "/" + d
        return if (type.equals("gif", true)) "https://g.nozomi.la/$p.gif" else "https://w.nozomi.la/$p.webp"
    }
    private fun nozomiPost(id: Long): JSONObject? = try { JSONObject(text("https://j.nozomi.la/post/" + nozomiPath(id) + ".json", "https://nozomi.la/")) } catch (e: Exception) { null }
    private fun nozomiPage(q: String, page: Int): PageResult {
        val per = 24; val tag = q.trim().replace(' ', '_')
        val idx = if (tag.isBlank()) "https://n.nozomi.la/index.nozomi" else "https://n.nozomi.la/nozomi/" + enc(tag) + ".nozomi"
        val list = ids(idx, page, per, "https://nozomi.la/")
        val posts = list.map { id -> pool.submit(Callable { id to nozomiPost(id) }) }.mapNotNull { try { it.get() } catch (e: Exception) { null } }
        val hits = posts.mapNotNull { (id, j) ->
            if (j == null) return@mapNotNull null
            val img = j.optJSONArray("imageurls")?.optJSONObject(0) ?: return@mapNotNull null
            val url = nozomiImage(img.optString("dataid"), img.optString("type"))
            fun names(k: String) = (0 until (j.optJSONArray(k)?.length() ?: 0)).mapNotNull { i -> j.optJSONArray(k)?.optJSONObject(i)?.let { o -> o.optString("tagname_display").ifBlank { o.optString("tagname") } }?.takeIf { it.isNotBlank() } }
            val title = (names("character").take(2) + names("copyright").take(1)).joinToString(" · ").ifBlank { "Imagem $id" }
            Net.noteImageRef(url, "https://nozomi.la/")
            Hit(title, "https://nozomi.la/post/$id.html", url, true, Kind.IMAGE, names("artist").firstOrNull(), emptyList())
        }
        val next = if (list.size >= per) SCHEME + "nozomi/search?q=" + enc(q) + "&page=" + (page + 1) else null
        return PageResult(hits, next)
    }

    // ----- Hitomi.la -----
    private val hitomiKinds = listOf("artist", "group", "series", "character", "type")
    /** Endereço de lista do Hitomi (index-portuguese.html?page=800, /artist/x-all.html...) -> caminho do índice e página. */
    private fun hitomiList(url: String): Pair<String, Int>? {
        if (hostOf(url) != "hitomi.la") return null
        val path = url.substringAfter("hitomi.la").substringBefore('?'); val pg = Regex("[?&]page=(\\d+)").find(url)?.groupValues?.get(1)?.toIntOrNull() ?: 1
        Regex("^/index-([a-z]+)\\.html$").find(path)?.let { return "/index-" + it.groupValues[1] + ".nozomi" to pg }
        Regex("^/(artist|group|series|character|type|tag)/(.+)-([a-z]+)\\.html$").find(path)?.let { return "/" + it.groupValues[1] + "/" + it.groupValues[2] + "-" + it.groupValues[3] + ".nozomi" to pg }
        return null
    }
    private fun hitomiSearch(q: String, page: Int): PageResult {
        val t = q.trim().lowercase()
        if (t.isBlank()) return hitomiPageOf("/index-all.nozomi", page, searchNext(q))
        val m = Regex("^(artist|group|series|character|type|language|tag|female|male):(.+)$").find(t)
        val tries: List<String> = if (m != null) {
            val k = m.groupValues[1]; val v = enc(m.groupValues[2].trim().replace(' ', '_')).replace("%3A", ":")
            when (k) { "language" -> listOf("/index-$v.nozomi"); "tag" -> listOf("/tag/$v-all.nozomi"); "female", "male" -> listOf("/tag/$k:$v-all.nozomi"); else -> listOf("/$k/$v-all.nozomi") }
        } else { val v = enc(t.replace(' ', '_'))   // palavra solta: tenta série, personagem, artista, grupo e tag, e fica com a primeira que existe
            listOf("/series/$v-all.nozomi", "/character/$v-all.nozomi", "/artist/$v-all.nozomi", "/group/$v-all.nozomi", "/tag/female:$v-all.nozomi", "/tag/male:$v-all.nozomi", "/tag/$v-all.nozomi") }
        for (p in tries) { val r = hitomiPageOf(p, page, searchNext(q)); if (r.hits.isNotEmpty()) return r }
        return PageResult(emptyList(), null)
    }
    private fun searchNext(q: String): (Int) -> String? = { n -> SCHEME + "hitomi/search?q=" + enc(q) + "&page=" + n }
    private fun hitomiPageOf(nozomiPath: String, page: Int, nextOf: (Int) -> String?): PageResult {
        val per = 25
        val list = ids(LTN + nozomiPath, page, per, "https://hitomi.la/")
        val blocks = list.map { id -> pool.submit(Callable { id to try { text("$LTN/galleryblock/$id.html", "https://hitomi.la/") } catch (e: Exception) { "" } }) }.mapNotNull { try { it.get() } catch (e: Exception) { null } }
        val hits = blocks.mapNotNull { (id, html) ->
            if (html.isBlank()) return@mapNotNull null
            val d = org.jsoup.Jsoup.parse(html, "https://hitomi.la/")
            val a = d.selectFirst("h1.lillie a, h1 a") ?: return@mapNotNull null
            val img = d.selectFirst("picture img, img")
            var th = img?.attr("data-src").orEmpty().ifBlank { img?.attr("src").orEmpty() }.ifBlank { d.selectFirst("source")?.attr("data-srcset").orEmpty().substringBefore(' ') }
            if (th.startsWith("//")) th = "https:$th"
            Net.noteImageRef(th, "https://hitomi.la/")
            Hit(a.text().trim().ifBlank { "Galeria $id" }, a.absUrl("href").ifBlank { "https://hitomi.la/galleries/$id.html" }, th.takeIf { it.startsWith("http") }, true, Kind.COMIC,
                d.selectFirst("div.artist-list a")?.text()?.trim(), emptyList())
        }
        val next = if (list.size >= per) nextOf(page + 1) else null
        return PageResult(hits, next)
    }

    /** Páginas de uma galeria do Hitomi: tabela de hashes (galleries/ID.js) + regra de endereço do gg.js. */
    private fun hitomiPages(url: String): List<String>? {
        val id = Regex("(?:-|/reader/|/galleries/)(\\d{3,})\\.html").find(url.substringBefore('?'))?.groupValues?.get(1) ?: return null
        val js = text("$LTN/galleries/$id.js", "https://hitomi.la/"); if (js.isBlank()) return null
        val files = JSONObject(js.substringAfter("=").trim().trimEnd(';')).optJSONArray("files") ?: return null
        val gg = text("$LTN/gg.js", "https://hitomi.la/"); if (gg.isBlank()) return null
        val base = Regex("b:\\s*'([^']*)'").find(gg)?.groupValues?.get(1) ?: return null
        val defaultO = Regex("var o\\s*=\\s*(\\d)").find(gg)?.groupValues?.get(1)?.toInt() ?: 0
        val tbl = HashMap<Int, Int>()   // m(g): "case N:" seguidos de "o = 1/0;" — monta a tabela
        run {
            val pend = ArrayList<Int>()
            for (t in Regex("case\\s+(\\d+):|o\\s*=\\s*(\\d);").findAll(gg.substringAfter("switch").substringBefore("return o"))) {
                if (t.groupValues[1].isNotEmpty()) pend += t.groupValues[1].toInt() else { val v = t.groupValues[2].toInt(); pend.forEach { tbl[it] = v }; pend.clear() }
            }
        }
        val out = ArrayList<String>()
        for (i in 0 until files.length()) {
            val h = files.getJSONObject(i).optString("hash"); if (h.length < 3) continue
            val g = h.takeLast(1) + h.takeLast(3).take(2)
            val gi = g.toInt(16)
            val sub = "w" + (1 + (tbl[gi] ?: defaultO))
            out += "https://$sub.gold-usergeneratedcontent.net/$base$gi/$h.webp".also { Net.noteImageRef(it, "https://hitomi.la/") }
        }
        return out.takeIf { it.isNotEmpty() }
    }

    // ----- Madara (224 sites do Mihon): a lista de capítulos chega por AJAX -----
    private fun madaraId(d: Document): String? =
        d.selectFirst("[id^=manga-chapters-holder]")?.attr("data-id")?.takeIf { it.isNotBlank() }
            ?: d.selectFirst("input.rating-post-id")?.attr("value")?.takeIf { it.isNotBlank() }
            ?: d.selectFirst("a[data-post]")?.attr("data-post")?.takeIf { it.isNotBlank() }
            ?: Regex("[?&]p=(\\d+)").find(d.selectFirst("link[rel=shortlink]")?.attr("href").orEmpty())?.groupValues?.get(1)
            ?: d.selectFirst("#manga-reading-nav-head[data-id]")?.attr("data-id")?.takeIf { it.isNotBlank() }
    private fun ajaxPost(url: String, form: Map<String, String>, referer: String): Document? = try {
        val body = FormBody.Builder().apply { form.forEach { (k, v) -> add(k, v) } }.build()
        Net.http.newCall(Request.Builder().url(url).header("User-Agent", Net.UA).header("Referer", referer).header("X-Requested-With", "XMLHttpRequest").post(body).build()).execute().use { r ->
            if (!r.isSuccessful) null else {
                val t = r.body?.string().orEmpty().trim()
                val html = if (t.startsWith("{")) { val j = JSONObject(t); j.optJSONObject("data")?.optString("html")?.takeIf { it.isNotBlank() } ?: j.optString("html") } else t
                if (html.isBlank()) null else org.jsoup.Jsoup.parse(html, referer)
            }
        }
    } catch (e: Exception) { null }
    /** Página da obra num site Madara, com a lista de capítulos ainda vazia -> pede a lista ao servidor, como a extensão do Mihon faz. */
    fun madaraChapters(d: Document, pageUrl: String): Document? {
        val madara = d.selectFirst("[id^=manga-chapters-holder], .wp-manga-chapter, script#wp-manga-js-extra, input.rating-post-id") != null || d.html().contains("wp-manga")
        if (!madara) return null
        val origin = pageUrl.substringBefore("://") + "://" + pageUrl.substringAfter("://").substringBefore('/')
        val base = pageUrl.substringBefore('?').trimEnd('/'); val id = madaraId(d)
        val tries = listOf<() -> Document?>(
            { ajaxPost("$base/ajax/chapters/", emptyMap(), pageUrl) },
            { id?.let { ajaxPost("$origin/wp-admin/admin-ajax.php", mapOf("action" to "manga_get_chapters", "manga" to it), pageUrl) } },
            { id?.let { ajaxPost("$origin/wp-admin/admin-ajax.php", mapOf("action" to "wp-manga-get-chapters", "manga_id" to it, "offset" to "0"), pageUrl) } })
        for (t in tries) { val r = t(); if (r != null && r.select("li.wp-manga-chapter a, a[href*=chapter], a[href*=capitulo]").isNotEmpty()) return r }
        return null
    }
    /** MangaThemesia (107 sites): as páginas vêm num script ts_reader.run({"images":[...]}). */
    fun scriptImages(d: Document): List<String>? {
        for (s in d.select("script")) {
            val t = s.data(); if (!t.contains("ts_reader")) continue
            val arr = Regex("\"images\"\\s*:\\s*\\[(.*?)\\]", RegexOption.DOT_MATCHES_ALL).find(t)?.groupValues?.get(1) ?: continue
            val urls = Regex("\"(https?:[^\"]+)\"").findAll(arr).map { it.groupValues[1].replace("\\/", "/") }.toList()
            if (urls.size >= 2) return urls
        }
        return null
    }

    // ----- imagens/páginas de itens de sites conhecidos -----
    /** Imagens de uma obra quando o site tem motor próprio; null = usar o leitor genérico. */
    fun imagesFor(pageUrl: String): List<String>? = try {
        val h = hostOf(pageUrl)
        when {
            h == "hitomi.la" -> hitomiPages(pageUrl)
            h == "nozomi.la" -> Regex("/post/(\\d+)\\.html").find(pageUrl)?.groupValues?.get(1)?.toLongOrNull()?.let { id ->
                nozomiPost(id)?.optJSONArray("imageurls")?.let { a -> (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { o -> nozomiImage(o.optString("dataid"), o.optString("type")).also { u -> Net.noteImageRef(u, "https://nozomi.la/") } } } }?.takeIf { it.isNotEmpty() } }
            else -> null
        }
    } catch (e: Exception) { null }
}

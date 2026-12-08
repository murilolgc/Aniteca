package app.midiahub
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

object Net {
    const val UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124 Mobile Safari/537.36"
    val http: OkHttpClient = OkHttpClient.Builder().followRedirects(true)
        .connectTimeout(12, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS).build()

    fun req(url: String, cookie: String, referer: String? = null): Request =
        Request.Builder().url(url).header("User-Agent", UA).apply {
            if (cookie.isNotBlank()) header("Cookie", cookie)
            if (referer != null) header("Referer", referer)
        }.build()

    fun html(url: String, cookie: String): Document =
        http.newCall(req(url, cookie)).execute().use { Jsoup.parse(it.body!!.string(), it.request.url.toString()) }

    /** Link vivo? Erro de conexão, 404/410/5xx ou redirecionamento para outro domínio = aviso de link obsoleto. */
    fun check(url: String, cookie: String): Health = try {
        http.newCall(req(url, cookie)).execute().use { r ->
            val h0 = url.toHttpUrl().host.removePrefix("www."); val h1 = r.request.url.host.removePrefix("www.")
            when {
                r.code == 404 || r.code == 410 || r.code >= 500 -> Health.Dead("O site respondeu com erro ${r.code}.")
                h0 != h1 -> Health.Moved(r.request.url.toString())
                else -> Health.Ok
            }
        }
    } catch (e: Exception) { Health.Dead("Não foi possível conectar. Veja sua internet; se estiver ok, o link pode ter mudado.") }

    private fun hostOf(u: String): String? = try { u.toHttpUrl().host.removePrefix("www.") } catch (e: Exception) { null }

    /** Modelos de busca possíveis do site, do mais confiável ao menos: OpenSearch, formulário da página, campo sem formulário, padrões comuns. */
    fun discoverSearchTemplates(base: String, cookie: String): List<String> {
        val out = LinkedHashSet<String>()
        val u = base.toHttpUrl()
        val origin = "${u.scheme}://${u.host}" + (if (u.port != 80 && u.port != 443) ":${u.port}" else "")
        val d = try { html(base, cookie) } catch (e: Exception) { null }
        if (d != null) {
            // 1) OpenSearch: o jeito padrão de o site dizer "minha busca é assim"
            d.select("link[rel=search]").firstOrNull { it.attr("type").contains("opensearch", true) }?.absUrl("href")?.takeIf { it.isNotBlank() }?.let { href ->
                try {
                    val xml = http.newCall(req(href, cookie)).execute().use { it.body!!.string() }
                    Jsoup.parse(xml, href, org.jsoup.parser.Parser.xmlParser()).select("Url").firstOrNull { it.attr("type").contains("html", true) }
                        ?.attr("template")?.let { t ->
                            out += t.replace("{searchTerms}", "{q}").replace(Regex("\\{(?!q\\})[^}]*\\}"), "").replace(Regex("[?&][^=&?]+=(?=&|$)"), "")
                        }
                } catch (e: Exception) { }
            }
            // 2) formulário de busca da página (GET)
            val sel = "input[type=search],input[name=s],input[name=q],input[name=search],input[name=query],input[name=keyword],input[name=k],input[name=term],input[name=searchword],input[name=story]"
            val hint = Regex("search|busca|pesquis|procur", RegexOption.IGNORE_CASE)
            val forms = d.select("form").filter { f -> f.select(sel).isNotEmpty() || f.select("input").any { hint.containsMatchIn(it.attr("placeholder")) } }
            for (f in forms.sortedByDescending { it.attr("role") == "search" || hint.containsMatchIn(it.className()) || hint.containsMatchIn(it.id()) }) {
                val fld = f.selectFirst(sel) ?: f.selectFirst("input[type=text],input:not([type])") ?: continue
                val name = fld.attr("name"); if (name.isBlank()) continue
                val action = f.absUrl("action").ifBlank { base }
                val hidden = f.select("input[type=hidden][name]").filter { it.attr("name") != name }
                    .joinToString("") { "&" + URLEncoder.encode(it.attr("name"), "UTF-8") + "=" + URLEncoder.encode(it.attr("value"), "UTF-8") }
                if (!f.attr("method").equals("post", true)) out += action + (if ('?' in action) "&" else "?") + "$name={q}" + hidden
            }
            // 3) campo de busca sem formulário (site com JavaScript): usa o nome do campo em endereços comuns
            d.select(sel).firstOrNull()?.attr("name")?.takeIf { it.isNotBlank() }?.let { n -> out += "$origin/?$n={q}"; out += "$origin/search?$n={q}" }
        }
        // 4) padrões comuns
        listOf("/?s={q}", "/search?q={q}", "/search/{q}", "/?search={q}", "/busca?q={q}", "/pesquisa?q={q}", "/search?keyword={q}",
            "/?q={q}", "/search.php?q={q}", "/search?query={q}", "/?keyword={q}").forEach { out += origin + it }
        return out.toList()
    }

    fun discoverSearch(base: String, cookie: String): String? = try { discoverSearchTemplates(base, cookie).firstOrNull() } catch (e: Exception) { null }

    /**
     * Pesquisa usando a busca do site. Se o modelo guardado não devolver nada parecido com o que você digitou,
     * testa os outros modelos possíveis e guarda o que funcionar.
     */
    fun smartSearch(tpl: String?, base: String, q: String, cookie: String): Pair<PageResult, String?> {
        fun url(t: String) = t.replace("{q}", URLEncoder.encode(q, "UTF-8"))
        fun relevant(p: PageResult) = p.hits.any { Rel.score(q, it.title) > 0 }
        var firstTry: PageResult? = null
        if (tpl != null) {
            val p = try { page(url(tpl), cookie) } catch (e: Exception) { null }
            if (p != null && relevant(p)) return finish(url(tpl), p, cookie) to tpl
            firstTry = p
        }
        val cands = (try { discoverSearchTemplates(base, cookie) } catch (e: Exception) { emptyList() }).filter { it != tpl }.take(10)
        for (t in cands) {
            val p = (try { page(url(t), cookie) } catch (e: Exception) { null }) ?: continue
            if (relevant(p)) return finish(url(t), p, cookie) to t
        }
        val fb = firstTry ?: PageResult(emptyList(), null)
        return (if (tpl != null) finish(url(tpl), fb, cookie) else fb) to tpl
    }

    fun pageLooksAdult(url: String, cookie: String): Boolean = try {
        html(url, cookie).select("meta").any {
            it.attr("name").equals("rating", true) &&
                it.attr("content").lowercase().let { c -> "adult" in c || "mature" in c || "rta-5042" in c }
        }
    } catch (e: Exception) { false }

    private val junkSel = "nav, header, footer, aside, .sidebar, #sidebar, .widget, .menu, .navbar, .related, .popular, .trending, .slider, .carousel, .banner"

    private fun cardTitle(a: Element, img: Element): String {
        a.attr("title").trim().takeIf { it.isNotBlank() }?.let { return it.take(140) }
        val box = a.parent()?.parent()?.takeIf { p -> p.select("a[href]:has(img)").size <= 1 } ?: a.parent()
        box?.selectFirst("h1,h2,h3,h4,h5,h6,[class*=title],[class*=name]")?.text()?.trim()?.takeIf { it.isNotBlank() }?.let { return it.take(140) }
        return img.attr("alt").ifBlank { a.text() }.trim().take(140)
    }
    private val adultBadge = Regex("(\\+\\s?18|\\b18\\s?\\+|\\badult[oa]?s?\\b|hentai|nsfw|\\br-?18\\b|erotic)", RegexOption.IGNORE_CASE)
    private val vidRx = Regex("epis[oó]d|episode|/ep[-_/]?\\d|/watch|/assistir|/video|/anime|/filme|/movie|dublado|legendado|temporada|season|/tv/")
    private val comRx = Regex("cap[ií]tulo|chapter|/cap[-_/]|/ch[-_/]|/manga|/manhwa|/manhua|/comic|/hq[-/]|/webtoon|/ler/|/read|\\bscan")
    private val imgRx = Regex("/image|/img/|/pic|/photo|/foto|/gallery|/galeria|/wallpaper|/posts?/|/pin/|/art/|/gif")

    /** Tipo do resultado (vídeo, quadrinho ou imagem) pelo endereço e título; null se não der para saber. */
    private fun kindOfHit(title: String, href: String): Kind? {
        val t = (href + " " + title).lowercase()
        val v = if (vidRx.containsMatchIn(t)) 2 else 0
        val c = if (comRx.containsMatchIn(t)) 2 else 0
        val i = if (imgExt.containsMatchIn(href) || imgRx.containsMatchIn(t)) 2 else 0
        val m = maxOf(v, c, i); if (m == 0) return null
        if (listOf(v, c, i).count { it == m } > 1) return null
        return if (v == m) Kind.VIDEO else if (c == m) Kind.COMIC else Kind.IMAGE
    }
    private fun cardBox(a: Element): Element {
        val cands = listOfNotNull(a.parent()?.parent(), a.parent())
        return cands.firstOrNull { p -> p.select("a[href]:has(img)").size <= 1 } ?: a
    }

    private fun hitOf(a: Element): Hit? {
        val img = a.selectFirst("img") ?: return null
        val title = cardTitle(a, img).ifBlank { a.absUrl("href").substringBefore('?').trimEnd('/').substringAfterLast('/').replace(Regex("[-_.]+"), " ").trim().ifBlank { "Sem título" } }
        val thumb = img.absUrl("data-src").ifBlank { img.absUrl("data-lazy-src") }.ifBlank { img.absUrl("src") }.ifBlank { null }
        val href = a.absUrl("href")
        val box = cardBox(a)
        val adult = Nsfw.detect(title, href) || adultBadge.containsMatchIn(box.text().take(300)) ||
            box.select("[class*=adult],[class*=nsfw],[class*=mature],[class*=r18],[class*=hentai],[class*=explicit]").isNotEmpty()
        return Hit(title, href, thumb, adult, kindOfHit(title, href))
    }

    /** Acha a lista principal de cards da página (ignora menu, barra lateral, rodapé e destaques). */
    fun cards(d: Document): List<Hit> {
        fun pick(root: Element): List<Hit> {
            val bad = Regex("logo|icon|avatar|flag|banner|sprite")
            val cands = root.select("a[href]:has(img)").filter { a ->
                val h = a.absUrl("href"); val img = a.selectFirst("img")!!
                val src = img.absUrl("data-src").ifBlank { img.absUrl("src") }.lowercase()
                h.isNotBlank() && !h.startsWith("javascript") && !h.endsWith("#") && !bad.containsMatchIn(src)
            }
            if (cands.isEmpty()) return emptyList()
            val count = HashMap<Element, Int>()
            for (a in cands) a.parents().forEach { count[it] = (count[it] ?: 0) + 1 }
            var groups: Map<Element, List<Element>> = LinkedHashMap<Element, MutableList<Element>>().also { m ->
                for (a in cands) { val box = a.parents().firstOrNull { (count[it] ?: 0) >= 3 }; if (box != null) m.getOrPut(box) { mutableListOf() }.add(a) } }
            repeat(3) { // junta "linhas" irmãs da mesma grade
                val byParent = groups.entries.groupBy({ it.key.parent() ?: it.key }, { it.value })
                if (byParent.size < groups.size) groups = byParent.mapValues { e -> e.value.flatten() }
            }
            val mainEl = root.selectFirst("main, [role=main], #main, #content, #primary, .content, .main-content, #page-content")
            val chosen = groups.values.maxByOrNull { it.size }
                ?: (if (mainEl != null) cands.filter { a -> a.parents().any { it === mainEl } }.ifEmpty { cands } else cands)
            return chosen.mapNotNull { hitOf(it) }.distinctBy { it.pageUrl }
        }
        val clean = Jsoup.parse(d.outerHtml(), d.location()); clean.select(junkSel).remove()
        val res = pick(clean).ifEmpty { pick(d) }
        res.forEach { noteRef(it.thumb, d.location()) }
        return res
    }

    private fun bump(url: String): String? {
        Regex("/page/(\\d+)").find(url)?.let { m -> return url.replaceRange(m.groups[1]!!.range, (m.groupValues[1].toInt() + 1).toString()) }
        Regex("[?&](?:page|paged|pg|p)=(\\d+)").find(url)?.let { m -> return url.replaceRange(m.groups[1]!!.range, (m.groupValues[1].toInt() + 1).toString()) }
        return null
    }

    /** Endereço da próxima página: rel=next, botão "próxima", paginação numérica ou número na URL. */
    fun nextPage(d: Document, url: String): String? {
        fun ok(u: String?) = u != null && u.isNotBlank() && u != url && !u.contains("#") && !u.startsWith("javascript")
        d.selectFirst("link[rel=next]")?.absUrl("href").let { if (ok(it)) return it }
        d.selectFirst("a[rel=next]")?.absUrl("href").let { if (ok(it)) return it }
        val rx = Regex("^(pr[óo]xim[ao]?|next|seguinte|older|›|»|>>?|→)", RegexOption.IGNORE_CASE)
        d.select("a[href]").firstOrNull { a ->
            val t = a.text().trim()
            (t.length <= 14 && rx.containsMatchIn(t)) || a.className().split(" ").any { it.equals("next", true) || it.equals("next-page", true) } ||
                a.parent()?.className()?.split(" ")?.any { it.equals("next", true) } == true
        }?.absUrl("href").let { if (ok(it)) return it }
        val cur = d.selectFirst(".pagination .current, .pagination .active, .page-numbers.current, [aria-current=page], .pager .active, .paginate .current")
            ?.text()?.trim()?.toIntOrNull()
        if (cur != null) d.select("a[href]").firstOrNull { it.text().trim() == (cur + 1).toString() }?.absUrl("href").let { if (ok(it)) return it }
        return bump(url).takeIf { ok(it) }
    }

    fun page(url: String, cookie: String): PageResult {
        val d = html(url, cookie)
        return PageResult(cards(d), nextPage(d, d.location().ifBlank { url }))
    }
    /** Se o site não diz qual é a próxima página, testa endereços comuns (page=2, /page/2/...) e vê qual traz resultados novos. */
    private fun guessNext(url: String, first: List<Hit>, cookie: String): String? {
        val seen = first.map { it.pageUrl }.toSet()
        val q = url.substringAfter('?', ""); val base = url.substringBefore('?')
        val cands = if (q.isNotEmpty()) listOf("$url&page=2", "$url&paged=2", base.trimEnd('/') + "/page/2/?" + q, "$url&p=2", "$url&pg=2")
                    else listOf(base.trimEnd('/') + "/page/2/", "$base?page=2")
        for (c in cands) {
            val ok = try { cards(html(c, cookie)).any { it.pageUrl !in seen } } catch (e: Exception) { false }
            if (ok) return c
        }
        return null
    }
    private fun finish(url: String, p: PageResult, cookie: String): PageResult =
        if (p.next == null && p.hits.isNotEmpty()) p.copy(next = guessNext(url, p.hits, cookie)) else p
    fun pageG(url: String, cookie: String): PageResult = finish(url, page(url, cookie), cookie)

    fun search(template: String, q: String, cookie: String): PageResult = pageG(template.replace("{q}", URLEncoder.encode(q, "UTF-8")), cookie)
    /** Abre uma página de listagem (categoria). */
    fun browse(url: String, cookie: String): PageResult = pageG(url, cookie)

    /** Acha links de categoria/gênero/tag na página inicial do site. */
    fun discoverCategories(base: String, cookie: String): List<SiteCat> = try {
        val rx = Regex("(categor|genre|genero|gênero|/tags?/|/cat/|/c/)", RegexOption.IGNORE_CASE)
        html(base, cookie).select("a[href]").mapNotNull { a ->
            val href = a.absUrl("href")
            val name = a.text().trim().replace(Regex("""\s*[\(\[]\d+[\)\]]$"""), "")
            if (href.isBlank() || href.trimEnd('/') == base.trimEnd('/') || !rx.containsMatchIn(href) ||
                name.length !in 2..30 || a.selectFirst("img") != null) null else SiteCat(name, href)
        }.distinctBy { it.url }.distinctBy { it.name.lowercase() }.take(60)
    } catch (e: Exception) { emptyList() }

    class LoginResult(val ok: Boolean, val msg: String, val cookie: String = "")

    private class MemJar : CookieJar {
        val store = mutableListOf<Cookie>()
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            for (c in cookies) { store.removeAll { it.name == c.name && it.domain == c.domain && it.path == c.path }; store += c }
        }
        override fun loadForRequest(url: HttpUrl): List<Cookie> = store.filter { it.matches(url) }
    }

    /** Entra no site com usuário e senha: acha o formulário de login, envia e guarda os cookies da sessão. */
    fun login(base: String, user: String, pass: String): LoginResult = try {
        val jar = MemJar(); val c = http.newBuilder().cookieJar(jar).build()
        val u = base.toHttpUrl()
        val origin = "${u.scheme}://${u.host}" + (if (u.port != 80 && u.port != 443) ":${u.port}" else "")
        var doc: Document? = null; var form: Element? = null
        for (p in listOf(base, "$origin/login", "$origin/wp-login.php", "$origin/signin", "$origin/user/login", "$origin/account/login", "$origin/accounts/login", "$origin/entrar")) {
            val d = try { c.newCall(req(p, "")).execute().use { r -> if (!r.isSuccessful) null else Jsoup.parse(r.body!!.string(), r.request.url.toString()) } } catch (e: Exception) { null }
            if (d == null) continue
            val f = d.select("form").firstOrNull { it.select("input[type=password]").isNotEmpty() }
            if (f != null) { doc = d; form = f; break }
        }
        if (doc == null || form == null) LoginResult(false, "Não achei um formulário de login nesse site. Se o login for por Google/Discord ou por uma tela especial, entre pelo navegador e cole o cookie.")
        else {
            val pw = form.selectFirst("input[type=password]")!!
            val inputs = form.select("input[name]")
            val nameRx = Regex("user|login|email|mail|log|name|account|ident", RegexOption.IGNORE_CASE)
            val userField = inputs.firstOrNull { it.attr("type").lowercase() in listOf("text", "email", "") && nameRx.containsMatchIn(it.attr("name")) }
                ?: inputs.firstOrNull { it.attr("type").lowercase() in listOf("text", "email", "") }
            if (userField == null) LoginResult(false, "Não achei o campo de usuário no formulário de login.")
            else {
                val body = FormBody.Builder()
                val rememberRx = Regex("remember|lembr|keep|stay", RegexOption.IGNORE_CASE)
                for (i in inputs) {
                    val n = i.attr("name"); val t = i.attr("type").lowercase()
                    if (i == userField) body.add(n, user)
                    else if (i == pw) body.add(n, pass)
                    else if (t == "hidden") body.add(n, i.attr("value"))
                    else if (t == "checkbox" && rememberRx.containsMatchIn(n)) body.add(n, i.attr("value").ifBlank { "on" })
                }
                form.selectFirst("input[type=submit][name],button[type=submit][name]")?.let { body.add(it.attr("name"), it.attr("value").ifBlank { "1" }) }
                val action = form.absUrl("action").ifBlank { doc.location() }
                val resp = c.newCall(Request.Builder().url(action).header("User-Agent", UA).header("Referer", doc.location()).post(body.build()).build())
                    .execute().use { r -> Jsoup.parse(r.body?.string() ?: "", r.request.url.toString()) }
                val stillForm = resp.select("input[type=password]").isNotEmpty()
                val outRx = Regex("logout|sair|sign.?out|log.?out|deslogar", RegexOption.IGNORE_CASE)
                val hasLogout = resp.select("a[href]").any { outRx.containsMatchIn(it.attr("href") + " " + it.text()) }
                val cookie = jar.loadForRequest(u).joinToString("; ") { "${it.name}=${it.value}" }
                if (hasLogout || (!stillForm && cookie.isNotBlank())) LoginResult(true, "✓ Login feito. Toque em ⭐ Recomendados na Busca para ver o que tem para você.", cookie)
                else LoginResult(false, "Não deu certo: usuário ou senha incorretos, ou o site pede captcha/verificação em duas etapas, que o app não consegue fazer. Nesse caso, entre pelo navegador e cole o cookie.")
            }
        }
    } catch (e: Exception) { LoginResult(false, "Erro ao tentar entrar: ${e.message}") }

    /** "Recomendados para você": procura na página inicial (já logado) a seção de recomendados/continuar/favoritos. */
    fun recommended(base: String, cookie: String): PageResult {
        val d = html(base, cookie)
        val rx = Regex("recomend|recommended|para voc|for you|sugest|picks|continue|continuar|favorit|minha lista|my list|biblioteca", RegexOption.IGNORE_CASE)
        val heads = d.select("h1,h2,h3,h4,h5,h6,[class*=title],[class*=heading]").filter { it.text().length in 3..60 && rx.containsMatchIn(it.text()) }.take(6)
        for (h in heads) {
            var el: Element? = h
            repeat(4) {
                el = el?.parent()
                val e = el
                if (e != null) {
                    val hits = cards(Jsoup.parse(e.outerHtml(), d.location()))
                    if (hits.size >= 3) return PageResult(hits.take(60), null)
                }
            }
        }
        return PageResult(cards(d), null)
    }

    /** Se o endereço da página de resultados contém o que foi pesquisado, vira um modelo de busca com {q}. */
    fun templateFrom(url: String, q: String): String? {
        val enc = URLEncoder.encode(q, "UTF-8")
        for (v in listOf(enc, enc.replace("+", "%20")).distinct()) {
            val i = url.indexOf(v, ignoreCase = true)
            if (v.isNotBlank() && i >= 0) return url.substring(0, i) + "{q}" + url.substring(i + v.length)
        }
        return null
    }

    /** Página de um item: avisos e etiquetas de conteúdo adulto (rating, gêneros, tags, "18+"), ignorando menu e rodapé. */
    fun itemLooksAdult(url: String, cookie: String): Boolean = try {
        val d = html(url, cookie)
        val meta = d.select("meta").any { it.attr("name").equals("rating", true) && it.attr("content").lowercase().let { x -> "adult" in x || "mature" in x || "rta-5042" in x } }
        val clean = Jsoup.parse(d.outerHtml(), d.location())
        clean.allElements.filter { isJunk(it) }.forEach { try { it.remove() } catch (e: Exception) { } }
        val tags = clean.select("[rel=tag], .tags a, .tag a, .genres a, .genre a, [class*=genero] a, .entry-meta a, .post-categories a, .series-genres a").joinToString(" ") { it.text() }
        val head = d.title() + " " + d.select("meta[name=keywords], meta[name=description], meta[property=og:title]").joinToString(" ") { it.attr("content") }
        meta || Nsfw.detect(tags, head, url) || adultBadge.containsMatchIn(head)
    } catch (e: Exception) { false }

    // ---------- vídeo ----------
    private fun unesc(s: String) = s.replace("\\/", "/").replace("\\u0026", "&").replace("&amp;", "&")
    private val adHost = Regex("doubleclick|googlesyndication|googleadservices|adservice|popads|propeller|exoclick|juicyads|trafficjunky|adsterra|onclickads|clickadu|hilltopads|popcash|a-ads|adnxs|taboola|outbrain|mgid|facebook\\.com|twitter\\.com|disqus|google-analytics|gravatar", RegexOption.IGNORE_CASE)
    fun isAdHost(host: String) = adHost.containsMatchIn(host)
    private val notVideo = Regex("preview|trailer|thumb|sprite|teaser|/ads?/|banner|sample", RegexOption.IGNORE_CASE)
    @Volatile var referer: String? = null
    private val refMap = java.util.concurrent.ConcurrentHashMap<String, String>()   // servidor da imagem -> página onde ela apareceu
    private fun noteRef(imgUrl: String?, ref: String) { val h = imgUrl?.let { hostOf(it) } ?: return; refMap[h] = ref }   // página que está aberta; usada como Referer nas imagens

    val imageClient: OkHttpClient by lazy {
        http.newBuilder().addInterceptor { chain ->
            val r = chain.request(); val b = r.newBuilder().header("User-Agent", UA)
            if (r.header("Referer") == null) b.header("Referer", refMap[r.url.host.removePrefix("www.")] ?: referer ?: (r.url.scheme + "://" + r.url.host + "/"))
            chain.proceed(b.build())
        }.build()
    }

    private fun htmlRef(url: String, cookie: String, referer: String): Document =
        http.newCall(req(url, cookie, referer)).execute().use { Jsoup.parse(it.body!!.string(), it.request.url.toString()) }

    /** Endereços de vídeo achados na página: <video>, meta og:video, e links .mp4/.m3u8 no HTML e nos scripts. */
    private fun streamsIn(d: Document): List<String> {
        val out = LinkedHashSet<String>()
        d.select("video[src], video source[src], source[src][type*=video], source[src][type*=mpegURL]").forEach { out += it.absUrl("src") }
        d.select("meta[property=og:video], meta[property=og:video:url], meta[property=og:video:secure_url], meta[name=twitter:player:stream]").forEach { out += it.attr("content") }
        val h = unesc(d.outerHtml())
        Regex("""https?://[^"'\s<>\\)]+?\.(?:m3u8|mp4|webm)(?:\?[^"'\s<>\\)]*)?""", RegexOption.IGNORE_CASE).findAll(h).forEach { out += it.value }
        Regex("""(?:file|src|source|url|video_url|contentUrl|hls|stream)["']?\s*[:=]\s*["']([^"']+?\.(?:m3u8|mp4|webm)[^"']*)["']""", RegexOption.IGNORE_CASE)
            .findAll(h).forEach { m ->
                val u = m.groupValues[1]
                out += try { java.net.URL(java.net.URL(d.location()), u).toString() } catch (e: Exception) { u }
            }
        return out.filter { it.startsWith("http") && !notVideo.containsMatchIn(it) && !adHost.containsMatchIn(it) }
            .sortedBy { if (it.contains(".m3u8", true)) 1 else 0 }
    }

    /** Entra no link do vídeo e acha o arquivo; se o vídeo estiver num player embutido (iframe), entra nele também. */
    fun resolveVideos(pageUrl: String, cookie: String): List<String> {
        val seen = HashSet<String>()
        fun scan(url: String, ref: String, depth: Int): List<String> {
            if (depth > 2 || !seen.add(url)) return emptyList()
            val ck = if (hostOf(url) == hostOf(pageUrl)) cookie else ""
            val d = try { htmlRef(url, ck, ref) } catch (e: Exception) { return emptyList() }
            val direct = streamsIn(d)
            if (direct.isNotEmpty()) return direct
            val frames = d.select("iframe[src], iframe[data-src]").map { it.absUrl("src").ifBlank { it.absUrl("data-src") } }
                .filter { it.startsWith("http") && !adHost.containsMatchIn(it) }
                .sortedByDescending { Regex("embed|player|video|stream|watch|play", RegexOption.IGNORE_CASE).containsMatchIn(it) }
            for (f in frames.take(4)) { val r = scan(f, url, depth + 1); if (r.isNotEmpty()) return r }
            return emptyList()
        }
        return scan(pageUrl, pageUrl, 0)
    }
    fun resolveVideo(pageUrl: String, cookie: String): String? = resolveVideos(pageUrl, cookie).firstOrNull()

    // ---------- leitor de quadrinhos ----------
    private val junkTok = Regex("^(comments?|comment-?(list|respond|form|area|box|section|wrap|wrapper|container)|comments-(area|section|list|wrap)|disqus.*|sidebar.*|widget.*|ad|ads|advert.*|adsbygoogle|banner.*|popup.*|modal.*|sponsor.*|related.*|recommend.*|avatar.*)$", RegexOption.IGNORE_CASE)
    private fun isJunk(e: Element): Boolean {
        if (e.tagName() in setOf("html", "body", "main")) return false
        if (e.tagName() in setOf("nav", "header", "footer", "aside")) return true
        if (e.className().split(Regex("\\s+")).any { it.isNotBlank() && junkTok.matches(it) }) return true
        return e.id().isNotBlank() && junkTok.matches(e.id())
    }
    private val badImg = Regex("avatar|gravatar|logo|icon|emoji|sprite|loading|placeholder|banner|/ads?/|adserver|pixel|badge|button|spinner|blank\\.|1x1", RegexOption.IGNORE_CASE)
    private val imgExt = Regex("\\.(jpe?g|png|webp|gif)(\\?.*)?$", RegexOption.IGNORE_CASE)

    private fun imgUrl(img: Element): String {
        for (a in listOf("data-src", "data-lazy-src", "data-original", "data-url", "data-cfsrc", "src")) {
            val v = img.absUrl(a); if (v.isNotBlank() && !v.startsWith("data:")) return v
        }
        for (a in listOf("data-srcset", "srcset")) {
            val last = img.attr(a).split(",").map { it.trim().substringBefore(" ") }.lastOrNull { it.isNotBlank() }
            if (last != null) { val v = try { java.net.URL(java.net.URL(img.baseUri()), last).toString() } catch (e: Exception) { "" }; if (v.isNotBlank()) return v }
        }
        return ""
    }
    private fun pageImg(img: Element, pageHost: String?): Boolean {
        val u = imgUrl(img); if (u.isBlank() || badImg.containsMatchIn(u)) return false
        if ((img.attr("width").toIntOrNull() ?: 9999) < 150 || (img.attr("height").toIntOrNull() ?: 9999) < 150) return false
        val w = img.attr("width").toIntOrNull(); val h = img.attr("height").toIntOrNull()
        if (w != null && h != null && h > 0) {
            if (w.toDouble() / h > 3.2) return false                                   // faixa larga = banner
            if ((w == 300 && h == 250) || (w == 336 && h == 280) || (w == 160 && h == 600) || (w == 120 && h == 600)) return false
        }
        if (Regex("\\b(ads?|advert|banner|sponsor|publicidade|propaganda)\\b", RegexOption.IGNORE_CASE).containsMatchIn(img.attr("alt") + " " + img.className())) return false
        val a = img.parents().firstOrNull { it.tagName() == "a" }
        if (a != null) { val href = a.absUrl("href"); val h = hostOf(href); if (h != null && h != pageHost && !imgExt.containsMatchIn(href)) return false }  // link para outro site = anúncio
        return true
    }
    private fun mainGroup(cands: List<Element>): List<Element> {
        val count = HashMap<Element, Int>()
        for (a in cands) a.parents().forEach { count[it] = (count[it] ?: 0) + 1 }
        var groups: Map<Element, List<Element>> = LinkedHashMap<Element, MutableList<Element>>().also { m ->
            for (a in cands) { val box = a.parents().firstOrNull { (count[it] ?: 0) >= 3 }; if (box != null) m.getOrPut(box) { mutableListOf() }.add(a) } }
        repeat(3) {
            val byParent = groups.entries.groupBy({ it.key.parent() ?: it.key }, { it.value })
            if (byParent.size < groups.size) groups = byParent.mapValues { e -> e.value.flatten() }
        }
        return groups.values.maxByOrNull { it.size } ?: cands
    }

    /** Páginas do capítulo: só as imagens da área de leitura, sem anúncios, pop-ups, comentários ou miniaturas. */
    fun resolvePages(pageUrl: String, cookie: String): List<String> =
        pagesFrom(html(pageUrl, cookie), pageUrl).also { l -> l.forEach { noteRef(it, pageUrl) } }

    /** Página de imagem: a(s) imagem(ns) principal(is). Galeria com várias imagens vira lista; senão, só a melhor (original, imagem grande ou og:image). */
    fun resolveImages(pageUrl: String, cookie: String): List<String> {
        val d = html(pageUrl, cookie)
        val gallery = pagesFrom(d, pageUrl)
        val out = if (gallery.size >= 2) gallery else listOfNotNull(bestImage(d, pageUrl) ?: gallery.firstOrNull())
        out.forEach { noteRef(it, pageUrl) }
        return out
    }

    private fun dirOf(u: String) = u.substringBefore('?').substringBeforeLast('/')

    /** Anúncios costumam vir de outra pasta/servidor: fica com a pasta que concentra a maioria das imagens (as páginas do capítulo). */
    private fun byDir(urls: List<String>): List<String> {
        if (urls.size < 4) return urls
        val best = urls.groupBy { dirOf(it) }.maxByOrNull { it.value.size }!!.value
        return if (best.size >= 3 && best.size >= urls.size * 0.5) best else urls
    }

    /** Endereços de imagem escritos em scripts (leitores que montam as páginas por JavaScript): fica com a maior pasta. */
    private fun scriptImages(html: String): List<String> {
        val h = unesc(html)
        val urls = Regex("""https?://[^"'\s<>\\)]+?\.(?:jpe?g|png|webp)(?:\?[^"'\s<>\\)]*)?""", RegexOption.IGNORE_CASE).findAll(h)
            .map { it.value }.filter { !badImg.containsMatchIn(it) }.distinct().toList()
        if (urls.size < 3) return emptyList()
        val best = urls.groupBy { dirOf(it) }.maxByOrNull { it.value.size }!!.value
        return if (best.size >= 3) best else emptyList()
    }

    private fun pagesFrom(d: Document, pageUrl: String): List<String> {
        val host = hostOf(pageUrl)
        val clean = Jsoup.parse(d.outerHtml(), d.location())
        clean.allElements.filter { isJunk(it) }.forEach { try { it.remove() } catch (e: Exception) { } }
        val known = listOf("#readerarea img", ".reading-content img", ".chapter-content img", "#chapter-container img", ".read-container img", "#imgs img",
            ".container-chapter-read img", ".reader-area img", ".chapter-images img", ".page-break img", "[class*=reader] img", "[id*=reader] img", "[class*=chapter] img", ".entry-content img")
        var dom: List<String> = emptyList()
        for (sel in known) {
            val l = clean.select(sel).filter { pageImg(it, host) }
            if (l.size >= 3) { dom = l.map { imgUrl(it) }.distinct(); break }
        }
        if (dom.isEmpty()) {
            val cands = clean.select("img").filter { pageImg(it, host) }
            val main = if (cands.size >= 3) mainGroup(cands) else cands
            dom = main.map { imgUrl(it) }.distinct()
        }
        dom = byDir(dom)
        val scr = scriptImages(d.outerHtml())
        return if (scr.size > dom.size * 1.3) scr else dom      // usa a lista do script quando ela é mais completa
    }

    fun pagesFromHtml(html: String, url: String): List<String> =
        pagesFrom(Jsoup.parse(html, url), url).also { l -> l.forEach { noteRef(it, url) } }

    /** Melhor imagem de uma página (link "original", imagem grande, og:image). */
    private fun bestImage(d: Document, pageUrl: String): String? {
        val host = hostOf(pageUrl)
        val rx = Regex("original|full|download|baixar|tamanho|resolution|resolução", RegexOption.IGNORE_CASE)
        val orig = d.select("a[href]").filter { imgExt.containsMatchIn(it.absUrl("href")) && (rx.containsMatchIn(it.text()) || rx.containsMatchIn(it.className()) || rx.containsMatchIn(it.id())) }.map { it.absUrl("href") }
        val mains = d.select("img#image, img#main-image, img.main-image, img[class*=full], img[class*=large], img[class*=main], img[itemprop=image], figure img, article img, .reader img, #reader img, #viewer img")
            .filter { pageImg(it, host) }.map { imgUrl(it) }
        val metas = d.select("meta[property=og:image], meta[property=og:image:secure_url], meta[name=twitter:image], link[rel=image_src]")
            .map { it.attr("content").ifBlank { it.absUrl("href") } }
        return (orig + mains + metas).filter { it.startsWith("http") && !badImg.containsMatchIn(it) }.firstOrNull()
    }

    /** Leitor que mostra uma imagem por página: segue o "próximo" dentro do mesmo capítulo e junta as imagens. */
    fun collectPaged(pageUrl: String, cookie: String): List<String> {
        val out = LinkedHashSet<String>()
        fun stem(u: String) = u.substringBefore('?').replace(Regex("\\d+/?$"), "")
        var cur = pageUrl
        repeat(80) {
            val d = try { html(cur, cookie) } catch (e: Exception) { return out.toList() }
            val img = bestImage(d, cur) ?: return out.toList()
            if (!out.add(img)) return out.toList()
            val next = nextPage(d, cur) ?: return out.toList()
            val same = stem(next) == stem(cur) || next.contains("page=") || next.contains("/page/")
            if (!same || next == cur) return out.toList()
            cur = next
        }
        return out.toList()
    }

    // ---------- séries: episódios dentro da página ----------
    /** Página de série (sem vídeo, só uma lista): acha os links de episódio/capítulo e ordena pelo número. */
    fun episodes(pageUrl: String, cookie: String): List<Episode> = episodesFrom(html(pageUrl, cookie), pageUrl)

    fun episodesFromHtml(html: String, url: String): List<Episode> = episodesFrom(Jsoup.parse(html, url), url)

    private fun episodesFrom(d: Document, pageUrl: String): List<Episode> {
        val clean = Jsoup.parse(d.outerHtml(), d.location())
        clean.allElements.filter { isJunk(it) }.forEach { try { it.remove() } catch (e: Exception) { } }
        val epRx = Regex("(?:epis[oó]dio|episode|\\bep\\b|cap[ií]tulo|\\bcap\\b|chapter|\\bch\\b)[\\s._#:-]*0*(\\d+(?:[.,]\\d+)?)", RegexOption.IGNORE_CASE)
        val tailRx = Regex("(?:^|[/_-])0*(\\d{1,4})/?$")
        val host = hostOf(pageUrl)
        val cands = clean.select("a[href]").filter { a ->
            val h = a.absUrl("href"); val t = a.text().trim()
            h.isNotBlank() && !h.endsWith("#") && !h.startsWith("javascript") && hostOf(h) == host && h.trimEnd('/') != pageUrl.trimEnd('/') &&
                t.length in 1..120 && !h.contains("/page/") && !h.contains("page=") &&
                (epRx.containsMatchIn(t) || epRx.containsMatchIn(h) ||
                    (tailRx.containsMatchIn(h.substringBefore('?')) && t.any { it.isLetter() } && t.any { it.isDigit() } && t.length <= 60))
        }
        if (cands.size < 2) return emptyList()
        val main = if (cands.size >= 3) mainGroup(cands) else cands
        fun num(t: String, h: String): Double? =
            epRx.find(t)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull()
                ?: epRx.find(h)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull()
                ?: tailRx.find(h.substringBefore('?'))?.groupValues?.get(1)?.toDoubleOrNull()
        val eps = main.map { a -> val t = a.text().trim(); val h = a.absUrl("href"); Episode(t, h, num(t, h)) }.distinctBy { it.url }
        if (eps.size < 2) return emptyList()
        return eps.sortedWith(compareBy({ it.number == null }, { it.number ?: 0.0 }))
    }

    // ---------- análise do site: tipo e conteúdo adulto pelos primeiros resultados ----------
    fun analyze(base: String, cookie: String): Analysis {
        val d = try { html(base, cookie) } catch (e: Exception) { return Analysis(null, false) }
        val hits = cards(d).take(24)
        val rxV = Regex("anime|epis[oó]d|episode|/ep[-_/]|watch|assistir|video|filme|movie|s[eé]rie|temporada|season|/embed", RegexOption.IGNORE_CASE)
        val rxC = Regex("manga|manhwa|manhua|comic|hq[-/s]|quadrinho|webtoon|chapter|cap[ií]tulo|/cap[-_/]|scan|/series/", RegexOption.IGNORE_CASE)
        val rxI = Regex("\\.(jpe?g|png|gif|webp)(\\?|$)|/posts?/|/gallery|/galeria|wallpaper|/image|/pic|/photo|/foto|page=post|/art/", RegexOption.IGNORE_CASE)
        var v = 0; var c = 0; var im = 0; var adultN = 0
        for (h in hits) {
            val t = h.pageUrl + " " + h.title
            if (rxV.containsMatchIn(t)) v++
            if (rxC.containsMatchIn(t)) c++
            if (rxI.containsMatchIn(h.pageUrl)) im++
            if (Nsfw.detect(h.pageUrl, h.title)) adultN++
        }
        val site = base + " " + d.title()
        if (rxV.containsMatchIn(site)) v += 3
        if (rxC.containsMatchIn(site)) c += 3
        if (rxI.containsMatchIn(site)) im += 2
        val kind = listOf(Kind.VIDEO to v, Kind.COMIC to c, Kind.IMAGE to im).maxByOrNull { it.second }?.takeIf { it.second > 0 }?.first
        val meta = d.select("meta").any { it.attr("name").equals("rating", true) && it.attr("content").lowercase().let { x -> "adult" in x || "mature" in x || "rta-5042" in x } }
        val adult = meta || Nsfw.detect(base, d.title()) || adultN >= maxOf(2, hits.size / 4)
        return Analysis(kind, adult)
    }
}

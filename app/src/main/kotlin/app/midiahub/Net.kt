package app.midiahub
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

object Net {
    const val UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124 Mobile Safari/537.36"
    val http: OkHttpClient = OkHttpClient.Builder().followRedirects(true)
        .addInterceptor { chain ->       // bloqueador de anúncios: vale para busca, páginas, miniaturas e downloads
            val h = chain.request().url.host; AdBlock.check(h)
            chain.proceed(chain.request())
        }
        .connectTimeout(12, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS).build()
    /** Para baixar arquivos grandes: aguenta servidores lentos (60 s sem receber nada antes de desistir) e refaz conexões que caem. */
    val dlHttp: OkHttpClient = http.newBuilder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(90, TimeUnit.SECONDS).retryOnConnectionFailure(true).build()

    fun req(url: String, cookie: String, referer: String? = null): Request =
        Request.Builder().url(url).header("User-Agent", UA).apply {
            if (cookie.isNotBlank()) header("Cookie", cookie)
            if (referer != null) header("Referer", referer)
        }.build()

    // ---------- modo renderizado: sites montados por JavaScript ----------
    /** Navegador invisível do app (definido no Android; null no PC): devolve (html pronto, endereço final) ou null. */
    @Volatile var renderer: ((String, String) -> Pair<String, String>?)? = null
    /** Cookies que o navegador do app já tem para o endereço (por exemplo depois de passar um desafio de JavaScript); os motores próprios os reutilizam. */
    @Volatile var cookieProvider: ((String) -> String)? = null
    /** O +18 está liberado no app: o navegador invisível pode confirmar portões de idade ("Habilitar conteúdo adulto"). */
    @Volatile var adultOk: Boolean = false
    /** Como [renderer], mas também clica nos botões de player ("STREAM A", "Servidor 2"...) e deixa os players achados na página. */
    @Volatile var playRenderer: ((String, String) -> Pair<String, String>?)? = null
    fun renderedPlay(url: String, cookie: String): Document? {
        val r = playRenderer ?: return null
        val got = try { r(url, cookie) } catch (e: Exception) { null } ?: return null
        return Jsoup.parse(got.first, got.second.ifBlank { url })
    }
    private val renderCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Document>>()
    /** Página já montada pelo JavaScript (guardada por 5 minutos), ou null se não há navegador, deu erro ou o site pede verificação de robô. */
    fun rendered(url: String, cookie: String): Document? {
        val r = renderer ?: return null
        val now = System.currentTimeMillis()
        renderCache[url]?.let { if (now - it.first < 5 * 60_000L) return it.second }
        val got = try { r(url, cookie) } catch (e: Exception) { null } ?: return null
        val d = Jsoup.parse(got.first, got.second.ifBlank { url })
        if (Regex("verifica[cç][aã]o de seguran[cç]a|checking your browser|just a moment|captcha", RegexOption.IGNORE_CASE).containsMatchIn(d.title() + " " + d.body()?.text()?.take(300))) return null
        renderCache[url] = now to d
        if (renderCache.size > 40) renderCache.entries.removeIf { now - it.value.first > 5 * 60_000L }
        return d
    }

    fun html(url: String, cookie: String): Document =
        http.newCall(req(url, cookie)).execute().use { Jsoup.parse(it.body!!.string(), it.request.url.toString()) }

    // ---------- pedidos de download: se o servidor responde 403, o app troca o "disfarce" do pedido e lembra o que funcionou ----------
    /** Erro de HTTP num download (a central de downloads decide quantas vezes vale tentar de novo, conforme o código). */
    class HttpFail(val code: Int, val host: String = "") : java.io.IOException(if (host.isBlank()) "HTTP $code" else "HTTP $code ($host)")
    /** Endereço do vídeo -> página (ou player embutido) onde ele foi achado: é o Referer que o servidor do vídeo espera. */
    val streamRef = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val hostStrat = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private const val STRATS = 5
    /** Disfarce que está valendo para o servidor desse endereço (0 = o padrão). */
    fun dlStrategy(url: String): Int = hostStrat[hostOf(url) ?: ""] ?: 0
    /** Cabeçalhos que o navegador interno mandou de verdade para o vídeo (por servidor): é o que o servidor do vídeo espera ver no download. */
    private val captured = java.util.concurrent.ConcurrentHashMap<String, Map<String, String>>()
    fun captureHeaders(url: String, headers: Map<String, String>, cookie: String) {
        val h = hostOf(url) ?: return
        val keep = HashMap<String, String>()
        for ((k, v) in headers) if (k.lowercase() in setOf("referer", "origin", "accept", "accept-language")) keep[k] = v
        if (cookie.isNotBlank()) keep["Cookie"] = cookie
        if (keep.isNotEmpty()) { captured[h] = keep; hostStrat.remove(h) }   // começa de novo pelo jeito igual ao do navegador
    }
    private fun baseDomain(h: String) = h.removePrefix("www.").split('.').takeLast(2).joinToString(".")
    /** Mesmo site (ou subdomínio dele)? O cookie de login só vai para servidores do próprio site, nunca para CDN de terceiros. */
    private fun sameSite(a: String, b: String): Boolean {
        val ha = hostOf(a)?.removePrefix("www.") ?: return false; val hb = hostOf(b)?.removePrefix("www.") ?: return false
        return ha == hb || ha.endsWith(".$hb") || hb.endsWith(".$ha") || baseDomain(ha) == baseDomain(hb)
    }
    /**
     * Disfarces (o app troca de um para o próximo quando o servidor responde 403):
     * 0 = os cabeçalhos que o navegador interno mandou (se o vídeo foi achado por ele) ou Referer da página/player onde apareceu (+ Range para retomar);
     * 1 = Referer + Origin, sem Range; 2 = Referer do próprio servidor do arquivo, sem cookie, com "Range: bytes=0-" (alguns só liberam assim);
     * 3 = sem Referer e sem cookie; 4 = Referer sem cookie nenhum (igual ao leitor de imagens do app).
     */
    fun dlReq(url: String, cookie: String, referer: String, strat: Int, range: Long = 0L): Request {
        val s = strat % STRATS
        val b = Request.Builder().url(url).header("User-Agent", UA).header("Accept", "*/*").header("Accept-Language", "pt-BR,pt;q=0.9,en;q=0.8")
        val cap = if (s == 0) captured[hostOf(url) ?: ""] else null
        val ck = when { cap != null -> cap["Cookie"] ?: ""; s >= 2 -> ""; sameSite(url, referer) -> cookie; else -> "" }
        if (ck.isNotBlank()) b.header("Cookie", ck)
        fun origin(u: String): String? = try { val h = u.toHttpUrl(); h.scheme + "://" + h.host + (if (h.port != 80 && h.port != 443) ":${h.port}" else "") } catch (e: Exception) { null }
        when (s) {
            0 -> if (cap != null) cap.forEach { (k, v) -> if (!k.equals("Cookie", true)) b.header(k, v) } else b.header("Referer", referer)
            1 -> { b.header("Referer", referer); origin(referer)?.let { b.header("Origin", it) } }
            2 -> { origin(url)?.let { b.header("Referer", "$it/") }; b.header("Range", "bytes=$range-") }
            3 -> { }
            else -> b.header("Referer", referer)
        }
        if (range > 0 && s == 0) b.header("Range", "bytes=$range-")
        return b.build()
    }
    /** O servidor recusou (401/403/429) com o disfarce [used]: o próximo pedido para esse servidor usa o seguinte. */
    fun dlDenied(url: String, used: Int) { val h = hostOf(url) ?: return; hostStrat.compute(h) { _, cur -> if ((cur ?: 0) == used) (used + 1) % STRATS else cur } }
    /** Deu certo com o disfarce [used]: os próximos downloads desse servidor já começam com ele. */
    fun dlWorked(url: String, used: Int) { val h = hostOf(url) ?: return; if (used != 0 || hostStrat.containsKey(h)) hostStrat[h] = used }

    /** Link vivo? Erro de conexão, 404/410/5xx ou redirecionamento para outro domínio = aviso de link obsoleto. */
    fun check(url: String, cookie: String): Health = if (Social.handles(url)) Health.Ok else try {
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
        Engines.searchTemplates(origin).reversed().forEach { t -> out.remove(t); }   // modelos do perfil do site vão para a frente
        val front = Engines.searchTemplates(origin)
        return (front.take(profileCount(origin)) + out.toList() + front.drop(profileCount(origin))).distinct()
    }

    private fun profileCount(origin: String) = Engines.profile(origin)?.search?.size ?: 0
    fun discoverSearch(base: String, cookie: String): String? = try { if (Social.handles(base)) Social.searchTemplate(base) else discoverSearchTemplates(base, cookie).firstOrNull() } catch (e: Exception) { null }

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

    private val catWord = Regex("^(doujinshi|doujin|manga|manhwa|manhua|comics?|western|image\\s*set|artist\\s*cg|game\\s*cg|non-?h|misc|cosplay|novel|hentai|new|hot|popular|top|raw)$", RegexOption.IGNORE_CASE)
    private val catPath = Regex("/(category|categories|tags?|genres?|types?|parody|parodies|artists?|groups?|languages?|characters?)/", RegexOption.IGNORE_CASE)
    /** Cabeçalho que é só o rótulo da categoria ("Doujinshi", "Manga"), com link para /category/...: não é o nome da obra. */
    private fun isCategoryHeading(h: Element): Boolean {
        val l = h.selectFirst("a[href]")?.absUrl("href") ?: ""
        return catPath.containsMatchIn(l) || catWord.matches(h.text().trim())
    }
    private fun cardTitle(a: Element, img: Element): String {
        a.attr("title").trim().takeIf { it.isNotBlank() }?.let { return it.take(140) }
        val box = a.parent()?.parent()?.takeIf { p -> p.select("a[href]:has(img)").size <= 1 } ?: a.parent()
        val heads = box?.select("h1,h2,h3,h4,h5,h6,[class*=title],[class*=name]")?.filter { it.text().isNotBlank() && !isCategoryHeading(it) }.orEmpty()
        val href = a.absUrl("href").trimEnd('/')
        // o título de verdade costuma ser o cabeçalho cujo link abre a mesma obra do card
        heads.firstOrNull { h -> h.selectFirst("a[href]")?.absUrl("href")?.trimEnd('/') == href }?.text()?.trim()?.let { return it.take(140) }
        heads.firstOrNull()?.text()?.trim()?.let { return it.take(140) }
        return img.attr("alt").ifBlank { a.text() }.trim().take(140)
    }
    private val adultBadge = Regex("(\\+\\s?18|\\b18\\s?\\+|\\badult[oa]?s?\\b|hentai|nsfw|\\br-?18\\b|erotic)", RegexOption.IGNORE_CASE)
    private val vidRx = Regex("epis[oó]d|episode|/ep[-_/]?\\d|/watch|/assistir|/video|/anime|/filme|/movie|dublado|legendado|temporada|season|/tv/")
    private val comRx = Regex("cap[ií]tulo|chapter|/cap[-_/]|/ch[-_/]|/manga|/manhwa|/manhua|/comic|/hq[-/]|/webtoon|/ler/|/read|\\bscan")
    private val imgRx = Regex("/image|/img/|/pic|/photo|/foto|/gallery|/galeria|/wallpaper|/posts?/|/pin/|/art/|/gif")

    /** Tipo do resultado (vídeo, quadrinho ou imagem) pelo endereço e título; null se não der para saber. */
    private fun kindOfHit(title: String, href: String): Kind? {
        val t = (href + " " + title).lowercase()
        val hk = hostKind(href)   // site de anime: vídeo ganha (o nome do site pesa mais que palavras soltas no endereço)
        val v = (if (vidRx.containsMatchIn(t)) 2 else 0) + (if (hk == Kind.VIDEO) 3 else 0)
        val c = (if (comRx.containsMatchIn(t)) 2 else 0) + (if (hk == Kind.COMIC) 3 else 0)
        val i = if (imgExt.containsMatchIn(href) || imgRx.containsMatchIn(t)) 2 else 0
        val m = maxOf(v, c, i); if (m == 0) return null
        if (listOf(v, c, i).count { it == m } > 1) return null
        return if (v == m) Kind.VIDEO else if (c == m) Kind.COMIC else null   // sinal só de imagem: não decide
    }
    private fun cardBox(a: Element): Element {
        val cands = listOfNotNull(a.parent()?.parent(), a.parent())
        return cands.firstOrNull { p -> p.select("a[href]:has(img)").size <= 1 } ?: a
    }

    private fun hitOf(a: Element): Hit? {
        val img = a.selectFirst("img") ?: return null
        val title = cardTitle(a, img).ifBlank { a.absUrl("href").substringBefore('?').trimEnd('/').substringAfterLast('/').replace(Regex("[-_.]+"), " ").trim().ifBlank { "Sem título" } }
        val cands = thumbCandidates(img)
        val thumb = cands.firstOrNull()
        val href = a.absUrl("href")
        val box = cardBox(a)
        val adult = Nsfw.detect(title, href) || NsfwGuard.isAdult(NsfwGuard.textScore(title, href, box.text().take(300)), 0.0) || adultBadge.containsMatchIn(box.text().take(300)) ||
            box.select("[class*=adult],[class*=nsfw],[class*=mature],[class*=r18],[class*=hentai],[class*=explicit]").isNotEmpty()
        return Hit(title, href, thumb, adult, kindOfHit(title, href), authorOf(box), cands.drop(1).take(4))
    }

    private fun resolveUrl(base: String, u: String): String = try { java.net.URL(java.net.URL(base), u).toString() } catch (e: Exception) { u }

    /** Todos os endereços possíveis da miniatura (lazy-load, srcset, <picture>), os que abrem primeiro; sem imagens "data:" de espaço reservado. */
    private fun thumbCandidates(img: Element): List<String> {
        val base = img.baseUri()
        val out = LinkedHashSet<String>()
        listOf("data-src", "data-lazy-src", "data-original", "data-lazy", "src").forEach { at -> img.absUrl(at).takeIf { it.isNotBlank() }?.let { out += it } }
        val sets = ArrayList<Element>(); sets += img; img.parent()?.select("source")?.let { sets += it }
        for (e in sets) for (at in listOf("srcset", "data-srcset")) {
            val urls = e.attr(at).split(",").map { it.trim().substringBefore(' ') }.filter { it.isNotBlank() }.map { resolveUrl(base, it) }
            out += urls.reversed()   // a última do srcset costuma ser a maior
        }
        return out.filter { it.startsWith("http") }
    }

    private val authRx = Regex("""(?:autor|author|artista|artist|criador|escritor|writer)\s*[:：]\s*([^|•·\n]{2,60})""", RegexOption.IGNORE_CASE)
    private val authPrefix = Regex("""^(?:autor(?:es)?|author|by|por|artista|artist)\s*[:：]?\s*""", RegexOption.IGNORE_CASE)
    private val authBad = setOf("admin", "administrator", "administrador", "anonymous", "anonimo", "anônimo", "user", "staff", "moderator", "editor", "site", "unknown", "desconhecido")
    /** Autor do card (campo de autor, rel=author ou "Autor: Nome" no texto); null se o site não mostra. */
    private fun authorOf(box: Element): String? {
        fun clean(t: String) = t.trim().replace(authPrefix, "").trim().trim(',', ';', '-', '|').take(60).takeIf { it.length >= 2 && it.lowercase() !in authBad && it.any { c -> c.isLetter() } }
        val el = box.selectFirst("[itemprop=author], [rel=author], [class*=author], [class*=autor], [class*=artist], [class*=writer], [class*=creator]")
        if (el != null) {
            val t = el.text()
            if (t.length <= 60) { val c = clean(t); if (c != null) return c }
        }
        return authRx.find(box.text().take(500))?.groupValues?.get(1)?.let { clean(it) }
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
            // cartões do mesmo molde (mesma tag e classes) em OUTROS blocos da página também são resultados: pega a página inteira, não só o maior bloco
            val state = Regex("watched|viewed|visited|lazy|loaded|loading|active|selected|hover|focus|new|hd|uhd|premium|live", RegexOption.IGNORE_CASE)
            fun sig(a: Element): String { val b = cardBox(a); return b.tagName() + "." + b.classNames().map { it.substringBefore("--") }.filter { !state.containsMatchIn(it) }.distinct().sorted().joinToString(".") }   // "assistido", "carregando" etc. não mudam o molde
            val sigs = chosen.map { sig(it) }.filter { it.contains('.') }.groupingBy { it }.eachCount().filter { it.value >= 2 }.keys
            val all = if (sigs.isEmpty()) chosen else { val set = chosen.toHashSet(); cands.filter { it in set || sig(it) in sigs } }
            return all.mapNotNull { hitOf(it) }.distinctBy { it.pageUrl }
        }
        val clean = Jsoup.parse(d.outerHtml(), d.location()); clean.select(junkSel).remove(); AdBlock.strip(clean)
        val res = pick(clean).ifEmpty { pick(AdBlock.strip(Jsoup.parse(d.outerHtml(), d.location()))) }.filter { !AdBlock.isAdHit(it.pageUrl, it.thumb) }.let { Content.onlyWorks(it) }   // sem anúncios disfarçados de resultado e sem links de autor/tag/categoria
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

    // ---------- relato manual de erro (botão "Reportar erro"): o modelo da página ----------
    private fun shape(u: String): String = u.substringBefore('?').substringBefore('#').substringAfter("://").split('/').take(3).joinToString("/") { it.replace(Regex("\\d+"), "#") }
    /**
     * Estrutura de uma página SEM o conteúdo dela: moldes de cartão que se repetem, contagem de links/imagens/iframes (só os sites deles),
     * marcas de script (ts_reader, wp-manga, JSON de lista...), rótulos curtos de botões de "ver mais"/player e flags de verificação de robô.
     */
    fun structure(d: Document): JSONObject {
        val o = JSONObject()
        fun safe(f: () -> Any?): Any? = try { f() } catch (e: Exception) { "erro" }
        o.put("html_bytes", d.outerHtml().length)
        o.put("cartoes", safe { d.select("a[href]:has(img)").groupingBy { el -> val b = cardBox(el); b.tagName() + "." + b.classNames().sorted().joinToString(".").take(60) }.eachCount().entries.sortedByDescending { it.value }.take(6).joinToString("; ") { it.key + " x" + it.value } })
        o.put("links", JSONObject().apply {
            put("total", d.select("a[href]").size); put("capitulo_ou_episodio", d.select("a[href*=capitulo], a[href*=chapter], a[href*=episod], a[href*=/ep]").size)
            put("videos", d.select("a[href*=/videos/], a[href*=/video/], a[href*=/watch]").size); put("leitor", d.select("a[href*=/read/], a[href*=/reader/], a[href*=/g/]").size) })
        val imgs = d.select("img")
        o.put("imagens", JSONObject().apply {
            put("total", imgs.size); put("preguicosas", d.select("img[data-src], img[data-lazy-src], img[data-original]").size)
            put("placeholder", imgs.count { Content.isPlaceholder(it.attr("src")) }); put("noscript", d.select("noscript").size)
            put("hosts", imgs.map { hostOf(it.absUrl("src").ifBlank { it.absUrl("data-src") }) }.filter { it.isNotBlank() }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(4).joinToString(", ") { it.key + " x" + it.value }) })
        o.put("iframes", d.select("iframe[src], iframe[data-src]").map { hostOf(it.absUrl("src").ifBlank { it.absUrl("data-src") }) }.filter { it.isNotBlank() }.distinct().take(8))
        val scripts = d.select("script").joinToString("\n") { it.data().take(40000) }
        o.put("scripts", JSONObject().apply {
            put("total", d.select("script").size)
            for (k in listOf("ts_reader", "wp-manga", "pageURL", "initials", "__NEXT_DATA__", "__NUXT__", "jwplayer", "m3u8", "turnstile", "cf-chl", "recaptcha")) put(k, scripts.contains(k)) })
        val label = Regex("^(ver|mostrar|exibir|carregar|load|show|view|see|expandir|expand|stream|play|player|server|servidor|assistir|watch|habilitar|next|pr[oó]xim|more|mais|read|ler|download).{0,25}$", RegexOption.IGNORE_CASE)
        o.put("botoes", d.select("a, button, [role=button]").map { it.text().trim() }.filter { it.length in 3..30 && label.matches(it) }.distinct().take(12))
        o.put("miniaturas_numeradas", safe { Content.numberedThumbs(Content.clean(d)).size })
        o.put("paginas_declaradas", safe { Content.declaredPages(d) })
        val head = (d.title() + " " + d.body()?.text()?.take(400).orEmpty())
        o.put("verificacao_de_robo", Regex("verifica[cç][aã]o de seguran[cç]a|checking your browser|just a moment|captcha|conte[uú]do adulto|maior de 18", RegexOption.IGNORE_CASE).containsMatchIn(head))
        o.put("containers", d.select("main, article, #content, .content, #primary, .reader, .gallery").take(4).map { it.tagName() + "." + it.classNames().sorted().joinToString(".").take(50) })
        return o
    }
    /** Modelo completo do relato: estrutura da página + o que o app conseguiu ler dela (quantos episódios/páginas/vídeos e o formato dos endereços). */
    fun reportModel(pageUrl: String, cookie: String, kind: Kind, srcInfo: String): String {
        val o = JSONObject(); o.put("pagina", pageUrl); o.put("tipo", kind.name); o.put("fonte", srcInfo)
        val doc = try { html(pageUrl, cookie).also { o.put("http", "ok") } } catch (e: Exception) { o.put("http", e.javaClass.simpleName + ": " + (e.message ?: "").take(120)); null }
        if (doc != null) o.put("estrutura", structure(doc))
        val lido = JSONObject()
        fun <T> tryRun(name: String, f: () -> T, show: (T) -> Any?) { try { lido.put(name, show(f())) } catch (e: Exception) { lido.put(name, "erro: " + e.javaClass.simpleName + " " + (e.message ?: "").take(80)) } }
        tryRun("episodios", { episodes(pageUrl, cookie) }) { it.size }
        when (kind) {
            Kind.VIDEO -> tryRun("videos", { resolveVideos(pageUrl, cookie) }) { l -> JSONObject().put("quantidade", l.size).put("formato", l.take(3).map { shape(it) }) }
            Kind.COMIC -> tryRun("paginas", { resolvePages(pageUrl, cookie) }) { l -> JSONObject().put("quantidade", l.size).put("formato", l.take(3).map { shape(it) }).put("repetidas", l.size - l.map { Content.imageKey(it) }.distinct().size) }
            Kind.IMAGE -> tryRun("imagens", { resolveImages(pageUrl, cookie) }) { l -> JSONObject().put("quantidade", l.size).put("formato", l.take(3).map { shape(it) }) }
        }
        o.put("lido", lido)
        return o.toString()
    }

    fun page(url: String, cookie: String): PageResult {
        Social.page(url)?.let { return it }   // Reddit, X e TikTok têm leitor próprio
        Engines.page(url)?.let { return it }  // Hitomi e Nozomi (sites montados por JavaScript) têm motor próprio
        val d = html(url, cookie)
        val here = d.location().ifBlank { url }
        val prof = Engines.profile(here)
        var own = prof?.let { Engines.cards(it, d) }.orEmpty()   // seletores do site, quando conhecidos
        if (own.isEmpty()) own = Engines.scriptCards(d, here)     // sites que trazem a lista num JSON do script (ex.: XHamster)
        val byLink = Engines.videoLinkCards(d, here)                // lista montada aos poucos: os cartões de baixo ainda não têm imagem, só o link
        if (byLink.size > own.size) own = byLink
        if (own.isNotEmpty()) { own.forEach { noteRef(it.thumb, here) }; return PageResult(own, (prof?.let { Engines.nextByProfile(it, d) } ?: nextPage(d, here)) ?: Engines.guessNext(here, own.size)) }
        val gen = cards(d)
        if (gen.size in 1..16 && nextPage(d, here) == null && Engines.guessNext(here, gen.size) == null) rendered(here, cookie)?.let { rd ->   // lista curta e sem "próxima": pode ser rolagem infinita; rola/clica e compara
            val rh = rd.location().ifBlank { here }; val c = cards(rd)
            if (c.size > gen.size) { c.forEach { noteRef(it.thumb, rh) }; return PageResult(c, nextPage(rd, rh) ?: Engines.guessNext(rh, c.size)) }
        }
        if (gen.isEmpty()) rendered(here, cookie)?.let { rd ->   // nada no HTML puro: tenta com o JavaScript rodado
            val rh = rd.location().ifBlank { here }
            val rp = Engines.profile(rh)
            val c = rp?.let { Engines.cards(it, rd) }?.takeIf { it.isNotEmpty() } ?: cards(rd)
            if (c.isNotEmpty()) { c.forEach { noteRef(it.thumb, rh) }; return PageResult(c, nextPage(rd, rh) ?: Engines.guessNext(rh, c.size)) }
        }
        return PageResult(gen, nextPage(d, here) ?: Engines.guessNext(here, gen.size))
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
        if (Social.handles(url) || Engines.handles(url)) p else if (p.next == null && p.hits.isNotEmpty()) p.copy(next = guessNext(url, p.hits, cookie)) else p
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
    fun isAdHost(host: String) = AdBlock.enabled && (adHost.containsMatchIn(host) || AdBlock.isAd(host))
    private val notVideo = Regex("preview|trailer|thumb|sprite|teaser|/ads?/|[-_./]ads?[-_./]|adserver|adsystem|\\bvast\\b|vpaid|preroll|pre-roll|promo|tracking|pixel|imasdk|googleads|advert|sponsor|banner|sample|/bg\\.mp4", RegexOption.IGNORE_CASE)
    private val adCtx = Regex("(^|[-_ ])(ads?|advert\\w*|banner|sponsor\\w*|popup|vast|vpaid|ima|promo|preroll)([-_ ]|$)", RegexOption.IGNORE_CASE)
    /** O elemento está dentro de um bloco de anúncio (classe ou id com "ad", "banner", "sponsor"...)? */
    private fun inAd(e: Element): Boolean =
        adCtx.containsMatchIn(e.className()) || adCtx.containsMatchIn(e.id()) || e.parents().any { p -> adCtx.containsMatchIn(p.className()) || adCtx.containsMatchIn(p.id()) }

    /** Peso de um candidato: duração (m3u8) ou tamanho do arquivo (mp4/webm) em "segundos"; -1 se não deu para medir. Anúncios são curtos. */
    private fun probeWeight(url: String, referer: String, cookie: String): Double = try {
        if (url.contains(".m3u8", true)) {
            fun text(u: String): String = http.newCall(req(u, cookie, referer)).execute().use { r -> if (r.isSuccessful) (r.body?.string() ?: "").take(400_000) else "" }
            var txt = text(url)
            if (txt.contains("#EXT-X-STREAM-INF")) {
                val variant = txt.lines().firstOrNull { it.isNotBlank() && !it.startsWith("#") }
                txt = if (variant == null) "" else text(java.net.URL(java.net.URL(url), variant).toString())
            }
            Regex("#EXTINF:([0-9.]+)").findAll(txt).sumOf { it.groupValues[1].toDoubleOrNull() ?: 0.0 }
        } else {
            var len = http.newCall(req(url, cookie, referer).newBuilder().head().build()).execute().use { it.header("Content-Length")?.toLongOrNull() ?: -1L }
            if (len <= 0) len = http.newCall(req(url, cookie, referer).newBuilder().header("Range", "bytes=0-0").build()).execute()
                .use { it.header("Content-Range")?.substringAfter('/')?.toLongOrNull() ?: -1L }
            if (len > 0) len / 150_000.0 else -1.0   // ≈ segundos a ~1,2 Mbps
        }
    } catch (e: Exception) { -1.0 }

    /** Ordena os candidatos de vídeo: o mais longo/pesado primeiro. Propagandas (curtas) saem quando há um vídeo maior. */
    fun rank(urls: List<String>, referer: String, cookie: String): List<String> {
        val uniq = urls.distinct().take(8)
        if (uniq.size <= 1) return uniq
        val ex = java.util.concurrent.Executors.newFixedThreadPool(4)
        try {
            val futs = uniq.map { u -> ex.submit(java.util.concurrent.Callable { probeWeight(u, referer, cookie) }) }
            val w = futs.map { try { it.get(7, TimeUnit.SECONDS) } catch (e: Exception) { -1.0 } }
            val pairs = uniq.zip(w)
            val best = pairs.maxOf { it.second }
            val kept = if (best >= 120) pairs.filter { it.second < 0 || it.second >= 60 } else pairs
            return kept.sortedByDescending { if (it.second < 0) 30.0 else it.second }.map { it.first }
        } finally { ex.shutdownNow() }
    }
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

    /** O endereço termina em arquivo de vídeo? Aceita a barra antes da "?" (ex.: ..._1080p.mp4/?v-acctoken=...), que sites com link assinado usam. */
    private val videoPathRx = Regex("""\.(?:m3u8|mp4|webm)(?=/?(?:[?#]|$))""", RegexOption.IGNORE_CASE)
    private fun looksVideo(u: String) = videoPathRx.containsMatchIn(u.substringBefore('#').let { x -> if ('?' in x) x.substringBefore('?') + "?" else x })
    /** Altura (p) lida do texto do botão de download ("MP4 720p"): o nome do arquivo nem sempre diz (ex.: ..._360.mp4). */
    val heightHint = java.util.concurrent.ConcurrentHashMap<String, Int>()

    // ---------- players em JavaScript (empacotado, "sources: [...]") e Blogger ----------
    private val packedRx = Regex("""\}\('((?:[^'\\]|\\.)*)',\s*(\d+),\s*(\d+),\s*'((?:[^'\\]|\\.)*)'\.split\('\|'\)""", RegexOption.DOT_MATCHES_ALL)
    private fun radixVal(w: String, base: Int): Int {
        if (w.length > 6) return -1
        var r = 0
        for (ch in w) {
            val v = when { ch in '0'..'9' -> ch - '0'; ch in 'a'..'z' -> ch - 'a' + 10; ch in 'A'..'Z' -> ch - 'A' + 36; else -> return -1 }
            if (v >= base) return -1
            r = r * base + v
        }
        return r
    }
    /** Abre scripts "eval(function(p,a,c,k,e,d)...": o código escondido (onde fica o endereço do vídeo) volta como texto. */
    fun unpackScript(js: String): String {
        if (!js.contains("eval(function(p,a,c,k,e")) return ""
        val out = StringBuilder()
        for (m in packedRx.findAll(js)) {
            val base = m.groupValues[2].toIntOrNull() ?: continue
            val payload = m.groupValues[1].replace("\\'", "'").replace("\\\\", "\\")
            val dict = m.groupValues[4].replace("\\'", "'").split("|")
            out.append(Regex("\\b\\w+\\b").replace(payload) { w -> val i = radixVal(w.value, base); if (i in dict.indices && dict[i].isNotEmpty()) dict[i] else w.value }).append('\n')
        }
        return out.toString()
    }
    private val srcFileFirst = Regex("""\{[^{}]*?["']?(?:file|src)["']?\s*:\s*["']([^"']+)["'][^{}]*?["']?label["']?\s*:\s*["']([^"']*)["'][^{}]*\}""", RegexOption.IGNORE_CASE)
    private val srcLabelFirst = Regex("""\{[^{}]*?["']?label["']?\s*:\s*["']([^"']*)["'][^{}]*?["']?(?:file|src)["']?\s*:\s*["']([^"']+)["'][^{}]*\}""", RegexOption.IGNORE_CASE)
    private val srcOnly = Regex("""["']?(?:file|src)["']?\s*:\s*["'](https?:[^"']+|//[^"']+)["']""", RegexOption.IGNORE_CASE)
    /** Lista "sources: [{file:..., label:'720p'}]" / "player.src([...])" dos players de JavaScript: endereço + qualidade do rótulo (null se não diz). */
    private fun scriptSources(js: String, base: String): List<Pair<String, Int?>> {
        if (!Regex("""sources\s*:|\.src\s*\(|jwplayer|\.setup\s*\(""", RegexOption.IGNORE_CASE).containsMatchIn(js)) return emptyList()
        fun abs(u: String) = try { java.net.URL(java.net.URL(base), u).toString() } catch (e: Exception) { u }
        fun hOf(label: String) = Regex("(\\d{3,4})p", RegexOption.IGNORE_CASE).find(label)?.groupValues?.get(1)?.toIntOrNull()
        val out = LinkedHashMap<String, Int?>()
        srcFileFirst.findAll(js).forEach { m -> out.putIfAbsent(abs(m.groupValues[1]), hOf(m.groupValues[2])) }
        srcLabelFirst.findAll(js).forEach { m -> out.putIfAbsent(abs(m.groupValues[2]), hOf(m.groupValues[1])) }
        if (out.isEmpty()) srcOnly.findAll(js).forEach { m -> out.putIfAbsent(abs(m.groupValues[1]), null) }
        return out.entries.map { it.key to it.value }.filter { it.first.startsWith("http") }
    }
    private fun jsDecode(s: String): String =
        Regex("\\\\u([0-9a-fA-F]{4})").replace(s) { it.groupValues[1].toInt(16).toChar().toString() }.replace("\\/", "/")
    private fun bloggerQuality(f: String): Int? = when (f.trim()) { "7" -> 240; "18" -> 360; "22" -> 720; "37" -> 1080; else -> null }

    /** Vídeo do Blogger (iframe blogger.com/video.g?token=...): lê a lista de streams da página e, se vier vazia, usa a chamada interna do player. */
    fun bloggerVideos(url: String, referer: String): List<String> {
        val body = try { http.newCall(Request.Builder().url(url).header("User-Agent", UA).header("Referer", referer).build()).execute().use { it.body?.string() ?: "" } } catch (e: Exception) { return emptyList() }
        val found = ArrayList<Pair<String, Int?>>()
        if (!body.contains("errorContainer")) {
            body.substringAfter("\"streams\":[", "").substringBefore("]").split("},").forEach { part ->
                val u = part.substringAfter("\"play_url\":\"", "").substringBefore('"')
                if (u.isNotBlank()) found += jsDecode(u) to bloggerQuality(part.substringAfter("\"format_id\":", "").substringBefore('}'))
            }
        }
        if (found.isEmpty()) found += try { bloggerRpc(url, body) } catch (e: Exception) { emptyList() }
        return found.filter { it.first.startsWith("http") }.sortedByDescending { it.second ?: 0 }.map { (u, h) ->
            streamRef[u] = url; if (h != null) heightHint[u] = h; u }
    }
    private fun jsonUnquote(s: String): String = try { org.json.JSONObject("{\"a\":\"" + s + "\"}").getString("a") } catch (e: Exception) { s }
    private fun bloggerRpc(url: String, body: String): List<Pair<String, Int?>> {
        val token = url.toHttpUrl().queryParameter("token") ?: return emptyList()
        val fsid = body.substringAfter("FdrFJe\":\"", "").substringBefore("\"")
        val bl = body.substringAfter("cfb2h\":\"", "").substringBefore("\"")
        val reqid = ((System.currentTimeMillis() / 1000L) % 86400L).toString()
        val rpcUrl = "https://www.blogger.com/_/BloggerVideoPlayerUi/data/batchexecute?rpcids=WcwnYd&source-path=%2Fvideo.g&f.sid=$fsid&bl=$bl&hl=en-US&_reqid=$reqid&rt=c"
        val rb = "f.req=%5B%5B%5B%22WcwnYd%22%2C%22%5B%5C%22$token%5C%22%2C%5C%22%5C%22%2C0%5D%22%2Cnull%2C%22generic%22%5D%5D%5D&".toRequestBody()
        val rpc = http.newCall(Request.Builder().url(rpcUrl).post(rb).header("User-Agent", UA).header("accept", "*/*")
            .header("content-type", "application/x-www-form-urlencoded;charset=UTF-8").header("x-same-domain", "1").header("Referer", "https://www.blogger.com/").build())
            .execute().use { it.body?.string() ?: "" }
        val chunk = rpc.substringAfter("[[\\\"", "").substringBefore("]]]")
        if (!chunk.contains("https://")) return emptyList()
        return ("\\\"" + chunk + "]").split("],[").mapNotNull { part ->
            val raw = part.substringAfter("\\\"", "").substringBefore("\\\"")
            if (raw.isBlank()) null else {
                val u = jsonUnquote(jsonUnquote(raw))
                val fmt = Regex("\\b(7|18|22|37)\\b").find(part.substringAfter(raw))?.value
                u to (fmt?.let { bloggerQuality(it) })
            }
        }
    }

    /** Endereços de vídeo achados na página: <video>, <a> de download, meta og:video (só se for vídeo), "sources" de players em JavaScript e links .mp4/.m3u8 no HTML e nos scripts. */
    private fun streamsIn(d: Document): List<String> {
        val out = LinkedHashSet<String>()
        d.select("video[src], video source[src], source[src][type*=video], source[src][type*=mpegURL]").filter { !inAd(it) }.forEach { out += it.absUrl("src") }
        // botões/links de download (<a href="...mp4/?token...">): é onde sites com link assinado colocam o arquivo
        d.select("a[href]").filter { !inAd(it) }.forEach { a ->
            val u = a.absUrl("href")
            if (u.startsWith("http") && looksVideo(u)) {
                out += u
                Regex("(\\d{3,4})p", RegexOption.IGNORE_CASE).find(a.text())?.groupValues?.get(1)?.toIntOrNull()?.let { heightHint[u] = it }
            }
        }
        // og:video costuma apontar para a página do player (text/html), não para um arquivo: só entra se for arquivo de vídeo
        val ogType = d.selectFirst("meta[property=og:video:type]")?.attr("content").orEmpty()
        d.select("meta[property=og:video], meta[property=og:video:url], meta[property=og:video:secure_url], meta[name=twitter:player:stream]").forEach {
            val c = it.attr("content")
            if (looksVideo(c) || ogType.startsWith("video/", true)) out += c
        }
        // players em JavaScript: abre o código empacotado (eval(function(p,a,c,k,e,d)...)) e lê "sources: [{file, label}]"
        val js = d.select("script").joinToString("\n") { it.data() }
        val unpacked = unesc(unpackScript(js))
        scriptSources(unesc(js) + "\n" + unpacked, d.location()).forEach { (u, hh) -> out += u; if (hh != null) heightHint[u] = hh }
        val h = unesc(d.outerHtml()) + "\n" + unpacked
        Regex("""https?://[^"'\s<>\\)]+?\.(?:m3u8|mp4|webm)(?:/?\?[^"'\s<>\\)]*)?""", RegexOption.IGNORE_CASE).findAll(h).forEach { out += it.value }
        Regex("""(?:file|src|source|url|video_url|contentUrl|hls|stream)["']?\s*[:=]\s*["']([^"']+?\.(?:m3u8|mp4|webm)[^"']*)["']""", RegexOption.IGNORE_CASE)
            .findAll(h).forEach { m ->
                val u = m.groupValues[1]
                out += try { java.net.URL(java.net.URL(d.location()), u).toString() } catch (e: Exception) { u }
            }
        // as palavras de anúncio/prévia valem só para o caminho: o "download_filename=..." do link não pode descartar o vídeo
        return out.filter { it.startsWith("http") && !notVideo.containsMatchIn(it.substringBefore('?')) && !adHost.containsMatchIn(it.substringBefore('?')) && !AdBlock.isAdUrl(it) }
            .sortedBy { if (it.contains(".m3u8", true)) 1 else 0 }
    }

    private fun fetchDoc(url: String, ck: String, ref: String): Document? {
        repeat(2) { a -> try { return htmlRef(url, ck, ref) } catch (e: Exception) { if (a == 0) Thread.sleep(700) } }
        return null
    }

    /** Entra no link do vídeo e acha o arquivo; se o vídeo estiver num player embutido (iframe), entra nele também. */
    fun resolveVideos(pageUrl: String, cookie: String): List<String> {
        Social.videos(pageUrl)?.let { return it }
        val plain = scanVideos(pageUrl, cookie, null)
        if (plain.isNotEmpty() || playRenderer == null) return plain
        val d = renderedPlay(pageUrl, cookie) ?: return plain   // o player só nasce depois de clicar no botão: o navegador invisível clica (anúncios ficam bloqueados) e devolve a página com os players
        return scanVideos(pageUrl, cookie, d)
    }
    /** Igual a [resolveVideos], mas partindo do HTML que o navegador interno já montou (sites que só mostram o player depois do JavaScript). */
    fun resolveVideosFromHtml(html: String, url: String, cookie: String): List<String> = scanVideos(url, cookie, Jsoup.parse(html, url))

    private fun scanVideos(pageUrl: String, cookie: String, first: Document?): List<String> {
        val seen = HashSet<String>()
        fun scan(url: String, ref: String, depth: Int, pre: Document? = null): List<String> {
            if (depth > 2 || !seen.add(url)) return emptyList()
            val ck = if (hostOf(url) == hostOf(pageUrl)) cookie else ""
            val d0 = pre ?: fetchDoc(url, ck, ref) ?: return emptyList()
            val d = if (depth == 0) Content.clean(d0, video = true) else d0   // na página do filme/episódio só vale o player DELE, não o de destaques, semelhantes ou carrossel
            val direct = streamsIn(d)
            if (direct.isNotEmpty()) return rank(direct, url, ck).also { l -> l.forEach { streamRef[it] = url } }   // o Referer certo é a página/player onde o vídeo apareceu
            val frames = d.select("iframe[src], iframe[data-src], iframe[data-lazy-src]").filter { !inAd(it) }.map { it.absUrl("data-lazy-src").ifBlank { it.absUrl("src").ifBlank { it.absUrl("data-src") } } }
                .filter { it.startsWith("http") && !adHost.containsMatchIn(it) && !AdBlock.isAdUrl(it) }
                .sortedByDescending { Regex("embed|player|video|stream|watch|play", RegexOption.IGNORE_CASE).containsMatchIn(it) }
            for (f in frames.take(4)) { val r = if (f.contains("blogger.com/video.g", true)) bloggerVideos(f, url) else scan(f, url, depth + 1); if (r.isNotEmpty()) return r }
            return emptyList()
        }
        return scan(pageUrl, pageUrl, 0, first)
    }
    fun resolveVideo(pageUrl: String, cookie: String): String? = resolveVideos(pageUrl, cookie).firstOrNull()
    /** Qualidades (p) que a página oferece, da maior para a menor; vazio se ela só tem uma ou nenhuma (aí o botão de baixar não pergunta nada). */
    fun qualities(pageUrl: String, cookie: String): List<Int> = try {
        val urls = resolveVideos(pageUrl, cookie).filter { !it.contains(".mpd", true) }
        if (urls.isEmpty()) emptyList() else variants(urls, pageUrl, cookie).mapNotNull { it.height }.distinct().sortedDescending()
    } catch (e: Exception) { emptyList() }

    // ---------- qualidade e download ----------
    /** Uma versão do vídeo: endereço, altura (p) se o app souber, e se é lista HLS. */
    class VVar(val url: String, val height: Int?, val hls: Boolean)

    /** Tamanho estimado do download em bytes (0 = não deu para saber): arquivo direto = o que o servidor informa; HLS = duração x taxa típica da qualidade. */
    fun estimateBytes(v: VVar, ref: String, ck: String): Long = try {
        if (v.hls) {
            val txt = text(v.url, ref, ck); var dur = 0.0
            Regex("#EXTINF:([0-9.]+)").findAll(txt).forEach { dur += it.groupValues[1].toDoubleOrNull() ?: 0.0 }
            val h = v.height ?: 720
            val kbps = when { h <= 240 -> 400; h <= 360 -> 700; h <= 480 -> 1200; h <= 720 -> 2500; h <= 1080 -> 5000; else -> 8000 }
            (dur * kbps * 125).toLong()
        } else {
            dlHttp.newCall(dlReq(v.url, ck, ref, 0, 0L).newBuilder().header("Range", "bytes=0-0").build()).execute().use { r ->
                r.header("Content-Range")?.substringAfter('/')?.toLongOrNull()
                    ?: (if (r.code == 200) r.header("Content-Length")?.toLongOrNull() else null) ?: 0L
            }
        }
    } catch (e: Exception) { 0L }

    private fun text(u: String, referer: String, cookie: String): String {
        val ref = streamRef[u] ?: referer
        val first = dlStrategy(u)
        for (a in 0..STRATS) {   // 403: tenta de novo com cada disfarce (Referer da página do player, + Origin, do próprio servidor, nenhum)
            val s = (first + a) % STRATS
            try {
                http.newCall(dlReq(u, cookie, ref, s)).execute().use { r ->
                    if (r.isSuccessful) { val t = r.body?.string() ?: ""; if (t.isNotBlank()) { dlWorked(u, s); return t } }
                    else if (r.code == 401 || r.code == 403 || r.code == 429) dlDenied(u, s)
                    Unit
                }
            } catch (e: Exception) { }
            Thread.sleep(500)
        }
        return ""
    }

    /** Abre as listas HLS (.m3u8) e lê as qualidades; arquivos soltos pegam a altura do nome (ex.: ..._720p.mp4). */
    fun variants(urls: List<String>, referer: String, cookie: String): List<VVar> {
        val out = ArrayList<VVar>()
        for (u in urls) {
            if (u.contains(".m3u8", true)) {
                val txt = text(u, referer, cookie); val lines = txt.lines()
                if (txt.contains("#EXT-X-STREAM-INF")) lines.forEachIndexed { i, l ->
                    if (l.startsWith("#EXT-X-STREAM-INF")) {
                        val h = Regex("RESOLUTION=\\d+x(\\d+)").find(l)?.groupValues?.get(1)?.toIntOrNull()
                        val uri = lines.drop(i + 1).firstOrNull { it.isNotBlank() && !it.startsWith("#") }?.trim()
                        if (uri != null) out += VVar(resolveUrl(u, uri), h, true)
                    }
                } else if (txt.contains("#EXTINF")) out += VVar(u, null, true)
            } else out += VVar(u, heightHint[u] ?: Regex("(\\d{3,4})p", RegexOption.IGNORE_CASE).find(u.substringBefore('?'))?.groupValues?.get(1)?.toIntOrNull(), false)
            val from = streamRef[u] ?: referer
            out.forEach { v -> if (streamRef[v.url] == null) streamRef[v.url] = from }   // cada versão pede o mesmo Referer do vídeo de onde saiu
        }
        return out
    }

    /** Escolhe a versão: maxH = 0 é a original (arquivo direto, o mais alto); senão a mais alta que não passe de maxH (ou a menor, se todas passarem). */
    fun pickVariant(vs: List<VVar>, maxH: Int): VVar? {
        if (vs.isEmpty()) return null
        val direct = vs.filter { !it.hls }
        if (maxH <= 0) return direct.filter { it.height != null }.maxByOrNull { it.height!! } ?: direct.firstOrNull() ?: vs.filter { it.height != null }.maxByOrNull { it.height!! } ?: vs.first()
        fun within(l: List<VVar>): VVar? { val k = l.filter { it.height != null }; if (k.isEmpty()) return null
            return k.filter { it.height!! <= maxH }.maxByOrNull { it.height!! } ?: k.minByOrNull { it.height!! } }
        return within(direct) ?: within(vs.filter { it.hls }) ?: direct.firstOrNull() ?: vs.first()
    }

    /** Baixa um vídeo HLS: junta os pedaços (.ts) num arquivo só. Aceita criptografia AES-128; fMP4 e outras ficam de fora. */
    fun downloadHls(url: String, out: File, referer: String, cookie: String, onProgress: (Float) -> Unit) {
        val txt = text(url, referer, cookie)
        if (txt.isBlank()) error("Não consegui abrir a lista do vídeo.")
        var lines = txt.lines().map { it.trim() }
        if (lines.any { it.startsWith("#EXT-X-STREAM-INF") }) {   // lista mestra: segue para a melhor versão
            val i = lines.indexOfFirst { it.startsWith("#EXT-X-STREAM-INF") }
            val uri = lines.drop(i + 1).firstOrNull { it.isNotBlank() && !it.startsWith("#") } ?: error("Lista de vídeo vazia.")
            return downloadHls(resolveUrl(url, uri), out, referer, cookie, onProgress)
        }
        if (lines.any { it.startsWith("#EXT-X-MAP") }) error("Esse vídeo HLS usa segmentos fMP4: por enquanto só dá para assistir online.")
        var seq = lines.firstOrNull { it.startsWith("#EXT-X-MEDIA-SEQUENCE:") }?.substringAfter(':')?.trim()?.toLongOrNull() ?: 0L
        var key: ByteArray? = null; var iv: ByteArray? = null
        val keys = HashMap<String, ByteArray>()
        class Seg(val url: String, val key: ByteArray?, val iv: ByteArray?)
        val segs = ArrayList<Seg>()
        for (l in lines) {
            if (l.startsWith("#EXT-X-KEY:")) {
                val method = Regex("METHOD=([A-Z0-9-]+)").find(l)?.groupValues?.get(1) ?: "NONE"
                when (method) {
                    "NONE" -> { key = null; iv = null }
                    "AES-128" -> {
                        val ku = Regex("URI=\"([^\"]+)\"").find(l)?.groupValues?.get(1) ?: error("Chave do vídeo sem endereço.")
                        val full = resolveUrl(url, ku)
                        key = keys.getOrPut(full) { val st = dlStrategy(full); http.newCall(dlReq(full, cookie, referer, st)).execute().use { r ->
                            if (!r.isSuccessful) { if (r.code == 401 || r.code == 403 || r.code == 429) dlDenied(full, st); throw HttpFail(r.code, r.request.url.host) }
                            dlWorked(full, st); r.body!!.bytes() } }
                        iv = Regex("IV=0[xX]([0-9a-fA-F]+)").find(l)?.groupValues?.get(1)?.padStart(32, '0')?.chunked(2)?.map { it.toInt(16).toByte() }?.toByteArray()
                    }
                    else -> error("Esse vídeo usa criptografia que o app não abre ($method): por enquanto só dá para assistir online.")
                }
            } else if (l.isNotBlank() && !l.startsWith("#")) {
                val ivSeg = iv ?: ByteArray(16).also { b -> var v = seq; for (k in 15 downTo 8) { b[k] = (v and 0xFF).toByte(); v = v shr 8 } }
                segs += Seg(resolveUrl(url, l), key, ivSeg); seq++
            }
        }
        if (segs.isEmpty()) error("Não achei os pedaços do vídeo.")
        // pedaço baixado fica em ".part" com um marcador do quanto já foi: se cair, o próximo toque RETOMA daí (não recomeça do zero)
        val part = File(out.path + ".part"); val mark = File(out.path + ".n")
        var start = 0; var bytes = 0L
        if (part.exists() && mark.exists()) {
            val p = mark.readText().trim().split(","); start = p.getOrNull(0)?.toIntOrNull() ?: 0; bytes = p.getOrNull(1)?.toLongOrNull() ?: 0L
            if (start !in 1..segs.size || bytes <= 0 || part.length() < bytes) { start = 0; bytes = 0 }
        }
        if (start == 0) { part.delete(); mark.delete() } else java.io.RandomAccessFile(part, "rw").use { it.setLength(bytes) }
        fun fetch(sg: Seg): ByteArray {
            var last: Exception? = null
            repeat(6) { a ->
                try {
                    val st = dlStrategy(sg.url)
                    var data = dlHttp.newCall(dlReq(sg.url, cookie, referer, st)).execute().use { r ->
                        if (!r.isSuccessful) { if (r.code == 401 || r.code == 403 || r.code == 429) dlDenied(sg.url, st); throw HttpFail(r.code, r.request.url.host) }
                        dlWorked(sg.url, st); r.body!!.bytes() }
                    if (sg.key != null) {
                        val c = javax.crypto.Cipher.getInstance("AES/CBC/PKCS5Padding")
                        c.init(javax.crypto.Cipher.DECRYPT_MODE, javax.crypto.spec.SecretKeySpec(sg.key, "AES"), javax.crypto.spec.IvParameterSpec(sg.iv))
                        data = c.doFinal(data)
                    }
                    return data
                } catch (e: java.io.IOException) { last = e; if ((e as? HttpFail)?.code == 404 && a >= 1) throw e; Thread.sleep(minOf(8000L, 900L * (a + 1))) }
            }
            throw last ?: java.io.IOException("Falha ao baixar um pedaço do vídeo.")
        }
        val pool = java.util.concurrent.Executors.newFixedThreadPool(3)   // 3 pedaços por vez: com 4 e vários downloads juntos, o servidor costuma responder 403/429
        try {
            java.io.FileOutputStream(part, start > 0).use { o ->
                var n = start
                while (n < segs.size) {
                    val futs = segs.subList(n, minOf(n + 3, segs.size)).map { sg -> pool.submit<ByteArray> { fetch(sg) } }
                    for (f in futs) {
                        val data = try { f.get() } catch (e: java.util.concurrent.ExecutionException) { throw (e.cause ?: e) }
                        o.write(data); bytes += data.size; n++
                        o.flush(); mark.writeText("$n,$bytes"); onProgress(n.toFloat() / segs.size)
                    }
                }
            }
        } finally { pool.shutdownNow() }
        if (out.exists()) out.delete()
        if (!part.renameTo(out)) error("Não consegui gravar o arquivo baixado.")
        mark.delete()
    }

    // ---------- novidades (episódios/páginas novos) ----------
    /** Quantos episódios/capítulos (ou páginas, no quadrinho) a página tem hoje; 0 = não deu para medir. */
    fun countContent(pageUrl: String, kind: Kind, cookie: String): Int {
        val eps = try { episodes(pageUrl, cookie).size } catch (e: Exception) { 0 }
        if (eps >= 2 || (eps == 1 && kind == Kind.VIDEO)) return eps   // 1 episódio também conta: quando sair o 2º, é novidade
        if (kind != Kind.VIDEO) { val pg = try { resolvePages(pageUrl, cookie).size } catch (e: Exception) { 0 }; if (pg >= 3) return pg }
        return 0
    }

    // ---------- leitor de quadrinhos ----------
    private val junkTok = Regex("^(comments?|comment-?(list|respond|form|area|box|section|wrap|wrapper|container)|comments-(area|section|list|wrap)|disqus.*|sidebar.*|widget.*|ad|ads|advert.*|adsbygoogle|banner.*|popup.*|modal.*|sponsor.*|related.*|recommend.*|avatar.*)$", RegexOption.IGNORE_CASE)
    private fun isJunk(e: Element): Boolean {
        if (e.tagName() in setOf("html", "body", "main")) return false
        if (e.tagName() in setOf("nav", "header", "footer", "aside")) return true
        if (AdBlock.isAdElement(e)) return true
        if (e.className().split(Regex("\\s+")).any { it.isNotBlank() && junkTok.matches(it) }) return true
        return e.id().isNotBlank() && junkTok.matches(e.id())
    }
    private val badImg = Regex("avatar|gravatar|logo|icon|emoji|sprite|loading|placeholder|banner|/ads?/|adserver|pixel|badge|button|spinner|blank\\.|1x1|loader|dots?[-_.]|preload|transparent|spacer|ajax-", RegexOption.IGNORE_CASE)
    private val imgExt = Regex("\\.(jpe?g|png|webp|gif)(\\?.*)?$", RegexOption.IGNORE_CASE)

    /** Da lista "srcset" (várias versões da mesma imagem, 300w, 768w, 1200w...), a maior. Antes valia o "src", que costuma ser a versão pequena. */
    private fun srcsetBest(img: Element): String? {
        var best: String? = null; var bestW = -1.0
        for (a in listOf("data-srcset", "srcset")) {
            for (part in img.attr(a).split(",")) {
                val t = part.trim().split(Regex("\\s+")); val u = t.firstOrNull().orEmpty()
                if (u.isBlank() || u.startsWith("data:")) continue
                val d = t.getOrNull(1) ?: ""
                val w = when { d.endsWith("w") -> d.dropLast(1).toDoubleOrNull() ?: 0.0; d.endsWith("x") -> (d.dropLast(1).toDoubleOrNull() ?: 1.0) * 1000; else -> 0.0 }
                val abs = try { java.net.URL(java.net.URL(img.baseUri()), u).toString() } catch (e: Exception) { continue }
                if (w > bestW) { bestW = w; best = abs }
            }
        }
        return best
    }
    private fun imgUrl(img: Element): String {
        // atributos que o próprio site marca como "arquivo original/grande" vêm primeiro; depois a maior versão do srcset; por último o src comum
        for (a in listOf("data-orig-file", "data-full-url", "data-large-file", "data-original", "data-src", "data-lazy-src", "data-url", "data-cfsrc", "data-echo", "data-lazy", "data-lazysrc", "data-img", "data-image", "data-hi-res", "data-fullsrc")) {
            val v = img.absUrl(a); if (v.isNotBlank() && !Content.isPlaceholder(v)) return v
        }
        srcsetBest(img)?.let { return it }
        val v = img.absUrl("src"); if (v.isNotBlank() && !Content.isPlaceholder(v)) return v   // pontinhos de "carregando" nunca valem como imagem
        return ""
    }
    /** Mesma imagem, ignorando o tamanho no nome (ex.: -300x400). Usado para saber se a "página" achada é só a capa da obra. */
    fun sameImage(a: String, b: String?): Boolean {
        if (b.isNullOrBlank()) return false
        fun stem(u: String) = u.substringBefore('?').substringAfterLast('/').substringBeforeLast('.').replace(Regex("-\\d{2,4}x\\d{2,4}$"), "").lowercase()
        return stem(a) == stem(b)
    }
    private fun pageImg(img: Element, pageHost: String?): Boolean {
        val u = imgUrl(img); if (u.isBlank() || badImg.containsMatchIn(u) || AdBlock.isAdUrl(u)) return false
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
    fun resolvePages(pageUrl: String, cookie: String): List<String> {
        val plain = try { resolvePagesPlain(pageUrl, cookie) } catch (e: Exception) { if (renderer == null) throw e else emptyList() }
        if (renderer == null) return plain
        if (plain.isNotEmpty()) {   // a página diz "Pages 17" mas só mostrou 16 (botões "Load more / View all"): clica e relê
            val decl = try { Content.declaredPages(html(pageUrl, cookie)) } catch (e: Exception) { 0 }
            if (decl <= plain.size || plain.size < 3) return plain
            val rd = rendered(pageUrl, cookie) ?: return plain
            val more = (readerPages(rd, pageUrl, cookie) ?: pagesFrom(rd, pageUrl)).map { Engines.fullSize(it) }
            return if (more.size > plain.size) more.also { l -> l.forEach { noteRef(it, pageUrl) } } else plain
        }
        val d = rendered(pageUrl, cookie) ?: return plain
        val r = (readerPages(d, pageUrl, cookie) ?: pagesFrom(d, pageUrl)).map { Engines.fullSize(it) }
        r.forEach { noteRef(it, pageUrl) }
        return r
    }
    private fun resolvePagesPlain(pageUrl: String, cookie: String): List<String> =
        Social.images(pageUrl) ?: Engines.imagesFor(pageUrl) ?: run {
            val d = html(pageUrl, cookie)
            (readerPages(d, pageUrl, cookie) ?: pagesFrom(d, pageUrl)).map { Engines.fullSize(it) }.also { l -> l.forEach { noteRef(it, pageUrl) } }   // fullSize: nunca ler a versão pequena (miniatura)
        }

    // ---------- galeria de MINIATURAS que abre uma página por imagem (ex.: /gallery/ID/ -> /g/ID/1/, /g/ID/2/ ...) ----------
    private val readerCache = java.util.concurrent.ConcurrentHashMap<String, List<String>>()
    private val thumbName = Regex("thumb|/th/|_th\\b|\\d+t\\.(?:jpe?g|png|webp|gif)(?:\\?.*)?$|/cover\\.", RegexOption.IGNORE_CASE)
    private val totalRx = Regex("(?:pages?|p[aá]ginas?)\\s*[:：]\\s*(\\d{1,4})|(\\d{1,4})\\s+(?:pages?|p[aá]ginas?)\\b", RegexOption.IGNORE_CASE)
    private fun stemOf(u: String) = u.substringBefore('?').substringAfterLast('/').substringBeforeLast('.')
    private fun pathDir(u: String) = try { java.net.URL(u).path.substringBeforeLast('/') } catch (e: Exception) { dirOf(u) }

    /** A imagem grande de uma página do leitor (a primeira imagem que não é miniatura, capa ou anúncio). */
    private fun readerImage(url: String, cookie: String): String? {
        val d = try { html(url, cookie) } catch (e: Exception) { return null }
        val main = d.select("img#gimg, img#image, img#main-image, img.main-image, img[id*=page], img[class*=page], img[class*=full], img[itemprop=image], #reader img, .reader img, #viewer img, #content img, figure img").map { imgUrl(it) }
        val any = d.select("img").map { imgUrl(it) }
        return (main + any).firstOrNull { it.startsWith("http") && imgExt.containsMatchIn(it) && !badImg.containsMatchIn(it) && !thumbName.containsMatchIn(it) && !AdBlock.isAdUrl(it) }
    }

    /** A imagem existe e abre? (pede só o começo do arquivo; serve para conferir um endereço deduzido sem baixar a página inteira.) */
    private fun imageExists(url: String, referer: String): Boolean = try {
        Net.http.newCall(req(url, "", referer).newBuilder().header("Range", "bytes=0-2047").build()).execute().use { r ->
            (r.code == 200 || r.code == 206) && (r.header("Content-Type")?.lowercase() ?: "image/").let { it.startsWith("image/") || it.contains("octet") }
        }
    } catch (e: Exception) { false }

    /**
     * Página da obra só com miniaturas numeradas, cada uma levando a uma página do leitor (…/1/, …/2/, …): o app monta a lista
     * COMPLETA (usa o total "Pages: 36" da página, sem depender de apertar "View All") e pega a imagem de alta resolução de cada uma,
     * em vez de usar as miniaturas. Devolve null se a página não for assim (o fluxo normal segue).
     */
    fun readerPages(d: Document, pageUrl: String, cookie: String): List<String>? {
        readerCache[pageUrl]?.let { return it }
        val host = hostOf(pageUrl)
        val tail = Regex("^(.*/)(\\d{1,4})/?$")
        val groups = HashMap<String, java.util.TreeMap<Int, Element>>()
        for (a in Content.clean(d).select("a[href]:has(img)")) {
            val h = a.absUrl("href").substringBefore('#').substringBefore('?')
            if (h.isBlank() || hostOf(h) != host) continue
            val m = tail.matchEntire(h) ?: continue
            val n = m.groupValues[2].toIntOrNull() ?: continue
            groups.getOrPut(m.groupValues[1]) { java.util.TreeMap() }.putIfAbsent(n, a)
        }
        val best = groups.entries.maxByOrNull { it.value.size } ?: return null
        val prefix = best.key; val map = best.value
        if (map.size < 3 || map.firstKey() != 1 || map.lastKey() != map.size) return null   // tem que ser 1, 2, 3... seguidos
        if (pageUrl.startsWith(prefix)) return null                                          // já está dentro do leitor
        val href1 = map[1]?.absUrl("href")?.substringBefore('#')?.substringBefore('?') ?: return null
        val declared = totalRx.findAll(d.body()?.text().orEmpty()).mapNotNull { m -> m.groupValues[1].ifBlank { m.groupValues[2] }.toIntOrNull() }.firstOrNull { it >= map.size && it <= 600 } ?: 0   // o primeiro "Pages: N" que cabe (ignora números soltos como "2 pages ago")
        val total = maxOf(map.size, if (declared in map.size..600) declared else 0)
        fun urlFor(i: Int): String = map[i]?.absUrl("href")?.substringBefore('#')?.substringBefore('?') ?: href1.replace(Regex("/1(/?)$"), "/$i$1")

        // padrão das miniaturas: ".../5t.jpg" é a miniatura da página 5, e a imagem grande é ".../5.jpg"
        val ruleRx = Regex("^(.*/)(\\d+)t\\.([A-Za-z0-9]{3,4})(\\?.*)?$")
        val rule = HashMap<Int, MatchResult>()
        for ((i, a) in map) { val t = a.selectFirst("img")?.let { imgUrl(it) } ?: continue; ruleRx.matchEntire(t)?.takeIf { it.groupValues[2].toIntOrNull() == i }?.let { rule[i] = it } }
        val lastRule = rule.entries.maxByOrNull { it.key }?.value
        val strong = declared > map.size   // a página diz "Pages: 36" e só mostra 10: é uma galeria com "View All"
        if (lastRule == null && !strong) {
            // sem esse padrão: só aceita se a imagem grande da página 1 for mesmo a da miniatura (mesma pasta ou mesmo nome)
            val thumb = map[1]?.selectFirst("img")?.let { imgUrl(it) } ?: return null
            val f1 = readerImage(href1, cookie) ?: return null
            if (pathDir(f1) != pathDir(thumb) && stemOf(f1) != stemOf(thumb).removeSuffix("t")) return null
        }
        fun byRule(i: Int): String? = rule[i]?.let { m -> (m.groupValues[1] + i + "." + m.groupValues[3]).takeIf { imageExists(it, pageUrl) } }
        fun byGuess(i: Int): String? { val m = lastRule ?: return null
            for (ext in listOf(m.groupValues[3], "jpg", "png", "webp", "gif").distinct()) { val c = m.groupValues[1] + i + "." + ext; if (imageExists(c, pageUrl)) return c }
            return null }
        fun resolve(i: Int): String? = byRule(i) ?: byGuess(i) ?: (if (lastRule == null) readerImage(urlFor(i), cookie) else readerImage(urlFor(i), cookie)?.takeIf { pathDir(it) == pathDir(lastRule.groupValues[1] + "x") })

        val pool = java.util.concurrent.Executors.newFixedThreadPool(5)
        try {
            val futs = (1..total).map { i -> pool.submit(java.util.concurrent.Callable<String?> { var r: String? = null; repeat(2) { n -> if (r == null) { r = resolve(i); if (r == null) Thread.sleep(300L * (n + 1)) } }; r }) }
            val got = arrayOfNulls<String>(total + 1)
            futs.forEachIndexed { k, f -> got[k + 1] = try { f.get(150, java.util.concurrent.TimeUnit.SECONDS) } catch (e: Exception) { null } }
            // as que falharam (site devagar ou limitando pedidos) são tentadas de novo, uma por vez, em vez de ficarem de fora
            for (i in 1..total) if (got[i] == null) { repeat(3) { n -> if (got[i] == null) { got[i] = try { resolve(i) } catch (e: Exception) { null }; if (got[i] == null) Thread.sleep(600L * (n + 1)) } } }
            val out = (1..total).mapNotNull { got[it] }
            if (out.size < total * 0.5 || out.distinct().size < out.size * 0.9) return null   // não deu certo: segue o jeito antigo
            readerCache[pageUrl] = out
            return out
        } finally { pool.shutdownNow() }
    }

    /** Página de imagem: a(s) imagem(ns) principal(is). Galeria com várias imagens vira lista; senão, só a melhor (original, imagem grande ou og:image). */
    fun resolveImages(pageUrl: String, cookie: String): List<String> {
        Social.images(pageUrl)?.let { return it }
        Engines.imagesFor(pageUrl)?.let { return it }
        val d = html(pageUrl, cookie)
        val gallery = pagesFrom(d, pageUrl).map { Engines.fullSize(it) }
        var out = if (gallery.size >= 2) gallery else listOfNotNull(bestImage(d, pageUrl) ?: gallery.firstOrNull())
        if (out.isEmpty() || (gallery.isEmpty() && d.select("a[href]").size < 8 && (d.body()?.text()?.length ?: 0) < 600)) {   // página vazia no HTML puro: tenta com o JavaScript rodado
            rendered(pageUrl, cookie)?.let { rd ->
                val g2 = pagesFrom(rd, pageUrl).map { Engines.fullSize(it) }
                val o2 = if (g2.size >= 2) g2 else listOfNotNull(bestImage(rd, pageUrl) ?: g2.firstOrNull())
                if (o2.isNotEmpty()) out = o2
            }
        }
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
        val seen = HashSet<String>()
        return pagesFromRaw(d, pageUrl).filter { seen.add(Content.imageKey(it)) }   // a mesma imagem em cópias (miniatura, original, noscript) conta uma vez
    }
    private fun pagesFromRaw(d: Document, pageUrl: String): List<String> {
        Engines.scriptImages(d)?.let { return it }   // MangaThemesia: páginas no script do leitor
        run {   // grade de miniaturas numeradas 1..N = a lista de páginas da obra (antes dos recomendados, que não têm numeração)
            val thumbs = Content.numberedThumbs(Content.clean(d)).mapNotNull { it.selectFirst("img")?.let { im -> imgUrl(im) }?.takeIf { u -> u.isNotBlank() && !Content.isPlaceholder(u) } }.map { Engines.fullSize(it) }
            if (thumbs.size >= 3) return thumbs
        }
        val host = hostOf(pageUrl)
        val clean = Content.clean(d)   // sem "semelhantes", recomendados, comentários e menus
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

    fun pagesFromHtml(html: String, url: String): List<String> {
        val d = Jsoup.parse(html, url)
        return (readerPages(d, url, "") ?: pagesFrom(d, url)).also { l -> l.forEach { noteRef(it, url) } }
    }

    /** Capa da página (og:image, pôster do vídeo, imagem de capa) que realmente abre; null se não achar. */
    fun pageCover(pageUrl: String, cookie: String): String? {
        val d = try { html(pageUrl, cookie) } catch (e: Exception) { return null }
        val metas = d.select("meta[property=og:image], meta[property=og:image:secure_url], meta[name=twitter:image], link[rel=image_src]").map { it.attr("content").ifBlank { it.absUrl("href") } }
        val posters = d.select("video[poster]").map { it.absUrl("poster") }
        val covers = d.select(".cover img, .poster img, .thumb img, img[class*=cover], img[class*=poster]").map { imgUrl(it) }
        return (metas + posters + covers).map { it.trim() }.filter { it.startsWith("http") && !badImg.containsMatchIn(it) }.distinct()
            .firstOrNull { Thumbs.loads(it, pageUrl) }?.also { noteRef(it, pageUrl) }
    }
    fun noteImageRef(imgUrl: String, ref: String) = noteRef(imgUrl, ref)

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
    // ---------- botões "Ver mais" / "Ver tudo" / "Carregar mais" ----------
    private val expandRx = Regex("^(ver|mostrar|exibir|carregar|load|show|view|see|expandir)\\s*(mais|tudo|todos|todas|all|more)\\b|^(todos|all)\\s+(os\\s+)?(cap[ií]tulos|chapters|epis[oó]dios)|^mais\\s+cap[ií]tulos|^more\\s+chapters", RegexOption.IGNORE_CASE)
    /** Botões/links que expandem a lista ("Ver mais", "Ver tudo", "Carregar mais capítulos"...); os de comentários ficam de fora. */
    private fun expanders(d: Document): List<Element> = d.select("a, button, summary, span, div, li, p, [role=button]").filter { e ->
        val t = (if (e.tagName() in setOf("a", "button", "summary")) e.text() else e.ownText()).trim()
        t.length in 3..40 && expandRx.containsMatchIn(t) && !t.contains("coment", true) && e.closest("nav, header, footer, aside") == null
    }
    fun hasExpander(d: Document): Boolean = expanders(d).isNotEmpty()
    /** "Ver tudo" que é um link de verdade (abre outra página com a lista inteira): o app segue sozinho. */
    private fun expandLinks(d: Document, pageUrl: String): List<String> {
        val host = hostOf(pageUrl)
        return expanders(d).filter { it.tagName() == "a" }.map { it.absUrl("href") }
            .filter { it.isNotBlank() && !it.startsWith("javascript") && !it.endsWith("#") && !it.contains("#") && hostOf(it) == host && it.trimEnd('/') != pageUrl.trimEnd('/') }
            .distinct().take(2)
    }

    /** Varre TODAS as páginas de episódios que o site oferece (segue o "próxima página" e os links "Ver tudo" até não aparecer episódio novo). */
    fun episodes(pageUrl: String, cookie: String, loose: Boolean = false): List<Episode> {
        val plain = try { episodesPlain(pageUrl, cookie, loose) } catch (e: Exception) { if (renderer == null) throw e else emptyList() }
        if (plain.isNotEmpty()) return plain
        val d0 = try { html(pageUrl, cookie) } catch (e: Exception) { null }
        d0?.let { Engines.madaraChapters(it, pageUrl) }?.let { ad ->   // Madara: a lista vem por AJAX
            val m = LinkedHashMap<String, Episode>()
            for (e in episodesFrom(ad, pageUrl, loose)) m.putIfAbsent(e.url, e)
            if (m.isNotEmpty()) return m.values.sortedWith(compareBy({ it.season }, { it.number == null }, { it.number ?: 0.0 }))
        }
        val rd = rendered(pageUrl, cookie) ?: return plain   // lista montada por JavaScript: lê a página já pronta
        val all = LinkedHashMap<String, Episode>()
        for (e in episodesFrom(rd, rd.location().ifBlank { pageUrl }, loose)) all.putIfAbsent(e.url, e)
        return all.values.sortedWith(compareBy({ it.season }, { it.number == null }, { it.number ?: 0.0 }))
    }
    private fun episodesPlain(pageUrl: String, cookie: String, loose: Boolean): List<Episode> {
        val all = LinkedHashMap<String, Episode>(); val visited = HashSet<String>()
        fun scan(start: String): Document {
            var d = html(start, cookie); var url = start; visited.add(start)
            val head = d; var n = 0
            while (true) {
                val before = all.size
                for (e in episodesFrom(d, url, loose)) all.putIfAbsent(e.url, e)
                if (n > 0 && all.size == before) break            // a página seguinte não trouxe nada novo
                val nx = nextPage(d, url) ?: break
                if (!visited.add(nx) || ++n >= 60) break
                d = try { html(nx, cookie) } catch (e: Exception) { break }
                url = nx
            }
            return head
        }
        val head = scan(pageUrl)
        for (l in expandLinks(head, pageUrl)) { if (l in visited) continue; try { scan(l) } catch (e: Exception) { } }
        return all.values.sortedWith(compareBy({ it.season }, { it.number == null }, { it.number ?: 0.0 }))
    }

    private val issueRx = Regex("(?:^|[^a-z])(?:issues?|edi[cç][aã]o)[\\s._#:/-]*0*\\d+", RegexOption.IGNORE_CASE)
    /**
     * Obras cujos capítulos se chamam "Issue 1", "Issue 2"... (ou "Edição N"): a página da obra mostra as capas dos issues, que pareciam páginas para ler.
     * Se há 3 ou mais links assim, são capítulos: devolve a lista deles (vazio se não for o caso).
     */
    fun issueEpisodes(pageUrl: String, cookie: String): List<Episode> {
        val d = try { html(pageUrl, cookie) } catch (e: Exception) { return emptyList() }
        val links = d.select("a[href]").filter { a -> val h = a.absUrl("href"); h.isNotBlank() && h.trimEnd('/') != pageUrl.trimEnd('/') && hostOf(h) == hostOf(pageUrl) &&
            (issueRx.containsMatchIn(a.text()) || issueRx.containsMatchIn(a.selectFirst("img[alt]")?.attr("alt") ?: "") || issueRx.containsMatchIn(h)) }
        val byUrl = links.groupBy { it.absUrl("href") }
        if (byUrl.size < 3) return emptyList()
        val eps = byUrl.map { (h, group) ->
            // o link da capa pode ser só imagem: o nome vem do texto de qualquer link do mesmo endereço, do alt da imagem ou do fim do endereço
            val t = group.firstNotNullOfOrNull { a -> (a.text().ifBlank { a.selectFirst("img[alt]")?.attr("alt") ?: "" }).trim().takeIf { it.isNotBlank() } }
                ?: h.trimEnd('/').substringAfterLast('/').replace('-', ' ').replace('_', ' ')
            val n = Regex("(\\d+(?:[.,]\\d+)?)").findAll(t).lastOrNull()?.value?.replace(',', '.')?.toDoubleOrNull()
                ?: Regex("(\\d+)").findAll(h.substringBefore('?')).lastOrNull()?.value?.toDoubleOrNull()
            Episode(t, h, n)
        }
        return eps.sortedWith(compareBy({ it.number == null }, { it.number ?: 0.0 }))
    }

    fun episodesFromHtml(html: String, url: String, loose: Boolean = false): List<Episode> = episodesFrom(Jsoup.parse(html, url), url, loose)

    /**
     * Capítulos de mangá com nome livre ("Saipuni! 10-genme", "Oil and Fire"...): sem a palavra capítulo/episódio no texto nem número no fim do endereço.
     * Só vale em página de quadrinho sem páginas para ler. Pega o maior grupo de links na mesma pasta (de preferência dentro da pasta desta obra).
     */
    private fun looseChapters(clean: Document, pageUrl: String): List<Episode> {
        val host = hostOf(pageUrl)
        val bad = Regex("/(tags?|categor(?:y|ies|ia|ias)|genres?|g[eê]neros?|authors?|autor(?:es)?|artists?|characters?|parod(?:y|ies)|groups?|page|search|busca|login|register|contact|about|dmca|privacy|terms)(/|$)|[?&](s|q|search|page|paged)=", RegexOption.IGNORE_CASE)
        val navTxt = Regex("^(home|in[ií]cio|login|registrar|entrar|contato|sobre|anterior|pr[óo]xim[ao]?|previous|prev|next|voltar|back|top|topo)$", RegexOption.IGNORE_CASE)
        val cands = clean.select("a[href]").filter { a ->
            val h = a.absUrl("href"); val t = (a.text().ifBlank { a.selectFirst("img[alt]")?.attr("alt") ?: "" }).trim()
            h.isNotBlank() && !h.startsWith("javascript") && !h.contains("#") && hostOf(h) == host && h.trimEnd('/') != pageUrl.trimEnd('/') &&
                t.isNotBlank() && t.length <= 120 && !navTxt.matches(t) && !expandRx.containsMatchIn(t) && !bad.containsMatchIn(h) &&
                !imgExt.containsMatchIn(h) && (runCatching { java.net.URI(h).path }.getOrNull() ?: "").trim('/').split('/').size >= 2
        }
        if (cands.size < 3) return emptyList()
        val main = mainGroup(cands)
        val groups = main.groupBy { dirOf(it.absUrl("href")) }.filter { it.value.size >= 3 }
        if (groups.isEmpty()) return emptyList()
        val mine = pageUrl.substringBefore('?').trimEnd('/')
        val pick = (groups.filterKeys { it.startsWith(mine) }.takeIf { it.isNotEmpty() } ?: groups).values.maxByOrNull { it.size } ?: return emptyList()
        val lastNum = Regex("(\\d+(?:[.,]\\d+)?)(?!.*\\d)")
        val rows = pick.map { a ->
            val h = a.absUrl("href"); val t = (a.text().ifBlank { a.selectFirst("img[alt]")?.attr("alt") ?: "" }).trim()
            Triple(t, h, lastNum.find(t)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull())
        }.distinctBy { it.second }
        val numbered = rows.count { it.third != null } >= rows.size * 0.8 && rows.mapNotNull { it.third }.distinct().size >= rows.size * 0.8
        return rows.mapIndexed { i, r -> Episode(r.first, r.second, if (numbered) r.third ?: (i + 1).toDouble() else (i + 1).toDouble()) }
    }

    private fun episodesFrom(d: Document, pageUrl: String, loose: Boolean = false): List<Episode> {
        val clean = Content.clean(d)
        clean.allElements.filter { isJunk(it) }.forEach { try { it.remove() } catch (e: Exception) { } }
        val epRx = Regex("(?:epis[oó]dio|episode|\\bep\\b|cap[ií]tulo|\\bcap\\b|chapter|\\bch\\b|\\bissues?\\b|edi[cç][aã]o|\\bvolume)[\\s._#:-]*0*(\\d+(?:[.,]\\d+)?)", RegexOption.IGNORE_CASE)
        val tailRx = Regex("(?:^|[/_-])0*(\\d{1,4})/?$")
        val host = hostOf(pageUrl)
        val cands = clean.select("a[href]").filter { a ->
            val h = a.absUrl("href"); val t = a.text().trim()
            h.isNotBlank() && !h.endsWith("#") && !h.startsWith("javascript") && hostOf(h) == host && h.trimEnd('/') != pageUrl.trimEnd('/') && !Content.isTaxonomyUrl(h) &&
                t.length in 1..120 && !h.contains("/page/") && !h.contains("page=") &&
                (epRx.containsMatchIn(t) || epRx.containsMatchIn(h) ||
                    (tailRx.containsMatchIn(h.substringBefore('?')) && t.any { it.isLetter() } && t.any { it.isDigit() } && t.length <= 60))
        }
        if (cands.size < 2) return if (loose) looseChapters(clean, pageUrl) else emptyList()
        val main = if (cands.size >= 3) mainGroup(cands) else cands
        fun num(t: String, h: String): Double? =
            epRx.find(t)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull()
                ?: epRx.find(h)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull()
                ?: tailRx.find(h.substringBefore('?'))?.groupValues?.get(1)?.toDoubleOrNull()
        seasonSplit(clean, cands, pageUrl) { t, h -> num(t, h) }?.let { return it }
        val eps = main.map { a -> val t = a.text().trim(); val h = a.absUrl("href"); Episode(t, h, num(t, h)) }.distinctBy { it.url }
        if (eps.size < 2) return if (loose) looseChapters(clean, pageUrl) else emptyList()
        return eps.sortedWith(compareBy({ it.number == null }, { it.number ?: 0.0 }))
    }

    private val seasonHeadRx = listOf(
        Regex("""^(?:\d{1,2}\s+)?(?:temporada|season)\s*0*(\d{1,2})$""", RegexOption.IGNORE_CASE),
        Regex("""^0*(\d{1,2})\s*(?:ª|º|a|o)?\s*temporada$""", RegexOption.IGNORE_CASE),
        Regex("""^0*(\d{1,2})(?:st|nd|rd|th)\s+season$""", RegexOption.IGNORE_CASE))

    /** "Temporada 2", "1 Temporada 1", "Season 2", "2ª temporada", "2nd season" (só o título curto da divisão) -> número da temporada. */
    private fun seasonOfHeading(text: String): Int? {
        val t = text.trim().trimEnd(':', '-', '.', ' ')
        if (t.isEmpty() || t.length > 24) return null
        for (rx in seasonHeadRx) rx.find(t)?.let { m -> return m.groupValues[1].toIntOrNull()?.takeIf { it in 1..99 } }
        return null
    }

    /**
     * Páginas que dividem a série em temporadas (uma lista de episódios embaixo de cada "Temporada N"): o número do episódio recomeça em cada
     * temporada, e o agrupamento de sempre pegava só a primeira lista. Aqui a página é lida na ordem em que aparece: cada episódio fica na
     * última temporada citada antes dele. Devolve null quando não há pelo menos duas temporadas com episódios (aí vale o jeito de sempre).
     */
    private fun seasonSplit(clean: Document, cands: List<Element>, pageUrl: String, num: (String, String) -> Double?): List<Episode>? {
        val isCand = HashSet<Element>(cands)
        val seasonOf = HashMap<Element, Int>()
        var cur = 0
        for (e in clean.allElements) {
            if (e in isCand) { if (cur > 0) seasonOf[e] = cur; continue }
            if (e.tagName() == "a") continue
            val own = e.ownText()
            if (own.isBlank()) continue
            seasonOfHeading(own)?.let { cur = it }
        }
        val counts = HashMap<Int, Int>()
        for (a in cands) seasonOf[a]?.let { counts[it] = (counts[it] ?: 0) + 1 }
        val valid = counts.filter { it.value >= 2 }.keys
        if (valid.size < 2) return null
        var use = cands.filter { seasonOf[it] in valid }
        // só os links da própria série: o endereço dos episódios costuma trazer o nome da série (evita pegar "últimos episódios" de outras)
        val slug = pageUrl.substringBefore('?').trimEnd('/').substringAfterLast('/').lowercase()
        if (slug.length >= 5) {
            val same = use.filter { it.absUrl("href").lowercase().contains(slug) }
            if (same.size * 2 >= use.size && same.mapNotNull { seasonOf[it] }.toSet().size >= 2) use = same
        }
        return use.map { a -> val t = a.text().trim(); val h = a.absUrl("href"); Episode(t, h, num(t, h), seasonOf[a] ?: 0) }
            .distinctBy { it.url }
            .sortedWith(compareBy({ it.season }, { it.number == null }, { it.number ?: 0.0 }))
    }

    // ---------- análise do site: tipo e conteúdo adulto pelos primeiros resultados ----------
    fun analyze(base: String, cookie: String): Analysis {
        Engines.profile(base)?.let { p -> return Analysis(p.kinds.first().noImage(), p.adult) }   // site conhecido: tipo e +18 já sabidos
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
        when (hostKind(base)) { Kind.VIDEO -> v += 8; Kind.COMIC -> c += 8; else -> {} }   // o nome do site decide em caso de dúvida
        val kind = Engines.kindOfSite(base)?.noImage()   // site do catálogo do Aniyomi = anime
            ?: (if (Gate.images && im > maxOf(v, c) + 2) Kind.IMAGE else listOf(Kind.VIDEO to v, Kind.COMIC to (c + im)).maxByOrNull { it.second }?.takeIf { it.second > 0 }?.first)   // site só de imagens só vira Imagem na conta liberada
        val meta = d.select("meta").any { it.attr("name").equals("rating", true) && it.attr("content").lowercase().let { x -> "adult" in x || "mature" in x || "rta-5042" in x } }
        val guarded = NsfwGuard.analyzeHits(hits.take(12), base)   // mini IA: texto + miniaturas dos primeiros resultados
        val adultImg = guarded.count { it.adult }
        val adult = Engines.adultSite(base) || meta || Nsfw.detect(base, d.title()) || adultN >= maxOf(2, hits.size / 4) || (guarded.isNotEmpty() && adultImg * 100 / guarded.size >= 40)
        return Analysis(kind, adult)
    }

    // ---------- descrição e tags da página de um item ----------
    private val tagHref = Regex("/(genero|generos|genre|genres|tag|tags|categoria|categorias|category|categories|gen)(/|\\?|=|-)", RegexOption.IGNORE_CASE)
    private val tagSkip = "nav, header, footer, aside, .menu, .navbar, .nav, #menu, .sidebar, #sidebar, .widget, .dropdown, .dropdown-menu, .footer, .header, .topbar, .breadcrumb, .breadcrumbs"
    private val tagBad = setOf("home", "inicio", "início", "todos", "all", "ver mais", "mais", "login", "registrar", "entrar", "novo", "new", "populares", "lancamentos", "lançamentos", "generos", "gêneros", "genres", "categorias", "tags")

    /** Lê a página do item e devolve a descrição (sinopse), as tags (com o link de cada uma no site) e o autor, quando o site mostra. */
    fun details(url: String, cookie: String): PageDetails = try { detailsFrom(html(url, cookie)) } catch (e: Exception) { PageDetails("", emptyList(), null) }

    fun detailsFrom(d: Document): PageDetails {
        val meta = d.selectFirst("meta[property=og:description], meta[name=description], meta[name=twitter:description]")?.attr("content")?.trim().orEmpty()
        val box = d.select("[itemprop=description], .sinopse, .synopsis, .sinopsis, .description, .desc, .summary, #sinopse, #synopsis, .anime-description, .manga-description, .resumo, .story")
            .map { it.text().trim() }.filter { it.length in 50..2500 }.maxByOrNull { it.length }.orEmpty()
        val desc = (if (box.isNotBlank()) box else meta).replace(Regex("\\s+"), " ").take(1500)
        val found = LinkedHashMap<String, Tag>()
        fun take(a: Element, ignoreSkip: Boolean) {
            val h = a.absUrl("href"); val t = a.text().trim().trim(',', ';', '#', '|').trim()
            if (h.isBlank() || t.length !in 2..26 || t.all { it.isDigit() } || t.lowercase() in tagBad) return
            if (h.startsWith("javascript") || h.endsWith("#")) return
            if (!tagHref.containsMatchIn(h)) return
            if (!ignoreSkip && a.closest(tagSkip) != null) return
            found.putIfAbsent(Rel.norm(t), Tag(t, h))
        }
        for (a in d.select("a[href]")) { take(a, false); if (found.size >= 12) break }
        if (found.isEmpty()) {   // sites cujo bloco de gêneros fica dentro de coluna lateral: só aceita dentro de blocos que falam de gênero/tag
            for (a in d.select("[class*=genre], [class*=genero], [class*=tag], [class*=categ], [itemprop=genre], .info a[href], .meta a[href]").flatMap { if (it.tagName() == "a") listOf(it) else it.select("a[href]") }) { take(a, true); if (found.size >= 12) break }
        }
        if (found.isEmpty()) {
            val names = d.select("meta[property=article:tag], [itemprop=genre]").map { (it.attr("content").ifBlank { it.text() }).trim() }.filter { it.length in 2..26 }
            for (n in names.take(10)) found.putIfAbsent(Rel.norm(n), Tag(n, ""))
        }
        val author = d.selectFirst("[itemprop=author], .author, .autor")?.text()?.trim()?.takeIf { it.length in 2..60 }
        return PageDetails(desc, found.values.toList(), author)
    }
}

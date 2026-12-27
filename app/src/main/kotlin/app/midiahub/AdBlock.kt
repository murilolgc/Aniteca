package app.midiahub

import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Bloqueador de anúncios do Aniteca, usado em TODO acesso à web do app:
 *  - todos os pedidos de rede (busca, páginas, miniaturas, downloads): servidor de anúncio = pedido recusado;
 *  - navegadores internos (modo compatível, busca por navegador, página renderizada, login): pedidos de anúncio viram resposta vazia,
 *    anúncios de tela e blocos de banner somem (CSS) e a página não pula para site de anúncio;
 *  - leitura das páginas (resultados da busca, capítulos, páginas de mangá, episódios): blocos de anúncio e imagens de anúncio são ignorados.
 * A lista de servidores vem embutida e é atualizada sozinha uma vez por semana (se a internet deixar). Dá para ligar e desligar em Ajustes.
 */
object AdBlock {
    @Volatile var enabled = true
    private val count = AtomicInteger()
    val blockedCount: Int get() = count.get()

    /** Pedido recusado por ser de anúncio. */
    class Blocked(host: String) : java.io.IOException("anúncio bloqueado: $host")

    /** Redes de anúncio, pop-under, push e rastreio muito conhecidas (vale o domínio e todos os subdomínios). */
    private val builtin: Set<String> = (
        "doubleclick.net googlesyndication.com googleadservices.com adservice.google.com pagead2.googlesyndication.com google-analytics.com " +
        "adsense.google.com amazon-adsystem.com adnxs.com adsrvr.org adform.net criteo.com criteo.net pubmatic.com rubiconproject.com openx.net " +
        "casalemedia.com smartadserver.com moatads.com scorecardresearch.com quantserve.com adsafeprotected.com teads.tv media.net zedo.com " +
        "bidswitch.net taboola.com outbrain.com mgid.com revcontent.com adskeeper.com adcash.com admaven.com ad-maven.com adspyglass.com " +
        "popads.net popcash.net propellerads.com propeller-tracking.com exoclick.com exosrv.com exdynsrv.com juicyads.com trafficjunky.com " +
        "trafficfactory.com trafficstars.com adsterra.com adsterratools.com onclickads.net clickadu.com hilltopads.net hilltopads.com a-ads.com " +
        "plugrush.com realsrv.com tsyndicate.com magsrv.com yllix.com ero-advertising.com adxpansion.com popunder.net monetag.com " +
        "pushails.com pushwhy.com richpush.co push-sdk.com notix.io onesignal-ads.com clickaine.com bidgear.com adtng.com adtelligent.com " +
        "advertising.com adblade.com adbooth.com adbrite.com admixer.net adriver.ru ads.yahoo.com adtech.de adtechus.com adition.com " +
        "affiliate-b.com aff-handler.com mediavine.com ezoic.net ezodn.com sovrn.com sharethrough.com triplelift.com undertone.com yieldmo.com " +
        "33across.com lijit.com indexww.com contextweb.com conversantmedia.com tapad.com turn.com serving-sys.com eyeota.net bluekai.com " +
        "demdex.net krxd.net exelator.com liadm.com mathtag.com rlcdn.com agkn.com bttrack.com adgrx.com adhigh.net adspeed.net adtrue.com " +
        "clickadilla.com clickdealer.com clkrev.com cpmstar.com cpx.to dolohen.com eroadvertising.com evadav.com galaksion.com " +
        "go.oclasrv.com oclaserver.com ad-delivery.net adservetx.media popmyads.com popunderjs.com pop-turbo.com " +
        "trafficforce.com traffichunt.com trafmag.com tubecorporate.com tsyndicate.com vidoomy.com vi.ai " +
        "yadro.ru mc.yandex.ru an.yandex.ru adfox.ru hotjar.com mouseflow.com clarity.ms " +
        "adsco.re adscore.com adsupply.com advertserve.com adverticum.net bannerflow.net ad.gt adgear.com"
        ).split(" ").filter { it.contains('.') }.toSet()

    @Volatile private var extra: Set<String> = emptySet()
    /** Nunca bloqueados (o app depende deles). Os sites cadastrados em Fontes também entram aqui. */
    private val safeBase = setOf("github.com", "githubusercontent.com", "supabase.co", "supabase.com", "gstatic.com", "googleapis.com", "jsdelivr.net", "cloudflare.com", "cdnjs.cloudflare.com")
    @Volatile private var safe: Set<String> = safeBase

    fun protect(hosts: Collection<String>) { safe = safeBase + hosts.map { it.lowercase().removePrefix("www.") } }

    private fun inSet(h: String, s: Set<String>): Boolean {
        var x = h
        while (true) {
            if (x in s) return true
            val i = x.indexOf('.'); if (i < 0) return false
            x = x.substring(i + 1); if (!x.contains('.')) return false
        }
    }

    /** O servidor [host] é de anúncio? */
    fun isAd(host: String?): Boolean {
        if (!enabled || host.isNullOrBlank()) return false
        val h = host.lowercase()
        if (inSet(h, safe)) return false
        return inSet(h, builtin) || inSet(h, extra)
    }
    fun isAdUrl(url: String?): Boolean = enabled && !url.isNullOrBlank() && isAd(hostOf(url))
    private fun hostOf(u: String): String? = try { java.net.URI(u).host } catch (e: Exception) { null }

    /** Pedido de rede comum (OkHttp): recusa servidor de anúncio. */
    fun check(host: String) { if (isAd(host)) { count.incrementAndGet(); throw Blocked(host) } }

    private val adPath = Regex("adsbygoogle|/pagead/|popunder|pop-under|/adserver|show_ads|/adframe|[/_.-]ads?\\.js|bannerads?[/_.-]", RegexOption.IGNORE_CASE)

    /** Navegador interno: devolve uma resposta vazia no lugar do anúncio (ou null = deixa passar). [siteHost] = o site da página, que nunca é bloqueado. */
    fun intercept(req: WebResourceRequest, siteHost: String?): WebResourceResponse? {
        // bloqueio permanente: vale mesmo com o bloqueador de anúncios desligado
        if (Safety.url(req.url.toString())) return WebResourceResponse("text/plain", "utf-8", java.io.ByteArrayInputStream(Safety.MESSAGE.toByteArray()))
        if (!enabled) return null
        val host = req.url.host?.lowercase() ?: return null
        val own = siteHost != null && siteHost.isNotBlank() && (host == siteHost || host.endsWith(".$siteHost"))
        val bad = if (own) (!req.isForMainFrame && adPath.containsMatchIn(req.url.toString())) else (isAd(host) || (!req.isForMainFrame && adPath.containsMatchIn(req.url.toString())))
        if (!bad) return null
        count.incrementAndGet()
        return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
    }
    /** Navegar a página inteira para servidor de anúncio (redirecionamento de propaganda): recusa. */
    fun blocksNavigation(host: String?): Boolean = isAd(host)

    // ---------- blocos de anúncio na página ----------
    private val adClass = Regex("^(ads?|adv|advert\\w*|advertisement|adsbygoogle|ad-(banner|box|container|wrapper|slot|block|unit|space|area|top|bottom|side|sidebar|inner|holder|label)|banner-?ads?|sponsor\\w*|publicidade|propaganda|popunder|pop-under|popup-?ads?)$", RegexOption.IGNORE_CASE)
    private val adId = Regex("^(ads?|ad[-_].*|ads[-_].*|div-gpt-ad.*|google_ads.*|adsbygoogle|sponsor.*|banner-?ads?)$", RegexOption.IGNORE_CASE)

    /** O elemento é um bloco de anúncio (classe/id de anúncio, link patrocinado, anúncio do Google ou link para servidor de anúncio)? */
    fun isAdElement(e: Element): Boolean {
        if (!enabled) return false
        val tag = e.tagName()
        if (tag == "html" || tag == "body" || tag == "main") return false
        if (tag == "ins" && e.className().contains("adsbygoogle", true)) return true
        if (e.className().split(' ').any { it.isNotBlank() && adClass.matches(it) }) return true
        if (e.id().isNotBlank() && adId.matches(e.id())) return true
        if (e.hasAttr("data-ad") || e.hasAttr("data-ad-slot") || e.hasAttr("data-ad-client") || e.hasAttr("data-adunit")) return true
        if (tag == "a") {
            if (e.attr("rel").contains("sponsored", true)) return true
            if (isAdUrl(e.absUrl("href"))) return true
        }
        if (tag == "iframe" || tag == "script") { if (isAdUrl(e.absUrl("src"))) return true }
        return false
    }
    /** Tira da página (cópia em memória) tudo que for bloco de anúncio. */
    fun strip(d: Document): Document {
        if (!enabled) return d
        d.allElements.filter { isAdElement(it) }.forEach { try { it.remove() } catch (e: Exception) { } }
        return d
    }
    /** Resultado de busca que é anúncio (link ou miniatura de servidor de anúncio)? */
    fun isAdHit(pageUrl: String, thumb: String?): Boolean = isAdUrl(pageUrl) || isAdUrl(thumb)

    /** CSS para esconder espaços de anúncio no navegador interno. */
    private const val CSS = ".ads,.ad,.adv,.advert,.advertisement,.adsbygoogle,ins.adsbygoogle,.ad-banner,.ad-box,.ad-container,.ad-wrapper,.ad-slot,.ad-unit," +
        ".banner-ad,.banner-ads,.sponsor,.sponsored,.sponsors,.publicidade,.propaganda,.popunder,.pop-under,.popup-ad,[id^='ad-'],[id^='ads-'],[id^='ad_']," +
        "[id^='div-gpt-ad'],[id^='google_ads'],[data-ad],[data-ad-slot],[data-ad-client],a[rel~='sponsored']{display:none!important}"
    val cosmeticJs: String = "(function(){try{if(document.getElementById('__aniteca_adblock'))return;var s=document.createElement('style');s.id='__aniteca_adblock';" +
        "s.textContent=" + org.json.JSONObject.quote(CSS) + ";(document.head||document.documentElement).appendChild(s);}catch(e){}})()"

    // ---------- lista de servidores atualizável ----------
    private const val LIST_URL = "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts"
    private fun parse(lines: List<String>): Set<String> {
        val out = HashSet<String>()
        for (raw in lines) {
            val l = raw.substringBefore('#').trim()
            if (!(l.startsWith("0.0.0.0 ") || l.startsWith("127.0.0.1 "))) continue
            val h = l.split(Regex("\\s+")).getOrNull(1)?.lowercase() ?: continue
            if (h.contains('.') && h != "localhost" && !h.endsWith(".local") && out.size < 300_000) out += h
        }
        return out
    }
    /** Carrega a lista guardada e, se tiver mais de 7 dias (ou não existir), baixa uma nova em segundo plano. */
    fun start(dir: File) {
        val f = File(dir, "adblock_hosts.txt")
        Thread {
            try { if (f.exists()) extra = parse(f.readLines()) } catch (e: Exception) { }
            try { if (!f.exists() || System.currentTimeMillis() - f.lastModified() > 7L * 86_400_000L) update(f) } catch (e: Exception) { }
        }.apply { isDaemon = true; start() }
    }
    private fun update(f: File) {
        val c = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()   // cliente à parte: não passa pelo próprio bloqueador
        val r = c.newCall(Request.Builder().url(LIST_URL).header("User-Agent", Net.UA).build()).execute()
        try {
            if (!r.isSuccessful) return
            val txt = r.body?.string() ?: return
            val set = parse(txt.lines())
            if (set.size < 1000) return      // lista estranha/cortada: mantém a que já tem
            val tmp = File(f.path + ".tmp"); tmp.writeText(txt)
            if (f.exists()) f.delete()
            tmp.renameTo(f); extra = set
        } finally { r.close() }
    }
}

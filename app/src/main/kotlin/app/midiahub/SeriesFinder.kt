package app.midiahub
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import org.jsoup.nodes.Document
import java.net.URI

/** A série (ou anime) de origem de um episódio: o link da página dela, o nome e a capa. */
@Serializable data class SeriesRef(val url: String, val title: String, val thumb: String? = null)

/** Descobre a série de origem de um episódio olhando a página do próprio episódio (dados do site, migalhas de pão e links). */
object SeriesFinder {
    private fun host(u: String) = runCatching { URI(u).host?.removePrefix("www.") }.getOrNull()
    private fun same(a: String, b: String) = a.substringBefore('#').trimEnd('/') == b.substringBefore('#').trimEnd('/')
    private val upWords = Regex("todos os epis|all episodes|lista de epis|episode list|ver (a )?(s[eé]rie|anime)|voltar (para|[aà]) (a )?(s[eé]rie|anime)|p[aá]gina d[oa] (s[eé]rie|anime)", RegexOption.IGNORE_CASE)

    private fun urlOf(x: JsonElement?): String? = when (x) {
        is JsonPrimitive -> x.contentOrNull
        is JsonObject -> ((x["@id"] ?: x["url"]) as? JsonPrimitive)?.contentOrNull
        else -> null
    }

    /** Páginas que podem ser a da série, da mais provável para a menos. */
    private fun candidates(doc: Document, epUrl: String, nb: String): List<String> {
        val score = LinkedHashMap<String, Int>()
        fun add(raw: String?, pts: Int) {
            val a = raw?.trim().orEmpty()
            if (a.isEmpty() || a.startsWith("#") || a.startsWith("javascript", true) || a.startsWith("mailto", true)) return
            val abs = try { URI(epUrl).resolve(a).toString() } catch (e: Exception) { return }
            val u = abs.substringBefore('#')
            if (!u.startsWith("http") || same(u, epUrl) || host(u) != host(epUrl)) return
            val path = runCatching { URI(u).path }.getOrNull().orEmpty().trim('/')
            if (path.isEmpty()) return                       // a página inicial do site não é uma série
            score[u] = (score[u] ?: 0) + pts
        }
        // 1) dados estruturados que o site entrega (JSON-LD): "parte da série" e trilha de navegação
        fun walk(e: JsonElement) {
            when (e) {
                is JsonObject -> {
                    for (k in listOf("partOfSeries", "isPartOf")) urlOf(e[k])?.let { add(it, 12) }
                    if ((e["@type"] as? JsonPrimitive)?.contentOrNull == "BreadcrumbList") {
                        val urls = (e["itemListElement"] as? JsonArray).orEmpty().mapNotNull { urlOf((it as? JsonObject)?.get("item")) }
                        urls.filter { !same(it, epUrl) }.lastOrNull()?.let { add(it, 9) }
                    }
                    e.values.forEach { walk(it) }
                }
                is JsonArray -> e.forEach { walk(it) }
                else -> {}
            }
        }
        for (sc in doc.select("script[type=application/ld+json]")) runCatching { walk(Json.parseToJsonElement(sc.data())) }
        // 2) migalhas de pão da própria página
        doc.select("[class*=breadcrumb] a[href], [itemtype*=BreadcrumbList] a[href], nav[aria-label*=readcrumb] a[href]")
            .filter { !same(it.absUrl("href"), epUrl) }.lastOrNull()?.let { add(it.absUrl("href"), 7) }
        // 3) links com o nome da série ou "todos os episódios"
        for (a in doc.select("a[href]")) {
            val t = a.text().trim(); if (t.isEmpty() || t.length > 120) continue
            val tn = normTitle(t)
            var pts = 0
            if (nb.isNotEmpty() && tn == nb) pts += 10
            else if (nb.length >= 4 && tn.length >= 4 && (tn.contains(nb) || nb.contains(tn)) && parseEpisodeStrict(t) == null) pts += 5
            if (upWords.containsMatchIn(t)) pts += 5
            if (pts > 0) add(a.absUrl("href"), pts)
        }
        // 4) palpite pelo endereço: tira o último pedaço (…/serie/episodio-5 → …/serie/)
        runCatching {
            val u = URI(epUrl); val segs = u.path.trim('/').split('/').filter { it.isNotEmpty() }
            if (segs.size >= 2) add(URI(u.scheme, u.authority, "/" + segs.dropLast(1).joinToString("/") + "/", null, null).toString(), 2)
        }
        return score.entries.sortedByDescending { it.value }.map { it.key }.take(4)
    }

    private fun cleanTitle(t: String): String {
        val first = t.split(Regex("\\s[|–—-]\\s")).first().trim()
        return if (first.length >= 2) first else t.trim()
    }
    private fun pageTitle(d: Document, nb: String, base: String): String {
        fun ok(t: String) = t.isNotEmpty() && t.length <= 120 && normTitle(t).let { it.contains(nb) || (it.length >= 4 && nb.contains(it)) }
        val h1 = d.select("h1").firstOrNull()?.text()?.trim().orEmpty()
        val og = d.select("meta[property=og:title]").attr("content").trim()
        return listOf(h1, og).firstOrNull { ok(it) }?.let { cleanTitle(it) } ?: base
    }

    /** Devolve a série de origem do episódio (confirmada: a página dela lista episódios), ou null se não achou. */
    fun find(epUrl: String, epTitle: String, epThumb: String?, cookie: String): SeriesRef? {
        val base = parseEpisodeStrict(epTitle)?.first ?: return null
        val nb = normTitle(base)
        val doc = Net.html(epUrl, cookie)
        for (c in candidates(doc, epUrl, nb)) {
            val d = try { Net.html(c, cookie) } catch (e: Exception) { continue }
            val eps = Net.episodesFromHtml(d.outerHtml(), c)
            val title = pageTitle(d, nb, base)
            val nt = normTitle(title)
            val match = nb.isNotEmpty() && (nt.contains(nb) || (nt.length >= 4 && nb.contains(nt)))
            if (eps.any { same(it.url, epUrl) } || (eps.size >= 2 && match)) {
                val thumb = d.select("meta[property=og:image]").attr("abs:content").ifBlank { null } ?: epThumb
                return SeriesRef(c, title, thumb)
            }
        }
        return null
    }
}

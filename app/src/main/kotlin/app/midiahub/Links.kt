package app.midiahub

/** Um link só por obra/fonte na conta: "http/https", "www.", barra no fim e marcas de rastreio não fazem um link diferente. */
object Links {
    private val tracking = Regex("^(utm_\\w+|fbclid|gclid|yclid|mc_eid|igshid)$", RegexOption.IGNORE_CASE)

    fun key(url: String): String {
        val u = url.trim()
        if (!u.startsWith("http://", true) && !u.startsWith("https://", true)) return u
        var rest = u.substringAfter("://")
        var frag = rest.substringAfter('#', ""); rest = rest.substringBefore('#')
        if (!frag.startsWith("/") && !frag.startsWith("!")) frag = ""   // só conta o "#" que é caminho (sites em JavaScript)
        val query = rest.substringAfter('?', "").split('&').filter { it.isNotBlank() && !tracking.matches(it.substringBefore('=')) }.joinToString("&")
        rest = rest.substringBefore('?')
        val host = rest.substringBefore('/').lowercase().removePrefix("www.")
        val path = rest.substringAfter('/', "").trimEnd('/')
        return host + "/" + path + (if (query.isEmpty()) "" else "?$query") + (if (frag.isEmpty()) "" else "#$frag")
    }

    class Cleaned(val remote: Remote, val keepers: List<CItem>, val dropItems: List<String>, val dropSources: List<String>)

    /** Acha links repetidos na nuvem: fica um só (o que este aparelho já usa, senão o mais novo), com categorias e favorito somados. */
    fun clean(lib: Library, remote: Remote, now: Long): Cleaned {
        val localItems = lib.items.map { it.pageUrl }.toSet()
        val localSources = lib.sources.map { it.baseUrl }.toSet()
        val keepers = ArrayList<CItem>(); val dropItems = ArrayList<String>(); val dropSources = ArrayList<String>()
        val items = remote.items.groupBy { key(it.page_url) }.values.map { g ->
            if (g.size == 1) g[0] else {
                val best = g.sortedWith(compareByDescending<CItem> { it.page_url in localItems }.thenByDescending { it.updated_ms }).first()
                dropItems += g.filter { it.page_url != best.page_url }.map { it.page_url }
                val cats = g.flatMap { it.cats() }.distinct()
                best.copy(category = cats.firstOrNull(), categories = categoriesJson(cats), fav = g.any { it.fav }, updated_ms = now).also { keepers += it }
            }
        }
        val sources = remote.sources.groupBy { key(it.base_url) }.values.map { g ->
            val best = g.firstOrNull { it.base_url in localSources } ?: g[0]
            dropSources += g.filter { it.base_url != best.base_url }.map { it.base_url }
            best.copy(favorite = g.any { it.favorite })
        }
        return Cleaned(remote.copy(items = items, sources = sources), keepers, dropItems, dropSources)
    }

    /** Faz a biblioteca do aparelho usar o mesmo link que já está na nuvem (e junta as repetições locais). */
    fun relink(lib: Library, remote: Remote): Library {
        val ri = remote.items.associate { key(it.page_url) to it.page_url }
        val rs = remote.sources.associate { key(it.base_url) to it.base_url }
        fun item(u: String) = ri[key(u)] ?: u
        fun src(u: String) = rs[key(u)] ?: u
        val items = lib.items.map { it.copy(pageUrl = item(it.pageUrl), sourceUrl = src(it.sourceUrl), epOf = if (it.epOf.isEmpty()) "" else item(it.epOf)) }
            .groupBy { key(it.pageUrl) }.values.map { g ->
                if (g.size == 1) g[0] else g.maxByOrNull { it.updatedMs }!!.copy(categories = g.flatMap { it.categories }.distinct(), fav = g.any { it.fav })
            }
        val sources = lib.sources.map { it.copy(baseUrl = src(it.baseUrl)) }.distinctBy { key(it.baseUrl) }
        val progress = lib.progress.map { it.copy(pageUrl = item(it.pageUrl), parent = if (it.parent.isEmpty()) "" else item(it.parent)) }
            .groupBy { it.pageUrl }.values.map { g -> g.maxByOrNull { it.updatedMs }!! }
        return lib.copy(items = items, sources = sources, progress = progress)
    }
}

package app.midiahub

import org.jsoup.nodes.Document

/**
 * "Mapa" da estrutura das páginas que o app lê (busca e itens abertos). Sobe para a nuvem só quando a estrutura é nova
 * (a assinatura é única na tabela page_structures). Não leva texto da página, título, busca digitada nem endereço completo:
 * só o nome do site, o formato do caminho e quais blocos (tag.classe) se repetem.
 */
object PageMap {
    data class Entry(val host: String, val shape: String, val signature: String, val structure: String)
    private val queue = java.util.concurrent.ConcurrentLinkedQueue<Entry>()
    private val seen = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private val words = setOf("videos", "video", "search", "manga", "mangas", "manhwa", "anime", "animes", "episode", "episodio", "chapter", "capitulo",
        "gallery", "galeria", "categories", "category", "tags", "tag", "page", "filme", "filmes", "serie", "series", "watch", "assistir", "ler", "read", "g", "posts", "post")
    private val state = Regex("^(watched|viewed|visited|lazy|loaded|loading|active|selected|hover|focus)|--(watched|active|selected|loaded)$", RegexOption.IGNORE_CASE)
    private val contentClass = Regex("^(tag|category|post|genre|term|author|user|artist)[-_]", RegexOption.IGNORE_CASE)

    fun host(url: String) = url.substringAfter("://").substringBefore('/').substringBefore('?').lowercase().removePrefix("www.")
    fun shape(url: String): String {
        val rest = url.substringAfter("://").substringBefore('?').substringBefore('#').substringAfter('/', "")
        return "/" + rest.split('/').filter { it.isNotBlank() }.joinToString("/") { if (it.lowercase() in words) it.lowercase() else "*" }
    }

    fun describe(d: Document): Entry? {
        val url = d.location()
        if (!url.startsWith("http")) return null
        val molds = HashMap<String, Int>(); val data = sortedSetOf<String>()
        for (e in d.allElements) {
            for (a in e.attributes()) if (a.key.startsWith("data-") && a.key.length <= 30 && data.size < 40) data += a.key
            val cls = e.classNames().filter { it.length <= 40 && !it.any(Char::isDigit) && !state.containsMatchIn(it) && !contentClass.containsMatchIn(it) }.sorted().take(3)
            val tag = e.tagName()
            if (cls.isEmpty() && tag != "video" && tag != "iframe" && tag != "source" && tag != "select") continue
            val k = (tag + cls.joinToString("") { ".$it" })
            molds[k] = (molds[k] ?: 0) + 1
        }
        val main = molds.filter { it.value >= 3 || it.key.startsWith("video") || it.key.startsWith("iframe") }
        if (main.isEmpty()) return null
        val host = host(url); val shape = shape(url)
        val sig = java.security.MessageDigest.getInstance("SHA-256").digest((host + "|" + shape + "|" + main.keys.sorted().joinToString(",")).toByteArray())
            .joinToString("") { "%02x".format(it) }.take(32)
        val scripts = d.select("script").joinToString("") { it.data() }
        val marks = listOf("pageURL", "initials", "m3u8", ".mp4", "ld+json", "__NEXT_DATA__", "chapter_data").filter { scripts.contains(it) }
        val text = "blocos: " + main.entries.sortedByDescending { it.value }.take(80).joinToString("; ") { it.key + " x" + it.value } +
            " | data: " + data.joinToString(",") + " | scripts: " + marks.joinToString(",") +
            " | links=" + d.select("a[href]").size + " videos=" + d.select("a[href*=/videos/]").size + " imgs=" + d.select("img").size
        return Entry(host, shape, sig, text.take(6000))
    }

    /** Chamado a cada página lida. Uma vez por site e formato de caminho em cada abertura do app. */
    fun observe(d: Document) {
        try {
            val url = d.location()
            if (seen.size >= 60 || !seen.add(host(url) + shape(url))) return
            describe(d)?.let { if (queue.size < 60) queue.add(it) }
        } catch (e: Exception) { }
    }
    fun pending() = queue.isNotEmpty()
    fun drain(max: Int = 20): List<Entry> { val out = ArrayList<Entry>(); while (out.size < max) { out.add(queue.poll() ?: break) }; return out }
    fun requeue(items: List<Entry>) { items.forEach { if (queue.size < 60) queue.add(it) } }
}

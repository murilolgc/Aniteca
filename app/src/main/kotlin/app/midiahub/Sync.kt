package app.midiahub
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive

@Serializable data class CSource(val name: String, val base_url: String, val search_template: String? = null, val kind: String, val adult: Boolean = false,
    val browser_search: Boolean = false, val favorite: Boolean = false)
@Serializable data class CItem(val source_base_url: String, val title: String, val page_url: String, val thumb: String? = null,
    val kind: String, val adult: Boolean = false, val category: String? = null, val updated_ms: Long = 0, val added_ms: Long = 0,
    val categories: String? = null,   // lista em JSON, ex.: ["Ação","Favoritos"]
    val author: String? = null, val base_count: Int = 0, val live_count: Int = 0,
    val tags: String? = null, val descr: String? = null, val fav: Boolean = false)
@Serializable data class CCategory(val name: String, val nsfw: Boolean = false)
@Serializable data class CProgress(val page_url: String, val position_ms: Long = 0, val page_index: Int = 0, val updated_ms: Long = 0,
    val duration_ms: Long = 0, val total: Int = 0, val done: Boolean = false, val parent: String = "", val label: String = "")
@Serializable data class CPref(val key: String, val value: String = "", val updated_ms: Long = 0)
data class Remote(val sources: List<CSource>, val items: List<CItem>, val categories: List<CCategory>, val progress: List<CProgress>, val prefs: List<CPref> = emptyList())

fun tagsJson(t: List<Tag>): String = Json.encodeToString(t)
private fun parseTags(s: String?): List<Tag> = s?.let { runCatching { Json.decodeFromString<List<Tag>>(it) }.getOrNull() } ?: emptyList()

/** Categorias do item na nuvem: a lista nova, mais a coluna antiga (de versões anteriores do app). */
fun categoriesJson(c: List<String>): String = JsonArray(c.map { JsonPrimitive(it) }).toString()
fun CItem.cats(): List<String> {
    val l = categories?.let { s -> runCatching { Json.parseToJsonElement(s).jsonArray.map { it.jsonPrimitive.content } }.getOrNull() } ?: emptyList()
    return (l + listOfNotNull(category)).distinct()
}

private fun kindOf(s: String) = Kind.entries.firstOrNull { it.name == s } ?: Kind.VIDEO
/** Na nuvem o tipo da fonte é um texto: "VIDEO" ou, se tiver mais de um, "VIDEO,COMIC" (versões antigas leem só o primeiro... ou caem em vídeo, sem travar). */
private fun kindsOf(s: String): List<Kind> = s.split(",").mapNotNull { p -> Kind.entries.firstOrNull { it.name == p.trim() } }.ifEmpty { listOf(Kind.VIDEO) }

/** Junta o que veio da nuvem com o local. Categoria/NSFW e progresso: vence o mais recente. */
fun Library.merge(r: Remote): Library {
    fun gone(t: String, k: String) = "$t|$k" in pendingDeletes
    val sKeys = sources.map { it.baseUrl }.toSet()
    val addS = r.sources.filter { it.base_url !in sKeys && !gone("sources", it.base_url) }
        .map { val ks = kindsOf(it.kind); Source(it.base_url, it.name, it.search_template, ks.first(), it.adult, browserSearch = it.browser_search, favorite = it.favorite, extraKinds = ks.drop(1)) }
    val cKeys = categories.map { it.name }.toSet()
    val addC = r.categories.filter { it.name !in cKeys && !gone("categories", it.name) }.map { Category(it.name, it.nsfw) }
    val rItems = r.items.associateBy { it.page_url }
    val iKeys = items.map { it.pageUrl }.toSet()
    val mergedI = items.map { i -> val ri = rItems[i.pageUrl]
        if (ri != null && ri.updated_ms > i.updatedMs) i.copy(category = null, categories = ri.cats(), adult = ri.adult, updatedMs = ri.updated_ms, title = ri.title.ifBlank { i.title }, thumb = ri.thumb ?: i.thumb,
            author = ri.author ?: i.author, baseCount = if (ri.base_count > 0) ri.base_count else i.baseCount, liveCount = if (ri.live_count > 0) ri.live_count else i.liveCount,
            desc = ri.descr ?: i.desc, tags = parseTags(ri.tags).ifEmpty { i.tags }, fav = ri.fav) else i }
    val addI = r.items.filter { it.page_url !in iKeys && !gone("items", it.page_url) }
        .map { Item(it.page_url, it.source_base_url, it.title, it.thumb, kindOf(it.kind), it.adult, updatedMs = it.updated_ms, addedMs = it.added_ms, categories = it.cats(),
            author = it.author ?: "", baseCount = it.base_count, liveCount = it.live_count,
            desc = it.descr ?: "", tags = parseTags(it.tags), fav = it.fav) }
    val rProg = r.progress.associateBy { it.page_url }
    val pKeys = progress.map { it.pageUrl }.toSet()
    val mergedP = progress.map { p -> val rp = rProg[p.pageUrl]
        if (rp != null && rp.updated_ms > p.updatedMs) p.copy(positionMs = rp.position_ms, pageIndex = rp.page_index, updatedMs = rp.updated_ms,
            durationMs = if (rp.duration_ms > 0) rp.duration_ms else p.durationMs, total = if (rp.total > 0) rp.total else p.total,
            done = p.done || rp.done, parent = rp.parent.ifBlank { p.parent }, label = rp.label.ifBlank { p.label }) else p }
    val addP = r.progress.filter { it.page_url !in pKeys }
        .map { Progress(it.page_url, it.position_ms, it.page_index, it.updated_ms, it.duration_ms, it.total, it.done, it.parent, it.label) }
    val rt = r.prefs.firstOrNull { it.key == "theme" }
    val st = if (rt != null && rt.updated_ms > settings.themeMs && (rt.value == "TOMATO" || rt.value == "ORIGINAL")) settings.copy(theme = rt.value, themeMs = rt.updated_ms) else settings
    return copy(sources = sources + addS, categories = categories + addC, items = (mergedI + addI).filter { Gate.images || it.kind != Kind.IMAGE }, progress = mergedP + addP, settings = st)
}

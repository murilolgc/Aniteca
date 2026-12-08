package app.midiahub
import kotlinx.serialization.Serializable

@Serializable data class CSource(val name: String, val base_url: String, val search_template: String? = null, val kind: String, val adult: Boolean = false)
@Serializable data class CItem(val source_base_url: String, val title: String, val page_url: String, val thumb: String? = null,
    val kind: String, val adult: Boolean = false, val category: String? = null, val updated_ms: Long = 0)
@Serializable data class CCategory(val name: String, val nsfw: Boolean = false)
@Serializable data class CProgress(val page_url: String, val position_ms: Long = 0, val page_index: Int = 0, val updated_ms: Long = 0)
data class Remote(val sources: List<CSource>, val items: List<CItem>, val categories: List<CCategory>, val progress: List<CProgress>)

private fun kindOf(s: String) = Kind.entries.firstOrNull { it.name == s } ?: Kind.VIDEO

/** Junta o que veio da nuvem com o local. Categoria/NSFW e progresso: vence o mais recente. */
fun Library.merge(r: Remote): Library {
    fun gone(t: String, k: String) = "$t|$k" in pendingDeletes
    val sKeys = sources.map { it.baseUrl }.toSet()
    val addS = r.sources.filter { it.base_url !in sKeys && !gone("sources", it.base_url) }
        .map { Source(it.base_url, it.name, it.search_template, kindOf(it.kind), it.adult) }
    val cKeys = categories.map { it.name }.toSet()
    val addC = r.categories.filter { it.name !in cKeys && !gone("categories", it.name) }.map { Category(it.name, it.nsfw) }
    val rItems = r.items.associateBy { it.page_url }
    val iKeys = items.map { it.pageUrl }.toSet()
    val mergedI = items.map { i -> val ri = rItems[i.pageUrl]
        if (ri != null && ri.updated_ms > i.updatedMs) i.copy(category = ri.category, adult = ri.adult, updatedMs = ri.updated_ms) else i }
    val addI = r.items.filter { it.page_url !in iKeys && !gone("items", it.page_url) }
        .map { Item(it.page_url, it.source_base_url, it.title, it.thumb, kindOf(it.kind), it.adult, it.category, null, it.updated_ms) }
    val rProg = r.progress.associateBy { it.page_url }
    val pKeys = progress.map { it.pageUrl }.toSet()
    val mergedP = progress.map { p -> val rp = rProg[p.pageUrl]
        if (rp != null && rp.updated_ms > p.updatedMs) p.copy(positionMs = rp.position_ms, pageIndex = rp.page_index, updatedMs = rp.updated_ms) else p }
    val addP = r.progress.filter { it.page_url !in pKeys }.map { Progress(it.page_url, it.position_ms, it.page_index, it.updated_ms) }
    return copy(sources = sources + addS, categories = categories + addC, items = mergedI + addI, progress = mergedP + addP)
}

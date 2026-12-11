package app.midiahub
import java.util.Locale

fun fmtTime(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0L); val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, sec) else String.format(Locale.US, "%d:%02d", m, sec)
}
fun fmtNum(d: Double): String = if (d % 1.0 == 0.0) d.toLong().toString() else d.toString()
/** Nome do tipo na busca e nas fontes: Anime, Mangá ou Imagem. */
fun kindLabel(k: Kind): String = when (k) { Kind.VIDEO -> "Anime"; Kind.COMIC -> "Mangá"; Kind.IMAGE -> "Imagem" }
fun kindName(k: Kind): String = when (k) { Kind.VIDEO -> "Vídeo"; Kind.COMIC -> "Quadrinho"; Kind.IMAGE -> "Imagem" }

private val epWord = Regex("""^(.*?)[\s\-–—:|·.]*(?:\b(?:epis[oó]dio|episode|ep|cap[ií]tulo|cap|chapter|ch)|#)\.?\s*0*(\d+(?:[.,]\d+)?)\b""", RegexOption.IGNORE_CASE)
private val tailNum = Regex("""^(.*\D)\s+0*(\d{1,4}(?:[.,]\d+)?)\s*$""")

/** Separa "Nome da série" do número do episódio/capítulo, quando o título tem esse indicador. */
fun parseTitle(title: String): Pair<String, Double?> {
    val t = title.trim()
    epWord.find(t)?.let { m ->
        val b = m.groupValues[1].trim().trimEnd('-', '–', '—', ':', '|', '·', '.', ' ')
        if (b.length >= 2) return b to m.groupValues[2].replace(',', '.').toDoubleOrNull()
    }
    tailNum.find(t)?.let { m ->
        val b = m.groupValues[1].trim().trimEnd('-', '–', '—', ':', '|', '·', ' ')
        if (b.length >= 2) return b to m.groupValues[2].replace(',', '.').toDoubleOrNull()
    }
    return t to null
}
/** Só quando o título tem a palavra episódio/ep/capítulo/# (não confunde "Overlord 4" com um episódio). Devolve (série, número) ou null. */
fun parseEpisodeStrict(title: String): Pair<String, Double?>? {
    val m = epWord.find(title.trim()) ?: return null
    val b = m.groupValues[1].trim().trimEnd('-', '–', '—', ':', '|', '·', '.', ' ')
    if (b.length < 2) return null
    return b to m.groupValues[2].replace(',', '.').toDoubleOrNull()
}
/** Itens "Nome + número" do mesmo tipo pertencem à mesma série (continuações). */
fun seriesKey(i: Item): String? { val (b, n) = parseTitle(i.title); return if (n != null) Rel.norm(b) + "|" + i.kind.name else null }

class Status(val label: String, val frac: Float?, val done: Boolean)

fun statusOf(p: Progress, kind: Kind, prefix: String = "", extra: String = ""): Status? {
    if (kind == Kind.VIDEO) {
        if (p.done) return Status("✓ ${prefix}Visto$extra", 1f, true)
        if (p.positionMs < 5000) return null
        val f = if (p.durationMs > 0) (p.positionMs.toFloat() / p.durationMs).coerceIn(0f, 1f) else null
        return Status("▶ ${prefix}Parou em ${fmtTime(p.positionMs)}" + (if (p.durationMs > 0) " de ${fmtTime(p.durationMs)}" else "") + extra, f, false)
    }
    if (p.done) return Status("✓ ${prefix}Lido$extra", 1f, true)
    if (p.pageIndex <= 0) return null
    val f = if (p.total > 0) ((p.pageIndex + 1).toFloat() / p.total).coerceIn(0f, 1f) else null
    return Status("📖 ${prefix}Parou na pág. ${p.pageIndex + 1}" + (if (p.total > 0) " de ${p.total}" else "") + extra, f, false)
}

/** Estado de um item: o próprio progresso, ou (série) o do último episódio/capítulo assistido/lido. */
fun libStatus(lib: Library, i: Item): Status? {
    val own = lib.progress.firstOrNull { it.pageUrl == i.pageUrl }
    val child = lib.progress.filter { it.parent == i.pageUrl }
    val p = (child + listOfNotNull(own)).maxByOrNull { it.updatedMs } ?: return null
    val prefix = if (p.pageUrl != i.pageUrl && p.label.isNotBlank()) p.label + " · " else ""
    val n = child.count { it.done }
    val extra = if (child.isNotEmpty() && n > 0) " (" + n + (if (i.kind == Kind.VIDEO) " vistos)" else " lidos)") else ""
    return statusOf(p, i.kind, prefix, extra)
}

fun lastSeen(lib: Library, i: Item): Long =
    maxOf(lib.progress.firstOrNull { it.pageUrl == i.pageUrl }?.updatedMs ?: 0L, lib.progress.filter { it.parent == i.pageUrl }.maxOfOrNull { it.updatedMs } ?: 0L)

sealed class Entry {
    abstract val key: String; abstract val title: String; abstract val last: Long; abstract val added: Long
}
class Single(val item: Item, override val last: Long) : Entry() {
    override val key get() = "i|" + item.pageUrl
    override val title get() = item.title
    override val added get() = if (item.addedMs > 0) item.addedMs else item.updatedMs
}
class Group(val sKey: String, val base: String, val items: List<Item>, override val last: Long) : Entry() {
    override val key get() = "g|" + sKey
    override val title get() = base
    override val added get() = items.maxOf { if (it.addedMs > 0) it.addedMs else it.updatedMs }
}

/** Junta continuações (mesma série) em um grupo ordenado por número, e ordena a lista: último visto, adicionados, A–Z ou Z–A. */
fun buildEntries(lib: Library, items: List<Item>, sort: String, group: Boolean = true, cl: Map<String, String> = emptyMap()): List<Entry> {
    val groups: Map<String, List<Item>> = if (!group) emptyMap()   // imagens soltas não formam série
        else if (lib.settings.groupSimilar) items.mapNotNull { i -> cl[i.pageUrl]?.let { it to i } }.groupBy({ it.first }, { it.second }).filter { it.value.size >= 2 }   // mini IA: nome + capa
        else items.mapNotNull { i -> seriesKey(i)?.let { it to i } }.groupBy({ it.first }, { it.second }).filter { it.value.size >= 2 }
    val inGroup = groups.values.flatten().map { it.pageUrl }.toSet()
    val out = ArrayList<Entry>()
    for ((k, its) in groups) {
        val sorted = its.sortedBy { Similar.split(it.title).second ?: 0.0 }   // sem número = a zero/1 da sequência
        out += Group(k, Similar.split(sorted.first().title).first, sorted, sorted.maxOf { lastSeen(lib, it) })
    }
    for (i in items) if (i.pageUrl !in inGroup) out += Single(i, lastSeen(lib, i))
    return when (sort) {
        "AZ" -> out.sortedBy { Rel.norm(it.title) }
        "ZA" -> out.sortedByDescending { Rel.norm(it.title) }
        "ADDED" -> out.sortedByDescending { it.added }
        else -> out.sortedWith(compareByDescending<Entry> { it.last > 0 }.thenByDescending { if (it.last > 0) it.last else it.added })
    }
}

class GroupInfo(val status: Status?, val next: String?)
fun groupInfo(lib: Library, g: Group): GroupInfo {
    val kind = g.items.first().kind
    val word = if (kind == Kind.VIDEO) "Ep" else "Cap"
    fun label(i: Item) = Similar.split(i.title).second?.let { "$word ${fmtNum(it)}" } ?: i.title
    val seen = g.items.mapNotNull { i -> lib.progress.firstOrNull { it.pageUrl == i.pageUrl }?.let { i to it } }
    val last = seen.maxByOrNull { it.second.updatedMs }
    val doneCount = seen.count { it.second.done }
    val extra = if (doneCount > 0) " ($doneCount/${g.items.size})" else ""
    val status = last?.let { (i, p) -> statusOf(p, kind, label(i) + " · ", extra) }
    val next = if (last == null) label(g.items.first()) else {
        val idx = g.items.indexOf(last.first)
        if (last.second.done) g.items.getOrNull(idx + 1)?.let { label(it) } else label(last.first)
    }
    return GroupInfo(status, next)
}

fun normTitle(t: String): String = Rel.norm(t).replace(Regex("[^a-z0-9]+"), " ").trim()

/** Chave do grupo a que o item pertence (mini IA de semelhança quando ligada; senão "Nome + número"). */
fun groupKeyOf(lib: Library, i: Item, cl: Map<String, String>): String? = if (lib.settings.groupSimilar) cl[i.pageUrl] else seriesKey(i)

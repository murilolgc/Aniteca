package app.midiahub
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.util.concurrent.ConcurrentHashMap

/**
 * Mini IA de semelhança (roda no celular, sem internet própria): compara NOME e CAPA.
 *  - nome: tira palavras de enfeite ("dublado", "online"…), compara palavras e letras;
 *  - capa: "impressão digital" da imagem (dHash de 64 bits); capas iguais, mesmo em tamanhos diferentes, ficam muito próximas;
 *  - número ao lado do nome ("Nome 2", "Nome temporada 2", "Nome ep 5") é continuação, não repetição.
 * Não é uma rede neural treinada: pode errar, e por isso sempre pergunta antes de bloquear algo.
 */
object Similar {
    private val noise = setOf("dublado", "legendado", "online", "assistir", "hd", "completo", "completa", "todos", "episodios", "episodio",
        "anime", "animes", "manga", "mangas", "hq", "hqs", "ler", "download", "baixar", "gratis", "pt", "br", "dub", "sub", "filme", "serie",
        "temporada", "season", "parte", "part", "the", "a", "o", "os", "as", "de", "da", "do", "das", "dos", "e", "and", "of", "no", "to", "em",
        "capitulos", "capitulo", "cap", "ep", "oficial", "final", "novo", "nova")

    fun norm(t: String): String = Rel.norm(t).replace(Regex("[^a-z0-9]+"), " ").trim()

    private val seasonRx = Regex("""^(.*?)[\s\-–:|]*(?:(\d+)\s*(?:st|nd|rd|th|ª|a)?\s*(?:temporada|season|parte|part)|(?:temporada|season|parte|part)\s*(\d+))\s*$""", RegexOption.IGNORE_CASE)

    /** (nome-base, número da continuação). Sem número = null ("a sem número é a zero/1 da sequência"). */
    fun split(title: String): Pair<String, Double?> {
        var (b, n) = parseTitle(title)
        if (n == null) seasonRx.find(b)?.let { m ->
            if (m.groupValues[1].trim().length >= 2) { n = (m.groupValues[2].ifBlank { m.groupValues[3] }).toDoubleOrNull(); b = m.groupValues[1] }
        }
        return b to n
    }

    fun tokens(base: String): List<String> {
        val all = norm(base).split(' ').filter { it.isNotEmpty() }
        return all.filter { it !in noise }.ifEmpty { all }
    }

    private fun lev(a: String, b: String): Int {
        if (a == b) return 0
        var prev = IntArray(b.length + 1) { it }; var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (if (a[i - 1] == b[j - 1]) 0 else 1))
            val t = prev; prev = cur; cur = t
        }
        return prev[b.length]
    }

    /** 0..1: quanto os nomes-base se parecem (palavras em comum ou letras parecidas). */
    fun titleSim(a: String, b: String): Double {
        val ta = tokens(a); val tb = tokens(b)
        if (ta.isEmpty() || tb.isEmpty()) return 0.0
        val sa = ta.toSet(); val sb = tb.toSet()
        val jac = sa.intersect(sb).size.toDouble() / sa.union(sb).size
        val ja = ta.joinToString(""); val jb = tb.joinToString("")
        val longer = maxOf(ja.length, jb.length)
        val letters = if (kotlin.math.abs(ja.length - jb.length) > longer * 0.3 || longer > 90) 0.0 else 1.0 - lev(ja, jb).toDouble() / longer
        return maxOf(jac, letters)
    }

    /** O nome menor abre o maior ("Naruto" → "Naruto Shippuden"): costuma ser continuação. */
    fun isSequel(a: String, b: String): Boolean {
        val ta = tokens(a); val tb = tokens(b)
        val (s, l) = if (ta.size <= tb.size) ta to tb else tb to ta
        if (s.isEmpty() || s.size == l.size) return false
        if (s.size == 1 && s[0].length < 5) return false
        return s.indices.all { s[it] == l[it] }
    }

    // ---------- capa ----------
    private val hashCache = ConcurrentHashMap<String, Long>()
    private fun gray(p: Int) = ((p shr 16 and 255) * 299 + (p shr 8 and 255) * 587 + (p and 255) * 114) / 1000

    /** dHash: compara o brilho de pontos vizinhos numa versão 9x8 da imagem → 64 bits. */
    fun dHash(b: Bitmap): Long {
        val s = Bitmap.createScaledBitmap(b, 9, 8, true)
        var h = 0L; var bit = 0
        for (y in 0 until 8) for (x in 0 until 8) {
            if (gray(s.getPixel(x, y)) > gray(s.getPixel(x + 1, y))) h = h or (1L shl bit)
            bit++
        }
        if (s !== b) s.recycle()
        return if (h == 0L) 1L else h
    }
    fun ham(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)

    /** Baixa a capa (pequena) e calcula a impressão digital; null se não abrir. */
    fun hashOf(url: String, referer: String): Long? {
        hashCache[url]?.let { return it }
        val v = try {
            Net.http.newCall(Net.req(url, "", referer)).execute().use { r ->
                if (!r.isSuccessful || (r.body?.contentLength() ?: 0L) > 6_000_000L) return@use null
                val bytes = r.body?.bytes() ?: return@use null
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
                val m = maxOf(o.outWidth, o.outHeight); if (m <= 0) return@use null
                val o2 = BitmapFactory.Options().apply { inSampleSize = maxOf(1, m / 128) }
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o2) ?: return@use null
                val h = dHash(bmp); bmp.recycle(); h
            }
        } catch (e: Exception) { null }
        if (v != null) hashCache[url] = v
        return v
    }

    // ---------- "já tenho isso?" ----------
    class Dup(val item: Item, val why: String)

    /** Procura na biblioteca algo igual: mesmo link, nome parecido ou capa parecida. Itens com número diferente ao lado são continuações e são ignorados. */
    fun findDup(lib: Library, title: String, url: String, kind: Kind, hash: Long): Dup? {
        lib.items.firstOrNull { it.pageUrl == url }?.let { return Dup(it, "o mesmo link") }
        val (b, n) = split(title)
        if (norm(b).length < 2 && hash == 0L) return null
        val trust = hash == 0L || lib.items.count { it.thumbHash != 0L && ham(it.thumbHash, hash) <= 2 } < 4   // a mesma "capa" em 4+ itens = imagem padrão do site: não vale como prova
        var best: Dup? = null; var bestScore = 0.0
        for (i in lib.items) {
            if (i.kind != kind || i.epOf.isNotEmpty()) continue
            val (b2, n2) = split(i.title)
            if (n != n2) continue                       // número ao lado diferente (ou só um tem): continuação/episódio, não é repetição
            val ts = titleSim(b, b2)
            val d = if (hash != 0L && i.thumbHash != 0L) ham(hash, i.thumbHash) else 99
            val why = when {
                ts >= 0.85 -> "o nome é muito parecido"
                trust && d <= 5 -> "a capa é a mesma"
                trust && ts >= 0.5 && d <= 12 -> "nome e capa parecidos"
                else -> null
            } ?: continue
            val sc = maxOf(ts, 1.0 - d / 64.0)
            if (sc > bestScore) { bestScore = sc; best = Dup(i, why) }
        }
        return best
    }

    /** Itens que valem a pena ter a capa calculada antes de comparar: mesmo tipo, mesmo número ao lado e nome um pouco parecido. */
    fun needsHash(lib: Library, title: String, kind: Kind): List<Item> {
        val (b, n) = split(title)
        return lib.items.filter { i ->
            i.kind == kind && i.epOf.isEmpty() && i.thumbHash == 0L && !i.thumb.isNullOrBlank() && split(i.title).let { (b2, n2) -> n == n2 && titleSim(b, b2) >= 0.25 }
        }.take(12)
    }

    // ---------- agrupar semelhantes (continuações) ----------
    /** pageUrl → chave do grupo, só para grupos com 2 ou mais itens. */
    fun cluster(items: List<Item>): Map<String, String> {
        val n = items.size; if (n < 2) return emptyMap()
        val parent = IntArray(n) { it }
        fun find(x: Int): Int { var r = x; while (parent[r] != r) { parent[r] = parent[parent[r]]; r = parent[r] }; return r }
        fun union(a: Int, b: Int) { val ra = find(a); val rb = find(b); if (ra != rb) parent[rb] = ra }
        val bases = items.map { split(it.title).first }
        val firstTok = bases.map { tokens(it).firstOrNull() ?: "" }
        val hashCount = HashMap<Long, Int>(); items.forEach { if (it.thumbHash != 0L) hashCount[it.thumbHash] = (hashCount[it.thumbHash] ?: 0) + 1 }
        for (i in 0 until n) for (j in i + 1 until n) {
            if (items[i].kind != items[j].kind || find(i) == find(j)) continue
            val sameStart = firstTok[i].isNotEmpty() && firstTok[i] == firstTok[j]
            val ts = if (sameStart) titleSim(bases[i], bases[j]) else 0.0
            val related = (sameStart && (ts >= 0.85 || isSequel(bases[i], bases[j]))) || run {
                val a = items[i].thumbHash; val b = items[j].thumbHash
                if (a == 0L || b == 0L) false else {
                    val d = ham(a, b)
                    d <= 8 && (hashCount[a] ?: 0) < 4 && (titleSim(bases[i], bases[j]) >= 0.3 || d <= 3)
                }
            }
            if (related) union(i, j)
        }
        val groups = (0 until n).groupBy { find(it) }.values.filter { it.size >= 2 }
        val out = HashMap<String, String>()
        for (g in groups) {
            val sorted = g.sortedBy { split(items[it].title).second ?: 0.0 }
            val key = "c|" + norm(bases[sorted.first()]).take(40) + "|" + items[g.first()].kind.name
            g.forEach { out[items[it].pageUrl] = key }
        }
        return out
    }
}

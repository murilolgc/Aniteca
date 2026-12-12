package app.midiahub

import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.ByteArrayInputStream
import java.text.Normalizer
import java.util.zip.GZIPInputStream

/** Uma obra do backup do Aniyomi: anime ou mangá, com a fonte (site) de onde veio. */
class AniEntry(val kind: Kind, val sourceName: String, val url: String, val title: String, val thumb: String?, val author: String, val categories: List<String>)
/** Resultado da importação: quantas entraram, quantas já estavam na biblioteca e quais ficaram de fora por falta de fonte. */
class AniReport(val added: Int, val already: Int, val missing: List<AniEntry>)
/** O que foi lido do arquivo de backup, mais um resumo dos campos encontrados (para entender o que veio). */
class AniParsed(val entries: List<AniEntry>, val info: String)

/**
 * Lê o arquivo de backup do Aniyomi (.tachibk ou .proto.gz: um protobuf compactado em gzip). Também lê o do Mihon/Tachiyomi (só mangás).
 * O backup guarda o NOME da fonte e o endereço da obra DENTRO do site (ex.: /anime/naruto); o endereço do site em si não vem no arquivo.
 * Por isso a obra só entra se existir aqui uma fonte com o mesmo nome (ou o mesmo nome no endereço do site).
 */
object Aniyomi {
    private class F(val num: Int, val wire: Int, val v: Long, val data: ByteArray?)

    private class R(val b: ByteArray) {
        var p = 0
        fun more() = p < b.size
        fun varint(): Long {
            var r = 0L; var shift = 0
            while (true) {
                val x = b[p++].toInt() and 0xff
                r = r or ((x and 0x7f).toLong() shl shift)
                if (x and 0x80 == 0) break
                shift += 7
                if (shift >= 70) error("varint inválido")
            }
            return r
        }
    }

    private fun fields(b: ByteArray): List<F> {
        val out = ArrayList<F>(); val r = R(b)
        while (r.more()) {
            val tag = r.varint(); val num = (tag ushr 3).toInt(); val wire = (tag and 7).toInt()
            when (wire) {
                0 -> out += F(num, 0, r.varint(), null)
                1 -> { if (r.p + 8 > b.size) error("fim inesperado"); r.p += 8 }
                2 -> { val len = r.varint().toInt(); if (len < 0 || r.p + len > b.size) error("tamanho inválido"); out += F(num, 2, 0, b.copyOfRange(r.p, r.p + len)); r.p += len }
                5 -> { if (r.p + 4 > b.size) error("fim inesperado"); r.p += 4 }
                else -> error("tipo inválido")
            }
        }
        return out
    }
    private fun List<F>.str(n: Int): String? = firstOrNull { it.num == n && it.wire == 2 }?.data?.toString(Charsets.UTF_8)
    private fun List<F>.long(n: Int): Long? = firstOrNull { it.num == n && it.wire == 0 }?.v
    private fun List<F>.longs(n: Int): List<Long> = filter { it.num == n }.flatMap { f ->
        if (f.wire == 0) listOf(f.v)
        else f.data?.let { d -> val r = R(d); val l = ArrayList<Long>(); while (r.more()) l += r.varint(); l } ?: emptyList() }

    /** Lê o backup e devolve as obras que estavam na biblioteca do Aniyomi. Lança erro se o arquivo não for um backup. */
    fun parse(raw: ByteArray): List<AniEntry> = parseFull(raw).entries

    /**
     * Lê o backup. Os números dos campos do arquivo mudam de versão para versão (e entre o Tachiyomi/Mihon e o Aniyomi), então em vez de
     * confiar em números fixos o app olha o FORMATO de cada campo: "obra" (fonte + endereço + título), "fonte" (nome + código grande) ou
     * "categoria" (nome + posição pequena). O campo 1 é sempre a lista de mangás (Tachiyomi); qualquer outro campo com obras é a lista de animes (Aniyomi).
     */
    fun parseFull(raw: ByteArray): AniParsed {
        val bytes = if (raw.size > 2 && raw[0] == 0x1f.toByte() && raw[1] == 0x8b.toByte()) GZIPInputStream(ByteArrayInputStream(raw)).use { it.readBytes() } else raw
        val top = fields(bytes)
        val byNum = top.filter { it.wire == 2 && it.data != null }.groupBy { it.num }
        fun sub(f: F): List<F>? = try { fields(f.data!!) } catch (e: Exception) { null }
        val role = HashMap<Int, String>()
        for ((num, list) in byNum) {
            val sample = list.take(6).mapNotNull { sub(it) }
            if (sample.isEmpty()) continue
            role[num] = when {
                sample.all { m -> m.long(1) != null && m.str(2) != null && !m.str(3).isNullOrBlank() } -> "obra"
                sample.all { m -> !m.str(1).isNullOrBlank() && m.none { it.num == 2 && it.wire == 2 } && m.all { it.num == 1 || it.num == 2 || it.num == 100 } } ->
                    if (sample.all { m -> val o = m.long(2); o == null || o in 0..5000 }) "categoria" else "fonte"
                else -> "outro"
            }
        }
        fun map(num: Int): Map<Long, String> = byNum[num].orEmpty().associate { f -> val m = fields(f.data!!); (m.long(2) ?: 0L) to (m.str(1) ?: "") }
        val mSrc = map(101).ifEmpty { map(1001) }
        val aSrc = HashMap<Long, String>().also { h -> role.filter { it.value == "fonte" && it.key != 101 }.keys.forEach { h.putAll(map(it)) } }
        val mCat = map(2)
        val aCat = HashMap<Long, String>().also { h -> role.filter { it.value == "categoria" && it.key != 2 }.keys.forEach { h.putAll(map(it)) } }
        val out = ArrayList<AniEntry>(); var nManga = 0; var nAnime = 0
        for ((num, list) in byNum.toSortedMap()) {
            if (role[num] != "obra") continue
            val kind = if (num == 1) Kind.COMIC else Kind.VIDEO
            for (f in list) {
                val m = sub(f) ?: continue
                val title = m.str(3)?.takeIf { it.isNotBlank() } ?: continue
                if (m.long(100) == 0L) continue                       // marcado como fora da biblioteca
                val sid = m.long(1) ?: 0L
                val own = if (kind == Kind.VIDEO) aSrc else mSrc; val other = if (kind == Kind.VIDEO) mSrc else aSrc
                val sname = (own[sid] ?: other[sid])?.takeIf { it.isNotBlank() } ?: "Fonte $sid"
                val cats = m.longs(17).mapNotNull { (if (kind == Kind.VIDEO) aCat else mCat)[it] }.filter { it.isNotBlank() }
                out += AniEntry(kind, sname, m.str(2) ?: "", title, m.str(9)?.takeIf { it.startsWith("http") }, m.str(5)?.takeIf { it.isNotBlank() } ?: m.str(4) ?: "", cats)
                if (kind == Kind.VIDEO) nAnime++ else nManga++
            }
        }
        val info = "Achei $nManga mangá(s) e $nAnime anime(s). Campos do arquivo: " +
            byNum.toSortedMap().entries.joinToString(", ") { (n, l) -> "$n=${l.size}×${role[n] ?: "?"}" }
        if (out.isEmpty() && role.values.none { it == "obra" }) error("não é um backup do Aniyomi")
        return AniParsed(out, info)
    }

    /** Nome sem acento, espaço ou símbolo, para comparar "Anime Fire" com "AnimeFire". */
    fun key(s: String): String = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").replace(Regex("[^a-z0-9]"), "")
    private fun labels(base: String): List<String> = try {
        base.toHttpUrl().host.removePrefix("www.").split('.').dropLast(1).map { key(it) }.filter { it.length >= 3 }
    } catch (e: Exception) { emptyList() }

    /** Acha, entre as fontes cadastradas, a que corresponde ao nome da fonte do backup (pelo nome ou pelo nome no endereço do site). */
    fun findSource(sources: List<Source>, name: String): Source? {
        val k = key(name); if (k.length < 3) return null
        sources.firstOrNull { key(it.name) == k }?.let { return it }
        sources.firstOrNull { s -> labels(s.baseUrl).any { it == k } }?.let { return it }
        return sources.firstOrNull { s ->
            val n = key(s.name)
            (n.length >= 4 && (k.contains(n) || n.contains(k))) || labels(s.baseUrl).any { it.length >= 4 && (k.contains(it) || it.contains(k)) } }
    }

    /** Endereço completo da obra: o endereço do site da fonte + o caminho que o Aniyomi guardou. */
    fun pageUrl(s: Source, url: String): String {
        if (url.startsWith("http")) return url
        val root = try { s.baseUrl.toHttpUrl().let { it.scheme + "://" + it.host } } catch (e: Exception) { s.baseUrl.trimEnd('/') }
        return root + "/" + url.trimStart('/')
    }
    fun urlKey(u: String): String = u.trim().trimEnd('/').lowercase().removePrefix("https://").removePrefix("http://").removePrefix("www.")
}

package app.midiahub
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Mini IA de conteúdo +18 (leve, roda no celular). Lê título, tags, endereço e a miniatura
 * (proporção de tons de pele) e dá uma nota de 0 a 1 para o texto e para a imagem.
 * Não é uma rede neural treinada: pode errar para os dois lados, e dá para corrigir pelo ⋮ do item.
 */
object NsfwGuard {
    @Volatile var strict = false   // rigor alto

    private val strong = Regex("porn|hentai|xxx|nsfw|explicit|\\bnude|naked|uncensored|\\bsex\\b|\\bsexo\\b|erotic|hardcore|bdsm|fetish|milf|blowjob|creampie|orgy|\\br-?18\\b|18\\s?\\+|\\+\\s?18|\\bnuas?\\b|pelad[ao]s?|putaria|safada|transand|\\badult[oa]s?\\b|ahegao|futanari|incest")
    private val medium = Regex("ecchi|lewd|\\bmature\\b|\\bsexy\\b|boob|tits|panties|lingerie|bikini|oppai|harem|topless|cleavage|seductive|sensual|gostosa|calcinha|biquini|peitos|bunda|\\bass\\b|nipple")

    /** Nota do texto (títulos, tags, endereços, descrições): palavras fortes pesam 1, suaves 0,3. */
    fun textScore(vararg texts: String): Double {
        val t = Rel.norm(texts.joinToString(" "))
        val a = strong.findAll(t).map { it.value }.distinct().count()
        val b = medium.findAll(t).map { it.value }.distinct().count()
        return minOf(1.0, a * 1.0 + b * 0.3)
    }

    /** Proporção de pixels com cor de pele (0 a 1). */
    fun skinRatio(bmp: Bitmap): Double {
        val w = bmp.width; val h = bmp.height
        val px = IntArray(w * h); bmp.getPixels(px, 0, w, 0, 0, w, h)
        var skin = 0
        for (p in px) {
            val r = (p shr 16) and 255; val g = (p shr 8) and 255; val b = p and 255
            val cb = 128 - 0.168736 * r - 0.331264 * g + 0.5 * b
            val cr = 128 + 0.5 * r - 0.418688 * g - 0.081312 * b
            if (cb in 77.0..127.0 && cr in 133.0..173.0 && r > 60 && r > b) skin++
        }
        return if (px.isEmpty()) 0.0 else skin.toDouble() / px.size
    }
    private fun visualScore(skin: Double) = ((skin - 0.30) / 0.35).coerceIn(0.0, 1.0)

    /** Junta a nota do texto (t) e a da imagem (v) em "é +18 ou não". */
    fun isAdult(t: Double, v: Double): Boolean =
        if (strict) (t >= 0.25 || v >= 0.6 || (t >= 0.1 && v >= 0.35)) else (t >= 0.5 || (t >= 0.25 && v >= 0.4) || v >= 0.95)

    private val cache = ConcurrentHashMap<String, Double>()
    private fun imageScore(url: String, referer: String): Double {
        cache[url]?.let { return it }
        val v = try {
            Net.http.newCall(Net.req(url, "", referer)).execute().use { r ->
                if (!r.isSuccessful || (r.body?.contentLength() ?: 0L) > 4_000_000L) return@use 0.0
                val bytes = r.body?.bytes() ?: return@use 0.0
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
                val m = maxOf(o.outWidth, o.outHeight); if (m <= 0) return@use 0.0
                val o2 = BitmapFactory.Options().apply { inSampleSize = maxOf(1, m / 96) }
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o2) ?: return@use 0.0
                val s = skinRatio(bmp); bmp.recycle(); visualScore(s)
            }
        } catch (e: Exception) { 0.0 }
        cache[url] = v
        return v
    }

    /** Uma imagem isolada (miniatura ou página): é +18? */
    fun imageAdult(url: String, referer: String): Boolean = isAdult(textScore(url), imageScore(url, referer))

    /** Analisa resultados: texto (título e endereço) e, se preciso, a miniatura. Devolve os resultados já marcados. */
    fun analyzeHits(hits: List<Hit>, referer: String): List<Hit> {
        if (hits.isEmpty()) return hits
        val ex = Executors.newFixedThreadPool(6)
        try {
            val tasks = hits.map { h ->
                Callable {
                    val t = textScore(h.title, h.pageUrl)
                    if (h.adult || isAdult(t, 0.0)) h.copy(adult = true)
                    else if (h.thumb == null) h
                    else if (isAdult(t, imageScore(h.thumb, referer))) h.copy(adult = true) else h
                }
            }
            val futs = ex.invokeAll(tasks, 8, TimeUnit.SECONDS)
            return hits.indices.map { i -> try { futs[i].get() } catch (e: Exception) { hits[i] } }
        } finally { ex.shutdownNow() }
    }
}

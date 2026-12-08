package app.midiahub
import android.graphics.BitmapFactory
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Garante miniaturas que abrem: antes de um resultado aparecer na busca, o app baixa a miniatura (com o Referer do site)
 * e confere se é uma imagem de verdade. Se a principal falhar, tenta as outras do mesmo resultado e, por último, a imagem
 * principal (og:image) da própria página. Resultado sem nenhuma miniatura que abra não é mostrado.
 */
object Thumbs {
    private val ok = ConcurrentHashMap<String, Boolean>()

    /** A imagem abre? (HTTP ok, é imagem e tem tamanho de miniatura de verdade, não pixel de rastreio nem página de erro.) */
    fun loads(url: String, referer: String): Boolean {
        if (url.startsWith("data:image")) return url.length > 400
        if (!url.startsWith("http")) return false
        ok[url]?.let { return it }
        val v = try {
            Net.http.newCall(Net.req(url, "", referer)).execute().use { r ->
                if (!r.isSuccessful) return@use false
                val ct = r.header("Content-Type")?.lowercase() ?: ""
                if (ct.startsWith("text/") || ct.contains("html") || ct.contains("svg") || ct.contains("json")) return@use false
                if ((r.body?.contentLength() ?: 0L) > 6_000_000L) return@use ct.startsWith("image/")
                val bytes = r.body?.bytes() ?: return@use false
                if (bytes.size < 300) return@use false
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
                if (o.outWidth > 8 && o.outHeight > 8) true
                else ct.startsWith("image/") && bytes.size > 2000    // formato que o Android não mede aqui (ex.: avif) mas o app abre
            }
        } catch (e: Exception) { false }
        ok[url] = v
        return v
    }

    /** Um endereço de miniatura que abre para este resultado, ou null. */
    fun best(h: Hit, referer: String, cookie: String): String? {
        for (c in (listOfNotNull(h.thumb) + h.alts).distinct()) if (loads(c, referer)) return c
        return try {
            val d = Net.html(h.pageUrl, cookie)
            val og = d.selectFirst("meta[property=og:image], meta[property=og:image:secure_url], meta[name=twitter:image]")?.absUrl("content")
            if (!og.isNullOrBlank() && loads(og, h.pageUrl)) og else null
        } catch (e: Exception) { null }
    }

    /** Confere todos os resultados ao mesmo tempo e devolve só os que têm miniatura que abre (já trocando pelo endereço que funcionou). */
    fun verify(hits: List<Hit>, referer: String, cookieOf: (String) -> String): List<Hit> {
        if (hits.isEmpty()) return hits
        val ex = Executors.newFixedThreadPool(8)
        try {
            val tasks = hits.map { h -> Callable<Hit?> { best(h, referer, cookieOf(h.pageUrl))?.let { h.copy(thumb = it) } } }
            val futs = ex.invokeAll(tasks, 20, TimeUnit.SECONDS)
            return hits.indices.mapNotNull { i -> try { futs[i].get() } catch (e: Exception) { null } }
        } finally { ex.shutdownNow() }
    }
}

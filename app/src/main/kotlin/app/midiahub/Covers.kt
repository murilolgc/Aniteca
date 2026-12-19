package app.midiahub

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Resultado da procura de capa: [thumb] (endereço http ou arquivo do aparelho) ou null; [dead] = a página não existe mais / mudou de site. */
class CoverFound(val thumb: String?, val dead: Boolean)

/**
 * Acha uma capa para um item que ficou sem imagem:
 *  1) a capa da própria página (og:image, pôster, capa da obra) que realmente abre;
 *  2) mangá: a primeira imagem depois da capa (2ª imagem do 1º capítulo);
 *  3) anime: um quadro do primeiro minuto do vídeo (salvo como arquivo no aparelho);
 *  4) se não achou nada e o link não responde mais, devolve dead = true (o app põe a etiqueta "Obsoleto").
 */
object Covers {
    suspend fun find(item: Item, dir: File, cookie: String): CoverFound = withContext(Dispatchers.IO) {
        val ref = item.pageUrl
        Net.pageCover(ref, cookie)?.let { return@withContext CoverFound(it, false) }
        if (item.kind == Kind.COMIC) comicImage(ref, cookie)?.let { return@withContext CoverFound(it, false) }
        if (item.kind == Kind.VIDEO) videoFrame(item, dir, cookie)?.let { return@withContext CoverFound(it, false) }
        CoverFound(null, Net.check(ref, cookie) !is Health.Ok)
    }

    /** A primeira imagem depois da capa: 2ª imagem do primeiro capítulo (ou da própria página, se ela já é um capítulo). */
    private fun comicImage(ref: String, cookie: String): String? {
        val eps = try { Net.episodes(ref, cookie, loose = true) } catch (e: Exception) { emptyList() }
        val first = eps.minWithOrNull(compareBy({ it.season }, { it.number == null }, { it.number ?: 0.0 }))
        val chapter = if (eps.size >= 2 && first != null) first.url else ref
        val pages = try { Net.resolvePages(chapter, cookie) } catch (e: Exception) { emptyList() }
        val pick = if (pages.size >= 3) pages[1] else pages.firstOrNull()
        return pick?.takeIf { Thumbs.loads(it, chapter) }?.also { Net.noteImageRef(it, chapter) }
    }

    /** Um quadro dos primeiros 60 segundos (o primeiro que não é escuro), reduzido e salvo em covers/. */
    private fun videoFrame(item: Item, dir: File, cookie: String): String? {
        val ref = item.pageUrl
        val urls = try { Net.resolveVideos(ref, cookie) } catch (e: Exception) { return null }
        val out = File(File(dir, "covers").apply { mkdirs() }, "c" + (ref.hashCode().toLong() and 0xffffffffL) + ".jpg")
        for (u in urls.filter { !it.contains(".mpd", true) }.take(2)) {
            val mmr = MediaMetadataRetriever()
            try {
                val h = HashMap<String, String>(); h["Referer"] = Net.streamRef[u] ?: ref; h["User-Agent"] = Net.UA
                if (cookie.isNotBlank()) h["Cookie"] = cookie
                mmr.setDataSource(u, h)
                val dur = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                val limit = if (dur > 0) minOf(dur, 60_000L) else 60_000L
                for (t in longArrayOf(8_000L, 20_000L, 35_000L, 50_000L, 3_000L)) {
                    if (t > limit) continue
                    val b = mmr.getFrameAtTime(t * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: continue
                    if (brightness(b) < 24) { b.recycle(); continue }
                    val w = 640; val s = if (b.width > w) Bitmap.createScaledBitmap(b, w, (b.height * (w / b.width.toFloat())).toInt().coerceAtLeast(1), true) else b
                    out.outputStream().use { s.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                    return "file://" + out.absolutePath
                }
            } catch (e: Throwable) {
            } finally { try { mmr.release() } catch (e: Throwable) { } }
        }
        return null
    }

    /** Brilho médio (0..255) de uma miniatura 16x16: quadro preto ou de transição fica de fora. */
    private fun brightness(b: Bitmap): Int {
        val s = Bitmap.createScaledBitmap(b, 16, 16, true)
        var sum = 0L
        for (y in 0 until 16) for (x in 0 until 16) { val p = s.getPixel(x, y); sum += ((p shr 16 and 0xff) * 3 + (p shr 8 and 0xff) * 6 + (p and 0xff)) / 10 }
        return (sum / 256).toInt()
    }
}

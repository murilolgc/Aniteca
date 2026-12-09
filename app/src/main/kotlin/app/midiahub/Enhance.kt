package app.midiahub

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import coil3.request.ImageRequest
import coil3.request.transformations
import coil3.transform.Transformation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Melhora a qualidade das páginas dos quadrinhos no leitor (sem internet e sem baixar nada extra):
 *  1) carrega a página na resolução real (antes vinha encolhida para o tamanho da tela, e o zoom só mostrava borrão);
 *  2) páginas de baixa resolução são ampliadas aos poucos (passos de 1,5x) até a largura da tela;
 *  3) um filtro de nitidez só no brilho (não mexe nas cores) afina o traço, ignorando o ruído leve do JPEG.
 * Níveis (Ajustes → Aparência): OFF, AUTO (só páginas pequenas) e STRONG (amplia mais e afina todas).
 */
object Enhance {
    @Volatile var level: String = "AUTO"

    /** Pedido de imagem para uma página do leitor. */
    fun pageRequest(ctx: Context, model: Any): ImageRequest {
        val screenW = ctx.resources.displayMetrics.widthPixels
        val b = ImageRequest.Builder(ctx).data(model)
            .size(coil3.size.Size(coil3.size.Dimension(1800), coil3.size.Dimension.Undefined))   // limita só a largura (tiras longas não encolhem)
        if (level != "OFF") b.transformations(PageEnhance(level, screenW))
        return b.build()
    }
}

class PageEnhance(private val level: String, private val targetW: Int) : Transformation() {
    override val cacheKey: String = "aniteca-enhance-v1-$level-$targetW"

    override suspend fun transform(input: Bitmap, size: coil3.size.Size): Bitmap = withContext(Dispatchers.Default) {
        try { enhance(input) } catch (e: Throwable) { input }   // sem memória ou formato estranho: mostra a página original
    }

    private fun enhance(src: Bitmap): Bitmap {
        val strong = level == "STRONG"
        val w = src.width; val h = src.height
        if (w < 64 || h < 64) return src
        val low = w < targetW * 0.9f
        if (!low && !strong) return src                       // página já boa: não mexe
        // quanto ampliar
        var f = if (low) min(targetW.toFloat() / w, if (strong) 3f else 2.5f) else 1f
        val maxPixels = 4_000_000f
        if (w.toFloat() * h * f * f > maxPixels) f = sqrt(maxPixels / (w.toFloat() * h))
        if (f < 1.15f) f = 1f
        val tw = (w * f).toInt(); val th = (h * f).toInt()
        if (f == 1f && w.toLong() * h > 4_000_000L) return src   // imagem enorme: nem tenta (memória)
        // ampliação em passos suaves
        var cur = if (src.config == Bitmap.Config.ARGB_8888) src else src.copy(Bitmap.Config.ARGB_8888, false) ?: return src
        while (cur.width < tw) {
            val nw = min(tw, (cur.width * 1.5f).toInt().coerceAtLeast(cur.width + 1))
            val nh = (nw.toLong() * th / tw).toInt().coerceAtLeast(1)
            val next = Bitmap.createScaledBitmap(cur, nw, nh, true)
            if (cur !== src) cur.recycle()
            cur = next
        }
        // nitidez só no brilho
        val amount = if (strong) (if (f > 1f) 1.3f else 0.7f) else 0.85f
        val thr = if (strong) 2 else 3
        val cw = cur.width; val ch = cur.height
        val px = IntArray(cw * ch)
        cur.getPixels(px, 0, cw, 0, 0, cw, ch)
        val lum = IntArray(px.size)
        for (i in px.indices) { val c = px[i]; lum[i] = (77 * ((c shr 16) and 255) + 150 * ((c shr 8) and 255) + 29 * (c and 255)) shr 8 }
        val blur = boxBlur(boxBlur(lum, cw, ch, 1), cw, ch, 1)   // duas passadas ≈ desfoque gaussiano
        for (i in px.indices) {
            val d = lum[i] - blur[i]
            if (abs(d) < thr) continue
            val add = (d * amount).toInt()
            val c = px[i]
            val r = (((c shr 16) and 255) + add).coerceIn(0, 255)
            val g = (((c shr 8) and 255) + add).coerceIn(0, 255)
            val b = ((c and 255) + add).coerceIn(0, 255)
            px[i] = (c and (0xFF shl 24)) or (r shl 16) or (g shl 8) or b
        }
        val out = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888)
        out.setPixels(px, 0, cw, 0, 0, cw, ch)
        if (cur !== src) cur.recycle()
        if (f > 1f) mark(out, "Aprimorada de ${min(w, h)}p para ${min(cw, ch)}p")   // só quando a resolução mudou de verdade
        return out
    }

    /** Marca d'água bem pequena no canto inferior direito. O "p" é o lado menor da página (como em 720p). */
    private fun mark(bmp: Bitmap, text: String) {
        val ts = (bmp.width * 0.022f).coerceIn(13f, 38f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = ts; color = 0xCCFFFFFF.toInt(); textAlign = Paint.Align.RIGHT
            setShadowLayer(ts * 0.14f, 0f, 0f, 0xFF000000.toInt()) }
        Canvas(bmp).drawText(text, bmp.width - ts * 0.6f, bmp.height - ts * 0.6f, paint)
    }

    /** Desfoque de caixa (raio r) com janela deslizante, nas duas direções. */
    private fun boxBlur(a: IntArray, w: Int, h: Int, r: Int): IntArray {
        val tmp = IntArray(a.size); val out = IntArray(a.size)
        val d = 2 * r + 1
        for (y in 0 until h) {
            val row = y * w
            var sum = 0
            for (k in -r..r) sum += a[row + k.coerceIn(0, w - 1)]
            for (x in 0 until w) {
                tmp[row + x] = sum / d
                sum += a[row + min(x + r + 1, w - 1)] - a[row + maxOf(x - r, 0)]
            }
        }
        for (x in 0 until w) {
            var sum = 0
            for (k in -r..r) sum += tmp[k.coerceIn(0, h - 1) * w + x]
            for (y in 0 until h) {
                out[y * w + x] = sum / d
                sum += tmp[min(y + r + 1, h - 1) * w + x] - tmp[maxOf(y - r, 0) * w + x]
            }
        }
        return out
    }
}

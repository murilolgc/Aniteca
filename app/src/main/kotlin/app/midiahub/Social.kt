package app.midiahub

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import java.net.URLEncoder

/**
 * Detector de redes sociais: lê links do Reddit, do X (Twitter) e do TikTok e devolve as imagens, vídeos e galerias (quadrinhos) deles.
 *  • Reddit: página de sub (r/...), de usuário (user/...), busca ou um post, pelo endereço .json público do próprio site.
 *  • X: link de um post (…/status/…), pela API pública do fxtwitter (o X não deixa ler perfis sem conta).
 *  • TikTok: link de um vídeo ou perfil (@usuario), pela API pública do tikwm (vídeo sem marca d'água).
 * São serviços de terceiros: podem mudar ou bloquear sem aviso. Se um deles parar, só aquela rede social para.
 */
object Social {
    class Media(val videos: List<String>, val images: List<String>, val thumb: String?, val kind: Kind)

    private fun host(u: String): String = try { u.toHttpUrl().host.lowercase() } catch (e: Exception) { "" }
    private fun hostIs(u: String, vararg d: String): Boolean { val h = host(u); return d.any { h == it || h.endsWith(".$it") } }
    fun isReddit(u: String) = hostIs(u, "reddit.com")
    fun isX(u: String) = hostIs(u, "x.com", "twitter.com", "fxtwitter.com", "vxtwitter.com", "fixupx.com")
    fun isTikTok(u: String) = hostIs(u, "tiktok.com")
    fun handles(u: String) = isReddit(u) || isX(u) || isTikTok(u)

    // ---- ajudas para ler JSON sem quebrar quando um campo some ----
    private fun JsonElement?.g(k: String): JsonElement? = (this as? JsonObject)?.get(k)
    private fun JsonElement?.arr(): JsonArray? = this as? JsonArray
    private fun JsonElement?.s(): String? = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.takeIf { it.isNotBlank() }
    private fun JsonElement?.b(): Boolean? = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.booleanOrNull

    private fun get(url: String, ua: String = Net.UA): String? = try {
        val r = Request.Builder().url(url).header("User-Agent", ua).header("Accept", "application/json").build()
        Net.http.newCall(r).execute().use { if (it.isSuccessful) it.body?.string() else null }
    } catch (e: Exception) { null }
    private fun json(url: String, ua: String = Net.UA): JsonElement? = get(url, ua)?.let { try { Json.parseToJsonElement(it) } catch (e: Exception) { null } }
    private const val REDDIT_UA = "android:app.midiahub:1.0 (app pessoal de midia)"

    /** Modelo de busca para uma fonte dessas redes (ou null para as outras). */
    fun searchTemplate(base: String): String? {
        if (!isReddit(base)) return null
        val sub = Regex("/r/([^/?#]+)").find(base)?.groupValues?.get(1)
        return if (sub != null) "https://www.reddit.com/r/$sub/search/?q={q}&restrict_sr=1" else "https://www.reddit.com/search/?q={q}"
    }

    /** Lista de posts com mídia (null = não é uma dessas redes). */
    fun page(url: String): PageResult? = when {
        isReddit(url) -> redditPage(url)
        isX(url) -> xPage(url)
        isTikTok(url) -> tiktokPage(url)
        else -> null
    }
    private fun media(url: String): Media? = try { when {
        isReddit(url) -> redditPost(url)
        isX(url) -> xMedia(xTweet(url))
        isTikTok(url) -> tiktokMedia(tiktokInfo(url))
        else -> null
    } } catch (e: Exception) { null }
    /** Endereços de vídeo do post (lista vazia se não tem; null = não é uma dessas redes). */
    fun videos(url: String): List<String>? = if (!handles(url)) null else media(url)?.videos.orEmpty()
    /** Imagens do post, em ordem (galeria = várias; null = não é uma dessas redes). */
    fun images(url: String): List<String>? = if (!handles(url)) null else media(url)?.images.orEmpty()

    // ---------------------------------------------------------------- Reddit
    private fun redditPage(url: String): PageResult {
        val hu = url.toHttpUrl()
        val after = hu.queryParameter("after")
        val path = hu.encodedPath.trimEnd('/').ifBlank { "/hot" }
        val b = "https://www.reddit.com$path.json".toHttpUrl().newBuilder().addQueryParameter("raw_json", "1")
        for (n in hu.queryParameterNames) if (n != "after" && n != "raw_json") hu.queryParameter(n)?.let { b.addQueryParameter(n, it) }
        if (hu.queryParameter("limit") == null) b.addQueryParameter("limit", "50")
        if (after != null) b.addQueryParameter("after", after)
        val root = json(b.build().toString(), REDDIT_UA) ?: error("O Reddit não respondeu (pode estar bloqueando esta rede). Tente de novo mais tarde.")
        val listing = if (root is JsonArray) root.firstOrNull() else root
        val data = listing.g("data")
        val hits = data.g("children").arr().orEmpty().mapNotNull { c -> if (c.g("kind").s() == "t3") redditHit(c.g("data")) else null }
        val tok = data.g("after").s()
        val next = if (!tok.isNullOrBlank() && root !is JsonArray) hu.newBuilder().setQueryParameter("after", tok).build().toString() else null
        return PageResult(hits, next)
    }
    private fun redditHit(d: JsonElement?): Hit? {
        val m = redditMedia(d) ?: return null
        val title = d.g("title").s() ?: return null
        val permalink = d.g("permalink").s() ?: return null
        return Hit(title, "https://www.reddit.com$permalink", m.thumb, d.g("over_18").b() == true, m.kind, d.g("author").s())
    }
    private fun redditPost(url: String): Media? {
        val path = url.toHttpUrl().encodedPath.trimEnd('/')
        val root = json("https://www.reddit.com$path.json?raw_json=1", REDDIT_UA) ?: return null
        val listing = if (root is JsonArray) root.firstOrNull() else root
        return redditMedia(listing.g("data").g("children").arr()?.firstOrNull().g("data"))
    }
    private val imgExt = Regex("\\.(jpe?g|png|webp|gif)(\\?.*)?$", RegexOption.IGNORE_CASE)
    private fun redditMedia(p0: JsonElement?): Media? {
        var p = p0 ?: return null
        p.g("crosspost_parent_list").arr()?.firstOrNull()?.let { p = it }
        val prev = p.g("preview").g("images").arr()?.firstOrNull().g("source").g("url").s()
        val thumb = prev ?: p.g("thumbnail").s()?.takeIf { it.startsWith("http") }
        val rv = p.g("secure_media").g("reddit_video") ?: p.g("media").g("reddit_video") ?: p.g("preview").g("reddit_video_preview")
        if (rv != null) {
            val vids = listOfNotNull(rv.g("hls_url").s(), rv.g("fallback_url").s()).map { it.replace("&amp;", "&") }
            if (vids.isNotEmpty()) return Media(vids, emptyList(), thumb, Kind.VIDEO)
        }
        if (p.g("is_gallery").b() == true) {
            val meta = p.g("media_metadata")
            val ids = p.g("gallery_data").g("items").arr().orEmpty().mapNotNull { it.g("media_id").s() }
            val imgs = ids.mapNotNull { id -> val s = meta.g(id).g("s"); s.g("u").s() ?: s.g("gif").s() }
            if (imgs.isNotEmpty()) return Media(emptyList(), imgs, thumb ?: imgs.first(), if (imgs.size >= 3) Kind.COMIC else Kind.COMIC)
        }
        val url = p.g("url_overridden_by_dest").s() ?: p.g("url").s()
        if (url != null && imgExt.containsMatchIn(url)) return Media(emptyList(), listOf(url), thumb ?: url, Kind.COMIC)
        if (p.g("post_hint").s() == "image" && prev != null) return Media(emptyList(), listOf(prev), thumb, Kind.COMIC)
        return null
    }

    // ---------------------------------------------------------------- X (Twitter)
    private val xStatus = Regex("/([^/]+)/status/(\\d+)")
    private fun xTweet(url: String): JsonElement? {
        val m = xStatus.find(url) ?: return null
        return json("https://api.fxtwitter.com/${m.groupValues[1]}/status/${m.groupValues[2]}").g("tweet")
    }
    private fun xMedia(t: JsonElement?): Media? {
        val all = t.g("media").g("all").arr() ?: return null
        val videos = all.filter { it.g("type").s().let { k -> k == "video" || k == "gif" } }.mapNotNull { it.g("url").s() }
        val photos = all.filter { it.g("type").s() == "photo" }.mapNotNull { it.g("url").s() }
        if (videos.isEmpty() && photos.isEmpty()) return null
        val thumb = all.firstOrNull().g("thumbnail_url").s() ?: photos.firstOrNull()
        return Media(videos, photos, thumb, if (videos.isNotEmpty()) Kind.VIDEO else if (photos.size >= 3) Kind.COMIC else Kind.COMIC)
    }
    private fun xPage(url: String): PageResult {
        val m = xStatus.find(url) ?: error("O X só deixa ler o link de um post (…/status/…). Cole o link do post com a imagem ou o vídeo.")
        val t = xTweet(url) ?: error("Não consegui ler esse post do X. Ele pode ter sido apagado ou ser de uma conta privada.")
        val md = xMedia(t) ?: return PageResult(emptyList(), null)
        val author = t.g("author").g("screen_name").s() ?: m.groupValues[1]
        val text = t.g("text").s()?.replace('\n', ' ')?.take(90) ?: "Post de @$author"
        return PageResult(listOf(Hit("@$author · $text", "https://x.com/$author/status/${m.groupValues[2]}", md.thumb, false, md.kind, author)), null)
    }

    // ---------------------------------------------------------------- TikTok
    private fun abs(u: String?) = if (u != null && u.startsWith("/")) "https://www.tikwm.com$u" else u
    private fun tiktokInfo(url: String): JsonElement? = json("https://www.tikwm.com/api/?hd=1&url=" + URLEncoder.encode(url, "UTF-8")).g("data")
    private fun tiktokMedia(d: JsonElement?): Media? {
        if (d == null) return null
        val cover = abs(d.g("cover").s() ?: d.g("origin_cover").s())
        val imgs = d.g("images").arr().orEmpty().mapNotNull { it.s() }
        if (imgs.isNotEmpty()) return Media(emptyList(), imgs, cover ?: imgs.first(), if (imgs.size >= 3) Kind.COMIC else Kind.COMIC)
        val v = abs(d.g("hdplay").s() ?: d.g("play").s()) ?: return null
        return Media(listOf(v), emptyList(), cover, Kind.VIDEO)
    }
    private fun tiktokPage(url: String): PageResult {
        val user = Regex("/@([^/?#]+)").find(url)?.groupValues?.get(1)
        if (user != null && !url.contains("/video/") && !url.contains("/photo/")) {
            val cursor = url.toHttpUrl().queryParameter("cursor") ?: "0"
            val d = json("https://www.tikwm.com/api/user/posts?count=30&unique_id=${URLEncoder.encode(user, "UTF-8")}&cursor=$cursor").g("data")
                ?: error("Não consegui ler o perfil do TikTok. O serviço que lê o TikTok pode estar fora do ar.")
            val hits = d.g("videos").arr().orEmpty().mapNotNull { v ->
                val id = v.g("video_id").s() ?: v.g("id").s() ?: return@mapNotNull null
                Hit(v.g("title").s() ?: "Vídeo de @$user", "https://www.tiktok.com/@$user/video/$id", abs(v.g("cover").s()), false, Kind.VIDEO, user)
            }
            val next = if (d.g("hasMore").b() == true) d.g("cursor").s()?.let { "https://www.tiktok.com/@$user?cursor=$it" } else null
            return PageResult(hits, next)
        }
        val d = tiktokInfo(url) ?: error("Não consegui ler esse vídeo do TikTok. O serviço que lê o TikTok pode estar fora do ar.")
        val md = tiktokMedia(d) ?: return PageResult(emptyList(), null)
        val author = d.g("author").g("unique_id").s()
        return PageResult(listOf(Hit(d.g("title").s() ?: "Vídeo do TikTok", url, md.thumb, false, md.kind, author)), null)
    }
}

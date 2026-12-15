package app.midiahub

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.Socket
import java.net.SocketAddress
import java.net.URI

/**
 * Tor pelo Orbot. O celular não resolve endereços .onion sozinho: o app passa pelo Orbot, que abre um proxy SOCKS local (127.0.0.1:9050).
 *  - endereços .onion sempre saem pelo Tor;
 *  - com "Buscar sempre pelo Tor" ligado, a busca, as páginas e as miniaturas dos outros sites também (e a busca nem começa se o Tor estiver desligado);
 *  - nuvem (Supabase) e atualizações do app nunca passam pelo Tor; downloads e o player só usam o Tor para .onion.
 * O VPN do Orbot (todo o aparelho pelo Tor) é ligado dentro do Orbot: o Android não deixa um app ligar VPN de outro.
 */
object Onion {
    const val ORBOT = "org.torproject.android"
    const val HOST = "127.0.0.1"
    const val PORT = 9050
    private const val PREFS = "aniteca_tor"
    private val tor = Proxy(Proxy.Type.SOCKS, InetSocketAddress(HOST, PORT))
    private val before: ProxySelector? = ProxySelector.getDefault()

    /** "Buscar sempre pelo Tor" (guardado só neste aparelho). */
    var always by mutableStateOf(false); private set
    /** O recurso só existe para a conta liberada (Config.TOR_EMAIL); para as demais tudo aqui fica desligado. Atualizado pelo AppState. */
    @Volatile var enabled = false
    val active: Boolean get() = enabled && always

    fun isOnion(host: String?): Boolean = host != null && host.trim().trimEnd('.').lowercase().endsWith(".onion")
    /** Serviços do próprio app: nunca passam pelo Tor. */
    private fun own(host: String?): Boolean {
        val h = host?.lowercase() ?: return true
        return h == "localhost" || h.endsWith(".supabase.co") || h == "github.com" || h.endsWith(".github.com") || h.endsWith(".githubusercontent.com")
    }
    private fun pick(uri: URI?, all: Boolean): List<Proxy> {
        val h = uri?.host
        return if (enabled && (isOnion(h) || (all && always && !own(h)))) listOf(tor) else (before?.select(uri) ?: listOf(Proxy.NO_PROXY))
    }
    /** Busca, páginas e miniaturas: .onion sempre pelo Tor; os demais sites também quando [always] está ligado. */
    val selector: ProxySelector = object : ProxySelector() {
        override fun select(uri: URI?): List<Proxy> = pick(uri, true)
        override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) { }
    }
    /** Downloads e player de vídeo: só .onion pelo Tor. */
    val onionOnly: ProxySelector = object : ProxySelector() {
        override fun select(uri: URI?): List<Proxy> = pick(uri, false)
        override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) { }
    }

    fun init(ctx: Context) {
        always = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("always", false)
        ProxySelector.setDefault(onionOnly)   // vale também para o player de vídeo (ExoPlayer usa o padrão do Java)
    }
    fun setAlways(ctx: Context, b: Boolean) { always = b; ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("always", b).apply() }

    /** Link digitado sem "http": sites .onion usam http:// (quase nenhum tem certificado), os demais https://. */
    fun withScheme(raw: String): String {
        val t = raw.trim()
        if (t.startsWith("http://", true) || t.startsWith("https://", true)) return t
        val host = t.substringBefore('/').substringBefore('?').substringBefore(':')
        return (if (enabled && isOnion(host)) "http://" else "https://") + t
    }

    const val NEED_TOR = "Para abrir sites .onion o app precisa do Orbot (Tor): em Ajustes → Tor, instale o Orbot e toque em Ligar o Tor; depois tente de novo."

    // ---------- estado do Tor / Orbot (chamar fora da thread principal: up() abre uma conexão) ----------
    /** O proxy do Tor responde? (Orbot ligado) */
    fun up(): Boolean = try { Socket().use { it.connect(InetSocketAddress(HOST, PORT), 700); true } } catch (e: Exception) { false }
    @Suppress("DEPRECATION")
    fun installed(ctx: Context): Boolean = try { ctx.packageManager.getPackageInfo(ORBOT, 0); true } catch (e: Exception) { false }
    /** Há um VPN ativo no aparelho? (com o VPN do Orbot ligado, o aparelho todo passa pelo Tor) */
    fun vpnActive(ctx: Context): Boolean = try {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
    } catch (e: Throwable) { false }

    /** Pede ao Orbot para ligar o Tor (interface oficial de intents do Orbot). */
    fun start(ctx: Context) {
        try { ctx.sendBroadcast(Intent("org.torproject.android.intent.action.START").setPackage(ORBOT).putExtra("org.torproject.android.intent.extra.PACKAGE_NAME", ctx.packageName)) } catch (e: Throwable) { }
    }
    fun openOrbot(ctx: Context): Boolean = try {
        val i = ctx.packageManager.getLaunchIntentForPackage(ORBOT)
        if (i == null) false else { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true }
    } catch (e: Exception) { false }
    /** Tela de VPN do Android: lá dá para marcar o Orbot como "VPN sempre ativa" e "Bloquear conexões sem VPN". */
    fun openVpnSettings(ctx: Context): Boolean = try { ctx.startActivity(Intent(Settings.ACTION_VPN_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true } catch (e: Exception) { false }
    fun openStore(ctx: Context) {
        val tries = listOf("market://details?id=$ORBOT", "https://play.google.com/store/apps/details?id=$ORBOT", "https://github.com/guardianproject/orbot/releases/latest")
        for (u in tries) try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return } catch (e: Exception) { }
    }

    /** Baixa o APK oficial do Orbot (releases do Guardian Project no GitHub, o escolhido é o do processador do aparelho) e devolve o caminho. */
    fun downloadOrbot(ctx: Context, onProgress: (Float) -> Unit): String {
        val resp = Net.http.newCall(Request.Builder().url("https://api.github.com/repos/guardianproject/orbot/releases/latest").header("Accept", "application/vnd.github+json").build()).execute()
        val body = resp.use { if (it.isSuccessful) it.body?.string() else null } ?: error("não consegui consultar a página oficial do Orbot")
        val apks: List<JsonObject> = (Json.parseToJsonElement(body).jsonObject["assets"]?.jsonArray ?: error("a versão do Orbot não tem arquivos"))
            .map { it.jsonObject }.filter { it["name"]?.jsonPrimitive?.content?.endsWith(".apk") == true }
        fun nm(a: JsonObject) = a["name"]!!.jsonPrimitive.content
        val pick = Build.SUPPORTED_ABIS.firstNotNullOfOrNull { abi -> apks.firstOrNull { nm(it).contains(abi) && nm(it).contains("fullperm") } ?: apks.firstOrNull { nm(it).contains(abi) } }
            ?: apks.firstOrNull { nm(it).contains("universal", true) } ?: error("não achei um APK do Orbot para este aparelho")
        val url = pick["browser_download_url"]!!.jsonPrimitive.content
        val dir = File(ctx.filesDir, "data/updates").apply { mkdirs() }
        val out = File(dir, "Orbot.apk"); val part = File(dir, "Orbot.part")
        var done = 0L; var expected = -1L
        Net.http.newBuilder().readTimeout(60, java.util.concurrent.TimeUnit.SECONDS).build().newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) error("HTTP ${r.code}")
            val b = r.body ?: error("resposta vazia")
            expected = b.contentLength(); var last = 0f
            b.byteStream().use { ins -> part.outputStream().use { os ->
                val buf = ByteArray(64 * 1024)
                while (true) { val n = ins.read(buf); if (n < 0) break; os.write(buf, 0, n); done += n
                    if (expected > 0) { val p = done.toFloat() / expected; if (p - last >= 0.01f) { last = p; onProgress(p) } } }
            } }
        }
        if (expected > 0 && done != expected) { part.delete(); error("o download veio incompleto; tente de novo com uma internet estável") }
        if (!part.renameTo(out)) error("não consegui salvar o arquivo")
        return out.absolutePath
    }
}

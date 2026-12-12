package app.midiahub
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Jogada de dentro do download quando o usuário cancela (o progresso avisa e a rotina para). */
class DlCancelled : RuntimeException("cancelado")

/**
 * Central de downloads do app inteiro (não depende da tela aberta): os downloads continuam com o app minimizado ou fechado,
 * porque rodam num serviço em primeiro plano (aparece a notificação "baixando"). Estados de cada item:
 *  - baixando: está em [running] (o botão enche como barra);
 *  - interrompido (conexão caiu, erro, app encerrado): fica salvo no item como dlStatus = "INT"; o botão continua no modo
 *    "baixando", só que azul, e um toque RETOMA (o pedaço já baixado é reaproveitado);
 *  - tocar no botão enquanto baixa CANCELA e apaga o que já tinha sido baixado, para não ocupar espaço.
 */
object DownloadCenter {
    private class Run { @Volatile var cancelled = false }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val runs = ConcurrentHashMap<String, Run>()
    private val gate = Semaphore(2)   // 2 por vez: com 3 ou mais juntos, muitos sites respondem 403/429 e o app acaba bloqueado
    private val lock = Any()

    var running by mutableStateOf<Set<String>>(emptySet())
        private set
    val progress = mutableStateMapOf<String, Float>()
    @Volatile var appCtx: Context? = null

    private fun mark(url: String, on: Boolean) { synchronized(lock) { running = if (on) running + url else running - url } }

    private fun ensureService() {
        val c = appCtx ?: return
        try { ContextCompat.startForegroundService(c, Intent(c, DownloadService::class.java)) } catch (e: Exception) { }
    }

    /** Começa (ou retoma) o download de [item]. [warn] recebe a mensagem se der erro. */
    fun start(backend: Backend, item: Item, maxHeight: Int, warn: (String) -> Unit) = startMany(backend, listOf(item), maxHeight) { _, m -> warn(m) }

    /**
     * Enfileira vários downloads de uma vez (ex.: 3000 itens importados). Marca todos de uma vez só e liga o serviço uma vez só,
     * em vez de mexer na tela milhares de vezes; só 3 baixam ao mesmo tempo e o resto espera na fila.
     */
    fun startMany(backend: Backend, items: List<Item>, maxHeight: Int, warn: (Item, String) -> Unit) {
        val fresh = ArrayList<Pair<Item, Run>>()
        for (i in items) { val r = Run(); if (runs.putIfAbsent(i.pageUrl, r) == null) fresh += i to r }
        if (fresh.isEmpty()) return
        synchronized(lock) { running = running + fresh.map { it.first.pageUrl } }
        progress.putAll(fresh.associate { it.first.pageUrl to 0f })
        ensureService()
        for ((item, run) in fresh) launchRun(backend, item, maxHeight, run, warn)
    }

    private fun launchRun(backend: Backend, item: Item, maxHeight: Int, run: Run, warn: (Item, String) -> Unit) {
        val url = item.pageUrl
        scope.launch {
            var path: String? = null; var failure: String? = null
            try {
                gate.withPermit {
                    if (run.cancelled) throw DlCancelled()
                    backend.mutate { l -> l.copy(items = l.items.map { if (it.pageUrl == url) it.copy(dlStatus = "RUN", dlHeight = maxHeight) else it }) }
                    var attempt = 0; var bestPct = -1f
                    delay(kotlin.random.Random.nextLong(250, 1100))   // largada escalonada: vários pedidos no mesmo segundo parecem robô e o site bloqueia
                    while (true) {   // erro de rede/HTTP: espera e tenta de novo (o app troca o disfarce do pedido e procura o link do vídeo de novo)
                        try { path = backend.download(item, maxHeight) { f -> if (run.cancelled) throw DlCancelled(); progress[url] = f }; break }
                        catch (e: java.io.IOException) {
                            if (e is AdBlock.Blocked) throw e      // endereço de anúncio: não adianta tentar de novo
                            val code = (e as? Net.HttpFail)?.code
                            val p = progress[url] ?: 0f
                            if (p > bestPct + 0.02f) { bestPct = p; attempt = 0 }      // andou: zera a contagem de falhas
                            val max = when { code == 401 || code == 403 -> 5; code == 404 || code == 410 -> 2; code == 429 || (code ?: 0) >= 500 -> 8; else -> 12 }
                            if (run.cancelled || ++attempt > max) throw e
                            delay(when { code == 401 || code == 403 -> 2500L * attempt; code == 429 || (code ?: 0) >= 500 -> minOf(60_000L, 6000L * attempt); else -> minOf(30_000L, 2000L * attempt) })
                        }
                    }
                }
            } catch (e: DlCancelled) {
            } catch (e: kotlinx.coroutines.CancellationException) { throw e
            } catch (e: Exception) { failure = explain(e) }
            val pct = progress[url] ?: 0f
            val fin = path
            backend.mutate { l -> l.copy(items = l.items.map { i ->
                if (i.pageUrl != url) i else when {
                    run.cancelled -> i.copy(dlStatus = "", dlPct = 0f)
                    fin != null -> i.copy(localPath = fin, dlStatus = "", dlPct = 0f)
                    else -> i.copy(dlStatus = "INT", dlPct = pct)      // interrompido: o botão fica azul e um toque retoma
                } }) }
            val cur = runs[url]
            if (run.cancelled && cur == null) backend.discardDownload(item)   // cancelou: nada fica ocupando espaço
            if (cur === run || cur == null) { runs.remove(url, run); mark(url, false); progress.remove(url) }
            if (failure != null && !run.cancelled) warn(item, failure + (if (pct > 0f) " (parou em ${(pct * 100).toInt()}%)" else ""))
        }
    }

    /** Texto claro para o aviso de "Download interrompido" (em vez de só "HTTP 403"). */
    private fun explain(e: Exception): String {
        val code = (e as? Net.HttpFail)?.code
        return when {
            code == 401 || code == 403 -> "o site recusou o download (HTTP $code), mesmo depois de tentar de 4 jeitos diferentes. Abra o item no app uma vez (assim o app pega a sessão do site) e toque no botão azul"
            code == 404 || code == 410 -> "o arquivo não existe mais nesse endereço (HTTP $code): o link mudou. Abra o item no app para ele achar o endereço novo e toque no botão azul"
            code == 429 -> "o site pediu para ir mais devagar (HTTP 429). Espere um pouco e toque no botão azul"
            code != null && code >= 500 -> "o servidor do site está com problema (HTTP $code). Tente de novo mais tarde pelo botão azul"
            else -> e.message ?: e.javaClass.simpleName
        }
    }

    /** Cancela o download (se estiver rodando) e apaga o que já foi baixado dele. */
    fun cancel(backend: Backend, item: Item) {
        val url = item.pageUrl
        val r = runs.remove(url)
        r?.cancelled = true
        mark(url, false); progress.remove(url)
        scope.launch {
            if (runs[url] == null) backend.discardDownload(item)
            backend.mutate { l -> l.copy(items = l.items.map { if (it.pageUrl == url) it.copy(dlStatus = "", dlPct = 0f) else it }) }
        }
    }

    /** Sair da conta: para tudo (a pasta de downloads é apagada logo depois). */
    fun cancelAll() {
        runs.values.forEach { it.cancelled = true }
        runs.clear(); synchronized(lock) { running = emptySet() }; progress.clear()
    }
}

/** Serviço em primeiro plano: mantém o app vivo enquanto há download e mostra o andamento na notificação. */
class DownloadService : Service() {
    private var job: Job? = null
    private var wl: android.os.PowerManager.WakeLock? = null
    private var wifi: android.net.wifi.WifiManager.WifiLock? = null
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CH, "Downloads", NotificationManager.IMPORTANCE_LOW))
        val first = build(0, DownloadCenter.running.size.coerceAtLeast(1))
        if (Build.VERSION.SDK_INT >= 29) startForeground(NID, first, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(NID, first)
        if (wl == null) wl = (getSystemService(Context.POWER_SERVICE) as android.os.PowerManager)
            .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "aniteca:download").apply { setReferenceCounted(false); acquire(6 * 60 * 60 * 1000L) }
        // sem isso o Wi-Fi "dorme" com a tela apagada e os downloads grandes param do nada
        if (wifi == null) try {
            @Suppress("DEPRECATION")
            wifi = (applicationContext.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager)
                .createWifiLock(android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF, "aniteca:wifi").apply { setReferenceCounted(false); acquire() }
        } catch (e: Exception) { }
        job?.cancel()
        job = CoroutineScope(Dispatchers.Main).launch {
            var idle = 0
            while (true) {
                val n = DownloadCenter.running.size
                if (n == 0) { idle++; if (idle >= 2) break }
                else {
                    idle = 0
                    val p = DownloadCenter.progress.values.toList()
                    val pct = if (p.isEmpty()) 0 else ((p.sum() / n) * 100).toInt().coerceIn(0, 100)
                    nm.notify(NID, build(pct, n))
                }
                delay(1000)
            }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() { job?.cancel(); wl?.let { if (it.isHeld) it.release() }; wl = null; wifi?.let { try { if (it.isHeld) it.release() } catch (e: Exception) { } }; wifi = null; super.onDestroy() }

    private fun build(pct: Int, n: Int): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this, CH).setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Aniteca: baixando $n item(ns)").setContentText("$pct%").setProgress(100, pct, false)
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open).build()
    }

    companion object { const val CH = "downloads"; const val NID = 4107 }
}

/** Salva uma imagem (link ou arquivo do app) na galeria do celular, na pasta Pictures/Aniteca. */
suspend fun saveImageToGallery(ctx: Context, model: Any, referer: String, cookie: String): Boolean = withContext(Dispatchers.IO) {
    try {
        val bytes: ByteArray
        var ext = "jpg"
        when (model) {
            is File -> { bytes = model.readBytes(); ext = model.name.substringAfterLast('.', "jpg").lowercase() }
            is String -> {
                ext = model.substringBefore('?').substringAfterLast('.', "jpg").lowercase().take(4)
                bytes = Net.http.newCall(Net.req(model, cookie, referer)).execute().use { r ->
                    if (!r.isSuccessful) return@withContext false
                    r.body!!.bytes()
                }
            }
            else -> return@withContext false
        }
        if (ext !in setOf("jpg", "jpeg", "png", "gif", "webp")) ext = "jpg"
        val mime = when (ext) { "png" -> "image/png"; "gif" -> "image/gif"; "webp" -> "image/webp"; else -> "image/jpeg" }
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "aniteca_" + System.currentTimeMillis() + "." + ext)
            put(MediaStore.Images.Media.MIME_TYPE, mime)
            if (Build.VERSION.SDK_INT >= 29) { put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Aniteca"); put(MediaStore.Images.Media.IS_PENDING, 1) }
        }
        val resolver = ctx.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@withContext false
        resolver.openOutputStream(uri)?.use { it.write(bytes) } ?: return@withContext false
        if (Build.VERSION.SDK_INT >= 29) { val v = ContentValues(); v.put(MediaStore.Images.Media.IS_PENDING, 0); resolver.update(uri, v, null, null) }
        true
    } catch (e: Exception) { false }
}

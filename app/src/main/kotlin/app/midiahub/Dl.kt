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

enum class DlState { WAITING, PREPARING, READY, DOWNLOADING, PAUSED }
/** Linha da fila de downloads (para a tela de Ajustes). [bytes] = tamanho estimado (0 = ainda não se sabe). */
class DlView(val url: String, val title: String, val state: DlState, val bytes: Long)

/**
 * Central de downloads do app inteiro (não depende da tela aberta): os downloads continuam com o app minimizado ou fechado,
 * porque rodam num serviço em primeiro plano (aparece a notificação "baixando").
 *
 * FILA: baixa 1 item por vez, para o app e o site não sobrecarregarem. Cada item passa por:
 *  1. preparação (como o player faz para assistir: abre a página, acha o vídeo, clica no player se precisar e estima o tamanho;
 *     se for uma série, vira um download de cada episódio) — feita 2 por vez nos primeiros 12 da fila;
 *  2. download — sempre do mais leve para o mais pesado, a não ser que a ordem tenha sido escolhida à mão em Ajustes → Downloads.
 * Estados de cada item no botão da biblioteca:
 *  - na fila / baixando: está em [running] (o botão enche como barra);
 *  - pausado ou interrompido (conexão caiu, erro, app encerrado): dlStatus = "INT"; o botão fica azul e um toque RETOMA (o pedaço já baixado é reaproveitado);
 *  - tocar no botão enquanto baixa CANCELA e apaga o que já tinha sido baixado, para não ocupar espaço.
 */
object DownloadCenter {
    private class Run { @Volatile var cancelled = false }
    private class Entry(val backend: Backend, val item: Item, val maxHeight: Int, val warn: (Item, String) -> Unit, val expand: ((Item, List<Episode>) -> Unit)?) {
        @Volatile var state = DlState.WAITING
        @Volatile var plan: DlPlan? = null
        @Volatile var run = Run()
        @Volatile var pauseReq = false
        @Volatile var readyAt = 0L
        @Volatile var dead = false      // cancelado pelo usuário: nada (erro tardio, retomada, reinício do app) pode trazer de volta
    }

    private const val SLOTS = 1            // downloads ao mesmo tempo
    private const val PREP_PARALLEL = 2    // preparações ao mesmo tempo
    private const val WINDOW = 12          // quantos da frente da fila são preparados antes da vez
    private const val READY_ENOUGH = 3     // prontos suficientes para já escolher o mais leve
    private const val READY_WAIT_MS = 8000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Any()
    private val entries = ArrayList<Entry>()
    private val kick = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
    @Volatile private var timerArmed = false

    var running by mutableStateOf<Set<String>>(emptySet())
        private set
    var queueView by mutableStateOf<List<DlView>>(emptyList())
        private set
    /** true = a ordem da fila foi escolhida à mão (não reordena sozinha pelo tamanho). */
    var manualOrder by mutableStateOf(false)
        private set
    val progress = mutableStateMapOf<String, Float>()
    @Volatile var appCtx: Context? = null

    init { scope.launch { for (u in kick) schedule() } }
    private fun poke() { kick.trySend(Unit) }

    private fun weightOf(e: Entry): Long = e.plan?.weight?.takeIf { it > 0 } ?: (Long.MAX_VALUE / 4)

    /** Ordem em que a fila aparece (e é executada): à mão = a lista; automática = baixando, prontos do mais leve ao mais pesado, o resto, pausados. */
    private fun displayOrder(): List<Entry> {
        if (manualOrder) return entries.toList()
        val dl = entries.filter { it.state == DlState.DOWNLOADING }
        val ready = entries.filter { it.state == DlState.READY }.sortedBy { weightOf(it) }
        val rest = entries.filter { it.state == DlState.WAITING || it.state == DlState.PREPARING }
        val paused = entries.filter { it.state == DlState.PAUSED }
        return dl + ready + rest + paused
    }

    /** Atualiza o que a tela enxerga. Chamar dentro do lock. */
    private fun publish() {
        queueView = displayOrder().map { DlView(it.item.pageUrl, it.item.title, it.state, it.plan?.weight ?: 0L) }
        running = entries.filter { it.state != DlState.PAUSED }.map { it.item.pageUrl }.toSet()
    }

    private fun ensureService() {
        val c = appCtx ?: return
        try { ContextCompat.startForegroundService(c, Intent(c, DownloadService::class.java)) } catch (e: Exception) { }
    }

    /** Começa (ou retoma) o download de [item]. [warn] recebe a mensagem se der erro. */
    fun start(backend: Backend, item: Item, maxHeight: Int, warn: (String) -> Unit) = startMany(backend, listOf(item), maxHeight) { _, m -> warn(m) }

    /**
     * Enfileira vários downloads de uma vez (ex.: 3000 itens importados). Marca todos de uma vez só e liga o serviço uma vez só,
     * em vez de mexer na tela milhares de vezes. [expand] recebe a lista de episódios quando o item enfileirado é uma série.
     */
    fun startMany(backend: Backend, items: List<Item>, maxHeight: Int, expand: ((Item, List<Episode>) -> Unit)? = null, warn: (Item, String) -> Unit) {
        val touched = ArrayList<String>()
        synchronized(lock) {
            val have = entries.map { it.item.pageUrl }.toHashSet()
            for (i in items) {
                if (i.pageUrl !in have) { entries += Entry(backend, i, maxHeight, warn, expand); touched += i.pageUrl; have += i.pageUrl }
                else entries.firstOrNull { it.item.pageUrl == i.pageUrl && it.state == DlState.PAUSED }?.let { resumeLocked(it); touched += i.pageUrl }
            }
            publish()
        }
        if (touched.isEmpty()) return
        touched.forEach { if (progress[it] == null) progress[it] = 0f }
        ensureService()
        val ids = touched.toHashSet()
        scope.launch { backend.mutate { l -> l.copy(items = l.items.map { if (it.pageUrl in ids) it.copy(dlStatus = "RUN", dlHeight = maxHeight) else it }) } }
        poke()
    }

    private fun resumeLocked(e: Entry) {
        e.run = Run(); e.pauseReq = false; e.readyAt = System.currentTimeMillis()
        e.state = if (e.plan != null) DlState.READY else DlState.WAITING
    }

    /** Decide o que fazer agora: preparar os próximos e, se não há download em andamento, escolher o próximo. */
    private fun schedule() {
        val prep = ArrayList<Entry>(); var go: Entry? = null; var wait = false
        synchronized(lock) {
            val live = entries.filter { it.state != DlState.PAUSED }
            var slots = PREP_PARALLEL - live.count { it.state == DlState.PREPARING }
            for (e in live.take(WINDOW)) { if (slots <= 0) break; if (e.state == DlState.WAITING) { e.state = DlState.PREPARING; prep += e; slots-- } }
            if (live.count { it.state == DlState.DOWNLOADING } < SLOTS) {
                val ready = live.filter { it.state == DlState.READY }
                val pending = live.take(WINDOW).any { it.state == DlState.PREPARING || it.state == DlState.WAITING }
                go = if (manualOrder) live.firstOrNull()?.takeIf { it.state == DlState.READY }
                else if (ready.isEmpty()) null
                else if (ready.size >= READY_ENOUGH || !pending || System.currentTimeMillis() - ready.minOf { it.readyAt } >= READY_WAIT_MS) ready.minByOrNull { weightOf(it) }
                else { wait = true; null }
                go?.state = DlState.DOWNLOADING
            }
            publish()
        }
        if (wait && !timerArmed) { timerArmed = true; scope.launch { delay(READY_WAIT_MS + 100); timerArmed = false; poke() } }
        prep.forEach { launchPrep(it) }
        go?.let { launchRun(it) }
    }

    private fun launchPrep(e: Entry) {
        scope.launch {
            var plan: DlPlan? = null; var fail: Exception? = null; var expand: List<Episode>? = null
            try {
                var tries = 0
                while (true) {
                    try { plan = e.backend.prepareDownload(e.item, e.maxHeight); break }
                    catch (x: java.io.IOException) { if (++tries >= 2) throw x; delay(2000) }
                }
            } catch (x: NeedsExpand) { expand = x.episodes }
            catch (x: kotlinx.coroutines.CancellationException) { throw x }
            catch (x: Exception) { fail = x }
            val alive = synchronized(lock) { e in entries }
            if (!alive) { poke(); return@launch }
            when {
                plan != null -> synchronized(lock) { e.plan = plan; if (e.state == DlState.PREPARING) { e.state = DlState.READY; e.readyAt = System.currentTimeMillis() }; publish() }
                expand != null -> finishExpand(e, expand)
                else -> failEntry(e, explain(fail ?: RuntimeException("erro")), 0f)
            }
            poke()
        }
    }

    /** O item era uma série: sai da fila e entram os episódios/capítulos dela. */
    private suspend fun finishExpand(e: Entry, eps: List<Episode>) {
        val url = e.item.pageUrl
        synchronized(lock) { entries.remove(e); publish() }
        progress.remove(url)
        e.backend.mutate { l -> l.copy(items = l.items.map { if (it.pageUrl == url) it.copy(dlStatus = "", dlPct = 0f) else it }) }
        e.expand?.invoke(e.item, eps) ?: e.warn(e.item, "a página tem ${eps.size} itens, mas não consegui criar os downloads deles")
    }

    /** Não deu para preparar/baixar: sai da fila, o botão fica azul (um toque tenta de novo) e o aviso é mostrado. */
    private suspend fun failEntry(e: Entry, msg: String, pct: Float) {
        val url = e.item.pageUrl
        if (e.dead || synchronized(lock) { e !in entries }) return   // foi cancelado enquanto preparava: continua cancelado
        synchronized(lock) { e.state = DlState.PAUSED; publish() }   // fica na lista de downloads, esperando
        if (pct > 0f) progress[url] = pct else progress.remove(url)
        e.backend.mutate { l -> l.copy(items = l.items.map { if (it.pageUrl == url) it.copy(dlStatus = "INT", dlPct = pct) else it }) }
        e.warn(e.item, msg + (if (pct > 0f) " (parou em ${(pct * 100).toInt()}%)" else ""))
    }

    private fun launchRun(e: Entry) {
        val item = e.item; val url = item.pageUrl; val run = e.run
        scope.launch {
            var path: String? = null; var failure: String? = null
            try {
                delay(kotlin.random.Random.nextLong(200, 700))   // largada escalonada: pedidos colados parecem robô e o site bloqueia
                if (run.cancelled) throw DlCancelled()
                var attempt = 0; var bestPct = -1f
                while (true) {   // erro de rede/HTTP: espera e tenta de novo (troca o disfarce do pedido e procura o link do vídeo de novo)
                    try {
                        val plan = e.plan ?: e.backend.prepareDownload(item, e.maxHeight).also { e.plan = it }
                        path = e.backend.runDownload(item, plan) { f -> if (run.cancelled) throw DlCancelled(); progress[url] = f }
                        break
                    } catch (x: NeedsExpand) { throw x
                    } catch (x: java.io.IOException) {
                        if (x is AdBlock.Blocked) throw x      // endereço de anúncio: não adianta tentar de novo
                        val code = (x as? Net.HttpFail)?.code
                        val p = progress[url] ?: 0f
                        if (p > bestPct + 0.02f) { bestPct = p; attempt = 0 }      // andou: zera a contagem de falhas
                        val max = when { code == 401 || code == 403 -> 6; code == 404 || code == 410 -> 2; code == 429 || (code ?: 0) >= 500 -> 8; else -> 12 }
                        if (run.cancelled || ++attempt > max) throw x
                        e.plan = null   // links de vídeo costumam expirar: na próxima tentativa o app procura o vídeo de novo
                        delay(when { code == 401 || code == 403 -> 2500L * attempt; code == 429 || (code ?: 0) >= 500 -> minOf(60_000L, 6000L * attempt); else -> minOf(30_000L, 2000L * attempt) })
                    }
                }
            } catch (x: DlCancelled) {
            } catch (x: NeedsExpand) { finishExpand(e, x.episodes); poke(); return@launch
            } catch (x: kotlinx.coroutines.CancellationException) { throw x
            } catch (x: Exception) { failure = explain(x) }
            val pct = progress[url] ?: 0f
            val fin = path
            val paused = e.pauseReq
            val byUser = (run.cancelled && !paused) || e.dead
            e.backend.mutate { l -> l.copy(items = l.items.map { i ->
                if (i.pageUrl != url) i else when {
                    byUser -> i.copy(dlStatus = "", dlPct = 0f)
                    fin != null -> i.copy(localPath = fin, dlStatus = "", dlPct = 0f)
                    else -> i.copy(dlStatus = "INT", dlPct = pct)      // interrompido ou pausado: o botão fica azul e um toque retoma
                } }) }
            if (byUser) e.backend.discardDownload(item)   // cancelou: nada fica ocupando espaço
            // download incompleto (pausado, erro, conexão que caiu): continua na lista de downloads, esperando; só sai se terminou ou se você cancelou
            val keep = fin == null && !byUser
            synchronized(lock) {
                if (keep) e.state = DlState.PAUSED else entries.remove(e)
                publish()
            }
            if (!keep) progress.remove(url)
            if (failure != null && !byUser) e.warn(item, failure + (if (pct > 0f) " (parou em ${(pct * 100).toInt()}%)" else ""))
            poke()
        }
    }

    /** Texto claro para o aviso de "Download interrompido" (em vez de só "HTTP 403"). */
    private fun explain(e: Exception): String {
        val code = (e as? Net.HttpFail)?.code
        val at = (e as? Net.HttpFail)?.host?.takeIf { it.isNotBlank() }?.let { " em $it" } ?: ""
        return when {
            code == 401 || code == 403 -> "o site recusou o download (HTTP $code$at), mesmo depois de tentar de 4 jeitos diferentes. Abra o item no app uma vez (assim o app pega a sessão do site) e toque no botão azul"
            code == 404 || code == 410 -> "o arquivo não existe mais nesse endereço (HTTP $code$at): o link mudou. Abra o item no app para ele achar o endereço novo e toque no botão azul"
            code == 429 -> "o site pediu para ir mais devagar (HTTP 429). Espere um pouco e toque no botão azul"
            code != null && code >= 500 -> "o servidor do site está com problema (HTTP $code). Tente de novo mais tarde pelo botão azul"
            else -> e.message ?: e.javaClass.simpleName
        }
    }

    // ---------- controles da tela Ajustes → Downloads ----------
    /** Pausa um download (o pedaço já baixado fica guardado; o botão do item fica azul). */
    fun pause(url: String) {
        var e: Entry? = null
        synchronized(lock) {
            e = entries.firstOrNull { it.item.pageUrl == url && it.state != DlState.PAUSED } ?: return@synchronized
            val x = e!!
            if (x.state == DlState.DOWNLOADING) { x.pauseReq = true; x.run.cancelled = true }   // a rotina de download percebe e para; ela marca "pausado"
            else x.state = DlState.PAUSED
            publish()
        }
        val x = e ?: return
        if (x.state == DlState.PAUSED) {
            val pct = progress[url] ?: x.item.dlPct
            scope.launch { x.backend.mutate { l -> l.copy(items = l.items.map { if (it.pageUrl == url) it.copy(dlStatus = "INT", dlPct = pct) else it }) } }
        }
        poke()
    }
    fun resume(url: String) {
        var e: Entry? = null
        synchronized(lock) { e = entries.firstOrNull { it.item.pageUrl == url && it.state == DlState.PAUSED }?.also { resumeLocked(it) }; publish() }
        val x = e ?: return
        ensureService()
        scope.launch { x.backend.mutate { l -> l.copy(items = l.items.map { if (it.pageUrl == url) it.copy(dlStatus = "RUN") else it }) } }
        poke()
    }
    fun pauseAll() { val urls = synchronized(lock) { entries.filter { it.state != DlState.PAUSED }.map { it.item.pageUrl } }; urls.forEach { pause(it) } }
    fun resumeAll() { val urls = synchronized(lock) { entries.filter { it.state == DlState.PAUSED }.map { it.item.pageUrl } }; urls.forEach { resume(it) } }
    /** Sobe ([delta] = -1) ou desce (+1) um item na fila. Mexer na ordem passa a fila para o modo "ordem escolhida por mim". */
    fun move(url: String, delta: Int) {
        synchronized(lock) {
            val d = displayOrder().toMutableList()
            val i = d.indexOfFirst { it.item.pageUrl == url }; val j = i + delta
            if (i < 0 || j < 0 || j >= d.size) return@synchronized
            java.util.Collections.swap(d, i, j)
            entries.clear(); entries.addAll(d); manualOrder = true; publish()
        }
        poke()
    }
    /** Volta para a ordem automática: sempre o mais leve primeiro. */
    fun lightFirst() { synchronized(lock) { manualOrder = false; publish() }; poke() }
    /** O item está na fila de downloads (baixando, esperando ou incompleto)? */
    fun has(url: String): Boolean = queueView.any { it.url == url }

    /**
     * Downloads que ficaram incompletos (erro, conexão, app fechado) voltam para a lista de downloads, esperando (pausados):
     * o pedaço já baixado fica guardado e o ▶ (ou o botão azul do item) continua de onde parou.
     */
    fun restore(backend: Backend, items: List<Item>, expandFor: (Int) -> ((Item, List<Episode>) -> Unit)?, warn: (Item, String) -> Unit) {
        val added = ArrayList<Item>()
        synchronized(lock) {
            val have = entries.map { it.item.pageUrl }.toHashSet()
            for (i in items) if (i.localPath == null && i.pageUrl !in have) {
                entries += Entry(backend, i, i.dlHeight, warn, expandFor(i.dlHeight)).also { it.state = DlState.PAUSED }
                added += i; have += i.pageUrl
            }
            publish()
        }
        added.forEach { if (it.dlPct > 0f && progress[it.pageUrl] == null) progress[it.pageUrl] = it.dlPct }
    }

    /** Cancela um item da fila pela tela de Downloads. */
    fun cancelUrl(url: String) {
        val e = synchronized(lock) { entries.firstOrNull { it.item.pageUrl == url } } ?: return
        cancel(e.backend, e.item)
    }

    /** Cancela o download (se estiver na fila ou rodando) e apaga o que já foi baixado dele. */
    fun cancel(backend: Backend, item: Item) {
        val url = item.pageUrl
        val e = synchronized(lock) { entries.firstOrNull { it.item.pageUrl == url }?.also { it.dead = true; entries.remove(it); publish() } }
        e?.run?.cancelled = true
        progress.remove(url)
        scope.launch {
            // primeiro grava "cancelado" na biblioteca (senão, se o app fechar logo depois, o download voltava ao reabrir); só então apaga os pedaços
            backend.mutate { l -> l.copy(items = l.items.map { if (it.pageUrl == url) it.copy(dlStatus = "", dlPct = 0f) else it }) }
            backend.discardDownload(item)
            poke()
        }
    }

    /**
     * Cancela tudo (botão "Cancelar tudo" e sair da conta). Cada item sai da fila E volta a "não baixado" na biblioteca salva:
     * antes só a fila da memória era esvaziada, e ao reabrir o app os downloads "interrompidos" voltavam sozinhos.
     * Só baixam de novo se você mandar baixar outra vez.
     */
    fun cancelAll() {
        val gone = synchronized(lock) {
            val l = entries.toList()
            l.forEach { it.dead = true; it.run.cancelled = true }
            entries.clear(); manualOrder = false; publish(); l
        }
        progress.clear()
        if (gone.isEmpty()) return
        val urls = gone.map { it.item.pageUrl }.toHashSet()
        scope.launch {
            gone.first().backend.mutate { l -> l.copy(items = l.items.map { if (it.pageUrl in urls) it.copy(dlStatus = "", dlPct = 0f) else it }) }
            gone.forEach { try { it.backend.discardDownload(it.item) } catch (e: Exception) { } }
            poke()
        }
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

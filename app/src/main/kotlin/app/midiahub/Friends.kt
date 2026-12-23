package app.midiahub

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// ======================================================================== dados

@Serializable data class FriendUser(@SerialName("user_id") val id: String, val nick: String,
    @SerialName("avatar_emoji") val emoji: String = "", @SerialName("avatar_color") val color: Long = 0L)
@Serializable data class FriendReq(val id: String, val direction: String, @SerialName("other_id") val otherId: String, val nick: String,
    @SerialName("avatar_emoji") val emoji: String = "", @SerialName("avatar_color") val color: Long = 0L, val status: String,
    @SerialName("notified_to") val notifiedTo: Boolean = false, @SerialName("notified_from") val notifiedFrom: Boolean = false, val seen: Boolean = false)
@Serializable data class FriendFav(val title: String, @SerialName("page_url") val pageUrl: String, val thumb: String? = null, val kind: String = "VIDEO",
    val adult: Boolean = false, @SerialName("source_base_url") val sourceBase: String = "", val author: String? = null)
@Serializable data class FriendAct(@SerialName("friend_id") val friendId: String, val nick: String,
    @SerialName("avatar_emoji") val emoji: String = "", @SerialName("avatar_color") val color: Long = 0L,
    val title: String, @SerialName("page_url") val pageUrl: String, val thumb: String? = null, val kind: String = "VIDEO",
    val adult: Boolean = false, @SerialName("source_base_url") val sourceBase: String = "", val label: String = "", @SerialName("updated_ms") val updatedMs: Long = 0L)

private fun kindOfName(k: String) = if (k.equals("COMIC", true)) Kind.COMIC else Kind.VIDEO
fun friendItem(title: String, pageUrl: String, thumb: String?, kind: String, adult: Boolean, sourceBase: String, author: String?) =
    Item(pageUrl, sourceBase, title, thumb, kindOfName(kind), adult, author = author ?: "")

// ======================================================================== notificações

object FriendsNotifier {
    private val json = Json { ignoreUnknownKeys = true }
    private const val CH = "friends"

    /** Lê os pedidos e dá o aviso (notificação) do que ainda não foi avisado: pedido recebido, aceito ou recusado. Devolve a lista (null = sem conexão). */
    suspend fun sync(backend: Backend, ctx: Context): List<FriendReq>? {
        val r = backend.cloudRpc("friend_requests_list", "{}")
        if (r.first !in 200..299) return null
        val list = try { json.decodeFromString<List<FriendReq>>(r.second) } catch (e: Exception) { return null }
        for (q in list) {
            if (q.direction == "in" && q.status == "pending" && !q.notifiedTo) {
                notify(ctx, q.id.hashCode(), "Nova solicitação de amizade", "${q.nick} quer ser seu amigo. Abra Ajustes → Amizades.")
                backend.cloudRpc("friend_request_mark", buildJsonObject { put("req", q.id); put("what", "notified_to") }.toString())
            } else if (q.direction == "out" && q.status != "pending" && !q.notifiedFrom) {
                if (q.status == "accepted") notify(ctx, q.id.hashCode(), "Solicitação aceita ✓", "${q.nick} aceitou sua solicitação de amizade.")
                else notify(ctx, q.id.hashCode(), "Solicitação recusada ✗", "${q.nick} recusou sua solicitação de amizade.")
                backend.cloudRpc("friend_request_mark", buildJsonObject { put("req", q.id); put("what", "notified_from") }.toString())
            }
        }
        return list
    }

    private fun notify(ctx: Context, id: Int, title: String, text: String) {
        try {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CH, "Amizades", NotificationManager.IMPORTANCE_DEFAULT))
            val open = Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val pi = PendingIntent.getActivity(ctx, 0, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(ctx, CH) else Notification.Builder(ctx)
            nm.notify(7200 + (id and 0xfff), b.setSmallIcon(android.R.drawable.stat_notify_chat).setContentTitle(title).setContentText(text)
                .setContentIntent(pi).setAutoCancel(true).build())
        } catch (e: Throwable) { }
    }
}

/** Sem servidor de push (FCM), o app confere os pedidos a cada ~15 min mesmo fechado (alarme do Android, que pode atrasar) e a cada 30 s aberto. */
object FriendsAlarm {
    fun schedule(ctx: Context) {
        try {
            val am = ctx.getSystemService(AlarmManager::class.java)
            val pi = PendingIntent.getBroadcast(ctx, 7100, Intent(ctx, FriendsReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            am.setInexactRepeating(AlarmManager.RTC, System.currentTimeMillis() + 15 * 60_000L, 15 * 60_000L, pi)
        } catch (e: Throwable) { }
    }
    fun cancel(ctx: Context) {
        try {
            val am = ctx.getSystemService(AlarmManager::class.java)
            am.cancel(PendingIntent.getBroadcast(ctx, 7100, Intent(ctx, FriendsReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        } catch (e: Throwable) { }
    }
}

class FriendsReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val pr = goAsync()
        val app = ctx.applicationContext as? MidiaApp
        CoroutineScope(Dispatchers.IO).launch {
            try { if (app != null) FriendsNotifier.sync(app.backend, ctx.applicationContext) } catch (e: Throwable) { } finally { pr.finish() }
        }
    }
}

// ======================================================================== estado

class FriendsState(private val backend: Backend, private val scope: CoroutineScope) {
    var requests by mutableStateOf<List<FriendReq>>(emptyList())
    var friends by mutableStateOf<List<FriendUser>>(emptyList())
    var activity by mutableStateOf<List<FriendAct>>(emptyList())
    var results by mutableStateOf<List<FriendUser>>(emptyList())
    var searched by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var msg by mutableStateOf("")
    var view by mutableStateOf<FriendUser?>(null)
    var viewFavs by mutableStateOf<List<FriendFav>?>(null)
    var viewAct by mutableStateOf<List<FriendAct>>(emptyList())
    private val json = Json { ignoreUnknownKeys = true }

    private suspend inline fun <reified T> list(name: String, args: String = "{}"): List<T>? {
        val r = backend.cloudRpc(name, args)
        if (r.first !in 200..299) return null
        return try { json.decodeFromString<List<T>>(r.second) } catch (e: Exception) { null }
    }

    /** Atualiza pedidos, amizades e o que os amigos estão vendo/lendo. Com [ctx], também dá os avisos (notificações) pendentes. */
    suspend fun refresh(ctx: Context? = null) {
        val reqs = if (ctx != null) FriendsNotifier.sync(backend, ctx) else list<FriendReq>("friend_requests_list")
        if (reqs != null) requests = reqs
        list<FriendUser>("friends_list")?.let { friends = it }
        list<FriendAct>("friend_activity")?.let { activity = it }
    }
    suspend fun pushAvatar(emoji: String, color: Long) { try { backend.cloudSetAvatar(emoji, color) } catch (e: Exception) { } }

    fun search(q: String) = scope.launch {
        busy = true; msg = ""
        val l = list<FriendUser>("friends_search", buildJsonObject { put("q", q.trim()) }.toString())
        results = l.orEmpty(); searched = true
        if (l == null) msg = "Não consegui buscar. Confira a internet e se o supabase_completo.sql mais novo foi rodado no Supabase."
        busy = false
    }
    fun send(u: FriendUser) = scope.launch {
        busy = true
        val r = backend.cloudRpc("friend_request_send", buildJsonObject { put("target", u.id) }.toString())
        msg = if (r.first !in 200..299) "Não consegui enviar o pedido. Confira a internet e o supabase_completo.sql no Supabase."
        else when (r.second.trim().trim('"')) {
            "sent" -> "Solicitação enviada para ${u.nick}."
            "accepted" -> "${u.nick} já tinha pedido a sua amizade: agora vocês são amigos!"
            "pending" -> "Você já enviou um pedido para ${u.nick}."
            "friends" -> "Vocês já são amigos."
            "self" -> "Você não pode adicionar a si mesmo."
            "nonick" -> "Escolha seu apelido (Ajustes → Amizades) para a outra pessoa te ver e receber o pedido."
            else -> "Não encontrei essa pessoa."
        }
        refresh(); busy = false
    }
    fun respond(q: FriendReq, accept: Boolean) = scope.launch {
        busy = true
        backend.cloudRpc("friend_request_respond", buildJsonObject { put("req", q.id); put("accept", accept) }.toString())
        requests = requests.filter { it.id != q.id }   // some da lista nos dois casos
        msg = if (accept) "Agora você e ${q.nick} são amigos." else "Pedido de ${q.nick} recusado."
        refresh(); busy = false
    }
    /** Quem enviou já viu a resposta (✓ ou ✗): a solicitação some da lista. */
    fun ack(q: FriendReq) = scope.launch {
        backend.cloudRpc("friend_request_mark", buildJsonObject { put("req", q.id); put("what", "seen") }.toString())
        requests = requests.filter { it.id != q.id }
    }
    fun remove(u: FriendUser) = scope.launch {
        backend.cloudRpc("friend_remove", buildJsonObject { put("friend", u.id) }.toString())
        friends = friends.filter { it.id != u.id }; activity = activity.filter { it.friendId != u.id }
        if (view?.id == u.id) view = null
        refresh()
    }
    fun open(u: FriendUser) {
        view = u; viewFavs = null; viewAct = activity.filter { it.friendId == u.id }
        scope.launch {
            viewFavs = list<FriendFav>("friend_favs", buildJsonObject { put("friend", u.id) }.toString()).orEmpty()
            list<FriendAct>("friend_activity", buildJsonObject { put("friend", u.id) }.toString())?.let { viewAct = it }
        }
    }
}

/** Fotos de perfil dos amigos: baixadas da nuvem e guardadas no aparelho (confere de novo no máximo a cada 10 minutos, com ETag). */
object AvatarCache {
    @Volatile var backend: Backend? = null
    private val checked = java.util.concurrent.ConcurrentHashMap<String, Long>()
    suspend fun file(ctx: android.content.Context, uid: String): java.io.File? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val dir = java.io.File(ctx.filesDir, "friend_avatars").apply { mkdirs() }
        val f = java.io.File(dir, "$uid.jpg"); val e = java.io.File(dir, "$uid.etag")
        val have = f.takeIf { it.exists() }
        val now = System.currentTimeMillis()
        if (now - (checked[uid] ?: 0L) < 10 * 60_000L) return@withContext have
        checked[uid] = now
        val b = backend ?: return@withContext have
        val r = try { b.cloudFetchAvatar(uid, if (have != null && e.exists()) e.readText() else null) } catch (ex: Exception) { null } ?: return@withContext have
        when (r.code) {
            200 -> { r.bytes?.let { f.writeBytes(it) }; r.etag?.let { e.writeText(it) }; f.takeIf { it.exists() } }
            304 -> have
            404 -> { f.delete(); e.delete(); null }
            else -> have
        }
    }
}

// ======================================================================== peças de tela

/** Ícone do amigo: emoji sobre a cor que ele escolheu, ou a inicial do apelido. */
@Composable fun FriendAvatar(emoji: String, color: Long, nick: String, size: Dp = 40.dp, uid: String? = null) {
    val bg = if (color != 0L) Color(color) else MaterialTheme.colorScheme.primary
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val photo by produceState<java.io.File?>(null, uid) { value = if (uid == null) null else AvatarCache.file(ctx, uid) }   // foto na nuvem, se o amigo tem
    Box(Modifier.size(size).clip(CircleShape).background(bg), contentAlignment = Alignment.Center) {
        if (photo != null) coil3.compose.AsyncImage(photo, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        else if (emoji.isNotBlank()) Text(emoji, fontSize = (size.value * 0.5f).sp)
        else Text(nick.take(1).uppercase(), color = Color.White, fontWeight = FontWeight.Bold, fontSize = (size.value * 0.45f).sp)
    }
}

/** Relógio amarelo (aguardando resposta), desenhado: círculo e dois ponteiros. */
@Composable fun ClockIcon(size: Dp = 22.dp, tint: Color = Color(0xFFFFC107)) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width; val sw = w * 0.1f
        val st = Stroke(width = sw, cap = StrokeCap.Round)
        drawCircle(tint, radius = w / 2 - sw, center = Offset(w / 2, w / 2), style = st)
        drawLine(tint, Offset(w / 2, w / 2), Offset(w / 2, w * 0.25f), strokeWidth = sw, cap = StrokeCap.Round)
        drawLine(tint, Offset(w / 2, w / 2), Offset(w * 0.68f, w * 0.58f), strokeWidth = sw, cap = StrokeCap.Round)
    }
}

private val GREEN = Color(0xFF2E7D32)
private val RED = Color(0xFFC62828)

@Composable private fun FriendRow(emoji: String, color: Long, nick: String, uid: String?, trailing: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        FriendAvatar(emoji, color, nick, uid = uid)
        Text(nick, Modifier.weight(1f), maxLines = 1, style = MaterialTheme.typography.bodyLarge)
        trailing()
    }
}

/** Ajustes → Amizades: buscar, solicitações recebidas e enviadas, e a lista de amigos. */
@Composable fun FriendsSection(st: AppState, lib: Library) {
    val fr = st.fr
    var q by remember { mutableStateOf("") }
    var nickDlg by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { fr.refresh(); if (st.session && st.nick == null) st.nick = st.backend.cloudLoadNick() }
    if (!st.session) { Text("Para usar amizades, entre na sua conta (Ajustes → Conta e nuvem).", Modifier.padding(16.dp)); return }
    if (nickDlg) NickDialog(st) { nickDlg = false }
    val hasNick = st.nick != null
    val incoming = fr.requests.filter { it.direction == "in" && it.status == "pending" }
    val outgoing = fr.requests.filter { it.direction == "out" }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item { Text("Amizades", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold) }
        if (!hasNick) item {
            // sem apelido a conta não aparece na busca dos amigos e os pedidos enviados não chegam até eles
            Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Escolha seu apelido primeiro", fontWeight = FontWeight.Bold)
                Text("Sem apelido, seus amigos não te encontram na busca e o seu pedido de amizade não aparece para eles.", style = MaterialTheme.typography.bodyMedium)
                Button({ nickDlg = true }) { Text("✎ Escolher apelido") }
            } }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(q, { q = it }, Modifier.weight(1f), label = { Text("Buscar por apelido ou e-mail") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
                Button({ fr.search(q) }, enabled = hasNick && q.trim().length >= 2 && !fr.busy) { Text("Buscar") }
            }
        }
        if (fr.busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (fr.msg.isNotBlank()) item { Text(fr.msg, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge) }
        if (fr.searched) {
            item { Text("Resultado da busca", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold) }
            if (fr.results.isEmpty()) item { Text("Ninguém encontrado. No e-mail, digite o endereço completo.", style = MaterialTheme.typography.labelMedium) }
            items(fr.results, key = { "res|" + it.id }) { u ->
                FriendRow(u.emoji, u.color, u.nick, u.id) {
                    val inReq = incoming.firstOrNull { it.otherId == u.id }
                    when {
                        fr.friends.any { it.id == u.id } -> Text("Amigos ✓", color = GREEN)
                        outgoing.any { it.otherId == u.id && it.status == "pending" } -> ClockIcon()
                        inReq != null -> Button({ fr.respond(inReq, true) }, colors = ButtonDefaults.buttonColors(containerColor = GREEN, contentColor = Color.White)) { Text("Aceitar") }
                        else -> Button({ fr.send(u) }, enabled = !fr.busy) { Text("Adicionar") }
                    }
                }
            }
        }
        item { HorizontalDivider(Modifier.padding(top = 8.dp)); Text("Solicitações recebidas", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold) }
        if (incoming.isEmpty()) item { Text("Nenhuma solicitação recebida.", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        items(incoming, key = { "in|" + it.id }) { r ->
            FriendRow(r.emoji, r.color, r.nick, r.otherId) {
                Button({ fr.respond(r, true) }, enabled = !fr.busy, colors = ButtonDefaults.buttonColors(containerColor = GREEN, contentColor = Color.White), contentPadding = PaddingValues(horizontal = 12.dp)) { Text("Aceitar") }
                Spacer(Modifier.width(6.dp))
                Button({ fr.respond(r, false) }, enabled = !fr.busy, colors = ButtonDefaults.buttonColors(containerColor = RED, contentColor = Color.White), contentPadding = PaddingValues(horizontal = 12.dp)) { Text("Recusar") }
            }
        }
        item { HorizontalDivider(Modifier.padding(top = 8.dp)); Text("Solicitações enviadas", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold) }
        if (outgoing.isEmpty()) item { Text("Nenhuma solicitação enviada.", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        items(outgoing, key = { "out|" + it.id }) { r ->
            // respondida: mostra ✓ verde ou ✗ vermelho por alguns segundos e a solicitação some da lista
            if (r.status != "pending") LaunchedEffect(r.id, r.status) { delay(4000); fr.ack(r) }
            FriendRow(r.emoji, r.color, r.nick, r.otherId) {
                when (r.status) {
                    "accepted" -> Text("✓", color = GREEN, fontWeight = FontWeight.Bold, fontSize = 22.sp)
                    "declined" -> Text("✕", color = RED, fontWeight = FontWeight.Bold, fontSize = 22.sp)
                    else -> ClockIcon()
                }
            }
        }
        item { HorizontalDivider(Modifier.padding(top = 8.dp)); Text("Amizades", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold) }
        if (fr.friends.isEmpty()) item { Text("Você ainda não tem amizades. Busque um apelido ou e-mail acima.", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        items(fr.friends, key = { "fr|" + it.id }) { u ->
            FriendRow(u.emoji, u.color, u.nick, u.id) { OutlinedButton({ fr.open(u) }) { Text("Ver perfil") } }
        }
    }
}

/** Perfil de um amigo: favoritos (com botão de adicionar à biblioteca), o que está assistindo e lendo. */
@Composable fun FriendProfileScreen(st: AppState, lib: Library) {
    val fr = st.fr
    val u = fr.view ?: return
    PlatformBackHandler(true) { fr.view = null }
    var confirmRemove by remember { mutableStateOf(false) }
    val favs = fr.viewFavs?.filter { lib.settings.showAdult || !it.adult }
    val act = fr.viewAct.filter { lib.settings.showAdult || !it.adult }
    @Composable fun poster(title: String, pageUrl: String, thumb: String?, kind: String, adult: Boolean, sourceBase: String, author: String?, sub: String?) {
        val it = friendItem(title, pageUrl, thumb, kind, adult, sourceBase, author)
        val mine = lib.items.firstOrNull { x -> x.pageUrl == pageUrl }
        PosterCard(thumb, title, sub, 120.dp, action = {
            if (mine != null) Text("✓ Na biblioteca", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            else AddBar("＋ Biblioteca") { st.picker = PickerReq(emptyList(), it.kind) { cats -> st.addFriendItem(it, cats) } }
        }) { st.viewing = mine ?: it }
    }
    Surface(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item { TextButton({ fr.view = null }) { Text("← Voltar") } }
            item {
                Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    FriendAvatar(u.emoji, u.color, u.nick, 72.dp, uid = u.id)
                    Column { Text(u.nick, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        Text("${favs?.size ?: 0} favorito(s) · ${act.size} em andamento", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionTitle("⭐ Favoritos", "O que ${u.nick} marcou como favorito")
                    when {
                        favs == null -> Text("Carregando…", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.labelMedium)
                        favs.isEmpty() -> Text("Nenhum favorito ainda.", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.labelMedium)
                        else -> LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(favs, key = { it.pageUrl }) { f -> poster(f.title, f.pageUrl, f.thumb, f.kind, f.adult, f.sourceBase, f.author, null) } }
                    }
                }
            }
            for ((title, sub, kind) in listOf(Triple("🎬 Assistindo", "Animes que ${u.nick} está assistindo", "VIDEO"), Triple("📖 Lendo", "Mangás que ${u.nick} está lendo", "COMIC"))) {
                val rows = act.filter { it.kind == kind }
                if (rows.isNotEmpty()) item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SectionTitle(title, sub)
                        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(rows, key = { it.pageUrl }) { a -> poster(a.title, a.pageUrl, a.thumb, a.kind, a.adult, a.sourceBase, null, a.label.ifBlank { null }) } }
                    }
                }
            }
            item { TextButton({ confirmRemove = true }, Modifier.padding(horizontal = 8.dp)) { Text("Desfazer amizade", color = RED) } }
        }
    }
    if (confirmRemove) AlertDialog({ confirmRemove = false }, title = { Text("Desfazer amizade?") },
        text = { Text("Você e ${u.nick} deixam de ser amigos e de ver o que o outro está assistindo e lendo.") },
        confirmButton = { TextButton({ confirmRemove = false; fr.remove(u) }) { Text("Desfazer", color = RED) } },
        dismissButton = { TextButton({ confirmRemove = false }) { Text("Cancelar") } })
}

/** Central → aba "Amizades": para cada amigo, uma linha com os animes que está assistindo e outra com os mangás que está lendo. */
fun LazyListScope.friendsFeed(st: AppState, lib: Library) {
    val fr = st.fr
    if (!st.session) { item { Text("Entre na sua conta para ver o que seus amigos estão assistindo e lendo.", Modifier.padding(16.dp)) }; return }
    if (fr.friends.isEmpty()) { item { Text("Você ainda não tem amizades. Vá em Ajustes → Amizades para buscar e adicionar.", Modifier.padding(16.dp)) }; return }
    val act = fr.activity.filter { lib.settings.showAdult || !it.adult }
    if (act.isEmpty()) item { Text("Seus amigos ainda não têm nada em andamento.", Modifier.padding(16.dp)) }
    for (f in fr.friends) {
        val mine = act.filter { it.friendId == f.id }
        for ((kind, sub) in listOf("VIDEO" to "Animes que está assistindo", "COMIC" to "Mangás que está lendo")) {
            val rows = mine.filter { it.kind == kind }
            if (rows.isEmpty()) continue
            item(key = "ff|" + f.id + "|" + kind) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionTitle(f.nick, sub)
                    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(rows, key = { it.pageUrl }) { a ->
                            val it = friendItem(a.title, a.pageUrl, a.thumb, a.kind, a.adult, a.sourceBase, null)
                            val mineItem = lib.items.firstOrNull { x -> x.pageUrl == a.pageUrl }
                            PosterCard(a.thumb, a.title, a.label.ifBlank { null }, 130.dp, action = {
                                if (mineItem != null) Text("✓ Na biblioteca", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                else AddBar("＋ Biblioteca") { st.picker = PickerReq(emptyList(), it.kind) { cats -> st.addFriendItem(it, cats) } }
                            }) { st.viewing = mineItem ?: it }
                        }
                    }
                }
            }
        }
    }
}

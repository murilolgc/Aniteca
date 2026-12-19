package app.midiahub

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private fun fmt1(d: Double) = String.format(Locale.US, "%.1f", d)
private fun fmt2(d: Double) = String.format(Locale.US, "%.2f", d)

private fun openLink(ctx: android.content.Context, url: String) {
    try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { }
}

/** Ajustes → Perfil → "Notas e listas": conectar o MyAnimeList e o IMDb (OMDb). */
@Composable fun ConnectionsScreen(st: AppState, lib: Library, onClose: () -> Unit) {
    var showList by remember { mutableStateOf(false) }
    PlatformBackHandler(true) { if (showList) showList = false else onClose() }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        if (showList) MalListScreen(st, lib) { showList = false } else ConnectionsBody(lib, onClose) { showList = true }
    }
}

@Composable private fun ConnectionsBody(lib: Library, onClose: () -> Unit, openList: () -> Unit) {
    val ctx = LocalContext.current
    var cid by remember { mutableStateOf(Mal.clientId()) }
    var omdb by remember { mutableStateOf(Omdb.key()) }
    val logged = Ratings.malUser != null
    val rev = Ratings.rev
    val (malN, imdbN) = remember(rev) { Ratings.linkedCount() }
    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { TextButton(onClose) { Text("← Voltar") } }
        item { Text("Notas e listas", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold) }
        if (Ratings.message.isNotBlank()) item { Text(Ratings.message, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium) }

        item {
            Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("MyAnimeList", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(if (logged) "Conectado como ${Ratings.malUser}. As suas notas são enviadas direto para o MyAnimeList." else
                    "Sem login você já vê a nota da comunidade. Entrando, você vê a sua lista e dá notas que vão para o MyAnimeList.", style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(cid, { cid = it }, Modifier.fillMaxWidth(), label = { Text("Client ID (API oficial do MyAnimeList)") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ Ratings.setMalClientId(cid); Ratings.message = "Client ID salvo." }) { Text("Salvar") }
                    if (!logged) Button({
                        Ratings.setMalClientId(cid)
                        val url = Mal.authUrl()
                        if (url == null) Ratings.message = "Cole o Client ID primeiro (veja como obter abaixo)." else openLink(ctx, url)
                    }) { Text("Entrar") }
                    else {
                        Button(openList) { Text("📋 Minha lista") }
                        TextButton({ Mal.logout(); Ratings.message = "MyAnimeList desconectado." }) { Text("Sair") }
                    }
                }
                Text("Entrar na sua conta é opcional: sem isso as notas da comunidade já funcionam (vêm do Jikan, espelho do MyAnimeList). Para entrar:\n" +
                    "1. Toque em \"Abrir o site do MyAnimeList\" e entre na sua conta.\n" +
                    "2. Toque em Create ID.\n" +
                    "3. Em App Type escolha other. Em App Redirect URL cole aniteca://mal (botão \"Copiar aniteca://mal\"). Os outros campos aceitam qualquer texto.\n" +
                    "4. Copie o Client ID que aparecer e cole no campo acima.\n" +
                    "5. Toque em Salvar e depois em Entrar.",
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ openLink(ctx, "https://myanimelist.net/apiconfig") }) { Text("Abrir o site do MyAnimeList") }
                    OutlinedButton({
                        try {
                            val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                            cm.setPrimaryClip(android.content.ClipData.newPlainText("aniteca", Mal.REDIRECT))
                            Ratings.message = "Copiado: ${Mal.REDIRECT}"
                        } catch (e: Exception) { Ratings.message = "Não consegui copiar. Escreva: ${Mal.REDIRECT}" }
                    }) { Text("Copiar aniteca://mal") }
                }
            } }
        }

        item {
            Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("IMDb", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("Notas do IMDb (da série e de cada episódio), Metascore e Rotten Tomatoes (crítica). O IMDb não permite login nem envio de notas por aplicativos, " +
                    "então a sua nota fica guardada só no Aniteca.", style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(omdb, { omdb = it }, Modifier.fillMaxWidth(), label = { Text("Chave do OMDb (grátis)") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ Ratings.setOmdbKey(omdb); Ratings.message = if (omdb.isBlank()) "Chave do OMDb removida." else "Chave do OMDb salva." }) { Text("Salvar") }
                    TextButton({ openLink(ctx, "https://www.omdbapi.com/apikey.aspx") }) { Text("Pegar chave grátis") }
                }
                Text(if (Ratings.hasOmdb) "Chave configurada." else "Sem a chave, as notas do IMDb não aparecem.", style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            } }
        }

        item {
            Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Biblioteca", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("Reconhecidas: $malN no MyAnimeList · $imdbN no IMDb" + (if (Ratings.pending > 0) " · ${Ratings.pending} na fila" else ""), style = MaterialTheme.typography.bodyMedium)
                Text("O app compara o nome (e as variações dele) com o MyAnimeList e o IMDb. Obras que não forem reconhecidas ficam sem nota.",
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val animes = lib.items.count { it.kind == Kind.VIDEO }
                Text("Animes na biblioteca: $animes · procurados agora: ${Ratings.tried} · sem correspondência: ${Ratings.missed}", style = MaterialTheme.typography.labelMedium)
                if (animes == 0 && lib.items.isNotEmpty()) Text("Nenhum item da biblioteca está como Anime (só Anime recebe nota). Se os seus animes aparecem como Mangá, mude o tipo da fonte em Ajustes → Fontes.",
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
                if (Ratings.lastError.isNotBlank()) Text("Último erro: ${Ratings.lastError}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
                if (Ratings.lastMiss.isNotBlank()) Text("Última sem correspondência: ${Ratings.lastMiss}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (Mal.officialError.isNotBlank()) Text("A API oficial do MyAnimeList recusou (${Mal.officialError}). Confira o Client ID; enquanto isso o app usa o Jikan.",
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text("Procurar notas automaticamente", Modifier.weight(1f))
                    Switch(Ratings.autoOn, { Ratings.setAuto(it) })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ Ratings.requestAll(lib.items, true); Ratings.message = "Procurando as notas da biblioteca em segundo plano." }) { Text("Vincular a biblioteca agora") }
                    OutlinedButton({ Ratings.testConnection() }) { Text("Testar conexão") }
                }
                if (Ratings.testResult.isNotBlank()) Text(Ratings.testResult, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            } }
        }
    }
}

private fun statusPt(s: String) = when (s) {
    "watching" -> "Assistindo"; "completed" -> "Completo"; "on_hold" -> "Em pausa"; "dropped" -> "Largado"; "plan_to_watch" -> "Pretendo ver"; else -> s
}

/** A lista do usuário no MyAnimeList (com a nota e o andamento). Tocar abre a obra, se ela estiver na biblioteca. */
@Composable private fun MalListScreen(st: AppState, lib: Library, onBack: () -> Unit) {
    var filter by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val entries by produceState<List<MalEntry>?>(null) {
        value = try { withContext(Dispatchers.IO) { Mal.myList() } } catch (e: Exception) { error = e.message; emptyList() }
    }
    val shown = entries?.filter { filter.isEmpty() || it.status == filter }.orEmpty()
    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item { TextButton(onBack) { Text("← Voltar") } }
        item { Text("Minha lista do MyAnimeList", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold) }
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(listOf("" to "Todos", "watching" to "Assistindo", "completed" to "Completo", "plan_to_watch" to "Pretendo ver", "on_hold" to "Em pausa", "dropped" to "Largado")) { (k, label) ->
                    FilterChip(filter == k, { filter = k }, { Text(label) })
                }
            }
        }
        if (entries == null) item { Text("Carregando a sua lista…") }
        error?.let { e -> item { Text("Não consegui carregar: $e", color = MaterialTheme.colorScheme.error) } }
        if (entries != null && shown.isEmpty() && error == null) item { Text("Nada por aqui.") }
        items(shown, key = { it.id }) { e ->
            val inLib = Ratings.itemByMal(lib.items, e.id)
            ListItem(
                leadingContent = { Thumb(e.pic, null, Modifier.size(width = 48.dp, height = 68.dp).clip(RoundedCornerShape(6.dp))) },
                headlineContent = { Text(e.title, maxLines = 2) },
                supportingContent = { Text(statusPt(e.status) + " · nota " + (if (e.score > 0) e.score.toString() else "—") + " · " + e.watched + "/" + (if (e.total > 0) e.total.toString() else "?") + " eps" + (if (inLib != null) " · na biblioteca" else "")) },
                modifier = Modifier.clickable(enabled = inLib != null) { inLib?.let { st.showRatings = false; st.showProfile = false; st.viewing = it } })
        }
    }
}

/** Cartão "Notas" na tela da obra: nota da comunidade (MyAnimeList), IMDb, crítica, a sua nota e as notas dos episódios. */
@OptIn(ExperimentalLayoutApi::class)
@Composable fun RatingsCard(st: AppState, book: Item) {
    if (book.kind != Kind.VIDEO) return
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var msg by remember(book.pageUrl) { mutableStateOf("") }
    var showEps by remember(book.pageUrl) { mutableStateOf(false) }
    LaunchedEffect(book.pageUrl) { Ratings.request(book, urgent = true); Ratings.refreshMine(book) }
    val r = Ratings.ref(book)
    val loading = Ratings.busy.contains(book.pageUrl)
    if (r == null || (r.malId == 0L && r.imdbId.isEmpty())) {
        // não reconhecida: fica sem essa informação (só mostra que está procurando)
        if (loading) Text("Procurando notas no MyAnimeList e no IMDb…", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text("Notas", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            TextButton({ Ratings.relink(book) }, enabled = !loading) { Text(if (loading) "Atualizando…" else "↻ Atualizar") }
        }
        if (r.malId != 0L) {
            Text("MyAnimeList" + (if (r.malTitle.isNotBlank()) " · " + r.malTitle else ""), fontWeight = FontWeight.Medium, maxLines = 1)
            Text(if (r.malMean > 0) "⭐ " + fmt2(r.malMean) + "  ·  " + "%,d".format(Locale("pt", "BR"), r.malUsers) + " notas da comunidade" else "Ainda sem nota da comunidade",
                style = MaterialTheme.typography.bodyMedium)
            if (Ratings.malUser != null) {
                Text(if (r.myMal > 0) "Sua nota: ${r.myMal}" else "Dê a sua nota (vai direto para o MyAnimeList):", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    for (n in 1..10) FilterChip(r.myMal == n, { scope.launch { msg = Ratings.setMalScore(book, n) } }, { Text("$n") })
                }
            } else TextButton({ st.showRatings = true }) { Text("Entrar no MyAnimeList para dar nota") }
            TextButton({ openLink(ctx, "https://myanimelist.net/anime/${r.malId}") }) { Text("Abrir no MyAnimeList") }
        }
        if (r.imdbId.isNotEmpty()) {
            Text("IMDb", fontWeight = FontWeight.Medium)
            Text(if (r.imdbRating > 0) "⭐ " + fmt1(r.imdbRating) + (if (r.imdbVotes.isNotBlank()) "  ·  ${r.imdbVotes} votos" else "") else "Ainda sem nota",
                style = MaterialTheme.typography.bodyMedium)
            if (r.metascore > 0 || r.tomato > 0)
                Text("Crítica: " + listOfNotNull(r.metascore.takeIf { it > 0 }?.let { "Metascore $it" }, r.tomato.takeIf { it > 0 }?.let { "Rotten Tomatoes $it%" }).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium)
            Text(if (r.myScore > 0) "Sua nota (guardada no Aniteca): ${r.myScore}" else "Sua nota (fica só no Aniteca; o IMDb não recebe notas de apps):", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                for (n in 1..10) FilterChip(r.myScore == n, { Ratings.setLocalScore(book, n) }, { Text("$n") })
            }
            TextButton({ openLink(ctx, "https://www.imdb.com/title/${r.imdbId}/") }) { Text("Abrir no IMDb") }
            if (r.imdbSeasons > 0) {
                OutlinedButton({ showEps = !showEps }) { Text(if (showEps) "Esconder notas dos episódios" else "Notas dos episódios (IMDb)") }
                if (showEps) EpisodeRatings(r)
            }
        }
        if (msg.isNotBlank()) Text(msg, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
    } }
}

@Composable private fun EpisodeRatings(r: Ref) {
    var season by remember(r.imdbId) { mutableStateOf(1) }
    val eps by produceState<List<EpRating>?>(null, r.imdbId, season) {
        value = null
        value = withContext(Dispatchers.IO) { try { Omdb.season(r.imdbId, season) } catch (e: Exception) { emptyList() } }
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items((1..r.imdbSeasons).toList()) { s -> FilterChip(season == s, { season = s }, { Text("Temporada $s") }) }
        }
        val list = eps
        if (list == null) Text("Carregando…", style = MaterialTheme.typography.labelMedium)
        else if (list.isEmpty()) Text("Sem notas de episódios para esta temporada.", style = MaterialTheme.typography.labelMedium)
        else list.forEach { e ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("E${e.ep}", Modifier.padding(end = 8.dp), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
                Text(e.title, Modifier.weight(1f), maxLines = 1, style = MaterialTheme.typography.bodyMedium)
                Text(if (e.rating > 0) "⭐ " + fmt1(e.rating) else "—", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

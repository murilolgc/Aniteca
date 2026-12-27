package app.midiahub
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.platform.LocalContext
import androidx.fragment.app.FragmentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@Composable fun App(backend: Backend) {
    val scope = rememberCoroutineScope()
    val st = remember { AppState(backend, scope) }
    val lib by backend.lib.collectAsState()
    var tab by remember { mutableStateOf(0) }
    LaunchedEffect(st.goTab) { st.goTab?.let { tab = it; st.goTab = null } }
    var ageAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    // mini IA: grupos por nome e capa. Roda em segundo plano e só de novo quando nome/capa/lista mudam (baixar algo não refaz a conta)
    val simItems = lib.items.filter { it.epOf.isEmpty() }
    val simKey = remember(simItems) { simItems.fold(7) { h, i -> 31 * h + i.pageUrl.hashCode() + 17 * i.title.hashCode() + i.thumbHash.hashCode() } }
    val clusters by produceState(emptyMap<String, String>(), simKey, lib.settings.groupSimilar) {
        value = if (lib.settings.groupSimilar) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { Similar.cluster(simItems) } else emptyMap()
    }
    LaunchedEffect(st.toast) { if (st.toast != null) { delay(3500); st.toast = null } }
    LaunchedEffect(Unit) { st.startup() }
    val appCtx = LocalContext.current
    LaunchedEffect(st.session) {
        if (st.session) {
            FriendsAlarm.schedule(appCtx)
            st.fr.pushAvatar(lib.settings.avatarEmoji, lib.settings.avatarColor)
            while (true) { st.fr.refresh(appCtx); delay(30_000) }   // aberto: confere a cada 30 s (fechado, um alarme confere a cada ~15 min)
        } else FriendsAlarm.cancel(appCtx)
    }
    LaunchedEffect(lib.settings.guardStrict) { NsfwGuard.strict = lib.settings.guardStrict }
    LaunchedEffect(lib.settings.pageEnhance) { Enhance.level = lib.settings.pageEnhance }
    LaunchedEffect(lib.settings.showAdult) { val v = st.viewing; if (v != null && !lib.settings.showAdult && lib.isAdult(v)) st.viewing = null }
    AppTheme(lib.settings.theme) {
        Surface(Modifier.fillMaxSize()) {
            if (AppLock.locked) LockScreen()
            else if (!st.session && !st.guest) LoginGate(st)
            else Box(Modifier.fillMaxSize()) {
                // a tela principal fica sempre montada: ao fechar um item você volta exatamente onde estava
                Scaffold(bottomBar = {
                    NavigationBar {
                        listOf("🏠" to "Central", "📚" to "Biblioteca", "🔎" to "Buscar", "⚙" to "Ajustes").forEachIndexed { i, (e, t) ->
                            NavigationBarItem(selected = tab == i, onClick = { tab = i }, icon = { Text(e) }, label = { Text(t, maxLines = 1) }) }
                    }
                }) { pad ->
                    Box(Modifier.padding(pad).fillMaxSize()) {
                        if (tab != 0) Watermark()   // logo esmaecida ao fundo: Biblioteca, Busca e Ajustes
                        Column(Modifier.then(if (tab == 0) Modifier else Modifier.padding(12.dp)).fillMaxSize()) {
                            when (tab) { 0 -> CentralScreen(st, lib) { tab = 2 }; 1 -> LibraryScreen(st, lib, clusters); 2 -> SearchTab(st, lib); else -> SettingsTab(st, lib) { act -> ageAction = act } }
                        }
                    }
                }
                if (st.showProfile) ProfileScreen(st, lib) { st.showProfile = false }
                if (st.showRatings) ConnectionsScreen(st, lib) { st.showRatings = false }
                if (st.fr.view != null) FriendProfileScreen(st, lib)
                st.loginSource?.let { ls -> SiteLoginScreen(st, ls) { st.loginSource = null } }
                st.groupKey?.let { gk -> GroupScreen(st, lib, gk, clusters) }
                st.viewing?.let { v -> key(v.pageUrl) { MediaScreen(st, v, null, "") { st.viewing = null } } }
            }
            if (!AppLock.locked) ResetLinks.pending?.let { ResetPasswordDialog(st, it) }
            st.alert?.let { AlertDialog({ st.alert = null }, confirmButton = { TextButton({ st.alert = null }) { Text("OK") } },
                title = { Text("Aviso") }, text = { Text(it) }) }
            ageAction?.let { act -> AlertDialog({ ageAction = null }, title = { Text("Confirmar idade") }, text = { Text("Você confirma que tem 18 anos ou mais?") },
                confirmButton = { TextButton({ act(); ageAction = null }) { Text("Sim, tenho 18+") } },
                dismissButton = { TextButton({ ageAction = null }) { Text("Cancelar") } }) }
            if (st.updPrompt) st.update?.let { u -> AlertDialog({ st.updPrompt = false }, title = { Text("Nova versão ${u.version}") },
                text = { UpdateBody(st, u) }, confirmButton = { UpdateAction(st) },
                dismissButton = { TextButton({ st.updPrompt = false }) { Text("Depois") } }) }
            st.picker?.let { cb -> CategoryPicker(st, lib, cb) }
            st.qualityReq?.let { r -> QualityDialog(st, r) }
            st.editing?.let { it2 -> key(it2.pageUrl) { EditItemDialog(st, it2) { st.editing = null } } }
            st.humanCheck?.let { url ->
                androidx.compose.ui.window.Dialog({ st.humanCheck = null }, androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
                    Surface(Modifier.fillMaxSize()) { Column {
                        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Toque em \"não sou robô\" e, quando o conteúdo aparecer, em Pronto.", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            TextButton({ Net.clearRendered(); st.humanCheck = null; st.toast = "Agora busque ou abra de novo." }) { Text("✓ Pronto") }
                        }
                        WebPage(url, st.backend.cookieHeader(url), Modifier.fillMaxWidth().weight(1f))
                    } }
                }
            }
            st.toast?.let { t -> Box(Modifier.fillMaxSize().padding(bottom = 96.dp), contentAlignment = Alignment.BottomCenter) {
                Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.inverseSurface, tonalElevation = 6.dp) {
                    Text(t, Modifier.padding(horizontal = 16.dp, vertical = 10.dp), color = MaterialTheme.colorScheme.inverseOnSurface, style = MaterialTheme.typography.bodyMedium) } } }
            st.dupPrompt?.let { d ->
                val exact = d.existing.pageUrl == d.h.pageUrl
                AlertDialog({ st.dupPrompt = null }, title = { Text("Já existe na biblioteca") },
                    text = { Text(if (exact) "Esse mesmo link já está na biblioteca como «${d.existing.title}» (origem: ${d.origin})."
                        else "Você já tem «${d.existing.title}» (origem: ${d.origin}). Parece ser o mesmo conteúdo que «${d.h.title}» (origem: ${d.s.name}) — ${d.why}.\n\nQuer adicionar mesmo assim?") },
                    confirmButton = { if (exact) TextButton({ st.dupPrompt = null }) { Text("OK") }
                        else TextButton({ st.saveHit(d.s, d.h, d.cats, true); st.dupPrompt = null }) { Text("Adicionar mesmo assim") } },
                    dismissButton = { if (!exact) TextButton({ st.dupPrompt = null }) { Text("Não adicionar") } })
            }
            if (st.logoutStage == 1) AlertDialog({ st.logoutStage = 0 }, title = { Text("Sair da conta?") },
                text = { Text("As fontes, a biblioteca e os downloads somem deste aparelho. Tudo fica salvo na nuvem e volta quando você entrar de novo.\n\nSó fica guardada, protegida pelo cofre do celular, a chave que deixa você trocar a senha com a digital (\"Esqueci a senha\").") },
                confirmButton = { TextButton({ st.logoutStage = 0; st.confirmLogout(false) }) { Text("Sair") } },
                dismissButton = { TextButton({ st.logoutStage = 0 }) { Text("Cancelar") } })
            if (st.logoutStage == 2) AlertDialog({ st.logoutStage = 0 }, title = { Text("Não consegui salvar na nuvem") },
                text = { Text("As últimas alterações ainda não foram enviadas. Sair agora faz você perdê-las. Conecte-se à internet e tente de novo, ou saia mesmo assim.") },
                confirmButton = { TextButton({ st.logoutStage = 0; st.confirmLogout(true) }) { Text("Sair mesmo assim") } },
                dismissButton = { TextButton({ st.logoutStage = 0 }) { Text("Cancelar") } })
        }
    }
}

/** Página de entrada: aparece ao abrir o app sem conta. Criar conta pede a senha duas vezes; "Esqueci a senha" troca a senha com a digital (ou código por e-mail). */
@Composable fun LoginGate(st: AppState) {
    var mail by remember { mutableStateOf("") }; var pass by remember { mutableStateOf("") }; var confirm by remember { mutableStateOf("") }
    var signup by remember { mutableStateOf(false) }
    var forgot by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Image(painterResource(R.drawable.aniteca_logo), "Aniteca", Modifier.size(170.dp))
        Text("Aniteca", style = MaterialTheme.typography.headlineLarge)
        Text(if (signup) "Crie sua conta para guardar suas fontes e sua biblioteca na nuvem e tê-las em qualquer aparelho."
            else "Entre na sua conta para guardar suas fontes e sua biblioteca na nuvem e tê-las em qualquer aparelho.", Modifier.padding(vertical = 12.dp))
        OutlinedTextField(mail, { mail = it }, Modifier.fillMaxWidth(), label = { Text("E-mail") }, singleLine = true)
        PasswordField(pass, { pass = it }, if (signup) "Senha (mín. 6)" else "Senha")
        if (signup) PasswordField(confirm, { confirm = it }, "Confirmar a senha", isError = confirm.isNotEmpty() && pass != confirm)
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!signup) {
                Button({ st.authenticate(mail, pass, false) { msg = it ?: "" } }, enabled = !st.busy) { Text("Entrar") }
                OutlinedButton({ signup = true; msg = "" }, enabled = !st.busy) { Text("Criar conta") }
            } else {
                Button({
                    val prob = passwordProblem(pass, confirm)
                    if (prob != null) msg = prob else st.authenticate(mail, pass, true) { msg = it ?: "" }
                }, enabled = !st.busy) { Text("Criar conta") }
                OutlinedButton({ signup = false; confirm = ""; msg = "" }, enabled = !st.busy) { Text("Já tenho conta") }
            }
        }
        if (!signup) TextButton({ forgot = true }) { Text("Esqueci a senha") }
        if (st.busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
        if (msg.isNotBlank()) Text(msg, Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.error)
        TextButton({ st.continueAsGuest() }) { Text("Continuar sem conta (só neste aparelho)") }
    }
    if (forgot) ForgotPasswordDialog(st, mail) { forgot = false }
}

/** Tela de bloqueio por biometria. */
@Composable fun LockScreen() {
    val act = LocalContext.current as? FragmentActivity
    var msg by remember { mutableStateOf("") }
    fun ask() { if (act != null) AppLock.prompt(act, "Desbloquear Aniteca", { AppLock.locked = false }, { msg = it }) }
    LaunchedEffect(Unit) { ask() }
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Image(painterResource(R.drawable.aniteca_logo), "Aniteca", Modifier.size(130.dp))
        Text("Aniteca bloqueado 🔒", Modifier.padding(8.dp))
        if (msg.isNotBlank()) Text(msg, style = MaterialTheme.typography.labelSmall)
        Button({ ask() }) { Text("Desbloquear") }
    }
}

@Composable fun Chip(sel: Boolean, label: String, onClick: () -> Unit) = FilterChip(sel, onClick, { Text(label) })

@OptIn(ExperimentalLayoutApi::class)
@Composable fun SourcesTab(st: AppState, lib: Library) {
    var url by remember { mutableStateOf("") }; var name by remember { mutableStateOf("") }
    var edit by remember { mutableStateOf<Source?>(null) }
    var removeAsk by remember { mutableStateOf<Source?>(null) }
    var newKinds by remember { mutableStateOf(setOf<Kind>()) }   // vazio = o app descobre sozinho olhando os primeiros resultados; um site pode ter anime E mangá
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth(), label = { Text("Link do site (ou URL de busca com {q})") }, singleLine = true)
            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Nome (opcional)") }, singleLine = true)
            Text("Tipo do site (pode marcar os dois):", style = MaterialTheme.typography.labelMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Chip(newKinds.isEmpty(), "Automático") { newKinds = emptySet() }
                activeKinds().forEach { k -> Chip(k in newKinds, kindLabel(k)) { newKinds = if (k in newKinds) newKinds - k else newKinds + k } }
            }
            Button({ if (url.isNotBlank()) { st.addSource(name, url, newKinds.firstOrNull(), false, "", extra = newKinds.drop(1)); url = ""; name = ""; newKinds = emptySet() } }, enabled = !st.busy) {
                Text(if (st.busy) "Analisando…" else "Adicionar fonte") }
        } }
        items(lib.sources.filter { lib.settings.showAdult || !it.adult }, key = { it.baseUrl }) { s ->
            Column {
                ListItem(colors = liClear(), headlineContent = { Text((if (s.favorite) "★ " else "") + s.name) },
                    supportingContent = { Text("Tipo: ${s.kindList.joinToString(" + ") { kindLabel(it) }}\n${s.status} ${s.note}\n${s.baseUrl}\n📂 ${s.cats.size} categoria(s) do site") })
                FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    activeKinds().forEach { k -> Chip(k in s.kindList, kindLabel(k)) { st.toggleSourceKind(s, k) } }
                    AssistChip({ st.detectKind(s) }, { Text("🔍 Detectar") })
                }
                FlowRow { TextButton({ st.toggleSourceFavorite(s) }) { Text(if (s.favorite) "★ Favorita" else "☆ Favoritar") }
                    TextButton({ st.verifyAsync(s) }) { Text("↻ Verificar") }
                    TextButton({ st.loginSource = s }) { Text("🌐 Entrar") }
                    TextButton({ edit = s }) { Text("✎ Editar") }
                    TextButton({ st.refreshCats(s) }) { Text("📂 Categorias") }
                    TextButton({ st.refreshSearch(s) }) { Text("🔄 Refazer busca") }
                    ItemMenu(listOf(
                        (if (s.adult) "Tirar da área restrita" else "Mover para área restrita") to { st.toggleSourceAdult(s) },
                        (if (s.browserSearch) "Pesquisa: voltar ao modo rápido" else "Pesquisa: sempre pela barra do site") to { st.setSourceBrowser(s) }))
                    TextButton({ removeAsk = s }) { Text("✖ Remover") } }
            }
        }
    }
    edit?.let { s -> EditSourceDialog(st, s) { edit = null } }
    removeAsk?.let { s ->
        val (n, d) = st.sourceFootprint(s)
        AlertDialog({ removeAsk = null }, title = { Text("Remover «${s.name}»?") },
            text = { Text(if (n == 0) "A fonte será removida." else "Os $n item(ns) da biblioteca que vieram dessa fonte também serão removidos" + (if (d > 0) ", e os $d que estão baixados serão apagados do celular." else ".")) },
            confirmButton = { TextButton({ st.removeSource(s); removeAsk = null }) { Text("Remover") } },
            dismissButton = { TextButton({ removeAsk = null }) { Text("Cancelar") } })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable fun EditSourceDialog(st: AppState, s: Source, onClose: () -> Unit) {
    var name by remember { mutableStateOf(s.name) }; var url by remember { mutableStateOf(s.baseUrl) }
    var adult by remember { mutableStateOf(s.adult) }
    AlertDialog(onClose, title = { Text("Editar fonte") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(name, { name = it }, label = { Text("Nome") }, singleLine = true)
            OutlinedTextField(url, { url = it }, label = { Text("Link do site") }, singleLine = true)
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(adult, { adult = it }); Text("Área restrita (conteúdo +18)") }
        } },
        confirmButton = { TextButton({ st.editSource(s, name, url, s.kind, adult); onClose() }) { Text("Salvar") } },
        dismissButton = { TextButton(onClose) { Text("Cancelar") } })
}

@Composable fun LoginDialog(st: AppState, s: Source, onClose: () -> Unit) {
    var user by remember { mutableStateOf("") }; var pass by remember { mutableStateOf("") }; var cookie by remember { mutableStateOf("") }
    val logged = st.backend.hasCookie(s.baseUrl)
    AlertDialog(onClose, title = { Text("Login — ${s.name}") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (logged) Text("Já existe uma conta conectada nesse site.")
            OutlinedTextField(user, { user = it }, label = { Text("Usuário ou e-mail") }, singleLine = true)
            PasswordField(pass, { pass = it }, "Senha")
            OutlinedTextField(cookie, { cookie = it }, label = { Text("Ou cole o cookie (opcional)") }, singleLine = true)
            if (st.backend.hasCreds(s.baseUrl)) TextButton({ st.relogin(s); onClose() }) { Text("Entrar de novo com a conta salva") }
            if (logged) TextButton({ st.logout(s); onClose() }) { Text("Sair da conta") }
        } },
        confirmButton = { TextButton({ st.login(s, user, pass, cookie); onClose() }) { Text("Entrar") } },
        dismissButton = { TextButton(onClose) { Text("Cancelar") } })
}

/** Barra de seleção para baixar vários de uma vez (usada na tela da série e na lista de episódios de uma página). */
@OptIn(ExperimentalLayoutApi::class)
@Composable fun BulkBar(selMode: Boolean, count: Int, onSelect: () -> Unit, onAll: () -> Unit, onClear: () -> Unit, onDownload: () -> Unit, onDownloadAll: () -> Unit, onCancel: () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (!selMode) {
            AssistChip(onSelect, { Text("☑ Selecionar para baixar") })
            AssistChip(onDownloadAll, { Text("⬇ Baixar todos") })
        } else {
            AssistChip(onAll, { Text("Marcar todos") })
            AssistChip(onClear, { Text("Limpar") })
            Button(onDownload, enabled = count > 0) { Text("⬇ Baixar ($count)") }
            TextButton(onCancel) { Text("Cancelar") }
        }
    }
}

/** Tela da série: episódios/capítulos em ordem, com estado de cada um e download de vários de uma vez. */
@Composable fun GroupScreen(st: AppState, lib: Library, key: String, cl: Map<String, String>) {
    var desc by remember { mutableStateOf(false) }
    var selMode by remember { mutableStateOf(false) }
    var chosen by remember { mutableStateOf(setOf<String>()) }
    PlatformBackHandler(true) { if (selMode) { selMode = false; chosen = emptySet() } else st.groupKey = null }
    val sorted = lib.items.filter { lib.visible(it) && groupKeyOf(lib, it, cl) == key }.sortedBy { Similar.split(it.title).second ?: 0.0 }   // sem número = a zero/1 da sequência
    val shown = if (desc) sorted.reversed() else sorted
    LaunchedEffect(sorted.isEmpty()) { if (sorted.isEmpty()) st.groupKey = null }
    val base = sorted.firstOrNull()?.let { Similar.split(it.title).first } ?: ""
    Surface(Modifier.fillMaxSize()) { Column(Modifier.padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton({ st.groupKey = null }) { Text("← Voltar") }
            Text(base, Modifier.weight(1f), maxLines = 1, style = MaterialTheme.typography.titleMedium)
            AssistChip({ desc = !desc }, { Text(if (desc) "↓ Novos primeiro" else "↑ Antigos primeiro") })
        }
        BulkBar(selMode, chosen.size, { selMode = true }, { chosen = shown.map { it.pageUrl }.toSet() }, { chosen = emptySet() },
            { st.askDownload(sorted.filter { it.pageUrl in chosen }); selMode = false; chosen = emptySet() },
            { st.askDownload(sorted) }, { selMode = false; chosen = emptySet() })
        LazyColumn(Modifier.weight(1f)) { items(shown, key = { it.pageUrl }) { i ->
            val status = libStatus(lib, i)
            ListItem(colors = liClear(), modifier = Modifier.clickable { if (selMode) { chosen = if (i.pageUrl in chosen) chosen - i.pageUrl else chosen + i.pageUrl } else { st.viewing = i } },
                leadingContent = { if (selMode) Checkbox(i.pageUrl in chosen, { chosen = if (it) chosen + i.pageUrl else chosen - i.pageUrl })
                    else Box { ItemCover(st, i, null, Modifier.size(width = 84.dp, height = 56.dp).clip(RoundedCornerShape(8.dp)), badge = false); if (i.hasNew()) NewRibbon(Modifier.align(Alignment.TopStart)) } },
                headlineContent = { Text((if (status?.done == true) "✓ " else "") + i.title, maxLines = 2) },
                supportingContent = { Column { Text(if (i.localPath != null) "Baixado" else "Só online"); StatusLine(status) } },
                trailingContent = { Row(verticalAlignment = Alignment.CenterVertically) {
                    DownloadButton(st, i)
                    ItemMenu(listOf(doneEntry(st, i, status), "✎ Editar" to { st.editing = i }, "✖ Remover da biblioteca" to { st.removeItem(i) })) } })
        } }
    } }
}

/**
 * Botão de download: colorido com a seta em preto (para baixar); só a borda, que vai enchendo como uma barra, enquanto baixa;
 * preto com um celular colorido quando já está no aparelho (toque para apagar o download).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable fun DownloadButton(st: AppState, i: Item, modifier: Modifier = Modifier) {
    val downloaded = i.localPath != null
    val active = i.pageUrl in st.downloading
    val interrupted = !downloaded && !active && i.dlStatus == "INT"     // caiu no meio: continua "baixando", só que azul; toque retoma
    val target = if (active) (st.dlProgress[i.pageUrl] ?: 0f) else i.dlPct
    val p by animateFloatAsState(target.coerceIn(0f, 1f), label = "dl")
    var ask by remember { mutableStateOf(false) }
    val accent = if (interrupted) Color(0xFF2196F3) else MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(10.dp)
    val base = modifier.padding(4.dp).size(40.dp).clip(shape)
    val look = when {
        downloaded -> base.background(Color.Black)
        active || interrupted -> base.drawBehind { drawRect(accent, size = Size(size.width * p, size.height)) }.border(2.dp, accent, shape)
        else -> base.background(accent)
    }
    Box(look.combinedClickable(
        onClick = { when {
            downloaded -> ask = true
            active -> st.cancelDownload(i)          // tocou enquanto baixa: cancela e apaga o que já veio
            interrupted -> st.resumeDownload(i)     // botão azul: retoma
            else -> st.askDownload(listOf(i)) } },
        onLongClick = { if (interrupted) st.cancelDownload(i) }), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(24.dp)) {
            when {
                downloaded -> drawPhoneIcon()
                active || interrupted -> {
                    drawDownloadIcon(accent)
                    val edge = (40.dp.toPx() * p - 8.dp.toPx()).coerceIn(0f, size.width)   // a parte já cheia fica com a seta preta
                    clipRect(left = 0f, top = 0f, right = edge, bottom = size.height) { drawDownloadIcon(Color.Black) }
                }
                else -> drawDownloadIcon(Color.Black)
            }
        }
    }
    if (ask) AlertDialog({ ask = false }, title = { Text("Apagar o download?") },
        text = { Text("O arquivo sai do celular, mas o link continua na biblioteca.") },
        confirmButton = { TextButton({ ask = false; st.deleteDownload(i) }) { Text("Apagar") } },
        dismissButton = { TextButton({ ask = false }) { Text("Cancelar") } })
}

private fun DrawScope.drawDownloadIcon(color: Color) {
    val w = size.width; val h = size.height; val sw = w * 0.12f
    drawLine(color, Offset(w / 2, h * 0.08f), Offset(w / 2, h * 0.62f), sw, StrokeCap.Round)
    drawLine(color, Offset(w * 0.26f, h * 0.42f), Offset(w / 2, h * 0.66f), sw, StrokeCap.Round)
    drawLine(color, Offset(w * 0.74f, h * 0.42f), Offset(w / 2, h * 0.66f), sw, StrokeCap.Round)
    drawLine(color, Offset(w * 0.16f, h * 0.92f), Offset(w * 0.84f, h * 0.92f), sw, StrokeCap.Round)
}

private fun DrawScope.drawPhoneIcon() {
    val w = size.width; val h = size.height
    val brush = Brush.linearGradient(listOf(Color(0xFFB69CFF), Color(0xFF5EEAD4), Color(0xFF86EFAC)), start = Offset(0f, 0f), end = Offset(w, h))
    drawRoundRect(brush, topLeft = Offset(w * 0.22f, h * 0.04f), size = Size(w * 0.56f, h * 0.92f), cornerRadius = CornerRadius(w * 0.12f), style = Stroke(w * 0.10f))
    drawLine(brush, Offset(w * 0.42f, h * 0.17f), Offset(w * 0.58f, h * 0.17f), w * 0.07f, StrokeCap.Round)
    drawCircle(brush, w * 0.05f, Offset(w / 2, h * 0.82f))
}

@Composable fun ItemMenu(entries: List<Pair<String, () -> Unit>>) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton({ open = true }) { Text("⋮") }
        DropdownMenu(open, { open = false }) { entries.forEach { (label, act) -> DropdownMenuItem({ Text(label) }, { open = false; act() }) } }
    }
}

@Composable fun MenuRow(icon: String, title: String, sub: String, onClick: () -> Unit) =
    ListItem(colors = liClear(), leadingContent = { Text(icon) }, headlineContent = { Text(title) }, supportingContent = { Text(sub) },
        modifier = Modifier.clickable(onClick = onClick))

@Composable fun BackRow(onBack: () -> Unit) = TextButton(onBack) { Text("← Voltar") }

@Composable fun SettingsTab(st: AppState, lib: Library, onAskAge: (() -> Unit) -> Unit) {
    var sec by remember { mutableStateOf<String?>(null) }
    PlatformBackHandler(sec != null) { sec = null }
    when (sec) {
        null -> LazyColumn(Modifier.fillMaxSize()) {
            item { Box(Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
                Image(painterResource(R.drawable.aniteca_logo), "Aniteca", Modifier.size(112.dp)) } }
            item { HorizontalDivider() }
            if (st.isAdmin) item { SettingRow("💡", "Ideias recebidas", "dos usuários") { sec = "ideas" } }
            else item { SettingRow("💡", "Pedidos", "enviar ideia ao admin") { sec = "requests" } }
            item { SettingRow("👤", "Perfil", if (st.session) (st.backend.email() ?: "") else "Sem conta") { st.showProfile = true } }
            item { SettingRow("⭐", "Notas e listas", "MyAnimeList · IMDb") { st.showRatings = true } }
            item { SettingRow("🖼", "Ícone de perfil", "foto, emoji e cor") { sec = "avatar" } }
            item { val n = st.fr.requests.count { it.direction == "in" && it.status == "pending" }
                SettingRow("👥", "Amizades", "buscar, pedidos e amigos" + (if (n > 0) " · $n pedido(s) novo(s)" else "")) { sec = "friends" } }
            item { HorizontalDivider() }
            item { SettingRow("🏷", "Categorias", "organizar por anime e mangá") { sec = "categories" } }
            item { SettingRow("⬇", "Downloads", DownloadCenter.queueView.let { q -> if (q.isEmpty()) "nenhum na fila" else "${q.size} na fila · ${q.count { it.state == DlState.DOWNLOADING }} baixando" }) { sec = "downloads" } }
            item { SettingRow("🔗", "Fontes", "${lib.sources.count { lib.settings.showAdult || !it.adult }} cadastrada(s)") { sec = "sources" } }
            item { SettingRow("📥", "Importar do Aniyomi", "backup .tachibk: animes e mangás") { sec = "aniyomi" } }
            item { HorizontalDivider() }
            item { SettingRow("🎨", "Aparência", if (lib.settings.theme == "ORIGINAL") "Aniteca" else "Aniteca Neo") { sec = "theme" } }
            item { SettingRow("☁", "Conta e nuvem", if (st.session) "Conectado: ${st.backend.email() ?: ""}" else "Sem conta") { sec = "account" } }
            item { SettingRow("🔒", "Privacidade", "Ocultação e detecção") { sec = "adult" } }
            item { AdBlockRow(st, lib) }
            item { SettingRow("🛡", "Segurança", if (st.bio) "Biometria ativada" else "Biometria desativada") { sec = "security" } }
            item { HorizontalDivider() }
            item { SettingRow("🕘", "Versões", "Versão ${Config.APP_VERSION}" + (st.update?.let { " · ⬆ ${it.version} disponível" } ?: "")) { sec = "versions" } }
        }
        "categories" -> Column(Modifier.fillMaxSize()) { BackRow { sec = null }; Box(Modifier.weight(1f)) { CategoryOrganizer(st, lib) } }
        "downloads" -> Column(Modifier.fillMaxSize()) { BackRow { sec = null }; Box(Modifier.weight(1f)) { DownloadsSection(st) } }
        "theme" -> Column { BackRow { sec = null }; AppearanceSection(st, lib) }
        "aniyomi" -> Column(Modifier.fillMaxSize()) { BackRow { sec = null }; Box(Modifier.weight(1f)) { AniyomiSection(st, lib) } }
        "sources" -> Column { BackRow { sec = null }; SourcesTab(st, lib) }
        "account" -> Column { BackRow { sec = null }; AccountSection(st) }
        "adult" -> Column { BackRow { sec = null }; AdultSection(st, lib, onAskAge) }
        "security" -> Column { BackRow { sec = null }; SecuritySection(st) }
        "avatar" -> Column { BackRow { sec = null }; AvatarSection(st, lib) }
        "friends" -> Column(Modifier.fillMaxSize()) { BackRow { sec = null }; Box(Modifier.weight(1f)) { FriendsSection(st, lib) } }
        "requests" -> Column { BackRow { sec = null }; RequestsSection(st) }
        "ideas" -> Column { BackRow { sec = null }; IdeasInboxSection(st) }
        else -> Column { BackRow { sec = null }; VersionsSection(st) }
    }
}

/** Linha dos Ajustes no estilo da tela "Mais" do Aniyomi: ícone, título e uma linha de explicação. */
@Composable fun SettingRow(icon: String, title: String, sub: String, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(icon, Modifier.width(40.dp), style = MaterialTheme.typography.titleLarge)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
        }
    }

@Composable fun MoreMenu(label: String, onClick: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton({ open = true }) { Text("⋮") }
        DropdownMenu(open, { open = false }) { DropdownMenuItem({ Text(label) }, { open = false; onClick() }) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable fun AdultSection(st: AppState, lib: Library, onAskAge: (() -> Unit) -> Unit) {
    val mode = lib.settings.adultOnStart
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { Text("Mostrar conteúdo adulto (+18)", Modifier.weight(1f))
            Switch(lib.settings.showAdult, { if (it) onAskAge { st.setShowAdult(true) } else st.setShowAdult(false) }) }
        Text("Ao abrir o app")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Chip(mode == "HIDE", "Ocultar") { st.setAdultOnStart("HIDE") }
            Chip(mode == "SHOW", "Mostrar") { onAskAge { st.setAdultOnStart("SHOW") } }
            Chip(mode == "KEEP", "Manter como estava") { st.setAdultOnStart("KEEP") }
        }
        Text("Ocultar: o app sempre abre com o conteúdo adulto escondido e volta a escondê-lo quando você sai dele. Mostrar: abre já visível (pede confirmação de idade). Manter: fica como você deixou.")
        Row(verticalAlignment = Alignment.CenterVertically) { Text("Detectar links NSFW automaticamente", Modifier.weight(1f))
            Switch(lib.settings.autoDetect, { st.setAutoDetect(it) }) }
        Text("IA de conteúdo +18: lê título, tags, endereço e as cores da miniatura de cada resultado. Rigor:")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Chip(!lib.settings.guardStrict, "Normal") { st.setGuardStrict(false) }
            Chip(lib.settings.guardStrict, "Rigoroso (esconde mais, erra mais)") { st.setGuardStrict(true) }
        }
        Text("A detecção pode errar: em cada fonte ou item, o menu ⋮ permite mover para a área restrita ou tirar de lá. Com o conteúdo escondido, ele some de todas as abas.")
    }
}

@Composable fun AccountSection(st: AppState) {
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (st.session) {
            item { Text("Conectado como ${st.backend.email() ?: ""}") }
            item { Text(st.syncMsg.ifBlank { "Tudo que você faz (fontes, biblioteca, progresso) é enviado para a nuvem sozinho." }, style = MaterialTheme.typography.labelMedium) }
            item { Button({ st.sync() }, enabled = !st.busy) { Text("Sincronizar agora") } }
            item { OutlinedButton({ st.testCloud() }) { Text("Testar a nuvem") } }
            item { val clip = androidx.compose.ui.platform.LocalClipboardManager.current; var copied by remember { mutableStateOf(false) }
                OutlinedButton({ clip.setText(androidx.compose.ui.text.AnnotatedString(CLOUD_SQL)); copied = true }) { Text(if (copied) "SQL copiado ✓ (cole no Supabase)" else "Copiar SQL da nuvem") } }
            if (st.testMsg.isNotBlank()) item { Text(st.testMsg, style = MaterialTheme.typography.labelSmall) }
            item { TextButton({ st.logoutStage = 1 }) { Text("Sair da conta") } }
            item { Text("Ao sair, fontes, biblioteca e downloads somem deste aparelho. Entrando de novo, tudo volta.", style = MaterialTheme.typography.labelSmall) }
        } else {
            item { Text("Sem conta: tudo fica só neste aparelho.") }
            item { Button({ st.showGate() }) { Text("Entrar ou criar conta") } }
            item { var forgot by remember { mutableStateOf(false) }
                TextButton({ forgot = true }) { Text("Esqueci a senha") }
                if (forgot) ForgotPasswordDialog(st, "") { forgot = false } }
        }
    }
}

@Composable fun SecuritySection(st: AppState) {
    val act = LocalContext.current as? FragmentActivity
    var msg by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Pedir biometria ao abrir o app", Modifier.weight(1f))
            Switch(st.bio, { want ->
                if (!want) {   // para DESLIGAR também precisa da biometria (se o celular não tiver mais nenhuma cadastrada, deixa desligar para não travar você fora)
                    if (act != null && AppLock.available(act)) AppLock.prompt(act, "Confirme para desativar", { st.changeBio(false); msg = "" }, { msg = it })
                    else { st.changeBio(false); msg = "" }
                }
                else if (act == null) msg = "Não consegui abrir a verificação."
                else if (!AppLock.available(act)) msg = "Cadastre uma biometria ou um bloqueio de tela no celular primeiro."
                else AppLock.prompt(act, "Confirme para ativar", { st.changeBio(true); msg = "" }, { msg = it })
            })
        }
        Text("Usa a biometria ou o bloqueio de tela do celular. O app também pede de novo se você ficar mais de 30 segundos fora dele.", style = MaterialTheme.typography.labelMedium)
        Text(if (st.session) "Seu login: ${st.backend.email() ?: ""}" else "Sem conta conectada.")
        if (msg.isNotBlank()) Text(msg, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium)
        if (st.session) {
            HorizontalDivider()
            Text("Alterar a senha da conta", style = MaterialTheme.typography.titleMedium)
            var p1 by remember { mutableStateOf("") }; var p2 by remember { mutableStateOf("") }; var pm by remember { mutableStateOf("") }
            PasswordField(p1, { p1 = it }, "Nova senha (mín. 6)")
            PasswordField(p2, { p2 = it }, "Confirmar a nova senha", isError = p2.isNotEmpty() && p1 != p2)
            Button({
                val prob = passwordProblem(p1, p2)
                if (prob != null) pm = prob
                else if (act == null || !AppLock.available(act)) pm = "Para trocar a senha é preciso confirmar com biometria (ou bloqueio de tela): cadastre uma no celular."
                else AppLock.prompt(act, "Confirme para alterar a senha", {
                    st.changePassword(p1) { e -> pm = e ?: "Senha alterada ✓"; if (e == null) { p1 = ""; p2 = "" } }
                }, { pm = it })
            }, enabled = !st.busy) { Text("Alterar senha (pede biometria)") }
            if (pm.isNotBlank()) Text(pm, style = MaterialTheme.typography.labelMedium)
        }
    }
}

/** Usuário comum: escreve um pedido/ideia e envia ao admin. */
@Composable fun RequestsSection(st: AppState) {
    var text by remember { mutableStateOf("") }; var msg by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Pedidos e ideias", style = MaterialTheme.typography.titleMedium)
        if (!st.session) { Text("Entre na sua conta (Ajustes → Conta) para enviar pedidos ao admin."); return@Column }
        Text("Escreva o que você quer ver no app. O admin recebe com o seu apelido (${st.nick ?: "defina um no Perfil"}).", style = MaterialTheme.typography.labelMedium)
        OutlinedTextField(text, { if (it.length <= 1000) text = it }, Modifier.fillMaxWidth().heightIn(min = 140.dp), label = { Text("Seu pedido") })
        Button({ st.sendIdea(text) { e -> msg = e ?: "Enviado ao admin ✓"; if (e == null) text = "" } }, enabled = text.isNotBlank() && !st.busy) { Text("Enviar para o Admin") }
        if (msg.isNotBlank()) Text(msg, style = MaterialTheme.typography.labelMedium)
    }
}

/** Só o admin: ideias recebidas, cada uma com o nome (apelido) de quem pediu. */
@Composable fun IdeasInboxSection(st: AppState) {
    LaunchedEffect(Unit) { st.loadIdeas() }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Ideias recebidas (${st.ideas.size})", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton({ st.loadIdeas() }) { Text("↻ Atualizar") } } }
        if (st.ideasMsg.isNotBlank()) item { Text(st.ideasMsg, style = MaterialTheme.typography.labelMedium) }
        items(st.ideas, key = { it.id }) { d ->
            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(d.nick.ifBlank { "(sem apelido)" } + (if (!d.email.isNullOrBlank()) "  ·  " + d.email else ""), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
                    Text(d.text)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(d.created_at.take(16).replace('T', ' '), Modifier.weight(1f), style = MaterialTheme.typography.labelSmall)
                        TextButton({ st.deleteIdea(d.id) }) { Text("Apagar") }
                    }
                }
            }
        }
    }
}

/** Texto da versão nova: o que mudou (vem da Release do GitHub), andamento do download e avisos. */
@Composable fun UpdateBody(st: AppState, u: UpdateInfo) {
    Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Você tem a ${Config.APP_VERSION}." + (if (u.sizeBytes > 0) " Tamanho: ${u.sizeBytes / 1_000_000} MB." else ""), style = MaterialTheme.typography.bodyMedium)
        if (u.notes.isNotBlank()) Text(u.notes.trim().take(1500), style = MaterialTheme.typography.bodySmall)
        st.updProgress?.let { pr -> LinearProgressIndicator(progress = { pr }, Modifier.fillMaxWidth()) }
        st.updMsg?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    }
}

/** Botão certo para cada etapa: baixar → instalar. */
@Composable fun UpdateAction(st: AppState) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val p = st.updProgress; val f = st.updFile
    when {
        p != null -> Text("Baixando… ${(p * 100).toInt()}%", color = MaterialTheme.colorScheme.primary)
        f != null -> Button({ st.updMsg = Installer.install(ctx, f) }) { Text("Instalar agora") }
        else -> Button({ st.downloadUpdate() }) { Text("Baixar e atualizar") }
    }
}

/** Topo de Ajustes → Versões: versão nova (se houver) e botão de procurar. */
@Composable fun UpdateSection(st: AppState) {
    val u = st.update
    Card(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (u != null) {
                Text("⬆ Versão ${u.version} disponível", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                UpdateBody(st, u); UpdateAction(st)
            } else {
                Text("Versão instalada: ${Config.APP_VERSION}", style = MaterialTheme.typography.titleSmall)
                st.updMsg?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
            OutlinedButton({ st.checkUpdate(true) }, enabled = !st.updChecking && st.updProgress == null) { Text(if (st.updChecking) "Procurando…" else "Buscar atualização") }
        }
    }
}

@Composable fun VersionsSection(st: AppState) {
    var open by remember { mutableStateOf<String?>(null) }
    LazyColumn {
        item { UpdateSection(st) }
        items(CHANGELOG, key = { it.name }) { v ->
            Column {
                ListItem(colors = liClear(), modifier = Modifier.clickable { open = if (open == v.name) null else v.name },
                    headlineContent = { Text("Versão ${v.name}" + (if (v.name == Config.APP_VERSION) " (atual)" else "")) },
                    trailingContent = { Text(if (open == v.name) "▴" else "▾") })
                if (open == v.name) Column(Modifier.padding(start = 16.dp, end = 12.dp, bottom = 8.dp)) {
                    ChangeBlock("➕ Adicionado", v.added); ChangeBlock("✎ Modificado", v.changed); ChangeBlock("➖ Removido", v.removed)
                }
            }
        }
    }
}

@Composable fun ChangeBlock(title: String, lines: List<String>) {
    if (lines.isEmpty()) return
    Text(title, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelLarge)
    lines.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
}

/**
 * Tela de um item: vídeo (com duração, retomada e tela cheia), quadrinho/imagem (leitor) ou, se a página for de uma série
 * (sem mídia, só uma lista), os episódios/capítulos detectados. Se o app não achar a mídia, abre a página no modo
 * assistido: fecha pop-ups de tela cheia, clica no player e procura o vídeo para tocar aqui.
 */
@Composable fun MediaScreen(st: AppState, itemIn: Item, parent: Item?, label: String, onBack: () -> Unit) {
    val item = remember(itemIn) { if (itemIn.kind == Kind.COMIC && hostKind(itemIn.pageUrl) == Kind.VIDEO) itemIn.copy(kind = Kind.VIDEO) else itemIn }
    val backend = st.backend
    val lib by backend.lib.collectAsState()
    var cands by remember { mutableStateOf<List<String>>(emptyList()) }
    var idx by remember { mutableStateOf(0) }
    var pages by remember { mutableStateOf<List<Any>>(emptyList()) }
    var eps by remember { mutableStateOf<List<Episode>>(emptyList()) }
    var err by remember { mutableStateOf<String?>(null) }
    var useWeb by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf<Progress?>(null) }
    var loading by remember { mutableStateOf(true) }
    var dur by remember { mutableStateOf(0L) }
    var desc by remember { mutableStateOf(false) }
    var child by remember { mutableStateOf<Item?>(null) }
    var childLabel by remember { mutableStateOf("") }
    var full by remember { mutableStateOf(false) }
    var playRef by remember { mutableStateOf<String?>(null) }
    var playCookie by remember { mutableStateOf<String?>(null) }
    var lastPos by remember { mutableStateOf(-1L) }
    val isEpisode = parent != null || parseTitle(item.title).second != null   // um episódio não é uma página de série
    var det by remember { mutableStateOf<PageDetails?>(null) }
    val newFrom = remember(item.pageUrl) { backend.lib.value.items.firstOrNull { it.pageUrl == item.pageUrl }?.takeIf { it.hasNew() }?.baseCount ?: -1 }   // a partir de qual episódio é "Novo" (antes de abrir apagar a fitinha)
    PlatformBackHandler(true) { onBack() }   // voltar (do celular ou do player) sai do vídeo e volta para a página de onde veio
    SetLandscape(full)
    LaunchedEffect(cands) { if (cands.isNotEmpty()) full = true }   // achou o vídeo: já abre em tela cheia
    DisposableEffect(item.pageUrl) { Net.referer = item.pageUrl; onDispose { Net.referer = null } }
    LaunchedEffect(item.pageUrl) { st.markSeen(item.pageUrl) }   // abriu: some a fitinha "Novo"
    // descrição e tags do site (alimentam a página da série e as recomendações por tags)
    LaunchedEffect(item.pageUrl) {
        if (parent == null && !isEpisode && !isDirectImage(item.pageUrl)) {
            val d = try { backend.details(item.pageUrl) } catch (e: Exception) { null }
            if (d != null) { det = d; st.noteSeen(item, d) }
        }
    }
    // site comum com conteúdo +18 no meio: marca como NSFW e, com o +18 oculto, esconde
    LaunchedEffect(item.pageUrl) {
        if (item.localPath == null && !item.adult && !isDirectImage(item.pageUrl)) {
            val adult = try { backend.itemLooksAdult(item.pageUrl) || (item.thumb?.let { backend.guardImage(it, item.pageUrl) } ?: false) } catch (e: Exception) { false }
            if (adult) {
                st.flagAdult(item.pageUrl)
                if (!backend.lib.value.settings.showAdult) { st.alert = "Conteúdo oculto pelo filtro de privacidade."; onBack() }
            }
        }
    }
    val scope = rememberCoroutineScope()
    val webGrab = remember { arrayOfNulls<suspend () -> WebSearch.Result?>(1) }
    LaunchedEffect(item.pageUrl) {
        saved = backend.lib.value.progress.firstOrNull { it.pageUrl == item.pageUrl }
        try {
            val local = item.localPath
            val url = item.pageUrl
            if (url.startsWith("aniyomi://")) {
                err = "A fonte «${item.sourceUrl.removePrefix("aniyomi:")}» ainda não foi cadastrada aqui. Vá em Ajustes → Fontes, adicione o site dela e toque em \"Importar de novo\" em Ajustes → Importar do Aniyomi."
            } else if (local != null && backend.localExists(local)) {
                if (item.kind == Kind.VIDEO) cands = listOf(local) else pages = backend.localPages(local)
            } else if (isDirectImage(url)) pages = listOf(url)
            else {
                val h = backend.check(url)
                if (h is Health.Dead) err = "Link obsoleto: ${h.why}"
                else {
                    // coleção (tag, categoria, série, artista...): abre o que está dentro dela, na busca, em vez de tentar ler como obra
                    if (!isEpisode && parent == null && item.kind != Kind.VIDEO && collectionUrl.containsMatchIn(url)) {
                        val col = try { backend.browse(url) } catch (e: Exception) { null }
                        if (col != null && col.hits.size >= 2) { st.openCollection(item, col); onBack(); return@LaunchedEffect }
                    }
                    suspend fun tryVideo(): Boolean {
                        cands = backend.resolveVideos(url)
                        if (cands.isNotEmpty()) { Net.streamRef[cands.first()]?.let { playRef = it }; return true }   // o servidor do vídeo confere o Referer da página/player onde ele apareceu
                        if (isEpisode) return false
                        var e = backend.episodes(url)
                        if (e.isEmpty()) backend.renderedHtml(url)?.let { html -> e = Net.episodesFromHtml(html, url) }
                        if (e.isNotEmpty()) { eps = e; return true }
                        return false
                    }
                    suspend fun tryComic(): Boolean {
                        // obra cujos capítulos se chamam "Issue 1", "Issue 2"...: são capítulos, não as páginas do mangá
                        if (!isEpisode) { val iss = backend.issueChapters(url); if (iss.size >= 3) { eps = iss; return true } }
                        var pg = backend.resolvePages(url)
                        // poucas páginas: pode ser uma obra com vários capítulos (inclusive atrás de "Ver mais"/"Ver tudo"): junta tudo e mostra como lista de capítulos
                        if (pg.size < 6 && !isEpisode) { val e = backend.chapters(url); if (e.size >= 3) { eps = e; return true } }
                        if (pg.size >= 3 && pg.size < 60) { val full = backend.fullPages(url); if (full.size > pg.size) pg = full }   // "Carregar mais" dentro do capítulo
                        if (pg.size < 3) { val col = backend.collectPaged(url); if (col.size >= 3) pg = col }
                        if (pg.size < 3) backend.renderedHtml(url)?.let { html ->
                            val p2 = Net.pagesFromHtml(html, url)
                            if (p2.size >= 3) pg = p2 else if (!isEpisode) { val e2 = Net.episodesFromHtml(html, url); if (e2.size >= 3) eps = e2 }
                        }
                        if (eps.isEmpty() && !isEpisode && pg.isNotEmpty() && pg.size < 3) {
                            // só 1–2 imagens numa obra: costuma ser a CAPA (o app mostrava a capa como se fosse a página, baixa demais para ler).
                            // Se a página tem capítulos, mostra a lista deles para entrar no mangá de verdade.
                            val coverLike = pg.all { Net.sameImage(it, item.thumb) }
                            val ch = backend.chapters(url)
                            if (ch.size >= 2 || (ch.isNotEmpty() && coverLike)) { eps = ch; return true }
                        }
                        if (eps.isNotEmpty()) return true
                        pages = pg
                        return pg.size >= 3 || (pg.isNotEmpty() && item.kind == Kind.COMIC)
                    }
                    // tenta primeiro o tipo do item; sites mistos podem ter outro tipo
                    val order = when (item.kind) { Kind.VIDEO -> if (hostKind(url) == Kind.VIDEO) listOf(0) else listOf(0, 1);   // site de anime: nunca cai no leitor de quadrinho (pôsteres viravam "páginas")
        Kind.COMIC -> listOf(1, 0)
        Kind.IMAGE -> listOf(2, 1, 0) }   // Imagem: a partir de 1 imagem já vale (primeiro o leitor de imagens)
                    var ok = false
                    for (o in order) {
                        ok = when (o) { 0 -> tryVideo(); 1 -> tryComic(); else -> { pages = backend.resolveImages(url); pages.isNotEmpty() } }
                        if (ok) break
                    }
                    if (!ok && !isEpisode && parent == null && item.kind != Kind.VIDEO) {   // não achou páginas: talvez seja uma lista de outras obras
                        val col = try { backend.browse(url) } catch (e: Exception) { null }
                        if (col != null && col.hits.count { it.thumb != null } >= 4 && col.hits.map { it.title }.distinct().size >= 4) { st.openCollection(item, col); onBack(); return@LaunchedEffect }
                    }
                    if (!ok) {   // nada achado: página no modo assistido (fecha pop-up, clica no player, procura o vídeo)
                        backend.reportMissing(if (item.kind == Kind.VIDEO) "nao_achou_video" else "nao_achou_conteudo", item.sourceUrl, url, item.title)
                        cands = emptyList(); pages = emptyList(); eps = emptyList()
                        if (item.kind != Kind.VIDEO) err = "Não achei o conteúdo. Abrindo a página no modo compatível."
                        useWeb = true
                    }
                }
            }
        } catch (e: Exception) { err = "Erro: ${e.message}" }
        loading = false
    }
    val c = child
    if (c != null) MediaScreen(st, c, item, childLabel) { child = null }
    else Surface(Modifier.fillMaxSize()) { Column {
        val libNow = lib.items.firstOrNull { it.pageUrl == item.pageUrl }
        val descShow = det?.desc?.takeIf { it.isNotBlank() } ?: libNow?.desc ?: item.desc
        val tagsShow = det?.tags?.takeIf { it.isNotEmpty() } ?: libNow?.tags ?: item.tags
        val seriesMode = !useWeb && eps.isNotEmpty() && cands.isEmpty() && pages.isEmpty()
        val comicMode = !useWeb && pages.size >= 2 && cands.isEmpty() && parent == null && item.kind == Kind.COMIC
        val detailMode = (seriesMode || comicMode) && !full
        val openEp: (Episode) -> Unit = { e ->
            childLabel = epName(e)
            child = lib.items.firstOrNull { it.pageUrl == e.url } ?: Item(e.url, item.sourceUrl, item.title + " · " + epName(e), item.thumb, item.kind, item.adult, epOf = item.pageUrl)
        }
        val reading = pages.isNotEmpty() && cands.isEmpty() && !useWeb && !detailMode   // lendo páginas: o topo (Fechar/Página) sai da frente; o botão voltar do celular volta
        if (!full) {
            if (!detailMode && !reading) Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton({ onBack() }) { Text(if (parent == null) "✕ Fechar" else "← Voltar") }
                Column(Modifier.weight(1f)) {
                    Text(item.title, maxLines = 1)
                    val shownDur = if (dur > 0) dur else saved?.durationMs ?: 0L
                    if (cands.isNotEmpty() && shownDur > 0) Text("⏱ Duração ${fmtTime(shownDur)}", style = MaterialTheme.typography.labelSmall)
                }
                if (item.localPath == null) TextButton({
                    if (!useWeb) useWeb = true
                    else if (cands.isNotEmpty() || pages.isNotEmpty() || eps.isNotEmpty()) useWeb = false
                    else scope.launch {   // nada tinha sido achado: tenta de novo na página que você deixou aberta
                        loading = true; err = null
                        val open = webGrab[0]?.invoke()
                        val at = open?.url ?: item.pageUrl
                        try {
                            if (item.kind == Kind.VIDEO) {
                                var v = if (open == null) emptyList() else withContext(Dispatchers.IO) { Net.resolveVideosFromHtml(open.html, at, backend.cookieHeader(at)) }
                                if (v.isEmpty()) v = backend.resolveVideos(at)
                                if (v.isNotEmpty()) { Net.streamRef[v.first()]?.let { playRef = it }; idx = 0; cands = v }
                            } else {
                                var pg = if (open == null) emptyList() else withContext(Dispatchers.IO) { Net.pagesFromHtml(open.html, at) }
                                if (pg.size < 3) { val more = backend.fullPages(at); if (more.size > pg.size) pg = more }
                                if (pg.size >= 3) pages = pg
                                else {
                                    var list = if (open == null) emptyList() else withContext(Dispatchers.IO) { Net.episodesFromHtml(open.html, at) }
                                    if (list.size < 2) list = backend.chapters(at)
                                    if (list.size >= 2) eps = list
                                }
                            }
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { err = "Erro: ${e.message}" }
                        loading = false
                        if (cands.isNotEmpty() || pages.isNotEmpty() || eps.isNotEmpty()) useWeb = false
                        else {
                            if (err == null) err = "Ainda não achei o conteúdo nessa página."
                            backend.reportMissing(if (item.kind == Kind.VIDEO) "nao_achou_video" else "nao_achou_conteudo", item.sourceUrl, at, item.title)
                        }
                    }
                }) { Text(if (useWeb) "↩ App" else "🌐 Página") }
            }
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            err?.let { Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) }
        }
        if (useWeb) WebPage(item.pageUrl, backend.cookieHeader(item.pageUrl), Modifier.fillMaxWidth().weight(1f), item.kind == Kind.VIDEO, grab = webGrab) { list ->
            if (list.isNotEmpty()) {   // o app achou o vídeo na página: toca no player do app (com tela cheia)
                cands = list.map { it.url }; playRef = list.first().referer; playCookie = list.first().cookie.ifBlank { null }
                idx = 0; err = null; useWeb = false
            }
        }
        else if (seriesMode) Box(Modifier.weight(1f)) {
            if (item.kind == Kind.VIDEO) SeriesDetail(st, lib, item, eps, descShow, tagsShow, newFrom, onBack, { useWeb = true }, openEp)
            else ComicDetail(st, lib, item, eps, emptyList(), descShow, tagsShow, newFrom, saved, onBack, { useWeb = true }, openEp)
        }
        else if (comicMode) Box(Modifier.weight(1f)) {
            ComicDetail(st, lib, item, emptyList(), pages, descShow, tagsShow, newFrom, saved, onBack, { useWeb = true }, openEp)
        } else {
            val resume = saved?.takeIf { !it.done }
            if (cands.isNotEmpty()) {
                if (!full) resume?.takeIf { it.positionMs >= 5000 }?.let { Text("↩ Retomando de ${fmtTime(it.positionMs)}", Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.labelSmall) }
                Box(if (full) Modifier.fillMaxSize() else Modifier.fillMaxWidth().aspectRatio(16 / 9f)) {
                    VideoPlayer(cands[idx.coerceIn(0, cands.size - 1)], if (lastPos >= 0) lastPos else resume?.positionMs ?: 0L,
                        { pos, d -> if (d > 0) dur = d; lastPos = pos; st.saveProgress(item.pageUrl, pos, 0, d, 0, parent?.pageUrl ?: "", label) },
                        Modifier.fillMaxSize(), playRef ?: item.pageUrl, playCookie ?: backend.cookieHeader(item.pageUrl),
                        title = item.title, full = full, onBack = { onBack() }) {
                        if (idx + 1 < cands.size) idx++ else { err = "Não consegui reproduzir esse vídeo. Abrindo o modo compatível."; useWeb = true; full = false; scope.launch { backend.reportMissing("video_nao_reproduz", item.sourceUrl, item.pageUrl, item.title) } }
                    }
                }
            }
            if (pages.isNotEmpty()) Box(Modifier.weight(1f).statusBarsPadding()) { ComicReader(st, item, pages, resume?.pageIndex ?: 0, parent?.pageUrl ?: "", label) }
        }
    } }
}

/** Episódios/capítulos de uma série, em ordem pelo número do nome, com o estado de cada um (parou em…, visto/lido). */
@Composable fun EpisodeList(st: AppState, lib: Library, series: Item, eps: List<Episode>, desc: Boolean, toggle: () -> Unit, download: (List<Episode>) -> Unit, open: (Episode) -> Unit) {
    var selMode by remember { mutableStateOf(false) }
    var chosen by remember { mutableStateOf(setOf<String>()) }
    PlatformBackHandler(selMode) { selMode = false; chosen = emptySet() }
    val list = if (desc) eps.reversed() else eps
    val seen = eps.mapNotNull { e -> lib.progress.firstOrNull { it.pageUrl == e.url }?.let { e to it } }
    val last = seen.maxByOrNull { it.second.updatedMs }
    val nextEp = if (last == null) eps.firstOrNull() else if (last.second.done) eps.getOrNull(eps.indexOf(last.first) + 1) else last.first
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 12.dp)) {
            Text("${eps.size} " + (if (series.kind == Kind.VIDEO) "episódios" else "capítulos"), Modifier.weight(1f))
            AssistChip(toggle, { Text(if (desc) "↓ Novos primeiro" else "↑ Antigos primeiro") })
        }
        Box(Modifier.padding(horizontal = 12.dp)) {
            BulkBar(selMode, chosen.size, { selMode = true }, { chosen = list.map { it.url }.toSet() }, { chosen = emptySet() },
                { download(eps.filter { it.url in chosen }); selMode = false; chosen = emptySet() },
                { download(eps) }, { selMode = false; chosen = emptySet() })
        }
        if (!selMode) nextEp?.let { n -> Button({ open(n) }, Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
            Text((if (last != null) "▶ Continuar: " else "▶ Começar: ") + n.title, maxLines = 1) } }
        LazyColumn(Modifier.weight(1f)) { items(list, key = { it.url }) { e ->
            val s = lib.progress.firstOrNull { it.pageUrl == e.url }?.let { statusOf(it, series.kind) }
            val saved = lib.items.firstOrNull { it.pageUrl == e.url }
            ListItem(colors = liClear(), modifier = Modifier.clickable { if (selMode) { chosen = if (e.url in chosen) chosen - e.url else chosen + e.url } else { open(e) } },
                leadingContent = { if (selMode) Checkbox(e.url in chosen, { chosen = if (it) chosen + e.url else chosen - e.url })
                    else Text(if (s?.done == true) "✓" else if (s != null) "▶" else "○") },
                headlineContent = { Text(e.title, maxLines = 2) },
                supportingContent = { Column {
                    if (e.url in st.downloading) Text("⏳ baixando ${((st.dlProgress[e.url] ?: 0f) * 100).toInt()}%", style = MaterialTheme.typography.labelSmall)
                    else if (saved?.localPath != null) Text("📱 Baixado", style = MaterialTheme.typography.labelSmall)
                    StatusLine(s) } })
        } }
    }
}

/**
 * Leitor de quadrinhos/imagens. Rolagem vertical por padrão; dois toques rápidos alternam para o modo página a página
 * (deslize para o lado). Pinça com dois dedos dá zoom. O contador mostra a página e guarda onde você parou.
 */
@Composable fun ComicReader(st: AppState, item: Item, pages: List<Any>, start: Int, parent: String = "", label: String = "") {
    val s0 = start.coerceIn(0, pages.size - 1)
    var pagerMode by remember { mutableStateOf(false) }
    var rtl by remember { mutableStateOf(false) }
    var current by remember { mutableStateOf(s0) }
    var hint by remember { mutableStateOf(true) }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = s0)
    val pagerState = rememberPagerState(initialPage = s0, pageCount = { pages.size })
    val curNow by rememberUpdatedState(current)
    val ctx = LocalContext.current
    val sc = rememberCoroutineScope()
    var jumpDlg by remember { mutableStateOf(false) }          // tocou no número da página: pular para outra
    var saveFor by remember { mutableStateOf<Any?>(null) }   // imagem que você segurou com o dedo: oferece baixar
    LaunchedEffect(Unit) { delay(4500); hint = false }
    LaunchedEffect(pagerMode) { if (pagerMode) pagerState.scrollToPage(current) else listState.scrollToItem(current) }
    LaunchedEffect(listState, pagerMode) {
        if (!pagerMode) snapshotFlow {
            val info = listState.layoutInfo
            val mid = (info.viewportStartOffset + info.viewportEndOffset) / 2
            info.visibleItemsInfo.minByOrNull { kotlin.math.abs(it.offset + it.size / 2 - mid) }?.index ?: listState.firstVisibleItemIndex
        }.distinctUntilChanged().collect { current = it }
    }
    LaunchedEffect(pagerState, pagerMode) { if (pagerMode) snapshotFlow { pagerState.currentPage }.distinctUntilChanged().collect { current = it } }
    LaunchedEffect(current) { delay(1200); st.saveProgress(item.pageUrl, 0, current, 0, pages.size, parent, label) }       // guarda onde parou
    DisposableEffect(Unit) { onDispose { st.saveProgress(item.pageUrl, 0, curNow, 0, pages.size, parent, label) } }
    Box(Modifier.fillMaxSize()) {
        if (pagerMode) HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize(), reverseLayout = rtl) { p ->
            ZoomImage(pages[p], true, Modifier.fillMaxSize(), onLongPress = { saveFor = pages[p] }) { pagerMode = false }
        } else LazyColumn(Modifier.fillMaxSize(), state = listState) {
            items(pages.size) { p -> ZoomImage(pages[p], false, Modifier.fillMaxWidth().heightIn(min = 240.dp), onLongPress = { saveFor = pages[p] }) { pagerMode = true } }
        }
        if (pages.size > 1) Text("${current + 1} / ${pages.size}",
            Modifier.align(Alignment.BottomCenter).padding(12.dp).clip(RoundedCornerShape(12.dp)).clickable { jumpDlg = true }.background(Color(0xAA000000)).padding(horizontal = 14.dp, vertical = 5.dp),
            color = Color.White)
        if (jumpDlg) {
            var txt by remember { mutableStateOf("") }
            val go = { val n = txt.trim().toIntOrNull(); if (n != null && n in 1..pages.size) { jumpDlg = false; current = n - 1; sc.launch { if (pagerMode) pagerState.scrollToPage(n - 1) else listState.scrollToItem(n - 1) } } }
            AlertDialog({ jumpDlg = false }, title = { Text("Ir para a página") },
                text = { OutlinedTextField(txt, { txt = it.filter { c -> c.isDigit() }.take(5) }, singleLine = true, label = { Text("1 a ${pages.size}") },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number), keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { go() })) },
                confirmButton = { TextButton({ go() }) { Text("Ir") } },
                dismissButton = { TextButton({ jumpDlg = false }) { Text("Cancelar") } })
        }
        saveFor?.let { m ->
            AlertDialog({ saveFor = null }, title = { Text("Baixar imagem") }, text = { Text("Salvar esta imagem na galeria do celular (pasta Aniteca)?") },
                confirmButton = { TextButton({ saveFor = null
                    sc.launch { val ok = saveImageToGallery(ctx, m, item.pageUrl, st.backend.cookieHeader(item.pageUrl)); st.toast = if (ok) "Imagem salva na galeria ✓" else "Não consegui salvar a imagem." } }) { Text("Baixar") } },
                dismissButton = { TextButton({ saveFor = null }) { Text("Cancelar") } })
        }
        if (pagerMode) TextButton({ rtl = !rtl }, Modifier.align(Alignment.TopEnd)) { Text(if (rtl) "⇄ mangá (←)" else "⇄ normal (→)", color = Color.White) }
        if (hint && pages.size > 1) Text("Pinça: zoom · Toque duplo: " + (if (pagerMode) "rolagem" else "página a página"),
            Modifier.align(Alignment.TopCenter).padding(8.dp).background(Color(0xAA000000), RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 4.dp),
            color = Color.White, style = MaterialTheme.typography.labelMedium)
    }
}

/** Imagem com zoom por pinça (dois dedos) e arrasto quando ampliada. Toque duplo: sai do zoom ou chama [onDoubleTap]. */
@Composable fun ZoomImage(model: Any, fit: Boolean, modifier: Modifier = Modifier, onLongPress: (() -> Unit)? = null, onDoubleTap: () -> Unit) {
    val onLP by rememberUpdatedState(onLongPress)
    var z by remember { mutableStateOf(1f) }
    var off by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val onDT by rememberUpdatedState(onDoubleTap)
    Box(modifier.clipToBounds().onSizeChanged { size = it }
        .pointerInput(Unit) { detectTapGestures(onLongPress = { onLP?.invoke() }, onDoubleTap = { if (z > 1f) { z = 1f; off = Offset.Zero } else onDT() }) }
        .pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                do {
                    val e = awaitPointerEvent()
                    if (e.changes.count { it.pressed } >= 2 || z > 1f) {   // com um dedo e sem zoom, deixa a rolagem funcionar
                        val nz = (z * e.calculateZoom()).coerceIn(1f, 5f)
                        val pan = e.calculatePan()
                        val mx = size.width * (nz - 1f) / 2f; val my = size.height * (nz - 1f) / 2f
                        off = if (nz <= 1f) Offset.Zero else Offset((off.x + pan.x).coerceIn(-mx, mx), (off.y + pan.y).coerceIn(-my, my))
                        z = nz
                        e.changes.forEach { if (it.positionChanged()) it.consume() }
                    }
                } while (e.changes.any { it.pressed })
            }
        }) {
        val ctx = androidx.compose.ui.platform.LocalContext.current
        val req = remember(model, Enhance.level) { Enhance.pageRequest(ctx, model) }   // resolução real + ampliação/nitidez das páginas fracas
        AsyncImage(req, null,
            (if (fit) Modifier.fillMaxSize() else Modifier.fillMaxWidth()).graphicsLayer { scaleX = z; scaleY = z; translationX = off.x; translationY = off.y },
            contentScale = if (fit) ContentScale.Fit else ContentScale.FillWidth,
            filterQuality = androidx.compose.ui.graphics.FilterQuality.High)
    }
}

/** Ajustes: liga/desliga o bloqueador de anúncios (busca, páginas, miniaturas, downloads e navegadores internos). */
@Composable fun AdBlockRow(st: AppState, lib: Library) =
    Row(Modifier.fillMaxWidth().clickable { st.setAdBlock(!lib.settings.adBlock) }.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("🚫", Modifier.width(40.dp), style = MaterialTheme.typography.titleLarge)
        Column(Modifier.weight(1f)) {
            Text("Bloqueador de anúncios", style = MaterialTheme.typography.bodyLarge)
            Text(if (lib.settings.adBlock) "Ligado · ${AdBlock.blockedCount} bloqueado(s) desde que o app abriu" else "Desligado. Se um site parou de funcionar com ele ligado, deixe assim para testar",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
        }
        Switch(lib.settings.adBlock, { st.setAdBlock(it) })
    }

private fun fmtSize(b: Long): String = when {
    b >= 1_073_741_824L -> "%.1f GB".format(b / 1_073_741_824.0)
    b >= 1_048_576L -> "%.0f MB".format(b / 1_048_576.0)
    else -> "%.0f KB".format(b / 1024.0)
}

/** Ajustes → Downloads: a fila (1 por vez, do mais leve ao mais pesado), com pausar/retomar, trocar a ordem e cancelar. */
@OptIn(ExperimentalLayoutApi::class)
@Composable fun DownloadsSection(st: AppState) {
    val q = DownloadCenter.queueView
    val manual = DownloadCenter.manualOrder
    val anyRunning = q.any { it.state != DlState.PAUSED }
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        Text("Downloads", style = MaterialTheme.typography.titleLarge)
        if (q.isEmpty()) { Text("Nenhum download na fila.", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium); return@Column }
        Text(if (manual) "Ordem escolhida por você." else "Ordem automática: baixa 1 por vez, do mais leve para o mais pesado.",
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton({ if (anyRunning) DownloadCenter.pauseAll() else DownloadCenter.resumeAll() }) { Text(if (anyRunning) "⏸ Pausar tudo" else "▶ Retomar tudo") }
            if (manual) TextButton({ DownloadCenter.lightFirst() }) { Text("↕ Mais leve primeiro") }
            TextButton({ DownloadCenter.cancelAll(); st.toast = "Fila de downloads cancelada" }) { Text("✕ Cancelar tudo") }
        }
        HorizontalDivider()
        LazyColumn(Modifier.weight(1f)) {
            itemsIndexed(q, key = { _, d -> d.url }) { idx, d ->
                val pct = st.dlProgress[d.url] ?: 0f
                val paused = d.state == DlState.PAUSED
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(d.title, maxLines = 2, style = MaterialTheme.typography.bodyMedium)
                        val size = if (d.bytes > 0) " · ~" + fmtSize(d.bytes) else ""
                        Text(when (d.state) {
                            DlState.WAITING -> "Na fila"
                            DlState.PREPARING -> "Procurando o vídeo…"
                            DlState.READY -> "Pronto$size"
                            DlState.DOWNLOADING -> "Baixando ${(pct * 100).toInt()}%$size"
                            DlState.PAUSED -> "Esperando (incompleto)" + (if (pct > 0f) " · parou em ${(pct * 100).toInt()}%" else "") + " · toque ▶ para continuar"
                        }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (d.state == DlState.DOWNLOADING || (paused && pct > 0f)) LinearProgressIndicator({ pct }, Modifier.fillMaxWidth().padding(top = 3.dp))
                    }
                    TextButton({ if (paused) DownloadCenter.resume(d.url) else DownloadCenter.pause(d.url) }, contentPadding = PaddingValues(horizontal = 6.dp)) { Text(if (paused) "▶" else "⏸") }
                    TextButton({ DownloadCenter.move(d.url, -1) }, enabled = idx > 0, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("↑") }
                    TextButton({ DownloadCenter.move(d.url, 1) }, enabled = idx < q.size - 1, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("↓") }
                    TextButton({ DownloadCenter.cancelUrl(d.url) }, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("✕") }
                }
                HorizontalDivider()
            }
        }
    }
}

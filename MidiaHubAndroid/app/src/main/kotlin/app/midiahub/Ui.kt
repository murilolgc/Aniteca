package app.midiahub
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.delay
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@Composable fun App(backend: Backend) {
    val scope = rememberCoroutineScope()
    val st = remember { AppState(backend, scope) }
    val lib by backend.lib.collectAsState()
    var tab by remember { mutableStateOf(0) }
    var ageAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    LaunchedEffect(Unit) { st.startup() }
    LaunchedEffect(lib.settings.showAdult) { val v = st.viewing; if (v != null && !lib.settings.showAdult && lib.isAdult(v)) st.viewing = null }
    MaterialTheme(colorScheme = darkColorScheme()) {
        Surface(Modifier.fillMaxSize()) {
            val v = st.viewing
            val gk = st.groupKey
            if (v != null) MediaScreen(st, v, null, "") { st.viewing = null } else if (gk != null) GroupScreen(st, lib, gk) else Scaffold(bottomBar = {
                NavigationBar {
                    listOf("🔎" to "Buscar", "🎬" to "Vídeos", "📖" to "Quadrinhos", "🖼" to "Imagens", "⚙" to "Ajustes").forEachIndexed { i, (e, t) ->
                        NavigationBarItem(selected = tab == i, onClick = { tab = i }, icon = { Text(e) }, label = { Text(t, maxLines = 1) }) }
                }
            }) { pad ->
                Column(Modifier.padding(pad).padding(12.dp).fillMaxSize()) {
                    when (tab) { 0 -> SearchTab(st, lib); 1 -> LibraryTab(st, lib, Kind.VIDEO); 2 -> LibraryTab(st, lib, Kind.COMIC); 3 -> ImagesTab(st, lib); else -> SettingsTab(st, lib) { act -> ageAction = act } }
                }
            }
            st.alert?.let { AlertDialog({ st.alert = null }, confirmButton = { TextButton({ st.alert = null }) { Text("OK") } },
                title = { Text("Aviso") }, text = { Text(it) }) }
            ageAction?.let { act -> AlertDialog({ ageAction = null }, title = { Text("Confirmar idade") }, text = { Text("Você confirma que tem 18 anos ou mais?") },
                confirmButton = { TextButton({ act(); ageAction = null }) { Text("Sim, tenho 18+") } },
                dismissButton = { TextButton({ ageAction = null }) { Text("Cancelar") } }) }
            st.picker?.let { cb -> CategoryPicker(st, lib, cb) }
        }
    }
}

@Composable fun Chip(sel: Boolean, label: String, onClick: () -> Unit) = FilterChip(sel, onClick, { Text(label) })

@Composable fun CategoryPicker(st: AppState, lib: Library, cb: (String?) -> Unit) {
    var name by remember { mutableStateOf("") }; var nsfw by remember { mutableStateOf(false) }
    AlertDialog({ st.picker = null }, title = { Text("Categoria") }, confirmButton = {}, dismissButton = { TextButton({ st.picker = null }) { Text("Cancelar") } },
        text = { Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton({ cb(null); st.picker = null }) { Text("Sem categoria") }
            lib.categories.filter { lib.settings.showAdult || !it.nsfw }.forEach { c ->
                TextButton({ cb(c.name); st.picker = null }) { Text(c.name) } }
            OutlinedTextField(name, { name = it }, label = { Text("Nova categoria") }, singleLine = true)
            if (lib.settings.showAdult) Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(nsfw, { nsfw = it }); Text("Categoria NSFW") }
            Button({ if (name.isNotBlank()) { st.addCategory(name, nsfw); cb(name.trim()); st.picker = null } }) { Text("Criar e usar") }
        } })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable fun SourcesTab(st: AppState, lib: Library) {
    var url by remember { mutableStateOf("") }; var name by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }; var pass by remember { mutableStateOf("") }
    var dlg by remember { mutableStateOf<Source?>(null) }
    var edit by remember { mutableStateOf<Source?>(null) }
    val tick = st.loginTick
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth(), label = { Text("Link do site (ou URL de busca com {q})") }, singleLine = true)
            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Nome (opcional)") }, singleLine = true)
            OutlinedTextField(user, { user = it }, Modifier.fillMaxWidth(), label = { Text("Usuário ou e-mail do site (opcional)") }, singleLine = true)
            OutlinedTextField(pass, { pass = it }, Modifier.fillMaxWidth(), label = { Text("Senha do site (opcional)") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
            Button({ if (url.isNotBlank()) { st.addSource(name, url, null, false, "", user, pass); url = ""; name = ""; user = ""; pass = "" } }, enabled = !st.busy) {
                Text(if (st.busy) "Analisando…" else "Adicionar fonte") }
        } }
        items(lib.sources.filter { lib.settings.showAdult || !it.adult }, key = { it.baseUrl }) { s ->
            val logged = tick >= 0 && st.backend.hasCookie(s.baseUrl)
            Column {
                ListItem(headlineContent = { Text(s.name + (if (logged) " 🔑" else "")) },
                    supportingContent = { Text("${s.status} ${s.note}\n${s.baseUrl}\n📂 ${s.cats.size} categoria(s) do site") })
                FlowRow { TextButton({ st.verifyAsync(s) }) { Text("↻ Verificar") }
                    TextButton({ edit = s }) { Text("✎ Editar") }
                    TextButton({ dlg = s }) { Text(if (logged) "🔑 Conta" else "🔑 Login") }
                    TextButton({ st.refreshCats(s) }) { Text("📂 Categorias") }
                    TextButton({ st.refreshSearch(s) }) { Text("🔄 Refazer busca") }
                    ItemMenu(listOf(
                        (if (s.adult) "Tirar da área restrita" else "Mover para área restrita") to { st.toggleSourceAdult(s) },
                        (if (s.browserSearch) "Pesquisa: voltar ao modo rápido" else "Pesquisa: sempre pela barra do site") to { st.setSourceBrowser(s) }))
                    TextButton({ st.removeSource(s) }) { Text("✖ Remover") } }
            }
        }
    }
    dlg?.let { s -> LoginDialog(st, s) { dlg = null } }
    edit?.let { s -> EditSourceDialog(st, s) { edit = null } }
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
            OutlinedTextField(pass, { pass = it }, label = { Text("Senha") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
            OutlinedTextField(cookie, { cookie = it }, label = { Text("Ou cole o cookie (opcional)") }, singleLine = true)
            if (st.backend.hasCreds(s.baseUrl)) TextButton({ st.relogin(s); onClose() }) { Text("Entrar de novo com a conta salva") }
            if (logged) TextButton({ st.logout(s); onClose() }) { Text("Sair da conta") }
        } },
        confirmButton = { TextButton({ st.login(s, user, pass, cookie); onClose() }) { Text("Entrar") } },
        dismissButton = { TextButton(onClose) { Text("Cancelar") } })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable fun SearchTab(st: AppState, lib: Library) {
    var q by remember { mutableStateOf("") }; var kind by remember { mutableStateOf<Kind?>(null) }
    var showCats by remember { mutableStateOf(false) }; var catSrc by remember { mutableStateOf<String?>(null) }
    var scopeSrc by remember { mutableStateOf<String?>(null) }
    val vis = lib.sources.filter { lib.settings.showAdult || !it.adult }
    val pool = vis
    LaunchedEffect(pool.size) { if (scopeSrc != null && pool.none { it.baseUrl == scopeSrc }) scopeSrc = null }
    val tick = st.loginTick
    val loggedPool = if (tick >= 0) pool.filter { (scopeSrc == null || it.baseUrl == scopeSrc) && st.backend.hasCookie(it.baseUrl) } else emptyList()
    val grid = lib.settings.gridView
    // o tipo escolhido (vídeos, quadrinhos, imagens) filtra pelo que cada resultado é; resultados +18 somem com o +18 oculto
    val shown = st.results.filter { (s, h) -> (lib.settings.showAdult || !h.adult) && (kind == null || (h.kind ?: s.kind) == kind) }
    val focus = LocalFocusManager.current
    val listState = rememberLazyListState(); val gridState = rememberLazyGridState()
    val go = { if (q.isNotBlank()) { focus.clearFocus(); st.search(q, kind, scopeSrc) } }
    // cabeçalho que acompanha a rolagem: sobe ao descer a lista e volta ao subir
    val density = LocalDensity.current
    var headerPx by remember { mutableStateOf(0f) }
    var hOff by remember { mutableStateOf(0f) }
    val conn = remember { object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            hOff = (hOff + available.y).coerceIn(-headerPx, 0f); return Offset.Zero
        }
    } }
    LaunchedEffect(st.resultsLabel) { listState.scrollToItem(0); gridState.scrollToItem(0); hOff = 0f }
    // chegou perto do fim da lista: carrega a próxima página do site
    LaunchedEffect(grid, shown.size) {
        snapshotFlow { (if (grid) gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index else listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index) ?: 0 }
            .distinctUntilChanged().collect { last -> if (shown.isNotEmpty() && last >= shown.size - 4) st.loadMore() }
    }
    Box(Modifier.fillMaxSize().clipToBounds().nestedScroll(conn)) {
        val topPad = with(density) { headerPx.toDp() }
        if (grid) LazyVerticalGrid(GridCells.Adaptive(150.dp), Modifier.fillMaxSize(), state = gridState, contentPadding = PaddingValues(top = topPad),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            gridItems(shown, key = { it.first.baseUrl + "|" + it.second.pageUrl }) { (s, h) -> HitCard(st, s, h) }
        } else LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(top = topPad)) {
            items(shown, key = { it.first.baseUrl + "|" + it.second.pageUrl }) { (s, h) -> HitRow(st, s, h) }
        }
        Column(Modifier.onSizeChanged { headerPx = it.height.toFloat() }.offset { IntOffset(0, hOff.roundToInt()) }
            .background(MaterialTheme.colorScheme.background)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(q, { q = it }, Modifier.weight(1f), label = { Text("Nome do vídeo, quadrinho ou categoria") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { go() }))
                Button({ go() }, enabled = !st.busy) { Text("🔎") }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Chip(kind == null, "Tudo") { kind = null }; Chip(kind == Kind.VIDEO, "Vídeos") { kind = Kind.VIDEO }
                Chip(kind == Kind.COMIC, "Quadrinhos") { kind = Kind.COMIC }; Chip(kind == Kind.IMAGE, "Imagens") { kind = Kind.IMAGE }
                AssistChip({ showCats = !showCats }, { Text(if (showCats) "📂 Esconder categorias" else "📂 Categorias") })
                AssistChip({ st.setGridView(!grid) }, { Text(if (grid) "☰ Lista" else "▦ Blocos") })
                AssistChip({ st.setFilterByName(!lib.settings.filterByName) }, { Text(if (lib.settings.filterByName) "🎯 Só nomes parecidos" else "🎯 Tudo do site") })
                if (loggedPool.isNotEmpty()) AssistChip({ st.recommended(loggedPool) }, { Text("⭐ Recomendados") })
            }
            if (pool.size > 1) {
                Text("Pesquisar em:", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Chip(scopeSrc == null, "🌐 Todas as fontes") { scopeSrc = null }
                    pool.forEach { s -> Chip(scopeSrc == s.baseUrl, s.name) { scopeSrc = s.baseUrl } }
                }
            }
            if (showCats) {
                val withCats = vis.filter { it.cats.isNotEmpty() }
                if (withCats.isEmpty()) Text("Nenhuma categoria ainda. Em Ajustes → Fontes, toque em 📂 Categorias na fonte.")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { withCats.forEach { s -> Chip(catSrc == s.baseUrl, s.name) { catSrc = s.baseUrl } } }
                withCats.firstOrNull { it.baseUrl == catSrc }?.let { s ->
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { s.cats.forEach { c -> AssistChip({ st.browse(s, c) }, { Text(c.name) }) } }
                }
            }
            if (st.catMatches.isNotEmpty()) {
                Text("Categorias que combinam com a busca:")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { st.catMatches.forEach { (s, c) -> AssistChip({ st.browse(s, c) }, { Text("${c.name} · ${s.name}") }) } }
            }
            if (vis.isEmpty()) Text("Nenhuma fonte ainda. Vá em Ajustes → Fontes e adicione o link de um site.")
            if (st.resultsLabel.isNotBlank()) Text(st.resultsLabel, style = MaterialTheme.typography.labelLarge)
            if (st.searchInfo.isNotBlank()) Text(st.searchInfo, style = MaterialTheme.typography.labelSmall)
            if (st.busy || st.loadingMore) LinearProgressIndicator(Modifier.fillMaxWidth())
            else if (st.resultsLabel.isNotBlank() && shown.isEmpty()) Text("Nenhum resultado.")
        }
    }
}

/** Bloco grande: miniatura em destaque, bom para ver mais opções em menos espaço. */
@Composable fun HitCard(st: AppState, s: Source, h: Hit) {
    Column(Modifier.clickable { st.viewing = Item(h.pageUrl, s.baseUrl, h.title, h.thumb, h.kind ?: s.kind, s.adult || h.adult) }) {
        AsyncImage(h.thumb, h.title, Modifier.fillMaxWidth().aspectRatio(if ((h.kind ?: s.kind) == Kind.VIDEO) 16 / 9f else 0.72f), contentScale = ContentScale.Crop)
        Text(h.title, maxLines = 2, style = MaterialTheme.typography.bodySmall)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(s.name, Modifier.weight(1f), maxLines = 1, style = MaterialTheme.typography.labelSmall)
            TextButton({ st.picker = { c -> st.saveHit(s, h, c) } }) { Text("＋") } }
    }
}

@Composable fun HitRow(st: AppState, s: Source, h: Hit) {
    Column {
        ListItem(leadingContent = { AsyncImage(h.thumb, null, Modifier.size(56.dp), contentScale = ContentScale.Crop) },
            headlineContent = { Text(h.title, maxLines = 2) }, supportingContent = { Text(s.name) })
        Row { TextButton({ st.viewing = Item(h.pageUrl, s.baseUrl, h.title, h.thumb, h.kind ?: s.kind, s.adult || h.adult) }) { Text("▶ Ver") }
            TextButton({ st.picker = { c -> st.saveHit(s, h, c) } }) { Text("＋ Salvar") } }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable fun LibraryTab(st: AppState, lib: Library, kind: Kind) {
    var catSel by remember { mutableStateOf("all") }
    var newCat by remember { mutableStateOf(false) }; var nName by remember { mutableStateOf("") }; var nNsfw by remember { mutableStateOf(false) }
    val grid = lib.settings.libraryGrid
    val sort = lib.settings.librarySort
    val base = lib.items.filter { lib.visible(it) && it.kind == kind }.filter {
        when {
            catSel == "all" -> !lib.isAdult(it)               // a área restrita fica separada
            catSel == "none" -> !lib.isAdult(it) && it.category == null
            catSel == "nsfw" -> lib.isAdult(it)
            catSel.startsWith("c:") -> it.category == catSel.drop(2)
            else -> true } }
    val entries = buildEntries(lib, base, sort)
    val cats = lib.categories.filter { lib.settings.showAdult || !it.nsfw }
    val header: @Composable () -> Unit = {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (kind == Kind.VIDEO) "🎬 Vídeos" else "📖 Quadrinhos", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                AssistChip({ st.setLibraryGrid(!grid) }, { Text(if (grid) "☰ Lista" else "▦ Blocos") })
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Chip(sort == "LAST_SEEN", "🕘 Último visto") { st.setLibrarySort("LAST_SEEN") }
                Chip(sort == "ADDED", "🆕 Adicionados") { st.setLibrarySort("ADDED") }
                Chip(sort == "AZ", "A–Z") { st.setLibrarySort("AZ") }
                Chip(sort == "ZA", "Z–A") { st.setLibrarySort("ZA") }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Chip(catSel == "all", "Todas") { catSel = "all" }; Chip(catSel == "none", "Sem categoria") { catSel = "none" }
                cats.forEach { c -> Chip(catSel == "c:${c.name}", c.name) { catSel = "c:${c.name}" } }
                if (lib.settings.showAdult) Chip(catSel == "nsfw", "NSFW") { catSel = "nsfw" }
                AssistChip({ newCat = true }, { Text("＋ Categoria") }) }
            if (catSel.startsWith("c:")) TextButton({ st.deleteCategory(catSel.drop(2)); catSel = "all" }) { Text("🗑 Excluir categoria \"${catSel.drop(2)}\"") }
        }
    }
    if (grid) LazyVerticalGrid(GridCells.Adaptive(150.dp), Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item(span = { GridItemSpan(maxLineSpan) }) { header() }
        gridItems(entries, key = { it.key }) { e -> when (e) { is Single -> LibCard(st, lib, e.item); is Group -> GroupCard(st, lib, e) } }
    } else LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item { header() }
        items(entries, key = { it.key }) { e -> when (e) { is Single -> LibRow(st, lib, e.item); is Group -> GroupRow(st, lib, e) } }
    }
    if (newCat) AlertDialog({ newCat = false }, title = { Text("Nova categoria") },
        text = { Column { OutlinedTextField(nName, { nName = it }, label = { Text("Nome") }, singleLine = true)
            if (lib.settings.showAdult) Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(nNsfw, { nNsfw = it }); Text("Categoria NSFW") } } },
        confirmButton = { TextButton({ st.addCategory(nName, nNsfw); nName = ""; nNsfw = false; newCat = false }) { Text("Criar") } },
        dismissButton = { TextButton({ newCat = false }) { Text("Cancelar") } })
}

/** Linha de estado: onde parou (minuto/página), duração, e se já viu/leu por completo. */
@Composable fun StatusLine(s: Status?, modifier: Modifier = Modifier) {
    if (s == null) return
    Column(modifier) {
        Text(s.label, style = MaterialTheme.typography.labelSmall, color = if (s.done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary)
        s.frac?.let { f -> LinearProgressIndicator(progress = { f }, modifier = Modifier.fillMaxWidth().height(3.dp)) }
    }
}

private fun doneEntry(st: AppState, i: Item, status: Status?): Pair<String, () -> Unit> =
    (if (status?.done == true) "○ Marcar como não visto/lido" else "✓ Marcar como visto/lido") to { st.setDone(i.pageUrl, status?.done != true) }

/** Bloco grande da biblioteca: imagem em destaque, toque para abrir. */
@Composable fun LibCard(st: AppState, lib: Library, i: Item) {
    val status = libStatus(lib, i)
    Column(Modifier.clickable { st.viewing = i }) {
        AsyncImage(i.localPath?.let { st.backend.firstLocalImage(it) } ?: i.thumb, i.title,
            Modifier.fillMaxWidth().aspectRatio(if (i.kind == Kind.VIDEO) 16 / 9f else 0.72f), contentScale = ContentScale.Crop)
        Text(i.title, maxLines = 2, style = MaterialTheme.typography.bodySmall)
        Text((if (i.localPath != null) "Baixado" else "Só online") + (i.category?.let { " · $it" } ?: ""), maxLines = 1, style = MaterialTheme.typography.labelSmall)
        StatusLine(status)
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (i.pageUrl in st.downloading) Text("⏳", Modifier.padding(horizontal = 12.dp))
            else if (i.localPath == null) TextButton({ st.download(i) }) { Text("⬇") }
            else TextButton({ st.deleteDownload(i) }) { Text("🗑") }
            ItemMenu(listOf(
                doneEntry(st, i, status),
                "📁 Categoria" to { st.picker = { c -> st.setCategory(i, c) } },
                (if (i.adult) "Tirar da área restrita" else "Mover para área restrita") to { st.toggleItemAdult(i) },
                "✖ Remover da biblioteca" to { st.removeItem(i) }))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable fun LibRow(st: AppState, lib: Library, i: Item) {
    val status = libStatus(lib, i)
    Column {
        ListItem(
            leadingContent = { AsyncImage(i.localPath?.let { st.backend.firstLocalImage(it) } ?: i.thumb, null, Modifier.size(56.dp), contentScale = ContentScale.Crop) },
            headlineContent = { Text(i.title, maxLines = 2) },
            supportingContent = { Column { Text((if (i.localPath != null) "Baixado" else "Só online") + " · " + (i.category ?: "Sem categoria")); StatusLine(status) } })
        FlowRow { TextButton({ st.viewing = i }) { Text("▶ Abrir") }
            if (i.pageUrl in st.downloading) Text("⏳ baixando…", Modifier.padding(12.dp))
            else if (i.localPath == null) TextButton({ st.download(i) }) { Text("⬇ Baixar") }
            else TextButton({ st.deleteDownload(i) }) { Text("🗑 Apagar download") }
            TextButton({ st.picker = { c -> st.setCategory(i, c) } }) { Text("📁 Categoria") }
            ItemMenu(listOf(
                doneEntry(st, i, status),
                (if (i.adult) "Tirar da área restrita" else "Mover para área restrita") to { st.toggleItemAdult(i) }))
            TextButton({ st.removeItem(i) }) { Text("✖ Remover") } }
    }
}

/** Série detectada (continuações): bloco com a contagem, onde parou e o próximo a ver/ler. */
@Composable fun GroupCard(st: AppState, lib: Library, g: Group) {
    val gi = groupInfo(lib, g)
    val k = g.items.first().kind
    Column(Modifier.clickable { st.groupKey = g.sKey }) {
        AsyncImage(g.items.firstNotNullOfOrNull { it.thumb }, g.base, Modifier.fillMaxWidth().aspectRatio(if (k == Kind.VIDEO) 16 / 9f else 0.72f), contentScale = ContentScale.Crop)
        Text("📚 " + g.base, maxLines = 2, style = MaterialTheme.typography.bodySmall)
        Text("${g.items.size} " + (if (k == Kind.VIDEO) "episódios" else "capítulos"), style = MaterialTheme.typography.labelSmall)
        StatusLine(gi.status)
        gi.next?.let { Text("Continuar: $it", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary) }
    }
}

@Composable fun GroupRow(st: AppState, lib: Library, g: Group) {
    val gi = groupInfo(lib, g)
    val k = g.items.first().kind
    ListItem(modifier = Modifier.clickable { st.groupKey = g.sKey },
        leadingContent = { AsyncImage(g.items.firstNotNullOfOrNull { it.thumb }, null, Modifier.size(56.dp), contentScale = ContentScale.Crop) },
        headlineContent = { Text("📚 " + g.base, maxLines = 2) },
        supportingContent = { Column {
            Text("${g.items.size} " + (if (k == Kind.VIDEO) "episódios" else "capítulos"))
            StatusLine(gi.status)
            gi.next?.let { Text("Continuar: $it", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary) }
        } })
}

/** Tela da série: episódios/capítulos em ordem, com estado de cada um. */
@Composable fun GroupScreen(st: AppState, lib: Library, key: String) {
    PlatformBackHandler(true) { st.groupKey = null }
    var desc by remember { mutableStateOf(false) }
    val sorted = lib.items.filter { lib.visible(it) && seriesKey(it) == key }.sortedBy { parseTitle(it.title).second ?: 0.0 }
    val shown = if (desc) sorted.reversed() else sorted
    LaunchedEffect(sorted.isEmpty()) { if (sorted.isEmpty()) st.groupKey = null }
    val base = sorted.firstOrNull()?.let { parseTitle(it.title).first } ?: ""
    Surface(Modifier.fillMaxSize()) { Column(Modifier.padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton({ st.groupKey = null }) { Text("← Voltar") }
            Text(base, Modifier.weight(1f), maxLines = 1, style = MaterialTheme.typography.titleMedium)
            AssistChip({ desc = !desc }, { Text(if (desc) "↓ Novos primeiro" else "↑ Antigos primeiro") })
        }
        LazyColumn(Modifier.weight(1f)) { items(shown, key = { it.pageUrl }) { i ->
            val status = libStatus(lib, i)
            ListItem(modifier = Modifier.clickable { st.viewing = i },
                leadingContent = { Text(if (status?.done == true) "✓" else if (status != null) "▶" else "○") },
                headlineContent = { Text(i.title, maxLines = 2) },
                supportingContent = { Column { Text(if (i.localPath != null) "Baixado" else "Só online"); StatusLine(status) } },
                trailingContent = { ItemMenu(listOf(
                    doneEntry(st, i, status),
                    (if (i.localPath == null) "⬇ Baixar" else "🗑 Apagar download") to { if (i.localPath == null) st.download(i) else st.deleteDownload(i) },
                    "✖ Remover da biblioteca" to { st.removeItem(i) })) })
        } }
    } }
}

@Composable fun ItemMenu(entries: List<Pair<String, () -> Unit>>) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton({ open = true }) { Text("⋮") }
        DropdownMenu(open, { open = false }) { entries.forEach { (label, act) -> DropdownMenuItem({ Text(label) }, { open = false; act() }) } }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable fun ImagesTab(st: AppState, lib: Library) {
    var nsfw by remember { mutableStateOf(false) }
    val show = lib.items.filter { it.kind == Kind.IMAGE && lib.visible(it) && (lib.isAdult(it) == nsfw) }
    Row { Chip(!nsfw, "Todas") { nsfw = false }; if (lib.settings.showAdult) { Spacer(Modifier.width(6.dp)); Chip(nsfw, "NSFW") { nsfw = true } } }
    LazyVerticalGrid(GridCells.Adaptive(110.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        gridItems(show, key = { it.pageUrl }) { i ->
            AsyncImage(i.localPath?.let { st.backend.firstLocalImage(it) } ?: i.thumb ?: i.pageUrl, i.title,
                Modifier.aspectRatio(1f).clickable { st.viewing = i }, contentScale = ContentScale.Crop) } }
    Text("Para salvar imagens, adicione uma fonte do tipo Imagem, pesquise e toque em ＋ Salvar.")
}

@Composable fun MenuRow(icon: String, title: String, sub: String, onClick: () -> Unit) =
    ListItem(leadingContent = { Text(icon) }, headlineContent = { Text(title) }, supportingContent = { Text(sub) },
        modifier = Modifier.clickable(onClick = onClick))

@Composable fun BackRow(onBack: () -> Unit) = TextButton(onBack) { Text("← Voltar") }

@Composable fun SettingsTab(st: AppState, lib: Library, onAskAge: (() -> Unit) -> Unit) {
    var sec by remember { mutableStateOf<String?>(null) }
    PlatformBackHandler(sec != null) { sec = null }
    when (sec) {
        null -> LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item { Text("Ajustes", style = MaterialTheme.typography.titleLarge) }
            item { MenuRow("🔗", "Fontes", "${lib.sources.count { lib.settings.showAdult || !it.adult }} cadastrada(s)") { sec = "sources" } }
            item { MenuRow("☁", "Conta e nuvem", if (st.backend.loggedIn()) "Conectado" else "Desconectado") { sec = "account" } }
            item { MenuRow("🔒", "Privacidade", "Ocultação e detecção") { sec = "adult" } }
            item { MenuRow("ℹ", "Sobre e atualizações", "Versão ${Config.APP_VERSION}") { sec = "about" } }
        }
        "sources" -> Column { BackRow { sec = null }; SourcesTab(st, lib) }
        "account" -> Column { BackRow { sec = null }; AccountSection(st) }
        "adult" -> Column { BackRow { sec = null }; AdultSection(st, lib, onAskAge) }
        else -> Column { BackRow { sec = null }; AboutSection(st) }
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
        Text("A detecção pode errar: em cada fonte ou item, o menu ⋮ permite mover para a área restrita ou tirar de lá. Com o conteúdo escondido, ele some de todas as abas.")
    }
}

@Composable fun AboutSection(st: AppState) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Versão ${Config.APP_VERSION}")
        Text("Offline: biblioteca, progresso e downloads funcionam sem internet. Mudanças feitas offline sobem para a nuvem quando a conexão voltar.")
        st.updateMsg?.let { Text("⬆ $it", color = MaterialTheme.colorScheme.primary) }
    }
}

@Composable fun AccountSection(st: AppState) {
    val scope = rememberCoroutineScope()
    var mail by remember { mutableStateOf("") }; var pass by remember { mutableStateOf("") }
    var logged by remember { mutableStateOf(st.backend.loggedIn()) }; var msg by remember { mutableStateOf("") }; var busy by remember { mutableStateOf(false) }
    fun work(block: suspend () -> String) { scope.launch { busy = true; msg = try { block() } catch (e: Exception) { "Erro: ${e.message}" }; busy = false } }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Text(if (logged) "Nuvem: conectado como ${st.backend.email()}" else "Nuvem: desconectado") }
        if (!logged) {
            item { OutlinedTextField(mail, { mail = it }, Modifier.fillMaxWidth(), label = { Text("E-mail") }, singleLine = true) }
            item { OutlinedTextField(pass, { pass = it }, Modifier.fillMaxWidth(), label = { Text("Senha (mín. 6)") }, singleLine = true, visualTransformation = PasswordVisualTransformation()) }
            item { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ work { st.backend.cloudAuth(mail.trim(), pass, false) ?: run { logged = true; st.backend.cloudSync() } } }, enabled = !busy) { Text("Entrar") }
                OutlinedButton({ work { st.backend.cloudAuth(mail.trim(), pass, true) ?: run { logged = true; st.backend.cloudSync() } } }, enabled = !busy) { Text("Criar conta") } } }
        } else {
            item { Button({ work { st.backend.cloudSync() } }, enabled = !busy) { Text(if (busy) "Sincronizando…" else "Sincronizar agora") } }
            item { TextButton({ st.backend.cloudLogout(); logged = false; msg = "Desconectado" }) { Text("Sair") } }
        }
        item { Text(listOf(msg, st.syncMsg).filter { it.isNotBlank() }.joinToString("\n")) }
    }
}

/**
 * Tela de um item: vídeo (com duração, retomada e tela cheia), quadrinho/imagem (leitor) ou, se a página for de uma série
 * (sem mídia, só uma lista), os episódios/capítulos detectados. Se o app não achar a mídia, abre a página no modo
 * assistido: fecha pop-ups de tela cheia, clica no player e procura o vídeo para tocar aqui.
 */
@Composable fun MediaScreen(st: AppState, item: Item, parent: Item?, label: String, onBack: () -> Unit) {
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
    PlatformBackHandler(true) { onBack() }
    PlatformBackHandler(full) { full = false }
    SetLandscape(full)
    DisposableEffect(item.pageUrl) { Net.referer = item.pageUrl; onDispose { Net.referer = null } }
    // site comum com conteúdo +18 no meio: marca como NSFW e, com o +18 oculto, esconde
    LaunchedEffect(item.pageUrl) {
        if (item.localPath == null && !item.adult && !isDirectImage(item.pageUrl)) {
            val adult = try { backend.itemLooksAdult(item.pageUrl) } catch (e: Exception) { false }
            if (adult) {
                st.flagAdult(item.pageUrl)
                if (!backend.lib.value.settings.showAdult) { st.alert = "Conteúdo oculto pelo filtro de privacidade."; onBack() }
            }
        }
    }
    LaunchedEffect(item.pageUrl) {
        saved = backend.lib.value.progress.firstOrNull { it.pageUrl == item.pageUrl }
        try {
            val local = item.localPath
            val url = item.pageUrl
            if (local != null && backend.localExists(local)) {
                if (item.kind == Kind.VIDEO) cands = listOf(local) else pages = backend.localPages(local)
            } else if (isDirectImage(url)) pages = listOf(url)
            else {
                val h = backend.check(url)
                if (h is Health.Dead) err = "Link obsoleto: ${h.why}"
                else {
                    suspend fun tryVideo(): Boolean {
                        cands = backend.resolveVideos(url)
                        if (cands.isNotEmpty()) return true
                        if (isEpisode) return false
                        var e = backend.episodes(url)
                        if (e.isEmpty()) backend.renderedHtml(url)?.let { html -> e = Net.episodesFromHtml(html, url) }
                        if (e.isNotEmpty()) { eps = e; return true }
                        return false
                    }
                    suspend fun tryComic(): Boolean {
                        var pg = backend.resolvePages(url)
                        if (pg.size < 6 && !isEpisode) { val e = backend.episodes(url); if (e.size >= 3) { eps = e; return true } }
                        if (pg.size < 3) { val col = backend.collectPaged(url); if (col.size >= 3) pg = col }
                        if (pg.size < 3) backend.renderedHtml(url)?.let { html ->
                            val p2 = Net.pagesFromHtml(html, url)
                            if (p2.size >= 3) pg = p2 else if (!isEpisode) { val e2 = Net.episodesFromHtml(html, url); if (e2.size >= 3) eps = e2 }
                        }
                        if (eps.isNotEmpty()) return true
                        pages = pg
                        return pg.size >= 3 || (pg.isNotEmpty() && item.kind == Kind.COMIC)
                    }
                    // tenta primeiro o tipo do item; sites mistos podem ter outro tipo
                    val order = when (item.kind) { Kind.VIDEO -> listOf(0, 1); Kind.COMIC -> listOf(1, 0); Kind.IMAGE -> listOf(2, 1, 0) }
                    var ok = false
                    for (o in order) {
                        ok = when (o) { 0 -> tryVideo(); 1 -> tryComic(); else -> { pages = backend.resolveImages(url); pages.isNotEmpty() } }
                        if (ok) break
                    }
                    if (!ok) {   // nada achado: página no modo assistido (fecha pop-up, clica no player, procura o vídeo)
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
        if (!full) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton({ onBack() }) { Text(if (parent == null) "✕ Fechar" else "← Voltar") }
                Column(Modifier.weight(1f)) {
                    Text(item.title, maxLines = 1)
                    val shownDur = if (dur > 0) dur else saved?.durationMs ?: 0L
                    if (cands.isNotEmpty() && shownDur > 0) Text("⏱ Duração ${fmtTime(shownDur)}", style = MaterialTheme.typography.labelSmall)
                }
                if (item.localPath == null) TextButton({ useWeb = !useWeb }) { Text(if (useWeb) "↩ App" else "🌐 Página") }
            }
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            err?.let { Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) }
        }
        if (useWeb) WebPage(item.pageUrl, backend.cookieHeader(item.pageUrl), Modifier.fillMaxWidth().weight(1f), item.kind == Kind.VIDEO) { list ->
            if (list.isNotEmpty()) {   // o app achou o vídeo na página: toca no player do app (com tela cheia)
                cands = list.map { it.url }; playRef = list.first().referer; playCookie = list.first().cookie.ifBlank { null }
                idx = 0; err = null; useWeb = false
            }
        }
        else if (eps.isNotEmpty() && cands.isEmpty() && pages.isEmpty()) Box(Modifier.weight(1f)) {
            EpisodeList(lib, item, eps, desc, { desc = !desc }) { e ->
                childLabel = e.title
                child = Item(e.url, item.sourceUrl, item.title + " · " + e.title, item.thumb, item.kind, item.adult)
            }
        } else {
            val resume = saved?.takeIf { !it.done }
            if (cands.isNotEmpty()) {
                if (!full) resume?.takeIf { it.positionMs >= 5000 }?.let { Text("↩ Retomando de ${fmtTime(it.positionMs)}", Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.labelSmall) }
                Box(if (full) Modifier.fillMaxSize() else Modifier.fillMaxWidth().aspectRatio(16 / 9f)) {
                    VideoPlayer(cands[idx.coerceIn(0, cands.size - 1)], if (lastPos >= 0) lastPos else resume?.positionMs ?: 0L,
                        { pos, d -> if (d > 0) dur = d; lastPos = pos; st.saveProgress(item.pageUrl, pos, 0, d, 0, parent?.pageUrl ?: "", label) },
                        Modifier.fillMaxSize(), playRef ?: item.pageUrl, playCookie ?: backend.cookieHeader(item.pageUrl)) {
                        if (idx + 1 < cands.size) idx++ else { err = "Não consegui reproduzir esse vídeo. Abrindo o modo compatível."; useWeb = true }
                    }
                    TextButton({ full = !full }, Modifier.align(Alignment.TopEnd)) { Text(if (full) "⛶ Sair" else "⛶ Tela cheia", color = Color.White) }
                }
            }
            if (pages.isNotEmpty()) Box(Modifier.weight(1f)) { ComicReader(st, item, pages, resume?.pageIndex ?: 0, parent?.pageUrl ?: "", label) }
        }
    } }
}

/** Episódios/capítulos de uma série, em ordem pelo número do nome, com o estado de cada um (parou em…, visto/lido). */
@Composable fun EpisodeList(lib: Library, series: Item, eps: List<Episode>, desc: Boolean, toggle: () -> Unit, open: (Episode) -> Unit) {
    val list = if (desc) eps.reversed() else eps
    val seen = eps.mapNotNull { e -> lib.progress.firstOrNull { it.pageUrl == e.url }?.let { e to it } }
    val last = seen.maxByOrNull { it.second.updatedMs }
    val nextEp = if (last == null) eps.firstOrNull() else if (last.second.done) eps.getOrNull(eps.indexOf(last.first) + 1) else last.first
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 12.dp)) {
            Text("${eps.size} " + (if (series.kind == Kind.VIDEO) "episódios" else "capítulos"), Modifier.weight(1f))
            AssistChip(toggle, { Text(if (desc) "↓ Novos primeiro" else "↑ Antigos primeiro") })
        }
        nextEp?.let { n -> Button({ open(n) }, Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
            Text((if (last != null) "▶ Continuar: " else "▶ Começar: ") + n.title, maxLines = 1) } }
        LazyColumn(Modifier.weight(1f)) { items(list, key = { it.url }) { e ->
            val s = lib.progress.firstOrNull { it.pageUrl == e.url }?.let { statusOf(it, series.kind) }
            ListItem(modifier = Modifier.clickable { open(e) },
                leadingContent = { Text(if (s?.done == true) "✓" else if (s != null) "▶" else "○") },
                headlineContent = { Text(e.title, maxLines = 2) },
                supportingContent = { StatusLine(s) })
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
            ZoomImage(pages[p], true, Modifier.fillMaxSize()) { pagerMode = false }
        } else LazyColumn(Modifier.fillMaxSize(), state = listState) {
            items(pages.size) { p -> ZoomImage(pages[p], false, Modifier.fillMaxWidth().heightIn(min = 240.dp)) { pagerMode = true } }
        }
        if (pages.size > 1) Text("${current + 1} / ${pages.size}",
            Modifier.align(Alignment.BottomCenter).padding(12.dp).background(Color(0xAA000000), RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 5.dp),
            color = Color.White)
        if (pagerMode) TextButton({ rtl = !rtl }, Modifier.align(Alignment.TopEnd)) { Text(if (rtl) "⇄ mangá (←)" else "⇄ normal (→)", color = Color.White) }
        if (hint && pages.size > 1) Text("Pinça: zoom · Toque duplo: " + (if (pagerMode) "rolagem" else "página a página"),
            Modifier.align(Alignment.TopCenter).padding(8.dp).background(Color(0xAA000000), RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 4.dp),
            color = Color.White, style = MaterialTheme.typography.labelMedium)
    }
}

/** Imagem com zoom por pinça (dois dedos) e arrasto quando ampliada. Toque duplo: sai do zoom ou chama [onDoubleTap]. */
@Composable fun ZoomImage(model: Any, fit: Boolean, modifier: Modifier = Modifier, onDoubleTap: () -> Unit) {
    var z by remember { mutableStateOf(1f) }
    var off by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val onDT by rememberUpdatedState(onDoubleTap)
    Box(modifier.clipToBounds().onSizeChanged { size = it }
        .pointerInput(Unit) { detectTapGestures(onDoubleTap = { if (z > 1f) { z = 1f; off = Offset.Zero } else onDT() }) }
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
        AsyncImage(model, null,
            (if (fit) Modifier.fillMaxSize() else Modifier.fillMaxWidth()).graphicsLayer { scaleX = z; scaleY = z; translationX = off.x; translationY = off.y },
            contentScale = if (fit) ContentScale.Fit else ContentScale.FillWidth)
    }
}

package app.midiahub
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.roundToInt

/** Miniatura com fundo escuro enquanto carrega (nunca fica um buraco branco). */
@Composable fun Thumb(model: Any?, desc: String?, modifier: Modifier = Modifier) =
    AsyncImage(model, desc, modifier.background(Color(0xFF1E1E22)), contentScale = ContentScale.Crop)

/**
 * Busca: a barra fica fixa no topo; abaixo, uma LINHA por fonte (nome do link de origem em cima) com os resultados numa roleta
 * horizontal. Tocar no nome da fonte abre só aquela busca em tamanho grande (lista/blocos); ao voltar, tudo retoma de onde parou.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable fun SearchTab(st: AppState, lib: Library) {
    var q by remember { mutableStateOf("") }; var kind by remember { mutableStateOf<Kind?>(null) }
    var showCats by remember { mutableStateOf(false) }; var catSrc by remember { mutableStateOf<String?>(null) }
    var sel by remember { mutableStateOf<Set<String>?>(null) }   // null = usar as favoritas (ou todas, se não houver favoritas)
    var showSrc by remember { mutableStateOf(false) }
    var tagMode by remember { mutableStateOf(false) }   // pesquisar só pela TAG (gênero)
    val vis = lib.sources.filter { lib.settings.showAdult || !it.adult }
    val pool = vis
    val favs = pool.filter { it.favorite }.map { it.baseUrl }.toSet()
    val effective: Set<String> = (sel ?: favs).filter { u -> pool.any { it.baseUrl == u } }.toSet()   // vazio = todas as fontes
    val tick = st.loginTick
    val loggedPool = if (tick >= 0) pool.filter { (effective.isEmpty() || it.baseUrl in effective) && st.backend.hasCookie(it.baseUrl) } else emptyList()
    val grid = lib.settings.gridView
    val libUrls = remember(lib.items) { lib.items.map { it.pageUrl }.toSet() }
    val shown = st.results.filter { (s, h) -> (lib.settings.showAdult || !h.adult) && (kind == null || (h.kind ?: s.kind) == kind) }
    val bySource = remember(shown) { shown.groupBy { it.first.baseUrl }.values.map { l -> l.first().first to l.map { it.second } } }
    LaunchedEffect(kind) { st.kindFilter = kind }
    val focus = LocalFocusManager.current
    val expanded = st.expanded
    PlatformBackHandler(expanded != null) { st.expanded = null }
    val rowsState = rememberLazyListState(st.rowsPos.first, st.rowsPos.second)
    DisposableEffect(Unit) { onDispose { st.rowsPos = rowsState.firstVisibleItemIndex to rowsState.firstVisibleItemScrollOffset } }
    val gridState = rememberLazyGridState(); val listState = rememberLazyListState()
    val go = { if (q.isNotBlank()) { focus.clearFocus(); if (tagMode) st.searchTag(q.trim(), effective) else st.search(q, kind, effective) } }
    val byAuthor: (String) -> Unit = { a -> q = a; focus.clearFocus(); st.search(a, kind, effective) }
    // só a barra de pesquisa fica fixa; o resto recolhe ao descer depois da primeira linha e volta ao subir
    val density = LocalDensity.current
    var pinnedPx by remember { mutableStateOf(0f) }; var collPx by remember { mutableStateOf(0f) }
    var hidden by remember { mutableStateOf(false) }
    val frac by animateFloatAsState(if (hidden) 1f else 0f, label = "hdr")
    val expNow by rememberUpdatedState(expanded)
    val rowsNow by rememberUpdatedState(rowsState)
    val conn = remember { object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (expNow != null) return Offset.Zero
            val dy = available.y
            val past = rowsNow.firstVisibleItemIndex > 0 || rowsNow.firstVisibleItemScrollOffset > 160
            if (dy < -6f && past) hidden = true else if (dy > 6f) hidden = false
            return Offset.Zero
        }
    } }
    var lastLabel by remember { mutableStateOf(st.resultsLabel) }   // só volta ao topo numa busca nova (não ao voltar de outra aba)
    LaunchedEffect(st.resultsLabel) { if (lastLabel != st.resultsLabel) { rowsState.scrollToItem(0); lastLabel = st.resultsLabel }; hidden = false }
    LaunchedEffect(expanded) { gridState.scrollToItem(0); listState.scrollToItem(0); hidden = false }
    val xs = if (expanded != null) shown.filter { it.first.baseUrl == expanded } else emptyList()
    // tela ampliada de uma fonte: continua carregando as páginas só dela enquanto você desce
    LaunchedEffect(expanded, grid, xs.size, st.moreTick) {
        if (expanded != null) snapshotFlow { (if (grid) gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index else listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index) ?: 0 }
            .distinctUntilChanged().collect { last -> if (xs.isNotEmpty() && last >= xs.size - 4) st.loadMore(expanded) }
    }
    Box(Modifier.fillMaxSize().clipToBounds().nestedScroll(conn)) {
        val topPad = with(density) { (pinnedPx + collPx).toDp() }
        if (expanded == null) {
            LazyColumn(Modifier.fillMaxSize(), state = rowsState, contentPadding = PaddingValues(top = topPad, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                items(bySource, key = { it.first.baseUrl }) { (s, hits) -> SourceRow(st, lib, s, hits, libUrls, byAuthor) }
            }
        } else if (grid) LazyVerticalGrid(GridCells.Adaptive(150.dp), Modifier.fillMaxSize(), state = gridState, contentPadding = PaddingValues(top = topPad),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            gridItems(xs, key = { it.first.baseUrl + "|" + it.second.pageUrl }) { (s, h) -> HitCard(st, s, h, h.pageUrl in libUrls, lib.settings.showAdult && (h.adult || s.adult), Modifier, byAuthor) }
        } else LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(top = topPad)) {
            items(xs, key = { it.first.baseUrl + "|" + it.second.pageUrl }) { (s, h) -> HitRow(st, s, h, h.pageUrl in libUrls, lib.settings.showAdult && (h.adult || s.adult), byAuthor) }
        }
        // parte que recolhe (abaixo da barra)
        Column(Modifier.onSizeChanged { collPx = it.height.toFloat() }.offset { IntOffset(0, (pinnedPx - frac * collPx).roundToInt()) }
            .background(MaterialTheme.colorScheme.background)) {
            if (expanded != null) {
                val src = lib.sources.firstOrNull { it.baseUrl == expanded }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton({ st.expanded = null }) { Text("← Voltar") }
                    Column(Modifier.weight(1f)) {
                        Text(src?.name ?: "", maxLines = 1, style = MaterialTheme.typography.titleMedium)
                        Text("${xs.size} resultado(s)" + (if (st.loadingMore) " · carregando mais…" else ""), style = MaterialTheme.typography.labelSmall)
                    }
                    AssistChip({ st.setGridView(!grid) }, { Text(if (grid) "☰ Lista" else "▦ Blocos") })
                }
            } else {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Chip(kind == null, "Tudo") { kind = null }; Chip(kind == Kind.VIDEO, "Vídeos") { kind = Kind.VIDEO }
                    Chip(kind == Kind.COMIC, "Quadrinhos") { kind = Kind.COMIC }; Chip(kind == Kind.IMAGE, "Imagens") { kind = Kind.IMAGE }
                    AssistChip({ showCats = !showCats }, { Text(if (showCats) "📂 Esconder categorias" else "📂 Categorias" + (if (st.catMatches.isNotEmpty()) " (${st.catMatches.size})" else "")) })
                    AssistChip({ st.setFilterByName(!lib.settings.filterByName) }, { Text(if (lib.settings.filterByName) "🎯 Só nomes parecidos" else "🎯 Tudo do site") })
                    AssistChip({ st.setSearchAuthor(!lib.settings.searchAuthor) }, { Text(if (lib.settings.searchAuthor) "👤 Autor: buscando" else "👤 Autor: não") })
                }
                if (pool.size > 1) {
                    AssistChip({ showSrc = !showSrc }, { Text((if (showSrc) "▴ " else "▾ ") + "🌐 Fontes: " +
                        (if (effective.isEmpty()) "todas" else "${effective.size} de ${pool.size}") + (if (sel == null && favs.isNotEmpty()) " (favoritas)" else "")) })
                    if (showSrc) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Chip(effective.isEmpty(), "🌐 Todas") { sel = emptySet() }
                            pool.forEach { s -> Row(verticalAlignment = Alignment.CenterVertically) {
                                Chip(s.baseUrl in effective, s.name) { sel = if (s.baseUrl in effective) effective - s.baseUrl else effective + s.baseUrl }
                                TextButton({ st.toggleSourceFavorite(s) }) { Text(if (s.favorite) "★" else "☆") }
                            } }
                        }
                        Text("Toque na ☆ para favoritar: as favoritas já vêm marcadas ao abrir a pesquisa.", style = MaterialTheme.typography.labelSmall)
                    }
                }
                if (showCats) {
                    if (st.catMatches.isNotEmpty()) {
                        Text("Combinam com a busca:", style = MaterialTheme.typography.labelMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { st.catMatches.forEach { (s, c) -> AssistChip({ st.browse(s, c) }, { Text("${c.name} · ${s.name}") }) } }
                    }
                    val withCats = vis.filter { it.cats.isNotEmpty() }
                    if (withCats.isEmpty()) Text("Nenhuma categoria ainda. Em Ajustes → Fontes, toque em 📂 Categorias na fonte.")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { withCats.forEach { s -> Chip(catSrc == s.baseUrl, s.name) { catSrc = s.baseUrl } } }
                    withCats.firstOrNull { it.baseUrl == catSrc }?.let { s ->
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { s.cats.forEach { c -> AssistChip({ st.browse(s, c) }, { Text(c.name) }) } }
                    }
                }
                if (vis.isEmpty()) Text("Nenhuma fonte ainda. Vá em Ajustes → Fontes e adicione o link de um site.")
                if (st.resultsLabel.isNotBlank()) Text(st.resultsLabel, style = MaterialTheme.typography.labelLarge)
                if (st.searchInfo.isNotBlank()) Text(st.searchInfo, style = MaterialTheme.typography.labelSmall)
                if (!st.busy && !st.loadingMore && st.resultsLabel.isNotBlank() && shown.isEmpty()) Text("Nenhum resultado.")
            }
        }
        // barra de pesquisa: sempre no topo
        Column(Modifier.onSizeChanged { pinnedPx = it.height.toFloat() }.background(MaterialTheme.colorScheme.background)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(q, { q = it }, Modifier.weight(1f), label = { Text(if (tagMode) "Tag (ex.: Ação)" else "Nome, autor ou categoria") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { go() }))
                FilterChip(tagMode, { tagMode = !tagMode }, { Text("🏷 Tag") }, Modifier.padding(horizontal = 4.dp))
                Button({ go() }, enabled = !st.busy) { Text("🔎") }
            }
            if (st.busy || st.loadingMore) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }
}

/** Uma linha da busca: o nome do link de origem em cima e, embaixo, os resultados numa roleta horizontal (puxe para a esquerda). */
@Composable fun SourceRow(st: AppState, lib: Library, s: Source, hits: List<Hit>, libUrls: Set<String>, onAuthor: (String) -> Unit) {
    val pos = st.rowPos[s.baseUrl]
    val state = rememberLazyListState(pos?.first ?: 0, pos?.second ?: 0)
    DisposableEffect(s.baseUrl) { onDispose { st.rowPos[s.baseUrl] = state.firstVisibleItemIndex to state.firstVisibleItemScrollOffset } }
    // chegou perto do fim da roleta: carrega mais páginas desta fonte
    LaunchedEffect(state, hits.size, st.moreTick) {
        snapshotFlow { state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.distinctUntilChanged()
            .collect { last -> if (hits.isNotEmpty() && last >= hits.size - 3) st.loadMore(s.baseUrl) }
    }
    Column {
        Row(Modifier.fillMaxWidth().clickable { st.expanded = s.baseUrl }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(s.name, Modifier.weight(1f), maxLines = 1, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            Text("${hits.size} ›", style = MaterialTheme.typography.labelMedium)
        }
        HorizontalDivider()
        LazyRow(state = state, horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(top = 8.dp)) {
            items(hits, key = { it.pageUrl }) { h ->
                val k = h.kind ?: s.kind
                HitCard(st, s, h, h.pageUrl in libUrls, lib.settings.showAdult && (h.adult || s.adult), Modifier.width(if (k == Kind.VIDEO) 190.dp else 120.dp), onAuthor)
            }
        }
    }
}

/** Bloco grande: miniatura em destaque, bom para ver mais opções em menos espaço. */
@Composable fun HitCard(st: AppState, s: Source, h: Hit, inLib: Boolean = false, tag: Boolean = false, modifier: Modifier = Modifier, onAuthor: (String) -> Unit = {}) {
    Column(modifier.clickable { st.viewing = Item(h.pageUrl, s.baseUrl, h.title, h.thumb, h.kind ?: s.kind, s.adult || h.adult, author = h.author ?: "") }) {
        Thumb(h.thumb, h.title, Modifier.fillMaxWidth().aspectRatio(if ((h.kind ?: s.kind) == Kind.VIDEO) 16 / 9f else 0.72f).clip(RoundedCornerShape(8.dp)))
        Text(h.title, maxLines = 2, style = MaterialTheme.typography.bodySmall)
        h.author?.let { a -> Text("✍ $a", Modifier.clickable { onAuthor(a) }, maxLines = 1, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary) }
        if (inLib) Text("✓ Na biblioteca", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        if (tag) NsfwTag()
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(s.name, Modifier.weight(1f), maxLines = 1, style = MaterialTheme.typography.labelSmall)
            TextButton({ st.picker = PickerReq(emptyList()) { c -> st.saveHit(s, h, c) } }) { Text("＋") } }
    }
}

@Composable fun HitRow(st: AppState, s: Source, h: Hit, inLib: Boolean = false, tag: Boolean = false, onAuthor: (String) -> Unit = {}) {
    Column {
        ListItem(leadingContent = { Thumb(h.thumb, null, Modifier.size(56.dp).clip(RoundedCornerShape(6.dp))) },
            headlineContent = { Text(h.title, maxLines = 2) },
            supportingContent = { Column {
                h.author?.let { a -> Text("✍ $a", Modifier.clickable { onAuthor(a) }, color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.labelMedium) }
                Row(verticalAlignment = Alignment.CenterVertically) { Text(s.name + (if (inLib) " · ✓ Na biblioteca" else "")); if (tag) { Spacer(Modifier.width(6.dp)); NsfwTag() } }
            } })
        Row { TextButton({ st.viewing = Item(h.pageUrl, s.baseUrl, h.title, h.thumb, h.kind ?: s.kind, s.adult || h.adult, author = h.author ?: "") }) { Text("▶ Ver") }
            TextButton({ st.picker = PickerReq(emptyList()) { c -> st.saveHit(s, h, c) } }) { Text("＋ Salvar") } }
    }
}

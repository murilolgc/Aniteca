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
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable fun SearchTab(st: AppState, lib: Library) {
    var q by st::searchQ; var kind by st::searchKind   // Anime ou Mangá: só as fontes desse tipo entram na busca (guardados no AppState: não se perdem ao trocar de aba)
    var showCats by remember { mutableStateOf(false) }; var catSrc by remember { mutableStateOf<String?>(null) }
    var pinnedOnly by remember { mutableStateOf(true) }      // 📌 Fixado = só as fontes favoritas (se não houver nenhuma, vale como "Todas")
    var onlyResults by remember { mutableStateOf(false) }    // "Há resultados" = esconde as fontes que não devolveram nada
    val kindScroll = rememberScrollState(); val srcScroll = rememberScrollState(); val typeScroll = rememberScrollState()
    var tagMode by st::searchTagMode   // pesquisar só pela TAG (gênero)
    var showFilters by remember { mutableStateOf(false) }
    val vis = lib.sources.filter { lib.settings.showAdult || !it.adult }
    val pool = vis.filter { it.has(kind) }
    val favs = pool.filter { it.favorite }.map { it.baseUrl }.toSet()
    val effective: Set<String> = if (pinnedOnly && favs.isNotEmpty()) favs else emptySet()   // vazio = todas as fontes do tipo
    val tick = st.loginTick
    val loggedPool = if (tick >= 0) pool.filter { (effective.isEmpty() || it.baseUrl in effective) && st.backend.hasCookie(it.baseUrl) } else emptyList()
    val filtersOn = tagMode
    val grid = lib.settings.gridView
    val libUrls = remember(lib.items) { lib.items.map { it.pageUrl }.toSet() }
    // nomes para completar: pesquisas recentes, biblioteca, o que já foi aberto e o que apareceu na busca
    val suggPool = remember(lib.settings.searchHistory, lib.items, lib.seen, st.results.size) {
        (lib.settings.searchHistory + lib.items.map { it.title } + lib.seen.map { it.title } + st.results.map { it.second.title }).filter { it.isNotBlank() }.distinct() }
    val shown = st.results.filter { (s, h) -> (lib.settings.showAdult || !h.adult) && hitFits(s, h, kind) }
        .map { (s, h) -> s to (if (h.kind == null && s.kindList.size > 1) h.copy(kind = kind) else h) }   // fonte de vários tipos: o resultado sem tipo vale para a aba em que está
    val rowSrcs: List<Source> = if (st.searchedSources.isNotEmpty()) st.searchedSources.filter { it.has(kind) } else shown.map { it.first }.distinctBy { it.baseUrl }
    val bySource = remember(shown, rowSrcs, onlyResults) {
        val g = shown.groupBy { it.first.baseUrl }
        rowSrcs.map { s -> s to (g[s.baseUrl]?.map { it.second } ?: emptyList()) }.filter { !onlyResults || it.second.isNotEmpty() } }
    val focus = LocalFocusManager.current
    val expanded = st.expanded
    PlatformBackHandler(expanded != null) { st.closeExpanded() }
    val rowsState = rememberLazyListState(st.rowsPos.first, st.rowsPos.second)
    DisposableEffect(Unit) { onDispose { st.rowsPos = rowsState.firstVisibleItemIndex to rowsState.firstVisibleItemScrollOffset } }
    val gridState = rememberLazyGridState(); val listState = rememberLazyListState()
    val go = { if (q.isNotBlank()) { focus.clearFocus(); st.rememberQuery(q)
        val ex = st.expanded   // dentro de uma fonte aberta: a pesquisa vale só para ela e você continua na tela dela
        if (ex != null) st.searchInSource(ex, q.trim(), kind, tagMode)
        else if (tagMode) st.searchTag(q.trim(), effective, kind) else st.search(q, kind, effective) } }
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
    LaunchedEffect(expanded) {
        gridState.scrollToItem(0); listState.scrollToItem(0); hidden = false
        lib.sources.firstOrNull { it.baseUrl == expanded }?.let { s -> if (!s.has(kind)) kind = s.kindList.first() }   // a fonte aberta sempre aparece, mesmo que o tipo escolhido fosse outro
    }
    val xs = if (expanded != null) shown.filter { it.first.baseUrl == expanded } else emptyList()
    // tela ampliada de uma fonte: continua carregando as páginas só dela enquanto você desce
    LaunchedEffect(expanded, grid, xs.size, st.moreTick) {
        if (expanded != null) snapshotFlow { (if (grid) gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index else listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index) ?: 0 }
            .distinctUntilChanged().collect { last -> if (xs.isNotEmpty() && last >= xs.size - 4) st.loadMore(expanded) }
    }
    if (showFilters) ModalBottomSheet({ showFilters = false }) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 28.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Filtros da busca", style = MaterialTheme.typography.titleMedium)
                Row(Modifier.horizontalScroll(kindScroll), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(tagMode, { tagMode = !tagMode }, { Text("🏷 Buscar por tag") })
                    AssistChip({ showCats = !showCats }, { Text(if (showCats) "📂 Esconder" else "📂 Categorias" + (if (st.catMatches.isNotEmpty()) " (${st.catMatches.size})" else "")) })
                    AssistChip({ st.setFilterByName(!lib.settings.filterByName) }, { Text(if (lib.settings.filterByName) "🎯 Só nomes parecidos" else "🎯 Tudo do site") })
                    AssistChip({ st.setSearchAuthor(!lib.settings.searchAuthor) }, { Text(if (lib.settings.searchAuthor) "👤 Autor: buscando" else "👤 Autor: não") })
                }
                if (showCats) {
                    if (st.catMatches.isNotEmpty()) {
                        Text("Combinam com a busca:", style = MaterialTheme.typography.labelMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { st.catMatches.forEach { (s, c) -> AssistChip({ st.browse(s, c) }, { Text("${c.name} · ${s.name}") }) } }
                    }
                    val withCats = pool.filter { it.cats.isNotEmpty() }
                    if (withCats.isEmpty()) Text("Nenhuma categoria ainda. Em Ajustes → Fontes, toque em 📂 Categorias na fonte.")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { withCats.forEach { s -> Chip(catSrc == s.baseUrl, s.name) { catSrc = s.baseUrl } } }
                    withCats.firstOrNull { it.baseUrl == catSrc }?.let { s ->
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { s.cats.forEach { c -> AssistChip({ st.browse(s, c) }, { Text(c.name) }) } }
                    }
                }
        }
    }
    Box(Modifier.fillMaxSize().clipToBounds().nestedScroll(conn)) {
        val topPad = with(density) { (pinnedPx + collPx).toDp() }
        if (expanded == null) {
            LazyColumn(Modifier.fillMaxSize(), state = rowsState, contentPadding = PaddingValues(top = topPad, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                items(bySource, key = { it.first.baseUrl }) { (s, hits) -> SourceRow(st, lib, s, hits, libUrls, s.baseUrl in st.doneSources) }
            }
        } else if (grid) LazyVerticalGrid(GridCells.Adaptive(150.dp), Modifier.fillMaxSize(), state = gridState, contentPadding = PaddingValues(top = topPad),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            gridItems(xs, key = { it.first.baseUrl + "|" + it.second.pageUrl }) { (s, h) -> HitCard(st, s, h, h.pageUrl in libUrls, lib.settings.showAdult && (h.adult || s.adult), Modifier) }
        } else LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(top = topPad)) {
            items(xs, key = { it.first.baseUrl + "|" + it.second.pageUrl }) { (s, h) -> HitRow(st, s, h, h.pageUrl in libUrls, lib.settings.showAdult && (h.adult || s.adult)) }
        }
        // parte que recolhe (abaixo da barra)
        Column(Modifier.onSizeChanged { collPx = it.height.toFloat() }.offset { IntOffset(0, (pinnedPx - frac * collPx).roundToInt()) }
            .background(MaterialTheme.colorScheme.background)) {
            if (expanded != null) {
                val src = lib.sources.firstOrNull { it.baseUrl == expanded }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton({ st.closeExpanded() }) { Text("← Voltar") }
                    Column(Modifier.weight(1f)) {
                        Text(src?.name ?: "", maxLines = 1, style = MaterialTheme.typography.titleMedium)
                        Text("${xs.size} resultado(s)" + (if (st.loadingMore) " · carregando mais…" else ""), style = MaterialTheme.typography.labelSmall)
                    }
                    AssistChip({ st.setGridView(!grid) }, { Text(if (grid) "☰ Lista" else "▦ Blocos") })
                }
            } else {
                if (vis.isEmpty()) Text("Nenhuma fonte ainda. Vá em Ajustes → Fontes e adicione o link de um site.")
                else if (pool.isEmpty()) Text("Nenhuma fonte de ${kindLabel(kind)} ainda. Em Ajustes → Fontes, escolha o tipo de cada fonte.")
                if (st.resultsLabel.isNotBlank()) Text(st.resultsLabel, style = MaterialTheme.typography.labelLarge)
                if (st.searchInfo.isNotBlank()) Text(st.searchInfo, style = MaterialTheme.typography.labelSmall)
                if (!st.busy && !st.loadingMore && st.resultsLabel.isNotBlank() && bySource.isEmpty()) Text("Nenhum resultado.")
            }
        }
        // barra de pesquisa: sempre no topo
        Column(Modifier.onSizeChanged { pinnedPx = it.height.toFloat() }.background(MaterialTheme.colorScheme.background)) {
            if (expanded == null) Row(Modifier.fillMaxWidth().horizontalScroll(typeScroll), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                listOf(Kind.VIDEO, Kind.COMIC).forEach { k ->
                    Chip(kind == k, kindLabel(k)) { if (kind != k) { kind = k; st.closeExpanded(); if (q.isNotBlank()) go() } }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                AutoCompleteField(q, { q = it }, if (tagMode) emptyList() else suggPool, Modifier.weight(1f),
                    label = { Text(if (expanded != null) "Buscar só em " + (lib.sources.firstOrNull { it.baseUrl == expanded }?.name ?: "esta fonte") else if (tagMode) "Tag (ex.: Ação)" else "Nome, autor ou categoria") }, onSearch = { go() })
                IconButton({ showFilters = true }) { BadgedBox(badge = { if (filtersOn) Badge() }) { Text("☰", style = MaterialTheme.typography.titleLarge) } }
                Button({ go() }, Modifier.padding(start = 2.dp), enabled = !st.busy) { Text("🔎") }
            }
            if (st.busy || st.loadingMore) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (expanded == null) Row(Modifier.fillMaxWidth().horizontalScroll(srcScroll), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Chip(pinnedOnly, "📌 Fixado") { pinnedOnly = true }
                Chip(!pinnedOnly, "Todas") { pinnedOnly = false }
                Chip(onlyResults, "Há resultados") { onlyResults = !onlyResults }
            }
        }
    }
}

/** Uma linha da busca: o nome do link de origem em cima e, embaixo, os resultados numa roleta horizontal (puxe para a esquerda). */
@Composable fun SourceRow(st: AppState, lib: Library, s: Source, hits: List<Hit>, libUrls: Set<String>, done: Boolean = true) {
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
            Text((if (hits.isEmpty()) "" else "${hits.size} ") + "›", style = MaterialTheme.typography.labelMedium)
        }
        HorizontalDivider()
        if (hits.isEmpty()) Text(if (done) "Sem resultados" else "Pesquisando…", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        else LazyRow(state = state, horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(top = 8.dp)) {
            items(hits, key = { it.pageUrl }) { h ->
                val k = effKind(s, h)
                HitCard(st, s, h, h.pageUrl in libUrls, lib.settings.showAdult && (h.adult || s.adult), Modifier.width(if (k == Kind.VIDEO) 190.dp else 120.dp))
            }
        }
    }
}

/** Bloco grande: miniatura em destaque, bom para ver mais opções em menos espaço. */
@Composable fun HitCard(st: AppState, s: Source, h: Hit, inLib: Boolean = false, tag: Boolean = false, modifier: Modifier = Modifier) {
    val copy = rememberAuthorCopy(st)
    Column(modifier.clickable { st.viewing = Item(h.pageUrl, s.baseUrl, h.title, h.thumb, effKind(s, h), s.adult || h.adult, author = h.author ?: "") }) {
        Box {
            Thumb(h.thumb, h.title, Modifier.fillMaxWidth().aspectRatio(if (effKind(s, h) == Kind.VIDEO) 16 / 9f else 0.72f).clip(RoundedCornerShape(8.dp)))
            // nota da comunidade quando o nome é de uma obra já reconhecida (mesmo nome ou variação dele)
            Ratings.badgeFor(h.title)?.let { b ->
                Text(b, Modifier.align(Alignment.TopEnd).padding(4.dp).background(Color(0xB3000000), RoundedCornerShape(6.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
                    color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelSmall)
            }
        }
        Text(h.title, maxLines = 2, style = MaterialTheme.typography.bodySmall)
        h.author?.takeIf { it.isNotBlank() }?.let { a -> AuthorLine(a, copy, style = MaterialTheme.typography.labelSmall) }
        if (inLib) Text("✓ Na biblioteca", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        if (tag) NsfwTag()
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(s.name, Modifier.weight(1f), maxLines = 1, style = MaterialTheme.typography.labelSmall)
            TextButton({ st.picker = PickerReq(emptyList(), effKind(s, h)) { c -> st.saveHit(s, h, c) } }) { Text("＋") } }
    }
}

@Composable fun HitRow(st: AppState, s: Source, h: Hit, inLib: Boolean = false, tag: Boolean = false) {
    val copy = rememberAuthorCopy(st)
    Column {
        ListItem(colors = liClear(), leadingContent = { Thumb(h.thumb, null, Modifier.size(56.dp).clip(RoundedCornerShape(6.dp))) },
            headlineContent = { Text(h.title + (Ratings.badgeFor(h.title)?.let { "   $it" } ?: ""), maxLines = 2) },
            supportingContent = { Column {
                h.author?.takeIf { it.isNotBlank() }?.let { a -> AuthorLine(a, copy) }
                Row(verticalAlignment = Alignment.CenterVertically) { Text(s.name + (if (inLib) " · ✓ Na biblioteca" else "")); if (tag) { Spacer(Modifier.width(6.dp)); NsfwTag() } }
            } })
        Row { TextButton({ st.viewing = Item(h.pageUrl, s.baseUrl, h.title, h.thumb, effKind(s, h), s.adult || h.adult, author = h.author ?: "") }) { Text("▶ Ver") }
            TextButton({ st.picker = PickerReq(emptyList(), effKind(s, h)) { c -> st.saveHit(s, h, c) } }) { Text("＋ Salvar") } }
    }
}

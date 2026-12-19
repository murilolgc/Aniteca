package app.midiahub
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.runtime.snapshots.SnapshotStateList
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
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.roundToInt

/** Fitinha laranja "Novo": entrou episódio/capítulo/página depois que o item foi adquirido. */
@Composable fun NewRibbon(modifier: Modifier = Modifier) =
    Text("Novo", modifier.background(Color(0xFFD97757), RoundedCornerShape(bottomEnd = 8.dp)).padding(horizontal = 9.dp, vertical = 2.dp),
        color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)

/** Biblioteca (um botão só embaixo): botões de Animes e Mangás no topo; categorias e filtros recolhidos. */
@Composable fun LibraryScreen(st: AppState, lib: Library, cl: Map<String, String>) {
    if (LocalAniyomi.current) { AniyomiLibraryScreen(st, lib, cl); return }   // tema "Aniteca": biblioteca no estilo do Aniyomi
    val type = lib.settings.libraryType.coerceIn(0, 1)
    var filters by remember { mutableStateOf(false) }
    var libQ by remember { mutableStateOf("") }; var searching by remember { mutableStateOf(false) }   // só o 🔎 no topo; a barra abre ao tocar (como no tema Aniteca)
    val libPool = remember(lib.items, type) { lib.items.filter { lib.visible(it) && it.kind == listOf(Kind.VIDEO, Kind.COMIC)[type] }
        .flatMap { listOf(it.title, it.author) }.filter { it.isNotBlank() }.distinct() }
    LaunchedEffect(Unit) { st.checkNew() }   // olha se há episódios/páginas novos (aos poucos, sem travar)
    val selected = remember { mutableStateListOf<String>() }
    var visible by remember { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(type) { selected.clear() }
    PlatformBackHandler(selected.isNotEmpty() || searching) { if (selected.isNotEmpty()) selected.clear() else { searching = false; libQ = "" } }
    val kindNow = listOf(Kind.VIDEO, Kind.COMIC)[type]
    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
        if (selected.isNotEmpty()) SelectionHeader(selected, visible)
        else if (searching) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ searching = false; libQ = "" }) { Text("←", fontSize = 22.sp) }
            AutoCompleteField(libQ, { libQ = it }, libPool, Modifier.weight(1f), placeholder = { Text("Pesquisar (nome, autor ou tag)") },
                trailing = { if (libQ.isNotEmpty()) TextButton({ libQ = "" }, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("✕") } })
        }
        else Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(R.drawable.aniteca_logo), "Aniteca", Modifier.size(38.dp))
            listOf("Animes", "Mangás").forEachIndexed { i, t ->
                if (type == i) Button({ st.setLibType(i) }, Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 4.dp)) { Text(t, maxLines = 1) }
                else OutlinedButton({ st.setLibType(i) }, Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 4.dp)) { Text(t, maxLines = 1) }
            }
            IconButton({ searching = true }) { Text("🔎", fontSize = 20.sp) }
            TextButton({ filters = !filters }) { Text(if (filters) "⋯▴" else "⋯") }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Chip(lib.settings.groupSimilar, "🗂 Agrupar semelhantes") { st.setGroupSimilar(!lib.settings.groupSimilar) }
            if (st.analysisMsg.isNotBlank()) Text(st.analysisMsg, Modifier.padding(start = 8.dp), style = MaterialTheme.typography.labelSmall)
        }
        Box(Modifier.weight(1f)) {
            LibraryTab(st, lib, kindNow, filters, cl, libQ, selected) { visible = it }
        }
    }
    if (selected.isNotEmpty()) SelectionBar(st, lib, selected, kindNow, Modifier.align(Alignment.BottomCenter))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable fun LibraryTab(st: AppState, lib: Library, kind: Kind, showFilters: Boolean, cl: Map<String, String>, query: String = "",
                           selected: SnapshotStateList<String>? = null, favOnly: Boolean = false, newOnly: Boolean = false, onItems: ((List<String>) -> Unit)? = null) {
    var catSel by remember { mutableStateOf(lib.settings.libraryCat.let { c ->
        if ((c.startsWith("c:") && lib.categories.none { it.name == c.drop(2) }) || (c == "nsfw" && !lib.settings.showAdult)) "all" else c }) }
    val setCat: (String) -> Unit = { v -> catSel = v; st.setLibCat(v) }
    var newCat by remember { mutableStateOf(false) }; var nName by remember { mutableStateOf("") }; var nNsfw by remember { mutableStateOf(false) }
    var editCat by remember { mutableStateOf<Category?>(null) }; var delCat by remember { mutableStateOf<String?>(null) }
    val grid = lib.settings.libraryGrid
    val sort = lib.settings.librarySort
    val computed = remember(lib.items, lib.progress, lib.categories, lib.settings.showAdult, lib.settings.libraryDl, lib.settings.groupSimilar, sort, kind, catSel, query, favOnly, newOnly, cl) {
    val base = lib.items.filter { lib.visible(it) && it.kind == kind }.filter {
        when {
            catSel == "all" -> true                           // todas as categorias do tipo (o +18 só aparece com o +18 ligado, com a tag NSFW)
            catSel == "none" -> !lib.isAdult(it) && it.categories.isEmpty()
            catSel == "nsfw" -> lib.isAdult(it)
            catSel == "fav" -> it.fav
            catSel.startsWith("c:") -> catSel.drop(2) in it.categories
            else -> true } }.filter {
        when (lib.settings.libraryDl) { "DL" -> it.localPath != null; "NOT" -> it.localPath == null; else -> true } }.filter { (!favOnly || it.fav) && (!newOnly || it.hasNew()) }.filter {
        val qn = Rel.norm(query).trim()
        qn.isEmpty() || Rel.norm(it.title).contains(qn) || Rel.norm(it.author).contains(qn) || it.tags.any { t -> Rel.norm(t.name).contains(qn) } }
    base to buildEntries(lib, base, sort, group = true, cl = cl)
    }
    val base = computed.first; val entries = computed.second
    val baseUrls = remember(base) { base.map { it.pageUrl } }
    // "Favoritos" e "Sem categoria" só aparecem quando existe algo nelas
    val hasFav = remember(lib.items, lib.settings.showAdult, kind) { lib.items.any { it.kind == kind && lib.visible(it) && it.fav } }
    val hasNone = remember(lib.items, lib.categories, lib.settings.showAdult, kind) { lib.items.any { it.kind == kind && lib.visible(it) && !lib.isAdult(it) && it.categories.isEmpty() } }
    LaunchedEffect(hasFav, hasNone, catSel) { if ((catSel == "fav" && !hasFav) || (catSel == "none" && !hasNone)) setCat("all") }
    SideEffect { onItems?.invoke(baseUrls) }
    val cats = lib.categories.filter { (lib.settings.showAdult || !it.nsfw) && (it.kind == null || it.kind == kind) }
    val header: @Composable () -> Unit = {
        if (LocalAniyomi.current && catSel.startsWith("c:")) Row {
            TextButton({ editCat = lib.categories.firstOrNull { it.name == catSel.drop(2) } }) { Text("✎ Editar \"${catSel.drop(2)}\"") }
            TextButton({ delCat = catSel.drop(2) }) { Text("🗑 Excluir") }
        }
        if (showFilters) Column {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Chip(sort == "LAST_SEEN", "🕘 Último visto") { st.setLibrarySort("LAST_SEEN") }
                Chip(sort == "ADDED", "🆕 Adicionados") { st.setLibrarySort("ADDED") }
                Chip(sort == "AZ", "A–Z") { st.setLibrarySort("AZ") }
                Chip(sort == "ZA", "Z–A") { st.setLibrarySort("ZA") }
                AssistChip({ st.setLibraryGrid(!grid) }, { Text(if (grid) "☰ Lista" else "▦ Blocos") })
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Chip(lib.settings.libraryDl == "ALL", "Baixados e online") { st.setLibraryDl("ALL") }
                Chip(lib.settings.libraryDl == "DL", "📱 Só baixados") { st.setLibraryDl("DL") }
                Chip(lib.settings.libraryDl == "NOT", "☁ Só não baixados") { st.setLibraryDl("NOT") }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Chip(catSel == "all", "Todas") { setCat("all") }; if (hasNone) Chip(catSel == "none", "Sem categoria") { setCat("none") }; if (hasFav) Chip(catSel == "fav", "❤ Favoritos") { setCat("fav") }
                cats.forEach { c -> Chip(catSel == "c:${c.name}", c.name) { setCat("c:${c.name}") } }
                if (lib.settings.showAdult) Chip(catSel == "nsfw", "NSFW") { setCat("nsfw") }
                AssistChip({ newCat = true }, { Text("＋ Categoria") }) }
            if (catSel.startsWith("c:")) Row {
                TextButton({ editCat = lib.categories.firstOrNull { it.name == catSel.drop(2) } }) { Text("✎ Editar \"${catSel.drop(2)}\"") }
                TextButton({ delCat = catSel.drop(2) }) { Text("🗑 Excluir") }
            }
        }
    }
    val aniy = LocalAniyomi.current
    Column(Modifier.fillMaxSize()) {
    if (aniy) AniyomiCatTabs(catSel, cats, lib.settings.showAdult, hasFav, hasNone, setCat) { newCat = true }
    Box(Modifier.weight(1f)) {
    if (grid) LazyVerticalGrid(GridCells.Adaptive(if (aniy) 110.dp else 150.dp), Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(if (aniy) 6.dp else 8.dp), verticalArrangement = Arrangement.spacedBy(if (aniy) 6.dp else 8.dp)) {
        item(span = { GridItemSpan(maxLineSpan) }) { header() }
        gridItems(entries, key = { it.key }) { e -> when (e) { is Single -> LibCard(st, lib, e.item, selected); is Group -> GroupCard(st, lib, e, selected) } }
    } else LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item { header() }
        items(entries, key = { it.key }) { e -> when (e) { is Single -> LibRow(st, lib, e.item, selected); is Group -> GroupRow(st, lib, e, selected) } }
    }
    }
    }
    if (newCat) AlertDialog({ newCat = false }, title = { Text("Nova categoria") },
        text = { Column { OutlinedTextField(nName, { nName = it }, label = { Text("Nome") }, singleLine = true)
            if (lib.settings.showAdult) Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(nNsfw, { nNsfw = it }); Text("Categoria NSFW") } } },
        confirmButton = { TextButton({ st.addCategory(nName, nNsfw, kind); nName = ""; nNsfw = false; newCat = false }) { Text("Criar") } },
        dismissButton = { TextButton({ newCat = false }) { Text("Cancelar") } })
    editCat?.let { c -> EditCategoryDialog(st, c, { old, new -> if (catSel == "c:$old") setCat("c:$new") }) { editCat = null } }
    delCat?.let { n -> ConfirmDeleteCategory(st, n, { setCat("all") }) { delCat = null } }
}

/** Etiqueta que marca conteúdo +18 (aparece só com o +18 ligado). */
@Composable fun NsfwTag() = Text("NSFW", Modifier.background(MaterialTheme.colorScheme.errorContainer, RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onErrorContainer)

/** Linha de estado: onde parou (minuto/página), duração, e se já viu/leu por completo. */
@Composable fun StatusLine(s: Status?, modifier: Modifier = Modifier) {
    if (s == null) return
    Column(modifier) {
        Text(s.label, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall, color = if (s.done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary)
        s.frac?.let { f -> LinearProgressIndicator(progress = { f }, modifier = Modifier.fillMaxWidth().height(3.dp)) }
    }
}

fun doneEntry(st: AppState, i: Item, status: Status?): Pair<String, () -> Unit> =
    (if (status?.done == true) "○ Marcar como não visto/lido" else "✓ Marcar como visto/lido") to { st.setDone(i.pageUrl, status?.done != true) }

/** Capas em camadas, como uma pasta: a do "1" na frente e as seguintes aparecendo por trás. */
@Composable fun StackedCover(covers: List<Any?>, aspect: Float, modifier: Modifier = Modifier) {
    val n = minOf(3, maxOf(1, covers.size)); val step = 8.dp
    Box(modifier.fillMaxWidth().aspectRatio(aspect)) {
        for (idx in n - 1 downTo 0) {
            Thumb(covers.getOrNull(idx), null, Modifier.fillMaxSize()
                .padding(start = step * idx, bottom = step * idx, end = step * (n - 1 - idx), top = step * (n - 1 - idx))
                .clip(RoundedCornerShape(8.dp)).border(1.dp, Color(0x88000000), RoundedCornerShape(8.dp)))
        }
    }
}

/**
 * Capa de um item da biblioteca. Ordem: imagem baixada (mangá, offline) → capa do site → quadro do vídeo baixado.
 * Vídeo baixado NÃO é imagem: antes ele era passado como se fosse a capa e o espaço ficava em branco. Se a capa do site
 * não abrir (sem internet, link morto), cai para o quadro do vídeo baixado.
 */
@Composable fun ItemCover(st: AppState, i: Item, desc: String?, modifier: Modifier = Modifier, badge: Boolean = true) {
    if (badge) LaunchedEffect(i.pageUrl) { Ratings.request(i) }   // procura a nota (MyAnimeList/IMDb) aos poucos, em segundo plano
    val local = remember(i.localPath) { i.localPath?.let { st.backend.firstLocalImage(it) } }
    val thumb = i.thumb?.takeIf { it.isNotBlank() }
    var failed by remember(thumb, local) { mutableStateOf(false) }
    val frame by produceState<Any?>(null, i.localPath, local == null && (thumb == null || failed)) {
        value = if (local == null && (thumb == null || failed)) i.localPath?.let { p -> kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { st.backend.videoFrame(p) } } else null
    }
    val model: Any? = local ?: (if (failed) frame else thumb ?: frame)
    Box(modifier.background(Color(0xFF1E1E22))) {
        AsyncImage(model, desc, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, onError = { if (model === thumb) failed = true })
        if (badge) Ratings.badge(i)?.let { b ->
            Text(b, Modifier.align(Alignment.TopEnd).padding(3.dp).background(Color(0xB3000000), RoundedCornerShape(6.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
                color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelSmall)
        }
    }
}

private fun coversOf(st: AppState, items: List<Item>): List<Any?> = items.take(3).map { i -> i.localPath?.let { st.backend.firstLocalImage(it) } ?: i.thumb }

/** Bloco grande da biblioteca: imagem em destaque, toque para abrir. */
/** Etiqueta pequena no canto da capa (estilo Aniyomi). */
@Composable fun CoverBadge(text: String, bg: Color, fg: Color) =
    Text(text, Modifier.background(bg, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 1.dp), color = fg, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelSmall)

/** Título sobre a capa, com degradê escuro embaixo (estilo Aniyomi). */
@Composable fun BoxScope.CoverTitle(text: String) =
    Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
        .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Transparent, Color(0xDD000000))))
        .padding(start = 6.dp, end = 6.dp, top = 28.dp, bottom = 6.dp)) {
        Text(text, maxLines = 2, color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge) }

/** Cartão da biblioteca no tema "Aniteca": capa vertical com título sobre a imagem e etiquetas; as funções (baixar, menu, progresso) ficam numa linha fina embaixo. */
@OptIn(ExperimentalFoundationApi::class)
@Composable fun AniyomiLibCard(st: AppState, lib: Library, i: Item, selected: SnapshotStateList<String>? = null) {
    val status = libStatus(lib, i)
    val isSel = selected?.contains(i.pageUrl) == true
    val toggle = { if (selected != null) { if (!selected.remove(i.pageUrl)) selected.add(i.pageUrl) } }
    Column {
        Box(Modifier.fillMaxWidth().aspectRatio(2 / 3f).clip(RoundedCornerShape(6.dp))
            .then(if (isSel) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(6.dp)) else Modifier)
            .combinedClickable(onClick = { if (selected?.isNotEmpty() == true) toggle() else st.viewing = i }, onLongClick = { toggle() })) {
            ItemCover(st, i, i.title, Modifier.fillMaxSize())
            CoverTitle(i.title)
            Row(Modifier.align(Alignment.TopStart).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                if (isSel) CoverBadge("✓", MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary)
                if (i.hasNew()) CoverBadge("Novo", MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary)
                if (i.localPath != null) CoverBadge("Baixado", MaterialTheme.colorScheme.tertiary, MaterialTheme.colorScheme.onTertiary)
                if (i.dead) CoverBadge("Obsoleto", MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.onError)
            }
            if (lib.settings.showAdult && lib.isAdult(i)) Box(Modifier.align(Alignment.TopEnd).padding(4.dp)) { NsfwTag() }
        }
        StatusLine(status, Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            DownloadButton(st, i)
            CompactMenu(listOf(
                doneEntry(st, i, status),
                "✎ Editar" to { st.editing = i },
                "📁 Categorias" to { st.picker = PickerReq(i.categories, i.kind) { c -> st.setCategories(i, c) } },
                (if (i.adult) "Tirar da área restrita" else "Mover para área restrita") to { st.toggleItemAdult(i) },
                "✖ Remover da biblioteca" to { st.removeItem(i) }))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable fun LibCard(st: AppState, lib: Library, i: Item, selected: SnapshotStateList<String>? = null) {
    if (LocalAniyomi.current) { AniyomiLibCard(st, lib, i, selected); return }
    val status = libStatus(lib, i); val copy = rememberAuthorCopy(st)
    val isSel = selected != null && selected.isNotEmpty() && selected.contains(i.pageUrl)
    val toggle = { if (selected != null) { if (!selected.remove(i.pageUrl)) selected.add(i.pageUrl) } }
    Column(Modifier.then(if (isSel) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(10.dp)) else Modifier)
        .combinedClickable(onClick = { if (selected?.isNotEmpty() == true) toggle() else st.viewing = i }, onLongClick = { toggle() })) {
        Box {
            ItemCover(st, i, i.title,
                Modifier.fillMaxWidth().aspectRatio(if (i.kind == Kind.VIDEO) 16 / 9f else 0.72f).clip(RoundedCornerShape(8.dp)))
            if (i.hasNew()) NewRibbon(Modifier.align(Alignment.TopStart))
            if (i.dead) Box(Modifier.align(Alignment.BottomStart).padding(4.dp)) { CoverBadge("Obsoleto", MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.onError) }
        }
        Text(i.title, maxLines = 2, style = MaterialTheme.typography.bodySmall)
        if (i.author.isNotBlank()) AuthorLine(i.author, copy, style = MaterialTheme.typography.labelSmall)
        if (lib.settings.showAdult && lib.isAdult(i)) NsfwTag()
        Text((if (i.localPath != null) "Baixado" else "Só online") + (if (i.categories.isEmpty()) "" else " · " + i.categories.joinToString()), maxLines = 1, style = MaterialTheme.typography.labelSmall)
        StatusLine(status)
        Row(verticalAlignment = Alignment.CenterVertically) {
            DownloadButton(st, i)
            ItemMenu(listOf(
                doneEntry(st, i, status),
                "✎ Editar" to { st.editing = i },
                "📁 Categorias" to { st.picker = PickerReq(i.categories, i.kind) { c -> st.setCategories(i, c) } },
                (if (i.adult) "Tirar da área restrita" else "Mover para área restrita") to { st.toggleItemAdult(i) },
                "✖ Remover da biblioteca" to { st.removeItem(i) }))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable fun LibRow(st: AppState, lib: Library, i: Item, selected: SnapshotStateList<String>? = null) {
    val status = libStatus(lib, i); val copy = rememberAuthorCopy(st)
    val isSel = selected != null && selected.isNotEmpty() && selected.contains(i.pageUrl)
    val toggle = { if (selected != null) { if (!selected.remove(i.pageUrl)) selected.add(i.pageUrl) } }
    Column(Modifier.then(if (isSel) Modifier.background(MaterialTheme.colorScheme.primaryContainer) else Modifier)
        .combinedClickable(onClick = { if (selected?.isNotEmpty() == true) toggle() }, onLongClick = { toggle() })) {
        ListItem(colors = liClear(), 
            leadingContent = { ItemCover(st, i, null, Modifier.size(56.dp).clip(RoundedCornerShape(6.dp)), badge = false) },
            headlineContent = { Text(i.title, maxLines = 2) },
            supportingContent = { Column {
                if (i.hasNew()) NewRibbon()
                if (i.dead) CoverBadge("Obsoleto", MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.onError)
                if (i.author.isNotBlank()) AuthorLine(i.author, copy)
                if (lib.settings.showAdult && lib.isAdult(i)) NsfwTag()
                Text((if (i.localPath != null) "Baixado" else "Só online") + " · " + i.categories.joinToString().ifBlank { "Sem categoria" }); StatusLine(status) } })
        FlowRow { TextButton({ st.viewing = i }) { Text("▶ Abrir") }
            DownloadButton(st, i)
            TextButton({ st.picker = PickerReq(i.categories, i.kind) { c -> st.setCategories(i, c) } }) { Text("📁 Categorias") }
            ItemMenu(listOf(
                doneEntry(st, i, status),
                "✎ Editar" to { st.editing = i },
                (if (i.adult) "Tirar da área restrita" else "Mover para área restrita") to { st.toggleItemAdult(i) }))
            TextButton({ st.removeItem(i) }) { Text("✖ Remover") } }
    }
}

/** Marca (ou desmarca) de uma vez todos os itens de um grupo: assim a categoria e a exclusão valem para o grupo inteiro. */
fun toggleGroup(selected: SnapshotStateList<String>?, g: Group) {
    if (selected == null) return
    val urls = g.items.map { it.pageUrl }
    if (urls.all { it in selected }) selected.removeAll(urls.toSet()) else urls.forEach { if (it !in selected) selected.add(it) }
}

/** Série detectada (continuações): capas em camadas, contagem, onde parou e o próximo a ver/ler. Segurar seleciona o grupo todo. */
@OptIn(ExperimentalFoundationApi::class)
@Composable fun GroupCard(st: AppState, lib: Library, g: Group, selected: SnapshotStateList<String>? = null) {
    val gi = groupInfo(lib, g)
    val k = g.items.first().kind
    val isSel = selected != null && g.items.isNotEmpty() && g.items.all { selected.contains(it.pageUrl) }
    val click: () -> Unit = { if (selected?.isNotEmpty() == true) toggleGroup(selected, g) else st.groupKey = g.sKey }
    if (LocalAniyomi.current) {
        Column(Modifier.combinedClickable(onClick = click, onLongClick = { toggleGroup(selected, g) })) {
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp))
                .then(if (isSel) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(6.dp)) else Modifier)) {
                StackedCover(coversOf(st, g.items), 2 / 3f)
                CoverTitle("📚 " + g.base)
                Row(Modifier.align(Alignment.TopStart).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (isSel) CoverBadge("✓", MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary)
                    if (g.items.any { it.hasNew() }) CoverBadge("Novo", MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary)
                    CoverBadge("${g.items.size}", MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
                }
            }
            StatusLine(gi.status)
            gi.next?.let { Text("Continuar: $it", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, maxLines = 1) }
        }
        return
    }
    Column(Modifier.then(if (isSel) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(10.dp)) else Modifier)
        .combinedClickable(onClick = click, onLongClick = { toggleGroup(selected, g) })) {
        Box {
            StackedCover(coversOf(st, g.items), if (k == Kind.VIDEO) 16 / 9f else 0.72f)
            if (g.items.any { it.hasNew() }) NewRibbon(Modifier.align(Alignment.TopStart))
        }
        Text("📚 " + g.base, maxLines = 2, style = MaterialTheme.typography.bodySmall)
        Text("${g.items.size} " + (if (k == Kind.VIDEO) "episódios/temporadas" else "capítulos/volumes"), style = MaterialTheme.typography.labelSmall)
        StatusLine(gi.status)
        gi.next?.let { Text("Continuar: $it", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable fun GroupRow(st: AppState, lib: Library, g: Group, selected: SnapshotStateList<String>? = null) {
    val gi = groupInfo(lib, g)
    val k = g.items.first().kind
    val isSel = selected != null && g.items.isNotEmpty() && g.items.all { selected.contains(it.pageUrl) }
    ListItem(colors = if (isSel) ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.primaryContainer) else liClear(),
        modifier = Modifier.combinedClickable(onClick = { if (selected?.isNotEmpty() == true) toggleGroup(selected, g) else st.groupKey = g.sKey }, onLongClick = { toggleGroup(selected, g) }),
        leadingContent = { StackedCover(coversOf(st, g.items), 1f, Modifier.size(64.dp)) },
        headlineContent = { Text("📚 " + g.base, maxLines = 2) },
        supportingContent = { Column {
            if (g.items.any { it.hasNew() }) NewRibbon()
            Text("${g.items.size} " + (if (k == Kind.VIDEO) "episódios/temporadas" else "capítulos/volumes"))
            StatusLine(gi.status)
            gi.next?.let { Text("Continuar: $it", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary) }
        } })
}

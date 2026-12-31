package app.midiahub
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage

/** Item de um episódio/capítulo: o da biblioteca (se já estiver lá) ou um novo, com o nome "Série · Episódio". */
fun epItemOf(lib: Library, parent: Item, e: Episode): Item =
    lib.items.firstOrNull { it.pageUrl == e.url }
        ?: Item(e.url, parent.sourceUrl, parent.title + " · " + epName(e), parent.thumb, parent.kind, parent.adult, categories = parent.categories, epOf = parent.pageUrl)

/** "Episódio 12" detectado pelo app (do número que o site dá ou do que está no título/endereço), para aparecer embaixo do nome. */
fun epLabel(e: Episode, word: String = "Episódio"): String? {
    val n = e.number ?: Regex("(?:ep(?:is[oó]dio)?|cap(?:[ií]tulo)?|#)\\s*[-._]?\\s*(\\d+(?:[.,]\\d+)?)", RegexOption.IGNORE_CASE).find(e.title + " " + e.url)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull()
    ?: return null
    val t = if (n == Math.floor(n)) n.toLong().toString() else n.toString()
    return "$word $t"
}

/** Marca-d'água colorida: a capa desfocada e esmaecida no topo da página, que some para o fundo. Deixa a página mais colorida. */
@Composable fun TintBackdrop(model: Any?, height: Dp = 460.dp) {
    val bg = MaterialTheme.colorScheme.background
    Box(Modifier.fillMaxWidth().height(height)) {
        AsyncImage(model, null, Modifier.fillMaxSize().blur(28.dp), contentScale = ContentScale.Crop, alpha = 0.55f)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, bg))))
    }
}

@Composable fun RoundIconButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(modifier.size(42.dp).clip(CircleShape).background(Color(0x99000000)).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Text(label, color = Color.White, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable fun ActionTile(icon: String, label: String, onClick: () -> Unit) {
    Column(Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(icon, style = MaterialTheme.typography.headlineSmall)
        Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

@Composable fun TagChip(t: String) = Text(t, Modifier.background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(18.dp)).padding(horizontal = 14.dp, vertical = 8.dp),
    style = MaterialTheme.typography.labelLarge)

@OptIn(ExperimentalLayoutApi::class)
@Composable fun TagFlow(tags: List<Tag>) {
    if (tags.isEmpty()) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { tags.forEach { TagChip(it.name) } }
}

/** Descrição do site: 4 linhas; toque para abrir/fechar. */
@Composable fun DescBlock(desc: String) {
    if (desc.isBlank()) return
    var open by remember(desc) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().clickable { open = !open }) {
        Text(desc, maxLines = if (open) Int.MAX_VALUE else 4, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
        Text(if (open) "▴" else "▾", Modifier.align(Alignment.CenterHorizontally), style = MaterialTheme.typography.titleMedium)
    }
}

/** Botões de favoritar e biblioteca, comuns à série e ao quadrinho. */
/** Diálogo do botão "Reportar erro": nota opcional + envio do modelo da página para a nuvem. */
@Composable fun ReportDialog(st: AppState, book: Item, onClose: () -> Unit) {
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = { Text("Reportar erro") },
        text = {
            Column {
                Text("Vai enviar para a sua nuvem o endereço desta página, o tipo e o modelo dela: contagens, moldes de cartão, marcas de script e o que o app conseguiu ler (quantos episódios, páginas ou vídeos). Não vai texto de conteúdo.", style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(note, { note = it.take(2000) }, Modifier.fillMaxWidth(), label = { Text("O que está errado? (opcional)") }, minLines = 2, maxLines = 4, enabled = !busy && result == null)
                if (busy) { Spacer(Modifier.height(8.dp)); Text("Lendo a página e enviando… pode levar até 1 minuto.", style = MaterialTheme.typography.labelMedium) }
                result?.let { Spacer(Modifier.height(8.dp)); Text(it, style = MaterialTheme.typography.labelLarge) }
            }
        },
        confirmButton = {
            if (result == null) TextButton({ busy = true; scope.launch { val err = st.sendReport(book, note); busy = false; result = if (err == null) "Relato enviado ✓" else "Não consegui enviar: $err" } }, enabled = !busy) { Text("Enviar") }
            else TextButton(onClose) { Text("Fechar") }
        },
        dismissButton = { if (result == null) TextButton(onClose, enabled = !busy) { Text("Cancelar") } })
}

@Composable fun FavLibTiles(st: AppState, lib: Library, book: Item) {
    val libItem = lib.items.firstOrNull { it.pageUrl == book.pageUrl }
    var reporting by remember { mutableStateOf(false) }
    if (reporting) ReportDialog(st, libItem ?: book) { reporting = false }
    ActionTile("⚠", "Reportar erro") { reporting = true }
    val fav = libItem?.fav == true
    ActionTile(if (fav) "❤" else "🤍", if (fav) "Favoritado" else "Favoritar") { st.toggleFav(libItem ?: book) }
    ActionTile(if (libItem != null) "✓" else "＋", if (libItem != null) "Na biblioteca" else "Biblioteca") {
        if (libItem != null) st.picker = PickerReq(libItem.categories, libItem.kind) { c -> st.setCategories(libItem, c) }
        else st.picker = PickerReq(emptyList(), book.kind) { c -> st.addItem(book, c) }
    }
}

// ---------------------------------------------------------------- série (vídeo) — estilo Tomato

/**
 * Página de uma série: capa grande no topo (com a cor dela espalhada pela página), título embaixo da imagem, botão Continuar,
 * favoritar, descrição e tags do site, e os episódios com miniatura, barra de progresso, etiqueta "Novo" e download.
 */
@Composable fun SeriesDetail(st: AppState, lib: Library, book: Item, eps: List<Episode>, desc: String, tags: List<Tag>, newFrom: Int,
                             onBack: () -> Unit, onWeb: () -> Unit, open: (Episode) -> Unit) {
    if (LocalAniyomi.current) { AniyomiDetail(st, lib, book, eps, emptyList(), desc, tags, newFrom, null, onBack, onWeb, open); return }   // tema Aniteca: tela no estilo do Aniyomi
    var sortDesc by remember { mutableStateOf(false) }
    var selMode by remember { mutableStateOf(false) }
    var chosen by remember { mutableStateOf(setOf<String>()) }
    PlatformBackHandler(selMode) { selMode = false; chosen = emptySet() }
    val list = if (sortDesc) eps.reversed() else eps
    val rows = epRows(list)      // com temporadas: uma divisória antes do primeiro episódio de cada uma
    val idx = remember(eps) { eps.mapIndexed { i, e -> e.url to i }.toMap() }
    val seen = eps.mapNotNull { e -> lib.progress.firstOrNull { it.pageUrl == e.url }?.let { e to it } }
    val last = seen.maxByOrNull { it.second.updatedMs }
    val nextEp = if (last == null) eps.firstOrNull() else if (last.second.done) eps.getOrNull(eps.indexOf(last.first) + 1) ?: last.first else last.first
    val noun = if (book.kind == Kind.VIDEO) "episódios" else "capítulos"
    Box(Modifier.fillMaxSize()) {
        TintBackdrop(book.thumb)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 28.dp)) {
            item {
                val bg = MaterialTheme.colorScheme.background
                Box(Modifier.fillMaxWidth().height(300.dp)) {
                    AsyncImage(book.thumb, book.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent, bg))))
                }
            }
            item {
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(book.title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                    if (book.author.isNotBlank()) AuthorLine(book.author, rememberAuthorCopy(st), style = MaterialTheme.typography.titleSmall)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(kindName(book.kind) + " • ${eps.size} $noun", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (newFrom >= 0 && eps.size > newFrom) NewRibbon()
                    }
                    Button({ nextEp?.let { open(it) } }, Modifier.fillMaxWidth().height(50.dp), enabled = nextEp != null, shape = RoundedCornerShape(28.dp)) {
                        Text("▶  " + (if (last != null) "Continuar" else "Começar") + (nextEp?.let { " · " + epName(it) } ?: ""), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        FavLibTiles(st, lib, book)
                        ActionTile("⬇", "Baixar") { selMode = !selMode; chosen = emptySet() }
                    }
                    if (selMode) BulkBar(true, chosen.size, {}, { chosen = list.map { it.url }.toSet() }, { chosen = emptySet() },
                        { st.askDownload(eps.filter { it.url in chosen }.map { epItemOf(lib, book, it) }); selMode = false; chosen = emptySet() },
                        { st.askDownload(eps.map { epItemOf(lib, book, it) }) }, { selMode = false; chosen = emptySet() })
                    RatingsCard(st, book)
                    DescBlock(desc)
                    TagFlow(tags)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Episódios", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        AssistChip({ sortDesc = !sortDesc }, { Text(if (sortDesc) "Novos ⇅" else "Antigos ⇅") })
                    }
                }
            }
            items(rows, key = { r -> when (r) { is EpRow.Season -> "season|" + r.n; is EpRow.Ep -> r.e.url } }) { r ->
              if (r is EpRow.Season) SeasonDividerNeo(r.n, r.count)
              else {
                val e = (r as EpRow.Ep).e
                val epi = epItemOf(lib, book, e)
                val prog = lib.progress.firstOrNull { it.pageUrl == e.url }
                val stt = prog?.let { statusOf(it, book.kind) }
                val frac = stt?.frac
                val isNew = newFrom >= 0 && (idx[e.url] ?: -1) >= newFrom
                Row(Modifier.fillMaxWidth().clickable { if (selMode) chosen = if (e.url in chosen) chosen - e.url else chosen + e.url else open(e) }.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (selMode) Checkbox(e.url in chosen, { chosen = if (it) chosen + e.url else chosen - e.url })
                    Box(Modifier.width(128.dp).aspectRatio(16 / 9f).clip(RoundedCornerShape(8.dp))) {
                        Thumb(book.thumb, null, Modifier.fillMaxSize())
                        if (isNew) NewRibbon(Modifier.align(Alignment.TopStart))
                        if (stt?.done == true) Text("✓", Modifier.align(Alignment.TopEnd).padding(6.dp), color = Color.White, fontWeight = FontWeight.Bold)
                        if (frac != null) LinearProgressIndicator(progress = { frac }, Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp))
                    }
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(e.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                        epLabel(e)?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold) }
                        Text(if (epi.localPath != null) "📱 Baixado" else "Só online", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (stt != null) Text(stt.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary, maxLines = 1)
                    }
                    DownloadButton(st, epi)
                }
              }
            }
        }
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            RoundIconButton("←") { onBack() }
            RoundIconButton("🌐") { onWeb() }
        }
    }
}

/** Divisória de temporada no tema Aniteca Neo: o título na cor de destaque (como o "Episódios" desta tela), uma linha e a contagem. */
@Composable private fun SeasonDividerNeo(n: Int, count: Int) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Temporada $n", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))
        Text("$count " + (if (count == 1) "episódio" else "episódios"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ---------------------------------------------------------------- quadrinho — estilo Tomato (Detalhes | Capítulos/Páginas)

/**
 * Página de um quadrinho: abas no topo (DETALHES e CAPÍTULOS, ou PÁGINAS quando o book é uma obra só — o leitor de sempre).
 * Detalhes: capa, autor, botão Ler, favoritar, tags e a descrição que o site dá.
 */
@Composable fun ComicDetail(st: AppState, lib: Library, book: Item, eps: List<Episode>, pages: List<Any>, desc: String, tags: List<Tag>, newFrom: Int,
                            resume: Progress?, onBack: () -> Unit, onWeb: () -> Unit, open: (Episode) -> Unit) {
    if (LocalAniyomi.current) { AniyomiDetail(st, lib, book, eps, pages, desc, tags, newFrom, resume, onBack, onWeb, open); return }   // tema Aniteca: tela no estilo do Aniyomi
    var tab by remember { mutableStateOf(0) }
    PlatformBackHandler(tab == 1) { tab = 0 }
    val seen = eps.mapNotNull { e -> lib.progress.firstOrNull { it.pageUrl == e.url }?.let { e to it } }
    val last = seen.maxByOrNull { it.second.updatedMs }
    val nextEp = if (last == null) eps.firstOrNull() else if (last.second.done) eps.getOrNull(eps.indexOf(last.first) + 1) ?: last.first else last.first
    val started = last != null || (resume != null && resume.pageIndex > 0)
    val count = if (eps.isNotEmpty()) eps.size else pages.size
    val reading = eps.isEmpty() && tab == 1      // lendo as páginas: some o topo (Detalhes/Páginas); o botão voltar do celular volta aos Detalhes
    Box(Modifier.fillMaxSize()) {
        if (!reading) TintBackdrop(book.thumb)
        Column(Modifier.fillMaxSize()) {
            if (!reading) {
                Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    RoundIconButton("←") { onBack() }
                    Text("Detalhes", Modifier.weight(1f).padding(start = 12.dp), style = MaterialTheme.typography.titleLarge)
                    RoundIconButton("🌐") { onWeb() }
                }
                TabRow(selectedTabIndex = tab, containerColor = Color.Transparent, divider = {}) {
                    Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("DETALHES") })
                    Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text(if (eps.isNotEmpty()) "CAPÍTULOS" else "PÁGINAS") })
                }
            }
            if (tab == 0) LazyColumn(Modifier.weight(1f).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                item { Thumb(book.thumb, book.title, Modifier.width(200.dp).aspectRatio(0.7f).clip(RoundedCornerShape(8.dp))) }
                item { Text(book.title, Modifier.fillMaxWidth(), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center) }
                if (book.author.isNotBlank()) item { AuthorLine(book.author, rememberAuthorCopy(st), style = MaterialTheme.typography.titleSmall) }
                item {
                    Button({ if (eps.isNotEmpty()) nextEp?.let { open(it) } else tab = 1 }, Modifier.fillMaxWidth(0.85f).height(50.dp), shape = RoundedCornerShape(28.dp)) {
                        Text("📖  " + (if (started) "Continuar" else "Ler"), fontWeight = FontWeight.Bold)
                    }
                }
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        ActionTile("📖", if (eps.isNotEmpty()) "$count capítulos" else "$count páginas") { tab = 1 }
                        FavLibTiles(st, lib, book)
                        ActionTile("⬇", "Baixar") { st.askDownload(if (eps.isNotEmpty()) eps.map { epItemOf(lib, book, it) } else listOf(lib.items.firstOrNull { it.pageUrl == book.pageUrl } ?: book)) }
                    }
                }
                if (tags.isNotEmpty()) item { TagFlow(tags) }
                if (desc.isNotBlank()) item { DescBlock(desc) }
            }
            else if (eps.isNotEmpty()) LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = 24.dp)) {
                items(eps, key = { it.url }) { e ->
                    val epi = epItemOf(lib, book, e)
                    val stt = lib.progress.firstOrNull { it.pageUrl == e.url }?.let { statusOf(it, book.kind) }
                    val isNew = newFrom >= 0 && eps.indexOf(e) >= newFrom
                    Row(Modifier.fillMaxWidth().clickable { open(e) }.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(e.title, Modifier.weight(1f, fill = false), maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                                if (isNew) NewRibbon()
                            }
                            epLabel(e, "Capítulo")?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold) }
                            Text(if (epi.localPath != null) "📱 Baixado" else "Só online", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            StatusLine(stt)
                        }
                        DownloadButton(st, epi)
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
            else Box(Modifier.weight(1f).fillMaxWidth().statusBarsPadding()) { ComicReader(st, book, pages, resume?.pageIndex ?: 0, "", "") }
        }
    }
}

package app.midiahub
import androidx.compose.ui.graphics.Color

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background

/**
 * Tela do item no tema "Aniteca" (estilo Aniyomi): fundo com a capa desfocada, capa + título/autor/fonte, fileira de ações
 * (biblioteca, favorito, baixar, WebView), descrição que abre ao toque, tags numa fileira, lista de episódios/capítulos com
 * ponto de "não lido" e o botão flutuante Iniciar/Continuar.
 */
@Composable fun AniyomiDetail(st: AppState, lib: Library, book: Item, eps: List<Episode>, pages: List<Any>, desc: String, tags: List<Tag>, newFrom: Int,
                              resume: Progress?, onBack: () -> Unit, onWeb: () -> Unit, open: (Episode) -> Unit) {
    val video = book.kind == Kind.VIDEO
    var sortDesc by remember { mutableStateOf(true) }
    var reading by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    PlatformBackHandler(reading) { reading = false }
    val progBy = remember(lib.progress) { lib.progress.associateBy { it.pageUrl } }
    val itemBy = remember(lib.items) { lib.items.associateBy { it.pageUrl } }
    if (reading && eps.isEmpty() && pages.isNotEmpty()) {
        Box(Modifier.fillMaxSize().statusBarsPadding()) { ComicReader(st, book, pages, resume?.pageIndex ?: 0, "", "") }
        return
    }
    val libItem = itemBy[book.pageUrl]
    val seen = eps.mapNotNull { e -> progBy[e.url]?.let { e to it } }
    val last = seen.maxByOrNull { it.second.updatedMs }
    val nextEp = if (last == null) eps.firstOrNull() else if (last.second.done) eps.getOrNull(eps.indexOf(last.first) + 1) ?: last.first else last.first
    val started = last != null || (resume != null && resume.pageIndex > 0)
    val count = if (eps.isNotEmpty()) eps.size else if (pages.isNotEmpty()) 1 else 0
    val noun = if (video) "episódio" else "capítulo"
    val list = if (sortDesc) eps.reversed() else eps
    val rows = epRows(list)      // com temporadas: uma divisória antes do primeiro episódio de cada uma
    val srcName = lib.sources.firstOrNull { it.baseUrl == book.sourceUrl }?.name ?: ""
    val idx = remember(eps) { eps.mapIndexed { i, e -> e.url to i }.toMap() }
    fun epItem(e: Episode): Item = itemBy[e.url] ?: Item(e.url, book.sourceUrl, book.title + " · " + epName(e), book.thumb, book.kind, book.adult, categories = book.categories, epOf = book.pageUrl)

    Box(Modifier.fillMaxSize()) {
        TintBackdrop(book.thumb)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 100.dp)) {
            item {
                Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onBack) { Text("←", fontSize = 24.sp) }
                    Spacer(Modifier.weight(1f))
                    if (eps.size > 1) IconButton({ sortDesc = !sortDesc }) { Text("☰", fontSize = 22.sp) }
                    Box {
                        IconButton({ menu = true }) { Text("⋮", fontSize = 24.sp) }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem({ Text("🌐 Abrir no navegador (WebView)") }, { menu = false; onWeb() })
                            if (libItem != null) DropdownMenuItem({ Text("✎ Editar") }, { menu = false; st.editing = libItem })
                            if (eps.isNotEmpty()) {
                                DropdownMenuItem({ Text("✓ Marcar tudo como " + (if (video) "visto" else "lido")) }, { menu = false; st.setDoneMany(eps.map { it.url }.toSet(), true) })
                                DropdownMenuItem({ Text("○ Marcar tudo como " + (if (video) "não visto" else "não lido")) }, { menu = false; st.setDoneMany(eps.map { it.url }.toSet(), false) })
                                DropdownMenuItem({ Text("⬇ Baixar os não " + (if (video) "vistos" else "lidos")) }, { menu = false
                                    st.askDownload(eps.filter { progBy[it.url]?.done != true }.map { epItem(it) }) })
                            }
                        }
                    }
                }
            }
            item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Thumb(book.thumb, book.title, Modifier.width(120.dp).aspectRatio(2 / 3f).clip(RoundedCornerShape(8.dp)))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(book.title, style = MaterialTheme.typography.headlineSmall, maxLines = 4, overflow = TextOverflow.Ellipsis)
                        if (book.author.isNotBlank()) AuthorLine(book.author, rememberAuthorCopy(st), style = MaterialTheme.typography.titleSmall)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(kindName(book.kind) + (if (srcName.isNotBlank()) " • $srcName" else ""), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (newFrom >= 0 && eps.size > newFrom) NewRibbon()
                        }
                    }
                }
            }
            item {
                val fav = libItem?.fav == true
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    ActionTile(if (libItem != null) "💙" else "🤍", if (libItem != null) "Na biblioteca" else "Biblioteca") {
                        if (libItem != null) st.picker = PickerReq(libItem.categories, libItem.kind) { c -> st.setCategories(libItem, c) }
                        else st.picker = PickerReq(emptyList(), book.kind) { c -> st.addItem(book, c) }
                    }
                    ActionTile(if (fav) "⭐" else "☆", if (fav) "Favorito" else "Favoritar") { st.toggleFav(libItem ?: book) }
                    ActionTile("⬇", "Baixar") { st.askDownload(if (eps.isNotEmpty()) eps.map { epItem(it) } else listOf(libItem ?: book)) }
                    ActionTile("🌐", "WebView") { onWeb() }
                }
            }
            if (book.kind == Kind.VIDEO) item { Box(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) { RatingsCard(st, book) } }
            if (desc.isNotBlank()) item { Box(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) { DescBlock(desc) } }
            if (tags.isNotEmpty()) item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)) {
                    items(tags) { t -> OutlinedCard(shape = RoundedCornerShape(10.dp)) { Text(t.name, Modifier.padding(horizontal = 14.dp, vertical = 8.dp), style = MaterialTheme.typography.labelLarge) } }
                }
            }
            item { Text("$count " + noun + (if (count == 1) "" else "s"), Modifier.padding(horizontal = 16.dp, vertical = 12.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
            if (eps.isEmpty() && pages.isNotEmpty()) item {
                Row(Modifier.fillMaxWidth().clickable { reading = true }.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(if (resume?.done == true) Color.Transparent else MaterialTheme.colorScheme.primary))
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text("Capítulo", style = MaterialTheme.typography.bodyLarge)
                        Text("${pages.size} páginas", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        StatusLine(resume?.let { statusOf(it, book.kind) })
                    }
                    if (resume?.done == true) Text("✓", color = MaterialTheme.colorScheme.primary, fontSize = 22.sp)
                }
            }
            items(rows, key = { r -> when (r) { is EpRow.Season -> "season|" + r.n; is EpRow.Ep -> r.e.url } }) { r ->
              if (r is EpRow.Season) SeasonDividerAniyomi(r.n, r.count)
              else {
                val e = (r as EpRow.Ep).e
                val epi = epItem(e)
                val prog = progBy[e.url]
                val stt = prog?.let { statusOf(it, book.kind) }
                val isNew = newFrom >= 0 && (idx[e.url] ?: -1) >= newFrom
                val unseen = prog?.done != true
                Row(Modifier.fillMaxWidth().clickable { open(e) }.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(if (unseen) MaterialTheme.colorScheme.primary else Color.Transparent))
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(e.title, Modifier.weight(1f, fill = false), maxLines = 2, overflow = TextOverflow.Ellipsis,
                                color = if (unseen) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                            if (isNew) NewRibbon()
                        }
                        epLabel(e, if (video) "Episódio" else "Capítulo")?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        Text(if (epi.localPath != null) "📱 Baixado" else "Só online", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        StatusLine(stt)
                    }
                    DownloadButton(st, epi)
                }
              }
            }
        }
        ExtendedFloatingActionButton(onClick = { if (eps.isNotEmpty()) nextEp?.let { open(it) } else if (pages.isNotEmpty()) reading = true },
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp).navigationBarsPadding()) {
            Text("▶  " + (if (started) "Continuar" else "Iniciar"), fontWeight = FontWeight.Bold)
        }
    }
}

/** Divisória de temporada no tema Aniteca (estilo Aniyomi): faixa lisa com linha fina em cima, o nome em negrito e a contagem à direita, sem cor de destaque. */
@Composable private fun SeasonDividerAniyomi(n: Int, count: Int) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Temporada $n", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text("$count " + (if (count == 1) "episódio" else "episódios"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

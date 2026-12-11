package app.midiahub

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable private fun SheetCheck(label: String, checked: Boolean, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().clickable { onClick() }.padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, null); Spacer(Modifier.width(16.dp)); Text(label) }

@Composable private fun SheetRow(label: String, mark: String, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().clickable { onClick() }.padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f)); Text(mark, color = MaterialTheme.colorScheme.primary) }

@Composable private fun SheetRadio(label: String, selected: Boolean, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().clickable { onClick() }.padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, null); Spacer(Modifier.width(16.dp)); Text(label) }

/** Abas de categorias com sublinhado, como na biblioteca do Aniyomi ("tudo", cada categoria, ＋). */
@Composable fun AniyomiCatTabs(catSel: String, cats: List<Category>, showAdult: Boolean, setCat: (String) -> Unit, onNew: () -> Unit) {
    val keys = buildList {
        add("all" to "tudo"); add("fav" to "❤ favoritos")
        cats.forEach { add("c:${it.name}" to it.name) }
        add("none" to "sem categoria"); if (showAdult) add("nsfw" to "NSFW") }
    val idx = keys.indexOfFirst { it.first == catSel }.coerceAtLeast(0)
    ScrollableTabRow(selectedTabIndex = idx, edgePadding = 8.dp) {
        keys.forEachIndexed { i, (k, l) -> Tab(i == idx, { setCat(k) }, text = { Text(l, maxLines = 1) }) }
        Tab(false, onNew, text = { Text("＋") })
    }
}

/**
 * Biblioteca do tema "Aniteca" no estilo do Aniyomi: título do tipo com seta, 🔎 (barra de pesquisa com ←), botão de filtros
 * (Filtrar / Ordenar / Visualizar numa folha de baixo), menu ⋮, abas de categoria e seleção de várias obras (segurar uma capa)
 * com barra de ações embaixo (categorias, visto, não visto, baixar, remover).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable fun AniyomiLibraryScreen(st: AppState, lib: Library, cl: Map<String, String>) {
    val type = lib.settings.libraryType.coerceIn(0, 2)
    val kinds = listOf(Kind.VIDEO, Kind.COMIC, Kind.IMAGE); val titles = listOf("Vídeos", "Quadrinhos", "Imagens")
    var libQ by remember { mutableStateOf("") }; var searching by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf(false) }; var menu by remember { mutableStateOf(false) }; var typeMenu by remember { mutableStateOf(false) }
    var confirmDel by remember { mutableStateOf(false) }
    var favOnly by remember { mutableStateOf(false) }; var newOnly by remember { mutableStateOf(false) }
    var visible by remember { mutableStateOf(emptyList<String>()) }
    val selected = remember { mutableStateListOf<String>() }
    val libPool = remember(lib.items, type) { lib.items.filter { lib.visible(it) && it.kind == kinds[type] }.flatMap { listOf(it.title, it.author) }.filter { it.isNotBlank() }.distinct() }
    LaunchedEffect(Unit) { st.checkNew() }
    LaunchedEffect(type) { selected.clear() }
    PlatformBackHandler(selected.isNotEmpty() || searching) { if (selected.isNotEmpty()) selected.clear() else { searching = false; libQ = "" } }
    val filtersOn = lib.settings.libraryDl != "ALL" || favOnly || newOnly
    val chosen = lib.items.filter { it.pageUrl in selected }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            if (selected.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton({ selected.clear() }) { Text("✕", fontSize = 20.sp) }
                Text("${selected.size}", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                IconButton({ selected.clear(); selected.addAll(visible) }) { Text("☑", fontSize = 22.sp) }
                IconButton({ val rest = visible.filter { it !in selected }; selected.clear(); selected.addAll(rest) }) { Text("⇄", fontSize = 22.sp) }
            } else if (searching) Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton({ searching = false; libQ = "" }) { Text("←", fontSize = 22.sp) }
                AutoCompleteField(libQ, { libQ = it }, libPool, Modifier.weight(1f), placeholder = { Text("Pesquisar…") },
                    trailing = { if (libQ.isNotEmpty()) TextButton({ libQ = "" }, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("✕") } })
            } else Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    Row(Modifier.clickable { typeMenu = true }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(titles[type], style = MaterialTheme.typography.headlineSmall); Text(" ▾", style = MaterialTheme.typography.titleMedium)
                    }
                    DropdownMenu(typeMenu, { typeMenu = false }) { titles.forEachIndexed { i, t -> DropdownMenuItem({ Text(t) }, { st.setLibType(i); typeMenu = false }) } }
                }
                IconButton({ searching = true }) { Text("🔎", fontSize = 20.sp) }
                IconButton({ sheet = true }) { Text("☰", fontSize = 24.sp, color = if (filtersOn) Color(0xFFFFD54F) else MaterialTheme.colorScheme.onSurface) }
                Box {
                    IconButton({ menu = true }) { Text("⋮", fontSize = 24.sp) }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text("↻ Atualizar biblioteca") }, { menu = false; st.checkNew() })
                        DropdownMenuItem({ Text(if (lib.settings.groupSimilar) "🗂 Desagrupar semelhantes" else "🗂 Agrupar semelhantes") }, { menu = false; st.setGroupSimilar(!lib.settings.groupSimilar) })
                        DropdownMenuItem({ Text("🎲 Abrir um item aleatório") }, { menu = false; lib.items.filter { lib.visible(it) && it.kind == kinds[type] }.randomOrNull()?.let { st.viewing = it } })
                    }
                }
            }
            if (st.analysisMsg.isNotBlank()) Text(st.analysisMsg, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.labelSmall)
            Box(Modifier.weight(1f)) {
                LibraryTab(st, lib, kinds[type], false, cl, libQ, selected, favOnly, newOnly) { visible = it }
            }
        }
        if (selected.isNotEmpty()) Surface(Modifier.align(Alignment.BottomCenter).fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
            Row(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                IconButton({ st.picker = PickerReq(emptyList()) { c -> chosen.forEach { st.setCategories(it, c) }; selected.clear() } }) { Text("🏷", fontSize = 22.sp) }
                IconButton({ chosen.forEach { st.setDone(it.pageUrl, true) }; selected.clear() }) { Text("✓", fontSize = 24.sp, color = MaterialTheme.colorScheme.primary) }
                IconButton({ chosen.forEach { st.setDone(it.pageUrl, false) }; selected.clear() }) { Text("○", fontSize = 24.sp) }
                IconButton({ chosen.filter { it.localPath == null }.forEach { st.download(it) }; selected.clear() }) { Text("⬇", fontSize = 22.sp) }
                IconButton({ confirmDel = true }) { Text("🗑", fontSize = 22.sp) }
            }
        }
    }
    if (confirmDel) AlertDialog({ confirmDel = false }, title = { Text("Remover da biblioteca?") },
        text = { Text("${selected.size} item(ns) serão removidos da biblioteca.") },
        confirmButton = { TextButton({ chosen.forEach { st.removeItem(it) }; selected.clear(); confirmDel = false }) { Text("Remover") } },
        dismissButton = { TextButton({ confirmDel = false }) { Text("Cancelar") } })
    if (sheet) ModalBottomSheet({ sheet = false }) {
        var tabIdx by remember { mutableStateOf(0) }
        TabRow(selectedTabIndex = tabIdx) { listOf("Filtrar", "Ordenar", "Visualizar").forEachIndexed { i, t -> Tab(tabIdx == i, { tabIdx = i }, text = { Text(t) }) } }
        Column(Modifier.padding(bottom = 28.dp)) {
            when (tabIdx) {
                0 -> {
                    SheetCheck("Disponíveis offline", lib.settings.libraryDl == "DL") { st.setLibraryDl(if (lib.settings.libraryDl == "DL") "ALL" else "DL") }
                    SheetCheck("Não baixados", lib.settings.libraryDl == "NOT") { st.setLibraryDl(if (lib.settings.libraryDl == "NOT") "ALL" else "NOT") }
                    SheetCheck("Favoritos", favOnly) { favOnly = !favOnly }
                    SheetCheck("Com novidades", newOnly) { newOnly = !newOnly }
                }
                1 -> listOf("AZ" to "Alfabeticamente", "ZA" to "Alfabeticamente (inverso)", "LAST_SEEN" to "Último visto", "ADDED" to "Data de inclusão").forEach { (k, l) ->
                    SheetRow(l, if (lib.settings.librarySort == k) "✓" else "") { st.setLibrarySort(k) } }
                else -> {
                    SheetRadio("Grade de capas", lib.settings.libraryGrid) { st.setLibraryGrid(true) }
                    SheetRadio("Lista", !lib.settings.libraryGrid) { st.setLibraryGrid(false) }
                    HorizontalDivider(Modifier.padding(vertical = 6.dp))
                    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Agrupar semelhantes", Modifier.weight(1f)); Switch(lib.settings.groupSimilar, { st.setGroupSimilar(it) })
                    }
                }
            }
        }
    }
}

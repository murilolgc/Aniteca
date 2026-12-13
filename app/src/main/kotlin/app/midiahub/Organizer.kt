package app.midiahub

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.zIndex
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * Ajustes → Categorias: organizador. Cada tipo (vídeo, quadrinho, imagem) tem as suas categorias. Dá para criar, renomear, apagar,
 * passar o conteúdo de uma categoria para outra e escolher exatamente quais itens ficam em cada uma.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable fun CategoryOrganizer(st: AppState, lib: Library) {
    val kinds = listOf(Kind.VIDEO, Kind.COMIC)
    var tab by remember { mutableStateOf(0) }
    val kind = kinds[tab]
    var newName by remember { mutableStateOf("") }; var newNsfw by remember { mutableStateOf(false) }
    var members by remember { mutableStateOf<Category?>(null) }
    var moving by remember { mutableStateOf<Category?>(null) }
    var renaming by remember { mutableStateOf<Category?>(null) }
    var deleting by remember { mutableStateOf<Category?>(null) }
    val cats = lib.categories.filter { (it.kind == kind || it.kind == null) && (lib.settings.showAdult || !it.nsfw) }
    val counts = remember(lib.items, kind) {
        val m = HashMap<String, Int>()
        for (i in lib.items) if (i.kind == kind && i.epOf.isEmpty()) for (c in i.categories) m[c] = (m[c] ?: 0) + 1
        m }
    // ordem das categorias: arraste pela alça ☰ (a ordem é a mesma das abas da biblioteca)
    val listState = rememberLazyListState()
    var order by remember(cats.map { it.name }) { mutableStateOf(cats.map { it.name }) }
    var dragging by remember { mutableStateOf<String?>(null) }
    var dragDy by remember { mutableStateOf(0f) }
    var settling by remember { mutableStateOf(false) }
    LaunchedEffect(order) { if (settling) { withFrameNanos { }; withFrameNanos { }; settling = false } }   // espera a lista se reposicionar antes de aceitar outra troca
    val shown = order.mapNotNull { n -> cats.firstOrNull { it.name == n } }
    fun dragBy(dy: Float) {
        dragDy += dy
        if (settling) return
        val info = listState.layoutInfo.visibleItemsInfo
        val cur = info.firstOrNull { it.key == dragging } ?: return
        val center = cur.offset + cur.size / 2f + dragDy
        val target = info.firstOrNull { it.key != dragging && it.key in order && center > it.offset && center < it.offset + it.size } ?: return
        val from = order.indexOf(dragging); val to = order.indexOf(target.key)
        if (from < 0 || to < 0 || from == to) return
        val newOffset = if (to < from) target.offset else cur.offset + target.size
        order = order.toMutableList().apply { add(to, removeAt(from)) }
        dragDy += (cur.offset - newOffset).toFloat()
        settling = true
    }
    fun endDrag() { if (dragging != null) st.reorderCategories(order); dragging = null; dragDy = 0f; settling = false }
    Column(Modifier.fillMaxSize()) {
        Text("Categorias", style = MaterialTheme.typography.titleLarge)
        TabRow(selectedTabIndex = tab) { listOf("Animes", "Mangás").forEachIndexed { i, t -> Tab(tab == i, { tab = i }, text = { Text(t) }) } }
        LazyColumn(Modifier.weight(1f), state = listState, verticalArrangement = Arrangement.spacedBy(2.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(newName, { newName = it }, Modifier.weight(1f), singleLine = true, label = { Text("Nova categoria de ${kindLabel(kind)}") })
                        TextButton({ if (newName.isNotBlank()) { st.addCategory(newName, newNsfw, kind); newName = ""; newNsfw = false } }) { Text("＋ Criar") }
                    }
                    if (lib.settings.showAdult) Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(newNsfw, { newNsfw = it }); Text("Categoria NSFW") }
                    if (cats.isEmpty()) Text("Nenhuma categoria de ${kindLabel(kind)} ainda.", style = MaterialTheme.typography.bodyMedium)
                }
            }
            items(shown, key = { it.name }) { c ->
                val isDragged = dragging == c.name
                Column(Modifier.fillMaxWidth().zIndex(if (isDragged) 1f else 0f)
                    .graphicsLayer { translationY = if (isDragged) dragDy else 0f }
                    .then(if (isDragged) Modifier.background(MaterialTheme.colorScheme.surfaceVariant) else Modifier)
                    .padding(vertical = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("☰", Modifier.pointerInput(c.name) {
                            detectDragGestures(
                                onDragStart = { dragging = c.name; dragDy = 0f; settling = false },
                                onDragEnd = { endDrag() }, onDragCancel = { endDrag() },
                                onDrag = { change, amount -> change.consume(); dragBy(amount.y) })
                        }.padding(end = 6.dp, top = 6.dp, bottom = 6.dp), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(c.name, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                        if (c.nsfw) NsfwTag()
                    }
                    Text("${counts[c.name] ?: 0} item(ns)" + (if (c.kind == null) " · vale para todos os tipos" else "") + (if (shown.size > 1 && c.name == shown.first().name) " · arraste ☰ para mudar a ordem" else ""), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        TextButton({ members = c }) { Text("☑ Itens") }
                        TextButton({ renaming = c }) { Text("✎ Renomear") }
                        TextButton({ moving = c }) { Text("↦ Mover itens") }
                        TextButton({ deleting = c }) { Text("🗑 Excluir") }
                        if (c.kind == null) TextButton({ st.setCategoryKind(c.name, kind) }) { Text("📌 Só ${kindLabel(kind)}") }
                    }
                    HorizontalDivider()
                }
            }
        }
    }
    members?.let { c -> MembersDialog(st, lib, c, kind) { members = null } }
    moving?.let { c -> MoveDialog(st, c, cats.filter { it.name != c.name }) { moving = null } }
    renaming?.let { c -> EditCategoryDialog(st, c, { _, _ -> }) { renaming = null } }
    deleting?.let { c -> ConfirmDeleteCategory(st, c.name, { }) { deleting = null } }
}

/** Marca quais itens (do tipo) ficam na categoria. Os itens escondidos pelo filtro +18 não mudam. */
@Composable private fun MembersDialog(st: AppState, lib: Library, c: Category, kind: Kind, onClose: () -> Unit) {
    var q by remember { mutableStateOf("") }
    var chosen by remember { mutableStateOf(lib.items.filter { it.kind == kind && it.epOf.isEmpty() && c.name in it.categories }.map { it.pageUrl }.toSet()) }
    val shown = remember(q, lib.items) {
        val qn = Rel.norm(q).trim()
        lib.items.filter { it.kind == kind && lib.visible(it) && (qn.isEmpty() || Rel.norm(it.title).contains(qn)) }.sortedBy { it.title.lowercase() } }
    AlertDialog(onClose, title = { Text("Itens em «${c.name}»") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Filtrar por nome") })
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${chosen.size} marcado(s)", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                TextButton({ chosen = chosen + shown.map { it.pageUrl } }) { Text("Marcar todos") }
                TextButton({ chosen = chosen - shown.map { it.pageUrl }.toSet() }) { Text("Limpar") }
            }
            LazyColumn(Modifier.height(340.dp)) {
                items(shown, key = { it.pageUrl }) { i ->
                    Row(Modifier.fillMaxWidth().clickable { chosen = if (i.pageUrl in chosen) chosen - i.pageUrl else chosen + i.pageUrl }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(i.pageUrl in chosen, { chosen = if (it) chosen + i.pageUrl else chosen - i.pageUrl })
                        Text(i.title, maxLines = 2, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        } },
        confirmButton = { TextButton({ st.setCategoryMembers(c.name, kind, chosen); onClose() }) { Text("Salvar") } },
        dismissButton = { TextButton(onClose) { Text("Cancelar") } })
}

/** Passa todo o conteúdo de uma categoria para outra (e, se quiser, apaga a de origem). */
@Composable private fun MoveDialog(st: AppState, from: Category, others: List<Category>, onClose: () -> Unit) {
    var to by remember { mutableStateOf<String?>(null) }
    var del by remember { mutableStateOf(true) }
    AlertDialog(onClose, title = { Text("Mover itens de «${from.name}»") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (others.isEmpty()) Text("Não há outra categoria desse tipo. Crie uma primeiro.")
            else {
                Text("Passar para:", style = MaterialTheme.typography.labelMedium)
                others.forEach { o -> Row(Modifier.fillMaxWidth().clickable { to = o.name }, verticalAlignment = Alignment.CenterVertically) { RadioButton(to == o.name, { to = o.name }); Text(o.name) } }
                Row(Modifier.fillMaxWidth().clickable { del = !del }, verticalAlignment = Alignment.CenterVertically) { Checkbox(del, { del = it }); Text("Apagar «${from.name}» depois") }
            }
        } },
        confirmButton = { TextButton({ to?.let { st.moveCategoryItems(from.name, it, del); onClose() } }, enabled = to != null) { Text("Mover") } },
        dismissButton = { TextButton(onClose) { Text("Cancelar") } })
}

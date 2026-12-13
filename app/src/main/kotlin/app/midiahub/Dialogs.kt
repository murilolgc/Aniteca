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

/** Escolher categorias ao adicionar: as já existentes ficam escondidas num botão; embaixo dele, o botão de adicionar categoria. */
@Composable fun CategoryPicker(st: AppState, lib: Library, req: PickerReq) {
    var name by remember { mutableStateOf("") }; var nsfw by remember { mutableStateOf(false) }
    var sel by remember { mutableStateOf(req.initial.toSet()) }
    var open by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<Category?>(null) }
    var delAsk by remember { mutableStateOf<Category?>(null) }
    val shownCats = lib.categories.filter { (lib.settings.showAdult || !it.nsfw) && (req.kind == null || it.kind == null || it.kind == req.kind) }
    AlertDialog({ st.picker = null }, title = { Text("Categorias") },
        confirmButton = { TextButton({ req.onDone(sel.toList()); st.picker = null }) { Text("Salvar") } },
        dismissButton = { TextButton({ st.picker = null }) { Text("Cancelar") } },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton({ open = !open }, Modifier.fillMaxWidth()) {
                Text("📁 Categorias" + (if (sel.isEmpty()) "" else " (${sel.size} marcada(s))") + (if (open) "  ▴" else "  ▾")) }
            if (!open && sel.isNotEmpty()) Text(sel.joinToString(" · "), style = MaterialTheme.typography.labelSmall)
            if (open) {
                if (shownCats.isEmpty()) Text("Nenhuma categoria ainda. Use o botão abaixo para criar.")
                shownCats.forEach { c ->
                    Row(Modifier.fillMaxWidth().clickable { sel = if (c.name in sel) sel - c.name else sel + c.name }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(c.name in sel, { sel = if (it) sel + c.name else sel - c.name })
                        Text(c.name, Modifier.weight(1f), maxLines = 1)
                        TextButton({ renaming = c }) { Text("✎") }
                        TextButton({ delAsk = c }) { Text("🗑") }
                    }
                }
            }
            OutlinedButton({ adding = !adding }, Modifier.fillMaxWidth()) { Text("＋ Adicionar categoria") }
            if (adding) {
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Nome da nova categoria") }, singleLine = true)
                if (lib.settings.showAdult) Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(nsfw, { nsfw = it }); Text("Categoria NSFW") }
                Button({ if (name.isNotBlank()) { val n = name.trim(); st.addCategory(n, nsfw, req.kind); sel = sel + n; name = ""; nsfw = false; adding = false } }) { Text("Criar e marcar") }
            }
        } })
    renaming?.let { c -> EditCategoryDialog(st, c, { old, new -> if (old in sel) sel = sel - old + new }) { renaming = null } }
    delAsk?.let { c -> ConfirmDeleteCategory(st, c.name, { sel = sel - c.name }) { delAsk = null } }
}

@Composable fun ConfirmDeleteCategory(st: AppState, name: String, onDeleted: () -> Unit, onClose: () -> Unit) =
    AlertDialog(onClose, title = { Text("Excluir categoria?") },
        text = { Text("«$name» some da lista. Os itens continuam na biblioteca, só perdem essa categoria.") },
        confirmButton = { TextButton({ st.deleteCategory(name); onDeleted(); onClose() }) { Text("Excluir") } },
        dismissButton = { TextButton(onClose) { Text("Cancelar") } })

/** Renomear a categoria (os itens dela acompanham) e marcar/desmarcar NSFW. */
@Composable fun EditCategoryDialog(st: AppState, c: Category, onRenamed: (String, String) -> Unit, onClose: () -> Unit) {
    var name by remember { mutableStateOf(c.name) }; var nsfw by remember { mutableStateOf(c.nsfw) }
    AlertDialog(onClose, title = { Text("Editar categoria") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(name, { name = it }, label = { Text("Nome") }, singleLine = true)
            if (st.lib.settings.showAdult) Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(nsfw, { nsfw = it }); Text("Categoria NSFW") }
            Text("${st.lib.items.count { it.epOf.isEmpty() && c.name in it.categories }} item(ns) nesta categoria.", style = MaterialTheme.typography.labelSmall)
        } },
        confirmButton = { TextButton({ if (st.renameCategory(c.name, name, nsfw)) { onRenamed(c.name, name.trim()); onClose() } }) { Text("Salvar") } },
        dismissButton = { TextButton(onClose) { Text("Cancelar") } })
}

/** Editar um item da biblioteca: nome, autor, capa (link da imagem) e área restrita. */
@Composable fun EditItemDialog(st: AppState, item: Item, onClose: () -> Unit) {
    var title by remember { mutableStateOf(item.title) }; var author by remember { mutableStateOf(item.author) }
    var thumb by remember { mutableStateOf(item.thumb ?: "") }; var adult by remember { mutableStateOf(item.adult) }
    AlertDialog(onClose, title = { Text("Editar item") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (thumb.isNotBlank()) Thumb(thumb, null, Modifier.height(110.dp).aspectRatio(0.72f).clip(RoundedCornerShape(8.dp)))
            OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), label = { Text("Nome") })
            OutlinedTextField(author, { author = it }, Modifier.fillMaxWidth(), label = { Text("Autor") }, singleLine = true)
            OutlinedTextField(thumb, { thumb = it }, Modifier.fillMaxWidth(), label = { Text("Capa (link da imagem)") }, singleLine = true)
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(adult, { adult = it }); Text("Área restrita (conteúdo +18)") }
        } },
        confirmButton = { TextButton({ st.editItem(item, title, author, thumb, adult); onClose() }) { Text("Salvar") } },
        dismissButton = { TextButton(onClose) { Text("Cancelar") } })
}

/** Pergunta a qualidade do download de vídeo; numa série, vale para todos os episódios da lista. */
@Composable fun QualityDialog(st: AppState, req: QualityReq) {
    var sel by remember { mutableStateOf(0) }
    // só as qualidades que a página realmente oferece (a maior vale como "melhor": 0 = sem limite)
    val opts = req.heights.mapIndexed { i, h -> (if (i == 0) 0 else h) to (if (i == 0) "${h}p (melhor)" else "${h}p") }
    AlertDialog({ st.qualityReq = null }, title = { Text("Baixar em qual qualidade?") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (req.items.size > 1) Text("Vale para os ${req.items.size} itens da lista.", style = MaterialTheme.typography.labelMedium)
            opts.forEach { (h, label) -> Row(Modifier.fillMaxWidth().clickable { sel = h }, verticalAlignment = Alignment.CenterVertically) {
                RadioButton(sel == h, { sel = h }); Text(label) } }
            Text("Qualidade menor = arquivo menor.", style = MaterialTheme.typography.labelSmall)
        } },
        confirmButton = { TextButton({ st.confirmQuality(sel) }) { Text("Baixar") } },
        dismissButton = { TextButton({ st.qualityReq = null }) { Text("Cancelar") } })
}

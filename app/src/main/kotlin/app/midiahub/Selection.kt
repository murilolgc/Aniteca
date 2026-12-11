package app.midiahub

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Menu ⋮ pequeno (cabe ao lado do botão de baixar até nas capas estreitas da biblioteca). */
@Composable fun CompactMenu(entries: List<Pair<String, () -> Unit>>) {
    var open by remember { mutableStateOf(false) }
    Box {
        Box(Modifier.size(36.dp).clip(CircleShape).clickable { open = true }, contentAlignment = Alignment.Center) { Text("⋮", fontSize = 20.sp) }
        DropdownMenu(open, { open = false }) { entries.forEach { (label, act) -> DropdownMenuItem({ Text(label) }, { open = false; act() }) } }
    }
}

/** Topo da seleção de várias obras (nos dois temas): ✕, quantas estão marcadas, marcar todas e inverter. */
@Composable fun SelectionHeader(selected: SnapshotStateList<String>, visible: List<String>) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton({ selected.clear() }) { Text("✕", fontSize = 20.sp) }
        Text("${selected.size}", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
        IconButton({ selected.clear(); selected.addAll(visible) }) { Text("☑", fontSize = 22.sp) }
        IconButton({ val have = selected.toHashSet(); val rest = visible.filter { it !in have }; selected.clear(); selected.addAll(rest) }) { Text("⇄", fontSize = 22.sp) }
    }
}

/**
 * Barra de ações da seleção de várias obras (nos dois temas): trocar categorias, marcar como visto/não visto, baixar e remover.
 * Em "🏷" abre as categorias do tipo; as que TODAS as obras marcadas já têm vêm marcadas, e o que você marcar/desmarcar vale para todas.
 */
@Composable fun SelectionBar(st: AppState, lib: Library, selected: SnapshotStateList<String>, kind: Kind, modifier: Modifier = Modifier) {
    var confirmDel by remember { mutableStateOf(false) }
    val urls = selected.toHashSet()
    val chosen = lib.items.filter { it.pageUrl in urls }
    Surface(modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Row(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            IconButton({
                val common: Set<String> = chosen.map { it.categories.toSet() }.reduceOrNull { a, b -> a intersect b } ?: emptySet()
                st.picker = PickerReq(common.toList(), kind) { c -> st.setCategoriesBulk(urls, common, c); selected.clear() }
            }) { Text("🏷", fontSize = 22.sp) }
            IconButton({ st.setDoneMany(urls, true); selected.clear() }) { Text("✓", fontSize = 24.sp, color = MaterialTheme.colorScheme.primary) }
            IconButton({ st.setDoneMany(urls, false); selected.clear() }) { Text("○", fontSize = 24.sp) }
            IconButton({ st.askDownload(chosen); selected.clear() }) { Text("⬇", fontSize = 22.sp) }
            IconButton({ confirmDel = true }) { Text("🗑", fontSize = 22.sp) }
        }
    }
    if (confirmDel) AlertDialog({ confirmDel = false }, title = { Text("Remover da biblioteca?") },
        text = { Text("${selected.size} item(ns) serão removidos da biblioteca e os que estão baixados serão apagados do celular.") },
        confirmButton = { TextButton({ st.removeItems(chosen); selected.clear(); confirmDel = false }) { Text("Remover") } },
        dismissButton = { TextButton({ confirmDel = false }) { Text("Cancelar") } })
}

package app.midiahub

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Ajustes → Importar do Aniyomi: lê o backup, adiciona o que tem fonte aqui e lista em vermelho o que falta. */
@Composable fun AniyomiSection(st: AppState, lib: Library) {
    val ctx = LocalContext.current; val sc = rememberCoroutineScope(); val clip = LocalClipboardManager.current
    val red = Color(0xFFFF5252)
    val urls = remember { mutableStateMapOf<String, String>() }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) sc.launch(Dispatchers.IO) {
            val bytes = try { ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } } catch (e: Exception) { null }
            if (bytes == null) st.aniMsg = "Não consegui abrir esse arquivo." else st.loadAniyomi(bytes)
        }
    }
    val rep = st.aniReport
    val groups = rep?.missing.orEmpty().groupBy { it.kind to it.sourceName }.toList().sortedByDescending { it.second.size }
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Text("Importar do Aniyomi", style = MaterialTheme.typography.titleLarge) }
        item { Text("Escolha o arquivo de backup do Aniyomi (.tachibk). O app lê os animes e mangás e coloca TODOS na biblioteca. Os que têm uma fonte aqui com o mesmo nome do site já abrem; os que não têm entram como pendentes (com capa e nome) e passam a abrir assim que você cadastrar o site deles, em vermelho abaixo.", style = MaterialTheme.typography.bodySmall) }
        item { Button({ pick.launch(arrayOf("*/*")) }) { Text("📂 Escolher o backup do Aniyomi") } }
        if (st.aniMsg.isNotBlank()) item { Text(st.aniMsg, style = MaterialTheme.typography.bodyMedium) }
        if (st.aniInfo.isNotBlank()) item { Text("🔍 " + st.aniInfo, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (rep != null) {
            item { Text("✓ ${rep.added} obra(s) importada(s) · ${rep.already} já estavam na biblioteca", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold) }
            if (rep.missing.isEmpty()) item { Text("Nenhuma obra ficou de fora.") }
            else {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("✖ ${rep.missing.size} obra(s) pendentes: sem fonte aqui", Modifier.weight(1f), color = red, fontWeight = FontWeight.Bold)
                        TextButton({ st.applyAniyomi() }) { Text("↻ Importar de novo") }
                    }
                }
                item { Text("Cole o link do site de cada fonte abaixo e toque em Adicionar fonte: as obras pendentes dela são ligadas sozinhas.", style = MaterialTheme.typography.labelMedium) }
                item { TextButton({
                    clip.setText(AnnotatedString(groups.joinToString("\n\n") { (k, l) -> "${k.second} (${if (k.first == Kind.VIDEO) "vídeo" else "quadrinho"}):\n" + l.joinToString("\n") { "- " + it.title } }))
                    st.toast = "Lista copiada ✓"
                }) { Text("📋 Copiar a lista do que falta") } }
                groups.forEach { (k, list) ->
                    val gk = k.first.name + "|" + k.second
                    item(key = "h|$gk") {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("✖ ${k.second} · ${list.size} obra(s) · " + (if (k.first == Kind.VIDEO) "animes" else "mangás"), color = red, fontWeight = FontWeight.Bold)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(urls[gk] ?: "", { urls[gk] = it }, Modifier.weight(1f), singleLine = true, label = { Text("Link do site de ${k.second}") })
                                TextButton({ val u = urls[gk].orEmpty(); if (u.isNotBlank()) { st.addSource(k.second, u, k.first, false, ""); urls[gk] = "" } }, enabled = !st.busy) { Text("Adicionar fonte") }
                            }
                        }
                    }
                    items(list.size, key = { "t|$gk|$it" }) { i ->
                        val e = list[i]
                        Row {
                            Text(e.title, Modifier.weight(1f), color = red, maxLines = 2, style = MaterialTheme.typography.bodyMedium)
                            Text(" · " + e.sourceName, color = red, maxLines = 1, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
    }
}

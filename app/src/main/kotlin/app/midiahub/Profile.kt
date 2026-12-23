package app.midiahub
import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable private fun StatCell(n: String, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(n, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Perfil: só o que o app consegue saber sobre você (conta, biblioteca, favoritos, o que viu e leu, tags que mais aparecem). */
@OptIn(ExperimentalLayoutApi::class)
@Composable fun ProfileScreen(st: AppState, lib: Library, onClose: () -> Unit) {
    PlatformBackHandler(true) { onClose() }
    val email = st.backend.email()
    val name = st.nick ?: email?.substringBefore('@') ?: "Visitante"
    var nickDlg by remember { mutableStateOf(false) }
    val items = lib.items.filter { lib.visible(it) }
    val favs = items.filter { it.fav }
    val downloaded = items.count { it.localPath != null }
    val vids = lib.progress.filter { it.durationMs > 0 }
    val watchedEps = vids.count { it.done }
    val readDone = lib.progress.count { it.done && it.durationMs == 0L && it.total > 0 }
    val watchedMs = vids.sumOf { if (it.done) it.durationMs else it.positionMs }
    val since = (items.map { if (it.addedMs > 0) it.addedMs else it.updatedMs } + lib.progress.map { it.updatedMs }).filter { it > 0 }.minOrNull()
    val fmt = SimpleDateFormat("dd/MM/yyyy", Locale("pt", "BR"))
    fun lastOf(video: Boolean): Pair<Item, Progress>? {
        val p = lib.progress.filter { if (video) it.durationMs > 0 else (it.durationMs == 0L && it.total > 0) }.sortedByDescending { it.updatedMs }
        for (x in p) {
            val base = lib.items.firstOrNull { it.pageUrl == x.parent } ?: lib.items.firstOrNull { it.pageUrl == x.pageUrl } ?: continue
            if (lib.visible(base)) return base to x
        }
        return null
    }
    val lastVid = lastOf(true); val lastRead = lastOf(false)
    val topTags = (lib.seen.flatMap { it.tags } + items.flatMap { it.tags }).groupBy { Rel.norm(it.name) }
        .entries.sortedByDescending { it.value.size }.take(8).map { it.value.first().name }
    if (nickDlg) NickDialog(st) { nickDlg = false }
    Surface(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxWidth().height(280.dp).background(Brush.verticalGradient(listOf(MaterialTheme.colorScheme.primary.copy(alpha = 0.45f), Color.Transparent))))
            LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                item { TextButton(onClose) { Text("← Voltar") } }
                item { OutlinedButton({ st.showRatings = true }, Modifier.fillMaxWidth()) { Text("⭐ Notas e listas · MyAnimeList e IMDb") } }
                item {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Avatar(st, lib, 84.dp)
                        Column {
                            Text(name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                            Text(email ?: "Sem conta: tudo fica só neste aparelho", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (st.isAdmin) Text("Admin", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
                            if (st.session) TextButton({ nickDlg = true }, contentPadding = PaddingValues(0.dp)) { Text(if (st.nick == null) "✎ Escolher apelido" else "✎ Alterar apelido") }
                        }
                    }
                }
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        StatCell(items.size.toString(), "Biblioteca"); StatCell(favs.size.toString(), "Favoritos")
                        StatCell(downloaded.toString(), "Baixados"); StatCell(lib.sources.size.toString(), "Fontes")
                    }
                }
                item {
                    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Membro desde: " + (since?.let { fmt.format(Date(it)) } ?: "—"), fontWeight = FontWeight.Medium)
                            Text("Episódios vistos: $watchedEps · Capítulos/obras lidos: $readDone")
                            Text("Tempo assistido: " + fmtTime(watchedMs))
                        }
                    }
                }
                if (favs.isNotEmpty()) item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("❤ Favoritos", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(favs, key = { it.pageUrl }) { f -> val copyAuthor = rememberAuthorCopy(st); PosterCard(f.thumb, f.title, null, 110.dp, author = f.author.ifBlank { null }, onAuthor = copyAuthor) { st.viewing = f } }
                        }
                    }
                }
                if (lastVid != null) item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Assistiu recentemente", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Row(Modifier.fillMaxWidth().clickable { st.viewing = lastVid.first }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Thumb(lastVid.first.thumb, null, Modifier.width(70.dp).aspectRatio(0.7f).clip(RoundedCornerShape(8.dp)))
                            Column { Text(lastVid.first.title, fontWeight = FontWeight.Medium, maxLines = 2); Text(lastVid.second.label.ifBlank { "Anime" }, style = MaterialTheme.typography.labelMedium) }
                        }
                    }
                }
                if (lastRead != null) item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Leu recentemente", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Row(Modifier.fillMaxWidth().clickable { st.viewing = lastRead.first }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Thumb(lastRead.first.thumb, null, Modifier.width(70.dp).aspectRatio(0.7f).clip(RoundedCornerShape(8.dp)))
                            Column { Text(lastRead.first.title, fontWeight = FontWeight.Medium, maxLines = 2); Text(lastRead.second.label.ifBlank { "Mangá" }, style = MaterialTheme.typography.labelMedium) }
                        }
                    }
                }
                if (topTags.isNotEmpty()) item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Tags que mais aparecem nas suas escolhas", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { topTags.forEach { TagChip(it) } }
                    }
                }
            }
        }
    }
}

@Composable fun NickDialog(st: AppState, onClose: () -> Unit) {
    var v by remember { mutableStateOf(st.nick ?: "") }; var msg by remember { mutableStateOf("") }
    AlertDialog(onClose, title = { Text("Seu apelido") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Ninguém pode ter o mesmo apelido que você. 3 a 20 caracteres: letras, números, ponto, hífen ou _.", style = MaterialTheme.typography.labelMedium)
            OutlinedTextField(v, { v = it.trim() }, singleLine = true, label = { Text("Apelido") })
            if (msg.isNotBlank()) Text(msg, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium) } },
        confirmButton = { TextButton({ st.setNick(v) { e -> if (e == null) onClose() else msg = e } }, enabled = !st.busy) { Text("Salvar") } },
        dismissButton = { TextButton(onClose) { Text("Cancelar") } })
}

/** Troca do ícone de perfil: foto da galeria, emoji ou inicial, e a cor do fundo. */
@OptIn(ExperimentalLayoutApi::class)
@Composable fun AvatarSection(st: AppState, lib: Library) {
    val ctx = LocalContext.current
    val sc = rememberCoroutineScope()
    var msg by remember { mutableStateOf("") }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) sc.launch {
            val ver = saveAvatarPhoto(ctx, uri)
            if (ver != null) { st.setAvatarVer(ver); st.pushAvatarPhoto(File(ctx.filesDir, "avatar_$ver.jpg")); msg = "Foto atualizada ✓" } else msg = "Não consegui usar essa imagem."
        }
    }
    val emojis = listOf("", "😀", "😎", "🤖", "🐱", "🐶", "🦊", "🐼", "🐉", "👻", "💀", "🔥", "⚡", "🌙", "⭐", "🍅", "🎮", "📚", "🎧", "🗡️", "🌸", "👑")
    val colors = listOf(0L, 0xFFD97757, 0xFFFF8A65, 0xFFFFB74D, 0xFF66BB6A, 0xFF26A69A, 0xFF29B6F6, 0xFF5C6BC0, 0xFFAB47BC, 0xFFEC407A, 0xFF8D6E63, 0xFF607D8B)
    val s = lib.settings
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Ícone de perfil", style = MaterialTheme.typography.titleMedium)
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { Avatar(st, lib, 96.dp) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ pick.launch("image/*") }) { Text("📷 Escolher foto") }
            if (s.avatarVer > 0) OutlinedButton({ st.setAvatarVer(0); st.pushAvatarPhoto(null); msg = "Foto removida." }) { Text("Remover foto") }
        }
        Text("Ou use um emoji (vazio = inicial do seu nome). A foto tem prioridade sobre o emoji.", style = MaterialTheme.typography.labelMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            emojis.forEach { e ->
                Box(Modifier.size(44.dp).clip(CircleShape).background(if (s.avatarEmoji == e) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)
                    .clickable { st.setAvatarLook(e, s.avatarColor) }, contentAlignment = Alignment.Center) { Text(if (e.isEmpty()) "Aa" else e) }
            }
        }
        Text("Cor do fundo", style = MaterialTheme.typography.labelMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            colors.forEach { c ->
                Box(Modifier.size(38.dp).clip(CircleShape).background(if (c == 0L) MaterialTheme.colorScheme.primary else Color(c)).clickable { st.setAvatarLook(s.avatarEmoji, c) },
                    contentAlignment = Alignment.Center) { if (s.avatarColor == c) Text("✓", color = Color.White, fontWeight = FontWeight.Bold) }
            }
        }
        if (msg.isNotBlank()) Text(msg, style = MaterialTheme.typography.labelMedium)
        Text("O ícone fica salvo só neste aparelho.", style = MaterialTheme.typography.labelSmall)
    }
}

/** Lê a imagem escolhida, recorta quadrada, reduz para 512 px e guarda no app. Devolve a "versão" da foto (ou null se falhar). */
suspend fun saveAvatarPhoto(ctx: android.content.Context, uri: android.net.Uri): Long? = withContext(Dispatchers.IO) {
    try {
        val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@withContext null
        val opt = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opt)
        var sample = 1
        while (opt.outWidth / (sample * 2) >= 512 && opt.outHeight / (sample * 2) >= 512) sample *= 2
        val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }) ?: return@withContext null
        val side = minOf(bmp.width, bmp.height)
        val sq = android.graphics.Bitmap.createBitmap(bmp, (bmp.width - side) / 2, (bmp.height - side) / 2, side, side)
        val out = if (side > 512) android.graphics.Bitmap.createScaledBitmap(sq, 512, 512, true) else sq
        val ver = System.currentTimeMillis()
        File(ctx.filesDir, "avatar_$ver.jpg").outputStream().use { out.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }
        ctx.filesDir.listFiles { f -> f.name.startsWith("avatar_") && f.name != "avatar_$ver.jpg" }?.forEach { it.delete() }
        ver
    } catch (e: Exception) { null }
}

@Composable fun AppearanceSection(st: AppState, lib: Library) {
    val opts = listOf("TOMATO" to ("Aniteca Neo" to "Escuro com laranja Claude, capas grandes e cantos arredondados."),
        "ORIGINAL" to ("Aniteca" to "Visual parecido com o do Aniyomi: biblioteca em capas com título sobre a imagem, barra inferior e cores sóbrias."))
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Aparência do app", style = MaterialTheme.typography.titleMedium)
        opts.forEach { (k, v) ->
            Row(Modifier.fillMaxWidth().clickable { st.setTheme(k) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(lib.settings.theme == k || (k == "TOMATO" && lib.settings.theme != "ORIGINAL"), { st.setTheme(k) })
                Column { Text(v.first); Text(v.second, style = MaterialTheme.typography.labelSmall) }
            }
        }
        Text(if (st.session) "A escolha fica salva na sua conta e vale em qualquer aparelho." else "Sem conta: a escolha fica só neste aparelho.", style = MaterialTheme.typography.labelMedium)
        HorizontalDivider(Modifier.padding(vertical = 6.dp))
        Text("Qualidade das páginas dos mangás", style = MaterialTheme.typography.titleMedium)
        listOf("OFF" to ("Desligada" to "Mostra a página como veio do site."),
            "AUTO" to ("Automática (recomendada)" to "Páginas de baixa resolução são ampliadas e ganham nitidez; as boas ficam como estão."),
            "STRONG" to ("Forte" to "Amplia mais e afina o traço em todas as páginas. Pode demorar um pouco mais para abrir.")).forEach { (k, v) ->
            Row(Modifier.fillMaxWidth().clickable { st.setPageEnhance(k) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(lib.settings.pageEnhance == k, { st.setPageEnhance(k) })
                Column { Text(v.first); Text(v.second, style = MaterialTheme.typography.labelSmall) }
            }
        }
        Text("Esta opção fica só neste aparelho. Vale ao abrir uma página de novo.", style = MaterialTheme.typography.labelMedium)
    }
}

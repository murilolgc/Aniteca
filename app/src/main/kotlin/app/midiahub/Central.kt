package app.midiahub
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import java.io.File
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

// ---------------------------------------------------------------- aparência

/** Duas aparências: TOMATO (nova: escuro, laranja Claude, cantos arredondados, no estilo Tomato/Crunchyroll) e ORIGINAL (a de antes). */
/** Verdadeiro no tema "Aniteca" (visual parecido com o do Aniyomi): as telas escolhem o desenho dos cartões por isso. */
val LocalAniyomi = staticCompositionLocalOf { false }

@Composable fun AppTheme(theme: String, content: @Composable () -> Unit) {
    if (theme == "ORIGINAL") MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Color(0xFFAAC7FF), onPrimary = Color(0xFF0A305F),
            primaryContainer = Color(0xFF284777), onPrimaryContainer = Color(0xFFD6E3FF),
            secondary = Color(0xFFBEC6DC), onSecondary = Color(0xFF283141),
            secondaryContainer = Color(0xFF3E4759), onSecondaryContainer = Color(0xFFDAE2F9),
            tertiary = Color(0xFFDDBCE0), onTertiary = Color(0xFF3F2844),
            background = Color(0xFF111318), onBackground = Color(0xFFE2E2E9),
            surface = Color(0xFF111318), onSurface = Color(0xFFE2E2E9),
            surfaceVariant = Color(0xFF44474E), onSurfaceVariant = Color(0xFFC4C6D0),
            surfaceContainer = Color(0xFF1D2024), surfaceContainerHigh = Color(0xFF282A2F), surfaceContainerHighest = Color(0xFF33353A),
            surfaceContainerLow = Color(0xFF191C20), surfaceContainerLowest = Color(0xFF0C0E13),
            outline = Color(0xFF8E9099), outlineVariant = Color(0xFF44474E)),
        shapes = Shapes(small = RoundedCornerShape(8.dp), medium = RoundedCornerShape(12.dp), large = RoundedCornerShape(16.dp))
    ) { CompositionLocalProvider(LocalAniyomi provides true) { content() } }
    else MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Color(0xFFD97757), onPrimary = Color.White,
            primaryContainer = Color(0xFF5C2E1E), onPrimaryContainer = Color(0xFFFFDBCB),
            secondary = Color(0xFFF0A07C), onSecondary = Color.Black,
            secondaryContainer = Color(0xFF4A2C1E), onSecondaryContainer = Color(0xFFFFDBCB),
            tertiary = Color(0xFFF2B48A), onTertiary = Color.Black,
            background = Color(0xFF111111), onBackground = Color(0xFFF2F2F2),
            surface = Color(0xFF111111), onSurface = Color(0xFFF2F2F2),
            surfaceVariant = Color(0xFF262626), onSurfaceVariant = Color(0xFFBDBDBD),
            surfaceContainer = Color(0xFF1A1A1A), surfaceContainerHigh = Color(0xFF222222), surfaceContainerHighest = Color(0xFF2A2A2A),
            surfaceContainerLow = Color(0xFF151515), surfaceContainerLowest = Color(0xFF0C0C0C),
            outline = Color(0xFF6B6B6B), outlineVariant = Color(0xFF333333)),
        shapes = Shapes(small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(14.dp), large = RoundedCornerShape(22.dp)),
        content = content)
}

@Composable fun SectionTitle(text: String, sub: String? = null) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1)
        if (!sub.isNullOrBlank()) Text(sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
    }
}

/** Cartaz: capa arredondada, faixa opcional no canto ("Novo"), barra de progresso opcional e título embaixo. */
@Composable fun PosterCard(model: Any?, title: String, sub: String?, width: Dp, ribbon: String? = null, frac: Float? = null, action: (@Composable () -> Unit)? = null,
    author: String? = null, onAuthor: (String) -> Unit = {}, onClick: () -> Unit) {
    Column(Modifier.width(width).clickable(onClick = onClick)) {
        Box {
            Thumb(model, title, Modifier.fillMaxWidth().aspectRatio(0.7f).clip(RoundedCornerShape(12.dp)))
            if (ribbon != null) Text(ribbon, Modifier.align(Alignment.TopStart)
                .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(topStart = 12.dp, bottomEnd = 10.dp)).padding(horizontal = 9.dp, vertical = 3.dp),
                color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
            if (frac != null) LinearProgressIndicator(progress = { frac }, Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(4.dp))
        }
        Text(title, Modifier.padding(top = 6.dp), maxLines = 2, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
        if (!author.isNullOrBlank()) AuthorLine(author, onAuthor, style = MaterialTheme.typography.labelSmall)
        if (!sub.isNullOrBlank()) Text(sub, maxLines = 1, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        action?.invoke()
    }
}

/** Botão pequeno embaixo do cartaz, para adicionar à biblioteca. */
@Composable fun AddBar(label: String, onClick: () -> Unit) {
    FilledTonalButton(onClick, Modifier.padding(top = 4.dp).height(32.dp), contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

/**
 * Cartão da Central. [series] = é a série/anime de origem de um episódio achado (e não o episódio). [inLib] = o que já está na biblioteca.
 * [open] = para onde o toque leva: sempre a série (ou o item), nunca direto no episódio.
 */
class CentralCard(val hit: Hit, val source: Source, val series: Boolean, val inLib: Item?, val open: Item)

/**
 * Prepara os cartões de uma lista da Central. Um episódio é trocado pela série de origem dele; o episódio só aparece
 * quando a série já está na biblioteca. Enquanto a série não é achada, o episódio espera (se não achar, aparece como episódio mesmo).
 */
fun centralCards(st: AppState, lib: Library, s: Source, hits: List<Hit>): List<CentralCard> {
    val out = ArrayList<CentralCard>(); val used = HashSet<String>()
    for (h in hits) {
        val kind = effKind(s, h)
        val adult = s.adult || h.adult
        fun plain() {
            if (!used.add(h.pageUrl)) return
            val li = lib.items.firstOrNull { it.pageUrl == h.pageUrl }
            out += CentralCard(h, s, false, li, li ?: Item(h.pageUrl, s.baseUrl, h.title, h.thumb, kind, adult, author = h.author ?: ""))
        }
        if (parseEpisodeStrict(h.title) == null) { plain(); continue }
        val r = st.epSeries[h.pageUrl]
        if (r == null) { if (st.epFailed[h.pageUrl] == true) plain(); continue }
        val nt = normTitle(r.title)
        val li = lib.items.firstOrNull { it.pageUrl == r.url } ?: lib.items.firstOrNull { it.kind == kind && nt.isNotEmpty() && normTitle(it.title) == nt }
        if (li != null) { if (used.add(h.pageUrl)) out += CentralCard(h, s, false, li, li) }      // série na biblioteca: mostra o episódio
        else if (used.add(r.url)) {
            val sh = Hit(r.title, r.url, r.thumb ?: h.thumb, h.adult, kind, null)
            out += CentralCard(sh, s, true, null, Item(r.url, s.baseUrl, r.title, sh.thumb, kind, adult))
        }
    }
    return out
}

/** Cartaz da Central com o botão de adicionar (série/anime se veio de um episódio; biblioteca nos outros casos). */
@Composable fun CentralPoster(st: AppState, lib: Library, c: CentralCard) {
    val inLib = c.inLib ?: lib.items.firstOrNull { it.pageUrl == c.hit.pageUrl }
    val copy = rememberAuthorCopy(st)
    PosterCard(c.hit.thumb, c.hit.title, null, 130.dp, author = c.hit.author, onAuthor = copy, action = {
        if (inLib != null) Text("✓ Na biblioteca", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        else AddBar(if (c.series && effKind(c.source, c.hit) == Kind.VIDEO) "＋ Série/Anime" else "＋ Biblioteca") {
            st.picker = PickerReq(emptyList(), effKind(c.source, c.hit)) { cats -> st.saveHit(c.source, c.hit, cats) }
        }
    }) { st.viewing = c.open }
}

/** Roleta que passa sozinha para a direita e, ao chegar no fim, volta ao primeiro (laço infinito). Com poucos itens, fica parada. */
@Composable fun LoopingRow(size: Int, content: @Composable (Int) -> Unit) {
    if (size <= 0) return
    if (size < 4) {
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) { items(size) { i -> content(i) } }
        return
    }
    val start = remember(size) { (Int.MAX_VALUE / 2) - ((Int.MAX_VALUE / 2) % size) }
    val state = rememberLazyListState(initialFirstVisibleItemIndex = start)
    LaunchedEffect(size) {
        while (true) {
            delay(3500)
            if (!state.isScrollInProgress) state.animateScrollToItem(state.firstVisibleItemIndex + 1)
        }
    }
    LazyRow(state = state, contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(Int.MAX_VALUE) { i -> content(i % size) }
    }
}

/** Ícone de perfil: foto (se você escolheu), senão emoji, senão a inicial do nome, sobre a cor escolhida. */
@Composable fun Avatar(st: AppState, lib: Library, size: Dp, onClick: (() -> Unit)? = null) {
    val s = lib.settings
    val ctx = LocalContext.current
    val name = st.nick ?: st.backend.email()?.substringBefore('@') ?: "V"
    val bg = if (s.avatarColor != 0L) Color(s.avatarColor) else MaterialTheme.colorScheme.primary
    val photo = if (s.avatarVer > 0) File(ctx.filesDir, "avatar_" + s.avatarVer + ".jpg").takeIf { it.exists() } else null
    Box(Modifier.size(size).clip(CircleShape).background(bg).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier), contentAlignment = Alignment.Center) {
        if (photo != null) AsyncImage(photo, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else if (s.avatarEmoji.isNotBlank()) Text(s.avatarEmoji, fontSize = (size.value * 0.5f).sp)
        else Text(name.take(1).uppercase(), color = Color.White, fontWeight = FontWeight.Bold, fontSize = (size.value * 0.45f).sp)
    }
}

// ---------------------------------------------------------------- Central

class ContinueEntry(val item: Item, val title: String, val sub: String, val frac: Float?, val cover: String?, val series: Item)

/** Episódios e quadrinhos da biblioteca que você começou e não terminou (o mais recente de cada série), do mais recente para o mais antigo. */
fun continueList(lib: Library): List<ContinueEntry> {
    val used = HashSet<String>(); val out = ArrayList<ContinueEntry>()
    for (p in lib.progress.filter { !it.done && (it.positionMs >= 5000 || it.pageIndex > 0) }.sortedByDescending { it.updatedMs }) {
        val parent = if (p.parent.isNotBlank()) lib.items.firstOrNull { it.pageUrl == p.parent } else null
        val own = lib.items.firstOrNull { it.pageUrl == p.pageUrl }
        val base = parent ?: own ?: continue
        if (!lib.visible(base) || !used.add(base.pageUrl)) continue
        val ep = own ?: Item(p.pageUrl, base.sourceUrl, base.title + (if (p.label.isNotBlank()) " · " + p.label else ""), base.thumb, base.kind, base.adult, categories = base.categories)
        val s = statusOf(p, base.kind)
        out += ContinueEntry(ep, base.title, p.label.ifBlank { if (base.kind == Kind.VIDEO) "Vídeo" else "Quadrinho" }, s?.frac, base.thumb, base)
        if (out.size >= 20) break
    }
    return out
}

@Composable fun CentralScreen(st: AppState, lib: Library, onSearch: () -> Unit) {
    LaunchedEffect(Unit) { st.checkNew(); st.loadFeeds(false) }
    LaunchedEffect(lib.seen.size, lib.sources.size) { st.loadRecs() }
    val cont = remember(lib.progress, lib.items) { continueList(lib) }
    val fresh = lib.items.filter { lib.visible(it) && it.hasNew() }
    val srcs = lib.sources.filter { lib.settings.showAdult || !it.adult }
    val recs = st.recs.filter { g -> srcs.any { it.baseUrl == g.source.baseUrl } }
    // imagens: as que você já guardou (mais recentes primeiro) e as novas das fontes
    val myImages = lib.items.filter { it.kind == Kind.IMAGE && lib.visible(it) }.sortedByDescending { maxOf(it.addedMs, it.updatedMs) }.take(20)
    val myUrls = myImages.map { it.pageUrl }.toSet()
    val feedImages = srcs.flatMap { s -> st.feeds[s.baseUrl].orEmpty().filter { (lib.settings.showAdult || !it.adult) && effKind(s, it) == Kind.IMAGE && it.pageUrl !in myUrls }.map { h ->
        val li = lib.items.firstOrNull { it.pageUrl == h.pageUrl }
        CentralCard(h, s, false, li, li ?: Item(h.pageUrl, s.baseUrl, h.title, h.thumb, Kind.IMAGE, s.adult || h.adult, author = h.author ?: "")) } }
        .distinctBy { it.hit.pageUrl }.take(30)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 8.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Image(painterResource(R.drawable.aniteca_logo), "Aniteca", Modifier.size(36.dp).clip(CircleShape))
                Text("Central", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                TextButton({ st.loadFeeds(true); st.loadRecs(true) }) { Text("↻") }
                TextButton({ onSearch() }) { Text("🔎") }
                Avatar(st, lib, 36.dp) { st.showProfile = true }
            }
        }
        if (cont.isNotEmpty()) item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionTitle("▶ Continuar", "Episódios e quadrinhos da biblioteca que você ainda não terminou")
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(cont, key = { it.item.pageUrl }) { e -> PosterCard(e.cover, e.title, e.sub, 130.dp, null, e.frac) { st.viewing = e.series } }
                }
            }
        }
        if (fresh.isNotEmpty()) item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionTitle("🆕 Novos na sua biblioteca", "Episódios e páginas novas dos seus itens")
                LoopingRow(fresh.size) { idx ->
                    val x = fresh[idx]
                    val n = x.liveCount - x.baseCount
                    PosterCard(x.thumb, x.title, "+$n " + (if (x.kind == Kind.VIDEO) "episódio(s)" else "capítulo(s)/página(s)"), 140.dp, "Novo") { st.viewing = x }
                }
            }
        }
        if (myImages.isNotEmpty() || feedImages.isNotEmpty()) item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionTitle("🖼 Imagens", "Da sua biblioteca e das novidades das fontes de imagem")
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(myImages, key = { "myimg|" + it.pageUrl }) { x -> PosterCard(x.thumb, x.title, null, 130.dp, null, null, null, x.author.ifBlank { null }) { st.viewing = x } }
                    items(feedImages, key = { "feedimg|" + it.hit.pageUrl }) { c -> CentralPoster(st, lib, c) }
                }
            }
        }
        items(recs, key = { "rec|" + it.source.baseUrl }) { g ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionTitle("✨ Para você · " + g.source.name, g.reason)
                val cards = centralCards(st, lib, g.source, g.hits)
                if (cards.isEmpty()) Text("Procurando a série de cada episódio…", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                else LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(cards, key = { it.hit.pageUrl }) { c -> CentralPoster(st, lib, c) }
                }
            }
        }
        items(srcs, key = { "feed|" + it.baseUrl }) { s ->
            val hits = st.feeds[s.baseUrl]?.filter { lib.settings.showAdult || !it.adult }.orEmpty()
            val cards = centralCards(st, lib, s, hits)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionTitle(s.name, "Novidades da primeira página do link")
                if (cards.isEmpty()) Text(when { !st.feeds.containsKey(s.baseUrl) -> "Carregando…"; hits.isEmpty() -> "Nada encontrado nessa página."; else -> "Procurando a série de cada episódio…" },
                    Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                else LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(cards, key = { it.hit.pageUrl }) { c -> CentralPoster(st, lib, c) }
                }
            }
        }
        if (srcs.isEmpty()) item { Text("Nenhuma fonte ainda. Vá em Ajustes → Fontes e adicione o link de um site: as novidades dele aparecem aqui.", Modifier.padding(16.dp)) }
    }
}

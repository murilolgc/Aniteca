package app.midiahub
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** Ajustes → Tor: instalar o Orbot, ligar o Tor/VPN e escolher se a busca passa sempre por ele. */
@Composable fun TorSection(st: AppState) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { while (true) { st.refreshTor(); delay(3000) } }
    @Composable fun line(ok: Boolean, text: String) = Text((if (ok) "✅ " else "⬜ ") + text, style = MaterialTheme.typography.bodyMedium)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Text("Com o Tor, o site não vê o seu endereço de internet e os links .onion funcionam. Quem liga o Tor é o Orbot, o app oficial do projeto Tor.") }
        item { Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            line(st.torInstalled, "Orbot instalado")
            line(st.torUp, "Tor conectado (proxy ${Onion.HOST}:${Onion.PORT})")
            line(st.torVpn, "VPN ativo no aparelho")
        } }
        item { Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Buscar sempre pelo Tor", style = MaterialTheme.typography.bodyLarge)
                Text("Busca, páginas e miniaturas passam pelo Tor. Se o Tor estiver desligado, o app tenta ligar e, se não conseguir, não pesquisa (nada sai fora do Tor). Nuvem e atualizações do app não usam o Tor; downloads e vídeos só usam para links .onion.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(Onion.always, { st.setTorAlways(it) })
        } }
        if (!st.torInstalled) {
            item { Button({ st.installOrbot() }, enabled = !st.torBusy) { Text("⬇ Instalar o Orbot (oficial)") } }
            item { TextButton({ Onion.openStore(ctx) }) { Text("Prefiro instalar pela loja / página oficial") } }
        } else {
            item { Button({ st.startTor() }, enabled = !st.torBusy) { Text("🧅 Ligar o Tor") } }
            item { OutlinedButton({ Onion.openOrbot(ctx) }) { Text("Abrir o Orbot e ligar o VPN") } }
            item { OutlinedButton({ Onion.openVpnSettings(ctx) }) { Text("Deixar o VPN sempre ligado (Android)") } }
        }
        if (st.torBusy && st.torProgress > 0f) item { LinearProgressIndicator(progress = { st.torProgress }, Modifier.fillMaxWidth()) }
        if (st.torMsg.isNotBlank()) item { Text(st.torMsg, style = MaterialTheme.typography.labelLarge) }
        item { Text("VPN do Orbot: no Orbot, ligue \"VPN\" (o Android pede a sua permissão uma vez). O Android não deixa um app ligar o VPN de outro, então essa parte é feita lá. " +
            "Para ele voltar sozinho: em \"Deixar o VPN sempre ligado\", toque na engrenagem ao lado do Orbot e ative \"VPN sempre ativa\" e \"Bloquear conexões sem VPN\".",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

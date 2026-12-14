package app.midiahub

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity

/**
 * Olho simples, só o traço (sem cor própria e sem fundo): aberto = a senha está aparecendo; fechado (com cílios) = a senha está oculta.
 * Fica semi-transparente por cima do campo.
 */
@Composable fun EyeIcon(open: Boolean, modifier: Modifier = Modifier, size: Dp = 24.dp, tint: Color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)) {
    Canvas(modifier.size(size)) {
        val w = this.size.width; val h = this.size.height
        val sw = w * 0.085f
        val line = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        if (open) {
            val p = Path().apply {
                moveTo(w * 0.06f, h * 0.5f)
                quadraticBezierTo(w * 0.5f, h * 0.06f, w * 0.94f, h * 0.5f)
                quadraticBezierTo(w * 0.5f, h * 0.94f, w * 0.06f, h * 0.5f)
                close()
            }
            drawPath(p, tint, style = line)
            drawCircle(tint, radius = w * 0.14f, center = Offset(w * 0.5f, h * 0.5f))
        } else {
            val p = Path().apply {
                moveTo(w * 0.06f, h * 0.42f)
                quadraticBezierTo(w * 0.5f, h * 0.82f, w * 0.94f, h * 0.42f)
            }
            drawPath(p, tint, style = line)
            // cílios
            fun lash(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(tint, Offset(w * x1, h * y1), Offset(w * x2, h * y2), strokeWidth = sw, cap = StrokeCap.Round)
            lash(0.22f, 0.575f, 0.17f, 0.72f); lash(0.5f, 0.62f, 0.5f, 0.79f); lash(0.78f, 0.575f, 0.83f, 0.72f)
        }
    }
}

/** Campo de senha com o botão do olho (semi-transparente, sem fundo) para mostrar ou ocultar o que foi digitado. */
@Composable fun PasswordField(value: String, onValueChange: (String) -> Unit, label: String, modifier: Modifier = Modifier.fillMaxWidth(), isError: Boolean = false) {
    var shown by remember { mutableStateOf(false) }
    OutlinedTextField(value, onValueChange, modifier, label = { Text(label) }, singleLine = true, isError = isError,
        visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        trailingIcon = { IconButton({ shown = !shown }) { EyeIcon(open = shown) } })
}

/** Valida a senha nova + a confirmação; devolve a mensagem de erro ou null se estiver tudo certo. */
fun passwordProblem(p1: String, p2: String): String? = when {
    p1.length < 6 -> "A senha precisa ter pelo menos 6 caracteres."
    p1 != p2 -> "As senhas não são iguais."
    else -> null
}

/** Link de recuperação que chegou por e-mail e abriu o app (aniteca://reset#access_token=...). */
class ResetLink(val access: String?, val refresh: String?, val error: String?)

object ResetLinks {
    var pending by mutableStateOf<ResetLink?>(null)
    /** Lê o link aniteca://reset#... (o Supabase manda o login temporário depois do #). */
    fun handle(data: android.net.Uri?) {
        if (data == null || data.scheme != "aniteca" || data.host != "reset") return
        val q = android.net.Uri.parse("x://x?" + (data.fragment ?: data.query ?: ""))
        val at = q.getQueryParameter("access_token"); val rt = q.getQueryParameter("refresh_token")
        val bad = q.getQueryParameter("error_description") ?: q.getQueryParameter("error")
        val expired = q.getQueryParameter("error_code") == "otp_expired" || bad?.contains("expired", true) == true
        pending = ResetLink(at, rt, when {
            at != null -> null
            expired -> "O link venceu ou já foi usado. Peça outro em \"Esqueci a senha\"."
            else -> "Não consegui abrir o link. Peça outro em \"Esqueci a senha\"."
        })
    }
}

/** Aparece quando o link do e-mail abre o app: escolhe a senha nova (duas vezes) e já entra na conta. */
@Composable fun ResetPasswordDialog(st: AppState, link: ResetLink) {
    var p1 by remember { mutableStateOf("") }; var p2 by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }
    val close: () -> Unit = { ResetLinks.pending = null }
    if (link.error != null) {
        AlertDialog({}, title = { Text("Esqueci a senha") }, text = { Text(link.error) }, confirmButton = { TextButton(close) { Text("OK") } })
        return
    }
    AlertDialog({}, title = { Text("Senha nova") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Escolha a senha nova da sua conta.")
            PasswordField(p1, { p1 = it }, "Senha nova (mín. 6)")
            PasswordField(p2, { p2 = it }, "Confirmar a senha nova", isError = p2.isNotEmpty() && p1 != p2)
            if (st.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (msg.isNotBlank()) Text(msg, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
        } },
        confirmButton = { TextButton({
            val prob = passwordProblem(p1, p2)
            if (prob != null) msg = prob else st.finishRecovery(link, p1) { e -> if (e == null) close() else msg = e }
        }, enabled = !st.busy) { Text("Trocar senha") } },
        dismissButton = { TextButton(close) { Text("Cancelar") } })
}

/**
 * "Esqueci a senha". Pede o e-mail e então:
 *  - se ESTE celular já entrou nessa conta, confirma com a digital (ou bloqueio de tela) e libera a troca direto, sem e-mail;
 *  - senão, manda um link para o e-mail da conta: ao tocar nele (no celular) o Aniteca abre e pede a senha nova
 *    (a digital sozinha não prova que a conta é sua: qualquer um poderia digitar o e-mail de outra pessoa).
 * A senha nova é pedida duas vezes e a conta já fica conectada.
 */
@Composable fun ForgotPasswordDialog(st: AppState, startMail: String, onClose: () -> Unit) {
    val act = LocalContext.current as? FragmentActivity
    var step by remember { mutableStateOf(0) }   // 0 e-mail · 1 digital · 2 link enviado · 3 senha nova
    var mail by remember { mutableStateOf(startMail) }
    var p1 by remember { mutableStateOf("") }; var p2 by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }
    fun sendLink() { st.recoverSend(mail) { e -> if (e == null) { msg = ""; step = 2 } else msg = e } }
    fun askFinger() {
        if (act == null) { msg = "Não consegui abrir a verificação do celular."; return }
        if (!AppLock.available(act)) { msg = "Cadastre uma biometria ou um bloqueio de tela no celular para usar a digital, ou receba um link por e-mail."; return }
        AppLock.prompt(act, "Confirme que é você", { msg = ""; step = 3 }, { msg = it })
    }
    AlertDialog(onClose, title = { Text("Esqueci a senha") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (step) {
                0 -> {
                    Text("Digite o e-mail da sua conta.")
                    OutlinedTextField(mail, { mail = it }, Modifier.fillMaxWidth(), label = { Text("E-mail") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
                }
                1 -> {
                    Text("Este celular já entrou nessa conta. Confirme que é você com a digital (ou o bloqueio de tela) para trocar a senha.")
                    Button({ askFinger() }) { Text("Usar a digital") }
                    TextButton({ msg = ""; sendLink() }, enabled = !st.busy) { Text("Receber link por e-mail") }
                }
                2 -> Text("Enviamos um link para ${mail.trim()}. Abra o e-mail NESTE celular (veja também o spam) e toque em \"Reset password\": o Aniteca abre e você escolhe a senha nova.")
                else -> {
                    Text("Escolha a senha nova.")
                    PasswordField(p1, { p1 = it }, "Senha nova (mín. 6)")
                    PasswordField(p2, { p2 = it }, "Confirmar a senha nova", isError = p2.isNotEmpty() && p1 != p2)
                }
            }
            if (st.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (msg.isNotBlank()) Text(msg, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
        } },
        confirmButton = {
            when (step) {
                0 -> TextButton({
                    if (!mail.contains('@') || mail.trim().length < 5) msg = "Digite um e-mail válido."
                    else { msg = ""; if (st.backend.cloudHasRecoveryKey(mail)) { step = 1; askFinger() } else sendLink() }
                }, enabled = !st.busy) { Text("Continuar") }
                1 -> {}
                2 -> TextButton(onClose) { Text("OK") }
                else -> TextButton({
                    val prob = passwordProblem(p1, p2)
                    if (prob != null) msg = prob
                    else st.recoverPassword(mail, p1) { e -> if (e == null) { st.toast = "Senha trocada ✓"; onClose() } else msg = e }
                }, enabled = !st.busy) { Text("Trocar senha") }
            }
        },
        dismissButton = { if (step != 2) TextButton(onClose) { Text("Cancelar") } })
}

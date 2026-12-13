package app.midiahub
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File

/**
 * Instala o APK baixado. Usa o instalador de sessões do Android, que devolve o MOTIVO se falhar
 * (assinatura diferente, arquivo incompleto, sem espaço...) em vez do "app não instalado" genérico.
 * Se a sessão não puder ser criada, cai no jeito antigo (abrir o APK no instalador). O Android sempre pede a sua confirmação.
 */
object Installer {
    /** Devolve null quando o instalador abriu; senão, a mensagem para mostrar. */
    fun install(ctx: Context, path: String): String? {
        if (Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
            try {
                ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) { /* sem tela de permissão neste aparelho */ }
            return "Ative \"Permitir desta fonte\" para o Aniteca e volte aqui para tocar em Instalar de novo."
        }
        // Android fecha o app quando ele mesmo é atualizado; só com "Exibir sobre outros apps" liberado o app consegue se reabrir sozinho depois (Android 10+).
        // Pede UMA vez; se você não liberar, a atualização instala do mesmo jeito e o app reabre pela notificação.
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(ctx)) {
            val prefs = ctx.getSharedPreferences("aniteca_update", Context.MODE_PRIVATE)
            if (!prefs.getBoolean("overlayAsked", false)) {
                prefs.edit().putBoolean("overlayAsked", true).apply()
                try { ctx.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + ctx.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    return "Para o Aniteca reabrir sozinho depois de atualizar, ative \"Permitir exibir sobre outros apps\" e volte aqui para tocar em Instalar agora. Se preferir não ativar, toque em Instalar agora de novo: ele atualiza e o app reabre pela notificação." } catch (e: Exception) { }
            }
        }
        val f = File(path)
        if (!f.exists() || f.length() < 100_000) return "O arquivo da atualização não está completo. Toque em Baixar de novo."
        return try { session(ctx, f); null } catch (e: Throwable) { viewInstall(ctx, f) }
    }

    private fun session(ctx: Context, f: File) {
        val pi = ctx.packageManager.packageInstaller
        val id = pi.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL))
        val s = pi.openSession(id)
        try {
            f.inputStream().use { ins -> s.openWrite("aniteca.apk", 0, f.length()).use { os -> ins.copyTo(os); s.fsync(os) } }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val pending = PendingIntent.getBroadcast(ctx, id, Intent(ctx, InstallResultReceiver::class.java), flags)
            s.commit(pending.intentSender)
        } catch (e: Throwable) { try { s.abandon() } catch (x: Throwable) { }; throw e }
        finally { try { s.close() } catch (x: Throwable) { } }
    }

    private fun viewInstall(ctx: Context, f: File): String? = try {
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", f)
        ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        null
    } catch (e: Exception) { "Não consegui abrir o instalador: ${e.message}" }
}

/** Recebe o resultado da instalação: abre a confirmação do Android ou mostra por que não instalou. */
class InstallResultReceiver : BroadcastReceiver() {
    @Suppress("DEPRECATION")
    override fun onReceive(ctx: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ""
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java) else intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                if (confirm != null) try { ctx.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Throwable) { }
            }
            PackageInstaller.STATUS_SUCCESS -> { }
            else -> {
                val why = when (status) {
                    PackageInstaller.STATUS_FAILURE_CONFLICT -> "conflito com o app instalado (a assinatura é diferente ou a versão não é compatível)"
                    PackageInstaller.STATUS_FAILURE_INVALID -> "o arquivo do APK está corrompido ou incompleto"
                    PackageInstaller.STATUS_FAILURE_STORAGE -> "falta espaço no aparelho"
                    PackageInstaller.STATUS_FAILURE_BLOCKED -> "o Android ou um app de segurança bloqueou a instalação"
                    PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "o APK não é compatível com este aparelho"
                    PackageInstaller.STATUS_FAILURE_ABORTED -> "a instalação foi cancelada"
                    else -> "falha desconhecida"
                }
                val text = "Não instalou: $why." + (if (msg.isNotBlank()) "\nDetalhe do Android: $msg" else "")
                try { Toast.makeText(ctx, text, Toast.LENGTH_LONG).show() } catch (e: Throwable) { }
                try {
                    val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel("update", "Atualizações", NotificationManager.IMPORTANCE_HIGH))
                    val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(ctx, "update") else Notification.Builder(ctx)
                    nm.notify(7002, b.setSmallIcon(android.R.drawable.stat_notify_error).setContentTitle("Aniteca: a atualização não instalou")
                        .setContentText(why).setStyle(Notification.BigTextStyle().bigText(text)).setAutoCancel(true).build())
                } catch (e: Throwable) { }
            }
        }
    }
}

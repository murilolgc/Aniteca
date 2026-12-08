package app.midiahub
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File

/** Abre o instalador do Android com o APK baixado (o Android sempre pede a sua confirmação). */
object Installer {
    /** Devolve null quando o instalador abriu; senão, a mensagem para mostrar. */
    fun install(ctx: Context, path: String): String? {
        if (Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
            try {
                ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) { /* sem tela de permissão neste aparelho */ }
            return "Ative \"Permitir desta fonte\" para o Aniteca e volte aqui para tocar em Instalar de novo."
        }
        return try {
            val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", File(path))
            ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
            null
        } catch (e: Exception) { "Não consegui abrir o instalador: ${e.message}" }
    }
}

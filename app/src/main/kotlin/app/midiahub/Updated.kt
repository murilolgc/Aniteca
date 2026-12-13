package app.midiahub
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

/**
 * Depois que o Android termina de instalar uma versão nova do Aniteca por cima da antiga, ele avisa o app.
 * Aqui o app reabre sozinho (o Android 10+ só deixa abrir tela em segundo plano se "Exibir sobre outros apps" estiver liberado);
 * se não conseguir, mostra uma notificação "Aniteca atualizado" que abre o app com um toque.
 */
class UpdatedReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val open = Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        try { ctx.startActivity(open) } catch (e: Throwable) { /* bloqueado pelo Android: fica a notificação */ }
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel("update", "Atualizações", NotificationManager.IMPORTANCE_HIGH))
            val pi = PendingIntent.getActivity(ctx, 0, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(ctx, "update") else Notification.Builder(ctx)
            nm.notify(7001, b.setSmallIcon(android.R.drawable.stat_sys_download_done).setContentTitle("Aniteca atualizado ✓")
                .setContentText("Toque para abrir a versão nova.").setContentIntent(pi).setAutoCancel(true).build())
        } catch (e: Throwable) { }
    }
}

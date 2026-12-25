package app.midiahub
import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Bundle
import androidx.fragment.app.FragmentActivity
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.gif.AnimatedImageDecoder
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.gif.GifDecoder
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class AndroidSecrets(private val ctx: Context) : SecretStore {
    private fun encrypted() = EncryptedSharedPreferences.create(ctx, "secrets",
        MasterKey.Builder(ctx).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)

    /**
     * Abre o cofre de segredos sem nunca derrubar o app. Depois de reinstalar (ou de o Android restaurar o backup), o arquivo
     * antigo fica ilegível porque a chave dele foi perdida: isso fechava o app na hora. Agora apaga o arquivo e a chave e recria
     * (só precisa entrar de novo). Se o aparelho tiver o cofre do Android com defeito, guarda sem criptografia só para o app abrir.
     */
    private val p: android.content.SharedPreferences = run {
        try { return@run encrypted() } catch (e: Throwable) { /* tenta limpar e recriar */ }
        try {
            ctx.deleteSharedPreferences("secrets")
            java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry("_androidx_security_master_key_") }
            return@run encrypted()
        } catch (e: Throwable) { /* último recurso */ }
        ctx.getSharedPreferences("secrets_plain", Context.MODE_PRIVATE)
    }
    override fun get(k: String): String? = try { p.getString(k, null) } catch (e: Throwable) { null }
    override fun put(k: String, v: String?) { try { p.edit().apply { if (v == null) remove(k) else putString(k, v) }.apply() } catch (e: Throwable) { } }
}

class MidiaApp : Application() {
    override fun onCreate() {
        super.onCreate(); WebSearch.appCtx = applicationContext; Net.cookieProvider = { u -> try { android.webkit.CookieManager.getInstance().getCookie(u).orEmpty() } catch (e: Exception) { "" } }; Net.playRenderer = { u, ck -> kotlinx.coroutines.runBlocking { WebSearch.render(u, ck, expand = false, play = true) }?.let { it.html to it.url } }; Net.renderer = { u, ck -> kotlinx.coroutines.runBlocking { WebSearch.render(u, ck, expand = true) }?.let { it.html to it.url } }; DownloadCenter.appCtx = applicationContext
        Config.APP_VERSION = try { packageManager.getPackageInfo(packageName, 0).versionName ?: "0" } catch (e: Throwable) { "0" }
        try { File(File(filesDir, "data"), "updates").listFiles()?.forEach { it.delete() } } catch (e: Throwable) { }   // o APK da atualização já foi usado
        // se o app fechar sozinho, guarda o erro: na próxima abertura ele aparece na tela, para copiar e mandar
        val old = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try { File(filesDir, "crash.txt").writeText("Aniteca ${Config.APP_VERSION} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}\n\n" + android.util.Log.getStackTraceString(e).take(6000)) } catch (x: Throwable) { }
            old?.uncaughtException(t, e)
        }
    }
    val backend: Backend by lazy { JvmBackend(File(filesDir, "data").apply { mkdirs() }, AndroidSecrets(this)) }
}

/** Mostrada quando o app fechou sozinho da última vez: o erro para copiar e mandar. */
@Composable fun CrashScreen(text: String, onRetry: () -> Unit) {
    val ctx = LocalContext.current
    MaterialTheme {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.statusBarsPadding().padding(16.dp)) {
                Text("O Aniteca fechou sozinho", style = MaterialTheme.typography.titleLarge)
                Text("Toque em Copiar o erro e mande para quem faz o app. Depois toque em Tentar abrir de novo.", Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium)
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { Text(text, fontFamily = FontFamily.Monospace, fontSize = 11.sp) }
                Spacer(Modifier.height(8.dp))
                Button({ (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("erro do Aniteca", text)) }, Modifier.padding(bottom = 4.dp)) { Text("Copiar o erro") }
                Button(onRetry) { Text("Tentar abrir de novo") }
            }
        }
    }
}

class MainActivity : FragmentActivity() {
    private var started = false      // false = está mostrando a tela do erro (não mexe no app por trás)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WebSearch.activityRef = java.lang.ref.WeakReference(this)   // o navegador invisível dos downloads é preso à janela (página "escondida" não roda o player)
        val crashFile = File(filesDir, "crash.txt")
        val crash = try { if (crashFile.exists()) crashFile.readText() else null } catch (e: Throwable) { null }
        if (crash != null) { setContent { CrashScreen(crash) { crashFile.delete(); recreate() } }; return }
        started = true
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 7)   // para mostrar o andamento dos downloads em segundo plano
        SingletonImageLoader.setSafe { ctx ->
            ImageLoader.Builder(ctx).components {
                add(OkHttpNetworkFetcherFactory(callFactory = { Net.imageClient }))   // imagens com Referer do site
                if (Build.VERSION.SDK_INT >= 28) add(AnimatedImageDecoder.Factory()) else add(GifDecoder.Factory())
            }.build()
        }
        val backend = (application as MidiaApp).backend
        AppLock.locked = backend.biometricEnabled()   // ao abrir, pede biometria (se ativada)
        ResetLinks.handle(intent?.data)   // aberto pelo link do e-mail "Esqueci a senha"
        Ratings.attach(backend)
        Mal.handle(intent?.data)          // volta do login do MyAnimeList
        setContent { App(backend) }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        ResetLinks.handle(intent.data)
        if (started) Ratings.attach((application as MidiaApp).backend)
        Mal.handle(intent.data)
    }

    override fun onStart() {
        super.onStart()
        if (!started) return
        val b = (application as MidiaApp).backend
        // voltou depois de mais de 30 segundos fora: pede biometria de novo
        if (b.biometricEnabled() && AppLock.leftAt > 0 && SystemClock.elapsedRealtime() - AppLock.leftAt > 30_000) AppLock.locked = true
    }

    override fun onStop() {
        super.onStop()
        if (!started) return
        AppLock.leftAt = SystemClock.elapsedRealtime()
        val b = (application as MidiaApp).backend
        CoroutineScope(Dispatchers.Default).launch { b.onLeave() }
    }
}

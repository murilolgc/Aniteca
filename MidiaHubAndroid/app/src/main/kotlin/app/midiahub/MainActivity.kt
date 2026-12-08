package app.midiahub
import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.gif.AnimatedImageDecoder
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.gif.GifDecoder
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class AndroidSecrets(ctx: Context) : SecretStore {
    private val p = EncryptedSharedPreferences.create(ctx, "secrets",
        MasterKey.Builder(ctx).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
    override fun get(k: String): String? = p.getString(k, null)
    override fun put(k: String, v: String?) { p.edit().apply { if (v == null) remove(k) else putString(k, v) }.apply() }
}

class MidiaApp : Application() {
    override fun onCreate() { super.onCreate(); WebSearch.appCtx = applicationContext }
    val backend: Backend by lazy { JvmBackend(File(filesDir, "data").apply { mkdirs() }, AndroidSecrets(this)) }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SingletonImageLoader.setSafe { ctx ->
            ImageLoader.Builder(ctx).components {
                add(OkHttpNetworkFetcherFactory(callFactory = { Net.imageClient }))   // imagens com Referer do site
                if (Build.VERSION.SDK_INT >= 28) add(AnimatedImageDecoder.Factory()) else add(GifDecoder.Factory())
            }.build()
        }
        val backend = (application as MidiaApp).backend
        setContent { App(backend) }
    }

    override fun onStop() {
        super.onStop()
        val b = (application as MidiaApp).backend
        CoroutineScope(Dispatchers.Default).launch { b.onLeave() }
    }
}

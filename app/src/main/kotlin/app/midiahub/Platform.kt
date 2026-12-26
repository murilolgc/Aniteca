package app.midiahub
import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.coroutines.resume
import android.app.Activity
import android.content.pm.ActivityInfo
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.MotionEvent
import android.view.View
import android.webkit.WebChromeClient
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import android.annotation.SuppressLint
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.Button
import androidx.compose.material3.Surface
import android.net.Uri
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import java.io.ByteArrayInputStream
import java.io.File

@Composable
fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) = BackHandler(enabled, onBack)

/** Toca vídeo online (inclui HLS) ou arquivo baixado, enviando Referer e cookie do site, e retomando de onde parou. */
@OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun VideoPlayer(url: String, startMs: Long, onProgress: (Long, Long) -> Unit, modifier: Modifier = Modifier,
                referer: String? = null, cookie: String = "", title: String = "", full: Boolean = false, onFull: (() -> Unit)? = null,
                onBack: (() -> Unit)? = null, onError: (String) -> Unit = {}) {
    var zoom by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    val onErr by rememberUpdatedState(onError)
    val onProg by rememberUpdatedState(onProgress)
    val player = remember(url) {
        val headers = HashMap<String, String>()
        headers["User-Agent"] = Net.UA
        if (referer != null) headers["Referer"] = referer
        if (cookie.isNotBlank()) headers["Cookie"] = cookie
        val http = DefaultHttpDataSource.Factory().setDefaultRequestProperties(headers).setAllowCrossProtocolRedirects(true)
        ExoPlayer.Builder(ctx).setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(ctx, http))).build().apply {
            setMediaItem(MediaItem.fromUri(if (url.startsWith("/")) Uri.fromFile(File(url)) else Uri.parse(url)))
            addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) { onErr(error.message ?: "erro") }
                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_READY) onProg(this@apply.currentPosition, this@apply.duration.coerceAtLeast(0L))   // duração do vídeo
                }
            })
            prepare(); if (startMs > 0) seekTo(startMs); playWhenReady = true
        }
    }
    LaunchedEffect(player) { while (true) { delay(5000); if (player.isPlaying) onProg(player.currentPosition, player.duration.coerceAtLeast(0L)) } }
    DisposableEffect(player) { onDispose { onProg(player.currentPosition, player.duration.coerceAtLeast(0L)); player.release() } }
    Box(modifier) {
        AndroidView(factory = { PlayerView(it).apply { this.player = player; useController = false } },
            update = { it.resizeMode = if (zoom) androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM else androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT },
            modifier = Modifier.fillMaxSize())
        key(player) { VideoHud(player, title, full, onFull, onBack, zoom) { zoom = !zoom } }
    }
}

/** Tela cheia em paisagem (esconde as barras do sistema) enquanto [enabled]. */
@Composable
fun SetLandscape(enabled: Boolean) {
    val ctx = LocalContext.current
    DisposableEffect(enabled) {
        val act = ctx as? Activity
        if (enabled && act != null) {
            act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            val c = WindowCompat.getInsetsController(act.window, act.window.decorView)
            c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            c.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            if (enabled && act != null) {
                act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                WindowCompat.getInsetsController(act.window, act.window.decorView).show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }
}

private val streamRx = Regex("""\.(m3u8|mp4|webm|mpd)(/?\?|#|/?$)""", RegexOption.IGNORE_CASE)
private val notStreamRx = Regex("preview|trailer|thumb|sprite|teaser|/ads?/|[-_./]ads?[-_./]|adserver|adsystem|\\bvast\\b|vpaid|preroll|pre-roll|promo|tracking|pixel|imasdk|googleads|advert|sponsor|banner|sample|/bg\\.mp4", RegexOption.IGNORE_CASE)

/** Procura pop-ups de tela cheia (e fecha), o player (para clicar) e o endereço do vídeo na própria página. */
private val DETECT_JS = """
(function(){
  var W=window.innerWidth,H=window.innerHeight,out={W:W,H:H,overlay:false,closed:false,player:null,video:null};
  function vis(e){var r=e.getBoundingClientRect();return r.width>0&&r.height>0;}
  var els=document.body?document.body.querySelectorAll('*'):[];
  var best=null,bestZ=-1;
  for(var i=0;i<els.length;i++){
    var e=els[i],cs=getComputedStyle(e);
    if(cs.display==='none'||cs.visibility==='hidden')continue;
    if(cs.position!=='fixed'&&cs.position!=='absolute'&&cs.position!=='sticky')continue;
    var z=parseInt(cs.zIndex);if(isNaN(z))z=0;
    var r=e.getBoundingClientRect();
    if(r.width>=W*0.7&&r.height>=H*0.6&&z>=10&&e.tagName!=='BODY'&&e.tagName!=='HTML'){
      if(e.querySelector('video'))continue;
      var f=e.querySelector('iframe');if(f&&/embed|player|video|stream/i.test(f.src||''))continue;
      if(z>=bestZ){best=e;bestZ=z;}
    }
  }
  if(best){
    out.overlay=true;
    var btn=best.querySelectorAll('button,a,div,span,svg,img'),rx=/close|fechar|skip|pular|continu|aceit|accept|^ok$|entrar|^sim$|×|✕|✖/i;
    for(var j=0;j<btn.length;j++){
      var b=btn[j],t=((b.innerText||'')+' '+(b.getAttribute('aria-label')||'')+' '+(typeof b.className==='string'?b.className:'')+' '+(b.id||'')).trim();
      if(t.length<60&&rx.test(t)&&vis(b)){try{b.click();}catch(x){}out.closed=true;break;}
    }
    try{best.click();}catch(x){}
    best.style.setProperty('display','none','important');
    out.closed=true;
  }
  var vs=document.querySelectorAll('video'),v=null,va=0,adrx=/(^|[-_ ])(ads?|advert\w*|banner|sponsor\w*|popup|vast|vpaid|ima|promo|preroll)([-_ ]|$)/i;
  for(var q=0;q<vs.length;q++){
    var e2=vs[q],bad=false,p2=e2;
    while(p2&&p2!==document.body){var cn=(typeof p2.className==='string'?p2.className:'')+' '+(p2.id||'');if(adrx.test(cn)){bad=true;break;}p2=p2.parentElement;}
    if(bad)continue;
    var rr=e2.getBoundingClientRect(),ar=rr.width*rr.height;
    if(ar>va){va=ar;v=e2;}
  }
  if(v){
    var s=v.currentSrc||v.src;if(s&&s.indexOf('http')===0)out.video=s;
    var r=v.getBoundingClientRect();if(r.width>50)out.player={x:r.left+r.width/2,y:r.top+r.height/2};
  }
  if(!out.player){
    var fr=document.querySelectorAll('iframe'),bi=null,ba=0;
    for(var k=0;k<fr.length;k++){
      var r2=fr[k].getBoundingClientRect(),a=r2.width*r2.height,src=fr[k].src||'';
      if(a>ba&&r2.width>200&&r2.height>120&&!/ads?|banner|doubleclick|facebook|twitter|disqus/i.test(src)){ba=a;bi=r2;}
    }
    if(bi)out.player={x:bi.left+bi.width/2,y:bi.top+bi.height/2};
  }
  /* proteção do "primeiro clique": uma camada invisível (transparente, sem texto) por cima do player que engole o 1º toque */
  function invis(e){
    var cs=getComputedStyle(e);
    if(parseFloat(cs.opacity)<0.05)return true;
    var bg=cs.backgroundColor||'';
    var clear=(bg==='transparent'||/^rgba\(.*,\s*0(\.0+)?\)$/.test(bg))&&(!cs.backgroundImage||cs.backgroundImage==='none');
    var has=((e.innerText||'').trim().length>0)||!!e.querySelector('img,svg,video,iframe,canvas,button,input');
    return clear&&!has;
  }
  function trapAt(x,y){
    var t=document.elementFromPoint(x,y);
    if(!t||t.tagName==='BODY'||t.tagName==='HTML'||t.tagName==='VIDEO'||t.tagName==='IFRAME'||t.tagName==='CANVAS')return null;
    if(t.closest&&t.closest('video,iframe'))return null;
    var r=t.getBoundingClientRect();
    if(r.width<W*0.25||r.height<H*0.1)return null;
    return invis(t)?t:null;
  }
  var tpt=out.player?{x:out.player.x,y:out.player.y}:{x:W/2,y:H/2};
  var trap=trapAt(tpt.x,tpt.y);
  if(trap){window.__anitTrap=trap;out.trap=tpt;}
  if(!out.player){
    var pb=document.querySelector('.jw-icon-display,.vjs-big-play-button,.plyr__control--overlaid,[class*=play-btn],[class*=play_button],[aria-label*=lay]');
    if(pb&&vis(pb)){var r3=pb.getBoundingClientRect();out.player={x:r3.left+r3.width/2,y:r3.top+r3.height/2};}
  }
  return JSON.stringify(out);
})()
"""

/** Depois de tocar na camada invisível: ela deixa de pegar toques (o próximo toque cai no player). */
private const val HIDE_TRAP_JS = "(function(){var e=window.__anitTrap;if(e){e.style.setProperty('pointer-events','none','important');e.style.setProperty('display','none','important');}window.__anitTrap=null;return 1;})()"

private fun tap(wv: WebView, x: Float, y: Float) {
    val t = SystemClock.uptimeMillis()
    val down = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x, y, 0)
    val up = MotionEvent.obtain(t, t + 70, MotionEvent.ACTION_UP, x, y, 0)
    wv.dispatchTouchEvent(down); wv.dispatchTouchEvent(up); down.recycle(); up.recycle()
}

/**
 * "Modo compatível": abre a página do vídeo. Com [auto], fecha sozinho o pop-up de tela cheia, clica no player e
 * procura o endereço do vídeo (avisando em [onStream] para tocar no player do app, com tela cheia). O botão de tela
 * cheia do player do próprio site também funciona.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebPage(url: String, cookie: String, modifier: Modifier = Modifier, auto: Boolean = false,
    grab: Array<(suspend () -> WebSearch.Result?)?>? = null, onStream: (List<Sniffed>) -> Unit = {}) {
    val holder = remember { arrayOfNulls<WebView>(1) }
    var fsView by remember { mutableStateOf<View?>(null) }
    var fsCb by remember { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }
    var status by remember { mutableStateOf("") }
    val onStreamNow by rememberUpdatedState(onStream)
    val found = remember { java.util.concurrent.CopyOnWriteArrayList<Sniffed>() }
    val main = remember { Handler(Looper.getMainLooper()) }
    SetLandscape(fsView != null)
    PlatformBackHandler(fsView != null) { fsCb?.onCustomViewHidden(); fsView = null; fsCb = null }
    DisposableEffect(Unit) { onDispose { holder[0]?.destroy() } }
    // o app pede a página que está aberta (endereço e HTML já montado) para tentar ler de novo
    val reader: suspend () -> WebSearch.Result? = {
        val wv = holder[0]; val at = wv?.url
        if (wv == null || at == null || !at.startsWith("http")) null
        else WebSearch.Result(WebSearch.dec(WebSearch.eval(wv, "document.documentElement.outerHTML")), at)
    }
    grab?.set(0, reader)
    // vídeo achado: espera um instante para reunir as opções e avisa o app
    LaunchedEffect(auto, url) {
        if (!auto) return@LaunchedEffect
        while (found.isEmpty()) delay(400)
        delay(3500)   // junta as opções (propagandas costumam vir primeiro) e escolhe o vídeo mais longo
        val snap = found.toList()
        val order = withContext(Dispatchers.IO) { Net.rank(snap.map { it.url }, url, cookie) }
        onStreamNow(order.mapNotNull { u -> snap.firstOrNull { it.url == u } }.ifEmpty { snap })
    }
    // rotina automática: fecha pop-up, clica no player, procura o vídeo
    LaunchedEffect(auto, url) {
        if (!auto) return@LaunchedEffect
        delay(1500)
        var overlayTaps = 0; var playerTaps = 0; var trapTaps = 0
        repeat(40) {
            val wv = holder[0] ?: return@LaunchedEffect
            if (found.isNotEmpty()) { status = ""; return@LaunchedEffect }
            val o = try { JSONObject(WebSearch.dec(WebSearch.eval(wv, DETECT_JS))) } catch (e: Exception) { null }
            if (o != null) {
                val k = wv.width / o.optDouble("W", wv.width.toDouble()).coerceAtLeast(1.0)
                val vsrc = o.optString("video")
                if (vsrc.startsWith("http")) {
                    found.add(Sniffed(vsrc, url, CookieManager.getInstance().getCookie(vsrc) ?: "")); return@LaunchedEffect
                }
                val trap = o.optJSONObject("trap")
                if (o.optBoolean("overlay")) {
                    status = "Fechando pop-up…"
                    if (overlayTaps < 6) { tap(wv, wv.width / 2f, wv.height / 2f); overlayTaps++ }
                } else if (trap != null && trapTaps < 8) {
                    // proteção invisível do "primeiro clique": toca nela (toque de verdade) e a tira da frente do player
                    status = "Liberando o player…"
                    tap(wv, (trap.getDouble("x") * k).toFloat(), (trap.getDouble("y") * k).toFloat()); trapTaps++
                    delay(350); WebSearch.eval(wv, HIDE_TRAP_JS)
                } else {
                    val p = o.optJSONObject("player")
                    if (p != null && playerTaps < 10) { status = "Abrindo o vídeo…"; tap(wv, (p.getDouble("x") * k).toFloat(), (p.getDouble("y") * k).toFloat()); playerTaps++ }
                    else if (p == null) status = "Procurando o vídeo na página…"
                }
            }
            delay(900)
        }
        status = ""
    }
    Box(modifier) {
        AndroidView(modifier = Modifier.fillMaxSize(), factory = { ctx ->
            WebView(ctx).apply {
                holder[0] = this
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.mediaPlaybackRequiresUserGesture = false
                settings.setSupportMultipleWindows(false)
                settings.javaScriptCanOpenWindowsAutomatically = false
                settings.userAgentString = Net.UA
                if (cookie.isNotBlank()) {
                    val cm = CookieManager.getInstance(); cm.setAcceptCookie(true)
                    cookie.split(";").forEach { cm.setCookie(url, it.trim()) }; cm.flush()
                }
                val siteHost = Uri.parse(url).host?.removePrefix("www.")
                webChromeClient = object : WebChromeClient() {
                    override fun onShowCustomView(view: View, callback: CustomViewCallback) { fsView = view; fsCb = callback }
                    override fun onHideCustomView() { fsView = null; fsCb = null }
                    override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message?): Boolean = false
                }
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, u: String) { if (AdBlock.enabled) view.evaluateJavascript(AdBlock.cosmeticJs, null) }   // esconde os espaços de banner
                    // não deixa a página pular para outro site (pop-ups e redirecionamentos de anúncio)
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                        request.isForMainFrame && request.url.host?.removePrefix("www.") != siteHost
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                        val u = request.url.toString()
                        AdBlock.intercept(request, siteHost)?.let { return it }
                        if (auto && streamRx.containsMatchIn(u) && !notStreamRx.containsMatchIn(u)) {
                            val ref = request.requestHeaders["Referer"] ?: url
                            main.post { if (found.none { it.url == u }) found.add(Sniffed(u, ref, CookieManager.getInstance().getCookie(u) ?: "")) }
                        }
                        return null
                    }
                }
                loadUrl(url)
            }
        })
        fsView?.let { v -> AndroidView(modifier = Modifier.fillMaxSize().background(Color.Black), factory = { ctx ->
            FrameLayout(ctx).apply { addView(v, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)) } }) }
        if (status.isNotBlank()) Text(status, Modifier.align(Alignment.TopCenter).padding(8.dp).background(Color(0xAA000000)).padding(horizontal = 10.dp, vertical = 4.dp), color = Color.White)
    }
}

/**
 * Pesquisa como uma pessoa: abre o site num navegador invisível, digita na barra de pesquisa, aperta buscar
 * (Enter e botão), espera a página de resultados carregar e devolve o HTML dela.
 */
object WebSearch {
    lateinit var appCtx: Context
    class Result(val html: String, val url: String)

    private val FILL = """
(function(q){
  var sels=['input[type=search]','input[name=s]','input[name=q]','input[name=search]','input[name=query]','input[name=keyword]','input[name=term]','input[name=searchword]','input[name=story]','input[placeholder*=earch i]','input[placeholder*=usca i]','input[placeholder*=igite i]','input[placeholder*=ome i]','input[placeholder*=esquis i]','input[placeholder*=rocur i]','input[type=text]'];
  var el=null;
  for(var i=0;i<sels.length&&!el;i++){
    var l=document.querySelectorAll(sels[i]);
    for(var j=0;j<l.length;j++){
      var e=l[j];
      if(e.disabled||e.type=='hidden'||e.type=='password')continue;
      if(i==sels.length-1){var r=e.getBoundingClientRect(); if(r.width<=0)continue;}
      el=e;break;
    }
  }
  if(!el)return 'NOINPUT';
  el.focus();
  var d=Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value');
  if(d&&d.set)d.set.call(el,q);else el.value=q;
  el.dispatchEvent(new Event('input',{bubbles:true}));
  el.dispatchEvent(new Event('change',{bubbles:true}));
  var k=function(t){el.dispatchEvent(new KeyboardEvent(t,{key:'Enter',code:'Enter',keyCode:13,which:13,bubbles:true}));};
  k('keydown');k('keypress');k('keyup');
  var f=el.form;
  if(f){
    var b=f.querySelector('button[type=submit],input[type=submit],button:not([type])');
    if(b){b.click();}else if(f.requestSubmit){f.requestSubmit();}else{f.submit();}
  }
  return 'OK';
})
"""

    internal suspend fun eval(wv: WebView, js: String): String? = withTimeoutOrNull(6000) {
        suspendCancellableCoroutine<String?> { c -> wv.evaluateJavascript(js) { c.resume(it) } }
    }
    internal fun dec(raw: String?): String = try { (JSONTokener(raw ?: "null").nextValue() as? String) ?: "" } catch (e: Exception) { raw?.trim('"') ?: "" }

    /**
     * Abre a página como o player faria para assistir: navegador invisível, fecha pop-up de tela cheia, clica no player e junta os endereços de vídeo
     * que passarem pela rede. Devolve os vídeos achados, o mais provável (o mais longo, sem propaganda) primeiro, com o Referer e o cookie de cada um.
     */
    @Volatile var activityRef: java.lang.ref.WeakReference<Activity>? = null
    private val sniffGate = kotlinx.coroutines.sync.Semaphore(1)   // um navegador invisível por vez

    /** Tira da frente o que cobre a tela (anúncio/aviso em tela cheia com z-index alto); nunca mexe no que contém o vídeo ou o player (iframe). */
    private val CLEAR_OVERLAYS = """
(function(){var W=innerWidth,H=innerHeight,n=0,els=document.querySelectorAll('body *');
for(var i=0;i<els.length;i++){var e=els[i],cs=getComputedStyle(e);
if(cs.position!=='fixed'&&cs.position!=='absolute')continue;
var r=e.getBoundingClientRect();if(r.width<W*0.5||r.height<H*0.3)continue;
if((parseInt(cs.zIndex)||0)<100)continue;
if(e.tagName==='VIDEO'||e.querySelector('video')||e.querySelector('iframe'))continue;
e.style.setProperty('display','none','important');n++;}
if(document.body)document.body.style.setProperty('overflow','auto','important');return n;})()
"""
    /** Clique "de dentro da página" no ponto (x,y) em pixels CSS: complementa o toque de verdade (que é o único que entra em iframe de outro site). */
    private fun jsClick(x: Double, y: Double) =
        "(function(x,y){var e=document.elementFromPoint(x,y);if(!e)return 0;['pointerdown','mousedown','pointerup','mouseup','click'].forEach(function(t){try{e.dispatchEvent(new MouseEvent(t,{bubbles:true,cancelable:true,clientX:x,clientY:y,view:window}));}catch(z){}});return 1;})($x,$y)"

    /**
     * Abre a página como o player faria para assistir: navegador (invisível, mas preso à janela para a página achar que está aberta), fecha pop-up de
     * tela cheia, tira anúncio da frente do vídeo, clica no player e junta os endereços de vídeo que passarem pela rede. Espera até [maxMs] (anúncios
     * costumam segurar o vídeo por alguns segundos). Devolve os vídeos achados, o mais provável (o mais longo, sem propaganda) primeiro.
     */
    @SuppressLint("SetJavaScriptEnabled")
    suspend fun sniff(url: String, cookie: String, maxMs: Long = 55_000L): List<Sniffed> = sniffGate.withPermit { withContext(Dispatchers.Main) {
        val found = java.util.concurrent.CopyOnWriteArrayList<Sniffed>()
        val siteHost = Uri.parse(url).host?.removePrefix("www.")
        val act = activityRef?.get()?.takeIf { !it.isFinishing && !it.isDestroyed }
        val wv = WebView(act ?: appCtx)
        var box: FrameLayout? = null
        try {
            wv.settings.javaScriptEnabled = true; wv.settings.domStorageEnabled = true
            wv.settings.mediaPlaybackRequiresUserGesture = false
            wv.settings.setSupportMultipleWindows(false); wv.settings.javaScriptCanOpenWindowsAutomatically = false
            wv.settings.userAgentString = Net.UA
            if (cookie.isNotBlank()) { val cm = CookieManager.getInstance(); cm.setAcceptCookie(true); cookie.split(";").forEach { cm.setCookie(url, it.trim()) }; cm.flush() }
            if (act != null) {
                // preso à janela, com tamanho de tela, quase transparente e sem pegar toques: a página acha que está aberta e o player roda
                box = object : FrameLayout(act) { override fun dispatchTouchEvent(ev: MotionEvent?): Boolean = false }
                box.alpha = 0.01f
                box.addView(wv, FrameLayout.LayoutParams(1080, 1920))
                (act.window.decorView as ViewGroup).addView(box, FrameLayout.LayoutParams(1080, 1920))
            } else {
                wv.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY))
                wv.layout(0, 0, 1080, 1920)
            }
            wv.webChromeClient = object : WebChromeClient() {
                override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message?): Boolean = false
            }
            wv.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                    request.isForMainFrame && request.url.host?.removePrefix("www.") != siteHost
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                    val u = request.url.toString()
                    AdBlock.intercept(request, siteHost)?.let { return it }
                    if (streamRx.containsMatchIn(u) && !notStreamRx.containsMatchIn(u)) {
                        val ref = request.requestHeaders["Referer"] ?: url
                        val ck = CookieManager.getInstance().getCookie(u) ?: ""
                        Net.captureHeaders(u, request.requestHeaders, ck)      // o download repete exatamente o que o navegador mandou
                        if (found.none { it.url == u }) found.add(Sniffed(u, ref, ck))
                    }
                    return null
                }
            }
            wv.loadUrl(url)
            delay(2000)
            var overlayTaps = 0; var playerTaps = 0; var trapTaps = 0; var round = 0
            val t0 = SystemClock.uptimeMillis()
            while (SystemClock.uptimeMillis() - t0 < maxMs) {
                if (found.isNotEmpty()) { delay(3000); break }   // junta as opções (propagandas costumam vir primeiro) e escolhe o vídeo mais longo
                round++
                val o = try { JSONObject(dec(eval(wv, DETECT_JS))) } catch (e: Exception) { null }
                if (o != null) {
                    val k = wv.width / o.optDouble("W", wv.width.toDouble()).coerceAtLeast(1.0)
                    val vsrc = o.optString("video")
                    if (vsrc.startsWith("http")) { found.add(Sniffed(vsrc, url, CookieManager.getInstance().getCookie(vsrc) ?: "")); break }
                    val trap = o.optJSONObject("trap")
                    if (o.optBoolean("overlay")) { if (overlayTaps < 6) { tap(wv, wv.width / 2f, wv.height / 2f); overlayTaps++ } }
                    else if (trap != null && trapTaps < 8) {
                        // proteção invisível do "primeiro clique": toca nela (toque de verdade, mais o clique de dentro da página) e a tira da frente
                        tap(wv, (trap.getDouble("x") * k).toFloat(), (trap.getDouble("y") * k).toFloat())
                        eval(wv, jsClick(trap.getDouble("x"), trap.getDouble("y")))
                        trapTaps++; delay(350); eval(wv, HIDE_TRAP_JS)
                    }
                    else {
                        val p = o.optJSONObject("player")
                        if (p != null && playerTaps < 10 && (round % 2 == 1 || trapTaps > 0)) {
                            tap(wv, (p.getDouble("x") * k).toFloat(), (p.getDouble("y") * k).toFloat())
                            eval(wv, jsClick(p.getDouble("x"), p.getDouble("y")))
                            playerTaps++
                        }
                    }
                }
                if (round % 4 == 3) eval(wv, CLEAR_OVERLAYS)      // anúncio em cima do vídeo: tira da frente
                delay(900)
            }
        } finally {
            try { wv.stopLoading(); (box?.parent as? ViewGroup)?.removeView(box); box?.removeAllViews(); wv.destroy() } catch (e: Exception) { }
        }
        val snap = found.toList()
        if (snap.isEmpty()) emptyList() else {
            val order = withContext(Dispatchers.IO) { Net.rank(snap.map { it.url }, url, cookie) }
            order.mapNotNull { u -> snap.firstOrNull { it.url == u } }.ifEmpty { snap }
        }
    } }

    /** Abre a página num navegador invisível, rola até o fim (para carregar o que é preguiçoso) e devolve o HTML já montado pelo JavaScript. */
    /** Clica em "Ver mais", "Ver tudo", "Carregar mais"... (botões de JavaScript); links de verdade o app segue sozinho, então esses não são clicados. */
    private val CLICK_MORE = """
(function(){
  var rxA=/^(ver|mostrar|exibir|carregar|load|show|view|see|expandir|expand|leia|read|abrir|open)\s*(mais|tudo|todos|todas|todo|all|more|full|everything|completo|completa)\b/i;
  var rxB=/^(todos|all)\s+(os\s+|as\s+)?(cap[ií]tulos|chapters|epis[oó]dios|episodes|p[aá]ginas|pages|resultados|results|v[ií]deos|videos)/i;
  var rxC=/^(mais|more)\s*(cap[ií]tulos|chapters|epis[oó]dios|episodes|resultados|results|v[ií]deos|videos|p[aá]ginas|pages|itens|items)?\s*\.{0,3}$/i;
  var cls='[class*="load-more" i],[class*="loadmore" i],[class*="show-more" i],[class*="showmore" i],[class*="view-all" i],[class*="viewall" i],[class*="view-more" i],[class*="read-more" i],[class*="more-btn" i],[class*="btn-more" i],[id*="load-more" i],[id*="loadmore" i],[id*="view-all" i],[id*="show-more" i],[data-action*="more" i],[data-role*="more" i]';
  var n=0, els=document.querySelectorAll('a,button,summary,span,div,li,p,label,input[type=button],input[type=submit],[role=button],[onclick],'+cls);
  for(var i=0;i<els.length;i++){
    var e=els[i]; var leaf=(e.children.length==0||['A','BUTTON','SUMMARY','LABEL'].indexOf(e.tagName)>=0);
    var t=(e.tagName=='INPUT'?e.value:(leaf?e.textContent:'')).replace(/\s+/g,' ').trim();
    var byCls=false; try{byCls=e.matches(cls);}catch(x){}
    if(t.length>40||/coment|comment|login|entrar|cadastr|sign/i.test(t))continue;
    if(!(byCls&&t.length>=2) && !(t.length>=3&&(rxA.test(t)||rxB.test(t)||rxC.test(t))))continue;
    if(e.closest&&e.closest('nav,header,footer,aside'))continue;
    if(e.getClientRects().length==0)continue; var cs=window.getComputedStyle(e); if(cs.visibility=='hidden'||cs.display=='none')continue;   // vale por existir na página (o navegador invisível não tem tela)
    if(e.disabled||e.getAttribute('aria-disabled')=='true'||e.getAttribute('data-clicked-by-app'))continue;
    var href=e.getAttribute?e.getAttribute('href'):null;
    if(href&&href.charAt(0)!='#'&&href.indexOf('javascript')!=0)continue;
    try{e.scrollIntoView({block:'center'});}catch(x){}
    try{e.click();e.setAttribute('data-clicked-by-app',String((+e.getAttribute('data-clicked-by-app')||0)+1));n++;}catch(x){}
    if(n>=3)break;
  }
  return n;
})()
"""

    /** [expand]: além de rolar até o fim, clica nos botões "Ver mais/Ver tudo/Carregar mais" até a lista parar de crescer. */
    @SuppressLint("SetJavaScriptEnabled")
    suspend fun render(url: String, cookie: String, expand: Boolean = false, play: Boolean = false): Result? = withContext(Dispatchers.Main) {
        val wv = WebView(appCtx)
        val loaded = Channel<String>(Channel.UNLIMITED)
        try {
            // sem tela, o navegador não faz o layout: dá um tamanho de celular para os botões e as imagens "preguiçosas" existirem de verdade
            wv.measure(android.view.View.MeasureSpec.makeMeasureSpec(1080, android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.makeMeasureSpec(2200, android.view.View.MeasureSpec.EXACTLY))
            wv.layout(0, 0, 1080, 2200)
            with(wv.settings) {
                javaScriptEnabled = true; domStorageEnabled = true; userAgentString = Net.UA
                setSupportMultipleWindows(false); javaScriptCanOpenWindowsAutomatically = false
            }
            val siteHost = Uri.parse(url).host?.removePrefix("www.") ?: ""
            if (cookie.isNotBlank()) {
                val cm = CookieManager.getInstance(); cm.setAcceptCookie(true)
                cookie.split(";").forEach { cm.setCookie(url, it.trim()) }; cm.flush()
            }
            fun sameSite(h: String?): Boolean {
                val x = h?.removePrefix("www.") ?: return false
                return x == siteHost || x.endsWith(".$siteHost") || siteHost.endsWith(".$x")
            }
            wv.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, u: String) { loaded.trySend(u) }
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = !sameSite(request.url.host)
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
AdBlock.intercept(request, siteHost)
            }
            wv.loadUrl(url)
            withTimeoutOrNull(20000) { loaded.receive() } ?: return@withContext null
            var lastKey = ""; var stable = 0; val t0 = SystemClock.uptimeMillis()
            var limit = if (expand) 30000L else 14000L; var extended = false
            while (SystemClock.uptimeMillis() - t0 < limit) {
                eval(wv, "window.scrollTo(0, document.body.scrollHeight)")
                if (Net.adultOk) eval(wv, AGE_GATE)   // portão de idade / "Habilitar conteúdo adulto": só quando o +18 está liberado no app
                if (expand) { eval(wv, CLICK_MORE); delay(500) }
                delay(700)
                val raw = dec(eval(wv, "document.querySelectorAll('img').length+'~~'+document.querySelectorAll('a').length+'~~'+(document.body?document.body.innerText.length:0)+'~~'+(/verifica[cç][aã]o de seguran[cç]a|checking your browser|just a moment|carregando\\s*\\(?\\d+%/i.test((document.body?document.body.innerText:'').slice(0,600))?1:0)"))
                val waiting = raw.endsWith("~~1")   // verificação de segurança ou "Carregando 43%": o site ainda está trabalhando; espera mais
                if (waiting && !extended) { extended = true; limit += 16000L }
                if (raw == lastKey && !waiting) stable++ else { stable = 0; lastKey = raw }
                if (stable >= 2) break
            }
            if (play) {   // botões de player: clica um por vez (o 1º clique costuma só abrir um anúncio, que aqui é bloqueado; o 2º abre o player) e guarda o endereço de cada player
                val total = dec(eval(wv, PLAYER_INIT)).toIntOrNull() ?: 0
                val found = LinkedHashSet<String>()
                for (i in 0 until minOf(total, 6)) {
                    for (attempt in 0 until 2) {
                        eval(wv, "window.__appClickPlayer($i)"); delay(1500)
                        val before = found.size
                        dec(eval(wv, COLLECT_IFRAMES)).split("\n").filter { it.startsWith("http") }.forEach { found.add(it) }
                        if (found.size > before) break
                    }
                }
                if (found.isNotEmpty()) eval(wv, "(function(){var c=document.createElement('div');c.id='app-embeds';" + found.joinToString("") { "var f=document.createElement('iframe');f.setAttribute('data-src'," + org.json.JSONObject.quote(it) + ");c.appendChild(f);" } + "document.body.appendChild(c);return 1})()")
            }
            val html = dec(eval(wv, "document.documentElement.outerHTML"))
            if (html.isBlank()) null else Result(html, dec(eval(wv, "location.href")).ifBlank { url })
        } catch (e: Exception) { null }
        finally { try { wv.stopLoading(); wv.destroy() } catch (e: Exception) { } }
    }

    /** Portões de idade e "Habilitar conteúdo adulto": clica uma vez em cada botão cujo texto é exatamente isso. */
    private val AGE_GATE = """
(function(){
  var rx=/^(habilitar conte[uú]do adulto|ativar conte[uú]do adulto|mostrar conte[uú]do adulto|liberar conte[uú]do adulto|sou maior de (18|idade).{0,20}|tenho (mais de )?18 anos.{0,20}|i am (over )?18.{0,20}|i'm (over )?18.{0,20}|i am 18 or older|enter site|enter|enable adult content|show adult content|confirmo.{0,30}18.{0,10})$/i;
  var els=document.querySelectorAll('a,button,div[role=button],span,[onclick]'), n=0;
  for(var i=0;i<els.length;i++){
    var e=els[i]; var t=(e.children.length<=2?e.textContent:'').replace(/\s+/g,' ').trim();
    if(t.length<3||t.length>50||!rx.test(t)||e.getClientRects().length==0||e.getAttribute('data-age-clicked'))continue;
    var href=e.getAttribute('href'); if(href&&href.charAt(0)!='#'&&href.indexOf('javascript')!=0)continue;
    try{e.setAttribute('data-age-clicked','1');e.click();n++;}catch(x){}
  }
  return n;
})()
"""

    /** Acha os botões de player da página e guarda em window.__appPlayers; devolve quantos são. */
    private val PLAYER_INIT = """
(function(){
  var rx=/^(stream|play|player|server|servidor|assistir|watch|reproduzir|op[cç][aã]o|option)\b/i;
  var cls='[class*="player-btn" i],[class*="btn-iframe" i],[class*="iframe-btn" i],[class*="server-btn" i],[class*="server-item" i],[data-iframe],[data-server],[data-player]';
  var els=document.querySelectorAll('a,button,li,div,span,[role=button],'+cls), out=[];
  for(var i=0;i<els.length;i++){
    var e=els[i]; var t=(e.children.length<=1?e.textContent:'').replace(/\s+/g,' ').trim();
    var byCls=false; try{byCls=e.matches(cls);}catch(x){}
    if(!((t.length>=3&&t.length<=30&&rx.test(t))||(byCls&&t.length<=30)))continue;
    if(e.getClientRects().length==0)continue;
    var href=e.getAttribute('href'); if(href&&href.charAt(0)!='#'&&href.indexOf('javascript')!=0)continue;
    if(out.some(function(o){return o.contains(e)||e.contains(o);}))continue;
    out.push(e);
  }
  window.__appPlayers=out;
  window.__appClickPlayer=function(i){var e=window.__appPlayers[i]; if(!e)return; try{e.scrollIntoView({block:'center'});}catch(x){} try{e.click();}catch(x){}};
  return out.length;
})()
"""
    private val COLLECT_IFRAMES = """
Array.prototype.map.call(document.querySelectorAll('iframe'),function(f){return f.src||f.getAttribute('data-src')||'';}).filter(function(s){return /^https?:/.test(s);}).join('\n')
"""

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun search(base: String, q: String, cookie: String): Result? = withContext(Dispatchers.Main) {
        val wv = WebView(appCtx)
        val loaded = Channel<String>(Channel.UNLIMITED)
        try {
            with(wv.settings) {
                javaScriptEnabled = true; domStorageEnabled = true; userAgentString = Net.UA
                setSupportMultipleWindows(false); javaScriptCanOpenWindowsAutomatically = false
                loadsImagesAutomatically = false      // não baixa as imagens: mais rápido
            }
            val siteHost = Uri.parse(base).host?.removePrefix("www.") ?: ""
            if (cookie.isNotBlank()) {
                val cm = CookieManager.getInstance(); cm.setAcceptCookie(true)
                cookie.split(";").forEach { cm.setCookie(base, it.trim()) }; cm.flush()
            }
            fun sameSite(h: String?): Boolean {
                val x = h?.removePrefix("www.") ?: return false
                return x == siteHost || x.endsWith(".$siteHost") || siteHost.endsWith(".$x")
            }
            wv.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) { loaded.trySend(url) }
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = !sameSite(request.url.host)
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
AdBlock.intercept(request, siteHost)
            }
            wv.loadUrl(Engines.profile(base)?.entry?.let { base.trimEnd('/') + it } ?: base)   // alguns sites só têm o campo de busca numa página específica (ex.: /mangas)
            withTimeoutOrNull(20000) { loaded.receive() } ?: return@withContext null
            delay(900)
            val startHref = dec(eval(wv, "location.href"))
            val res = eval(wv, FILL + "(" + JSONObject.quote(q) + ")")
            if (res == null || res.contains("NOINPUT")) return@withContext null
            // espera a página de resultados: o endereço muda (ou o conteúdo para de mudar) e fica estável
            var lastKey = ""; var stable = 0; val t0 = SystemClock.uptimeMillis()
            while (SystemClock.uptimeMillis() - t0 < 15000) {
                delay(600)
                val raw = dec(eval(wv, "location.href+'~~'+document.readyState+'~~'+document.querySelectorAll('a img').length+'~~'+(document.body?document.body.innerText.length:0)"))
                val p = raw.split("~~"); if (p.size < 4) continue
                val moved = p[0] != startHref
                if (p[1] == "complete" && (moved || SystemClock.uptimeMillis() - t0 > 4000)) {
                    val key = p[2] + "~" + p[3]
                    if (key == lastKey) stable++ else { stable = 0; lastKey = key }
                    if (stable >= 2) break
                }
            }
            val url = dec(eval(wv, "location.href"))
            val html = dec(eval(wv, "document.documentElement.outerHTML"))
            if (html.isBlank()) null else Result(html, url.ifBlank { base })
        } catch (e: Exception) { null }
        finally { try { wv.stopLoading(); wv.destroy() } catch (e: Exception) { } }
    }
}

/**
 * Abre o link da fonte num navegador de verdade para você entrar na sua conta do site. Os cookies do login são guardados
 * no cofre do app (a cada página e ao tocar em Concluir), então o login se mantém: o app usa esse cookie ao buscar,
 * listar episódios e abrir vídeos daquele site.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable fun SiteLoginScreen(st: AppState, s: Source, onClose: () -> Unit) {
    val holder = remember { arrayOfNulls<WebView>(1) }
    var info by remember { mutableStateOf("Entre na sua conta do site e toque em ✓ Concluir.") }
    fun save(): Boolean {
        val ck = CookieManager.getInstance().getCookie(holder[0]?.url ?: s.baseUrl) ?: ""
        if (ck.isBlank()) return false
        st.backend.setCookie(s.baseUrl, ck); st.loginTick++
        return true
    }
    PlatformBackHandler(true) { val w = holder[0]; if (w != null && w.canGoBack()) w.goBack() else { save(); onClose() } }
    DisposableEffect(Unit) { onDispose { save(); holder[0]?.destroy() } }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton({ save(); onClose() }) { Text("✕ Fechar") }
                Text(s.name, Modifier.weight(1f), maxLines = 1, style = MaterialTheme.typography.titleSmall)
                Button({ if (save()) { st.toast = "Login salvo em \"${s.name}\" ✓"; onClose() } else info = "Ainda não achei nenhum login. Entre no site primeiro." }) { Text("✓ Concluir") }
            }
            Text(info, Modifier.padding(horizontal = 12.dp, vertical = 2.dp), style = MaterialTheme.typography.labelMedium)
            AndroidView(modifier = Modifier.weight(1f).fillMaxWidth(), factory = { ctx ->
                WebView(ctx).apply {
                    holder[0] = this
                    settings.javaScriptEnabled = true; settings.domStorageEnabled = true; settings.userAgentString = Net.UA
                    settings.setSupportMultipleWindows(false)
                    val cm = CookieManager.getInstance(); cm.setAcceptCookie(true); cm.setAcceptThirdPartyCookies(this, true)
                    val old = st.backend.hasCookie(s.baseUrl)
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = request.isForMainFrame && AdBlock.blocksNavigation(request.url.host)
                        override fun onPageFinished(view: WebView, u: String) { cm.flush(); val c = cm.getCookie(u) ?: ""; if (c.isNotBlank()) { st.backend.setCookie(s.baseUrl, c); st.loginTick++ } }
                        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
        AdBlock.intercept(request, Uri.parse(s.baseUrl).host?.removePrefix("www."))
                    }
                    loadUrl(s.baseUrl)
                }
            })
        }
    }
}

package app.sparkkeeper.web

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Looper
import android.os.Message
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.io.ByteArrayInputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeoutException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.random.Random
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.json.JSONTokener

/** WebView 已销毁 / 渲染进程崩溃 */
class SessionClosedException(message: String) : Exception(message)

/** 页面要求安全验证 */
class ChallengeException(message: String) : Exception(message)

/** 登录失效 */
class LoginRequiredException(message: String) : Exception(message)

/** 一个账号的一次浏览器会话。所有方法都在主线程调用（suspend 的用协程，不阻塞主线程）。 */
class WebSession private constructor(
  val view: SkWebView,
  val config: ChatConfig,
  private val accountId: Long,
  private val cookies: CookieManager,
  private val automationJs: String,
) {
  companion object {
    private const val TAG = "SkWeb"
    private const val CALL_TIMEOUT_MS = 8_000L
    private val SESSION_COOKIES = setOf("sessionid", "sessionid_ss", "sid_tt", "sid_guard", "uid_tt")

    /** 还活着的会话，WebProfiles.delete 要先销毁它们。只在主线程读写。 */
    private val live = ArrayList<WebSession>()

    @Volatile private var cachedAutomationJs: String? = null

    /** context 传 Activity */
    fun create(context: Context, accountId: Long, config: ChatConfig): WebSession {
      requireMain()
      val view = SkWebView(context)
      // 必须是构造之后的第一个 WebView 调用，否则内核会抛"WebView 已被使用"
      if (WebProfiles.multiProfileSupported()) WebViewCompat.setProfile(view, WebProfiles.nameFor(accountId))
      val cookies = WebProfiles.cookieManager(accountId)
      val js = cachedAutomationJs
        ?: context.applicationContext.assets.open("automation.js").use { it.readBytes().toString(Charsets.UTF_8) }.also { cachedAutomationJs = it }
      val session = WebSession(view, config, accountId, cookies, js)
      session.configure(context)
      live += session
      return session
    }

    internal fun destroyAllFor(accountId: Long) {
      requireMain()
      live.filter { it.accountId == accountId }.forEach { it.destroy() }
    }

    private fun requireMain() = check(Looper.myLooper() == Looper.getMainLooper()) { "WebSession 只能在主线程使用" }

    /** 桌面 Chrome 的 UA，主版本号跟系统 WebView 保持一致 */
    /**
     * 让页面按 1366 CSS 像素宽布局（和电脑浏览器窗口一样）。
     * 页面自己的 viewport 会被"锁住"：页面读写 content 时看到的是它自己写的值，实际生效的始终是 1366。
     * 这样页面检查一次就满意了，不会和我们来回改。
     * 1.0.2 用的是"页面一改就改回来"，碰上自己也维护 viewport 的页面会两边无限互改，把网页卡死。
     */
    /** 主框架允许停留的域名（含子域名）：抖音本身和登录 / 验证会跳转到的字节系域名 */
    private val ALLOWED_HOSTS = listOf("douyin.com", "iesdouyin.com", "amemv.com", "snssdk.com", "bytedance.com", "zijieapi.com", "toutiao.com")

    internal const val VIEWPORT_JS =
      "(function(){if(window.__skVp){window.__skVp();return;}var C=\"width=1366, minimum-scale=0.05, maximum-scale=4, user-scalable=yes\";function lock(m){if(m.__skLocked)return;m.__skLocked=1;var sa=m.setAttribute,ga=m.getAttribute,ra=m.removeAttribute,fake=ga.call(m,\"content\");var isC=function(n){return String(n).toLowerCase()===\"content\"};try{Object.defineProperty(m,\"content\",{get:function(){return fake==null?\"\":fake},set:function(v){fake=String(v)},configurable:true});}catch(e){}m.setAttribute=function(n,v){if(isC(n)){fake=String(v);return;}return sa.call(m,n,v);};m.getAttribute=function(n){return isC(n)?fake:ga.call(m,n);};m.removeAttribute=function(n){if(isC(n)){fake=null;return;}return ra.call(m,n);};if(ga.call(m,\"content\")!==C)sa.call(m,\"content\",C);}function f(){var h=document.head||document.documentElement;if(!h)return;var ms=document.querySelectorAll(\"meta[name=viewport]\");if(!ms.length){var m=document.createElement(\"meta\");m.name=\"viewport\";h.insertBefore(m,h.firstChild);lock(m);}else for(var i=0;i<ms.length;i++)lock(ms[i]);var hd=document.head;if(hd&&!hd.__skObs){hd.__skObs=1;try{new MutationObserver(function(list){for(var i=0;i<list.length;i++){var a=list[i].addedNodes;for(var j=0;j<a.length;j++){var n=a[j];if(n.nodeType===1&&n.tagName===\"META\"&&String(n.getAttribute(\"name\")).toLowerCase()===\"viewport\")lock(n);}}}).observe(hd,{childList:true});}catch(e){}}}window.__skVp=f;f();document.addEventListener(\"DOMContentLoaded\",f);window.addEventListener(\"load\",f);})();"

    internal fun desktopUserAgent(major: String) =
      "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$major.0.0.0 Safari/537.36"

    internal fun chromeMajor(defaultUa: String): String = Regex("Chrome/(\\d+)").find(defaultUa)?.groupValues?.get(1) ?: "133"
  }

  @Volatile private var closed = false
  private var destroyed = false
  private val pending: MutableSet<CancellableContinuation<String>> = ConcurrentHashMap.newKeySet()
  private val progress = MutableStateFlow(0)
  private val frameError = MutableStateFlow<String?>(null)

  /** destroy 之后或渲染进程崩溃后为 false */
  val alive: Boolean get() = !closed

  /** 0..100，给界面画加载进度条 */
  val loadProgress: StateFlow<Int> get() = progress

  /** 主框架加载失败时的可读原因（如"网络不可用"），重新加载时清空 */
  val mainFrameError: StateFlow<String?> get() = frameError

  // ── 配置 ──────────────────────────────────────────────────────────────

  @Suppress("DEPRECATION")
  @SuppressLint("SetJavaScriptEnabled", "RequiresFeature")
  private fun configure(context: Context) {
    cookies.setAcceptCookie(true)
    cookies.setAcceptThirdPartyCookies(view, true)

    val settings = view.settings
    val major = chromeMajor(WebSettings.getDefaultUserAgent(context))
    settings.userAgentString = desktopUserAgent(major)
    if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
      // Client Hints 也要和 UA 一致，否则 Sec-CH-UA-Platform 还是 "Android"、Sec-CH-UA-Mobile 还是 ?1
      val full = WebViewCompat.getCurrentWebViewPackage(context)?.versionName?.takeIf { it.startsWith("$major.") } ?: "$major.0.0.0"
      val brand = { name: String, m: String, f: String -> UserAgentMetadata.BrandVersion.Builder().setBrand(name).setMajorVersion(m).setFullVersion(f).build() }
      val metadata = UserAgentMetadata.Builder()
        .setBrandVersionList(listOf(brand("Not(A:Brand", "99", "99.0.0.0"), brand("Google Chrome", major, full), brand("Chromium", major, full)))
        .setFullVersion(full)
        .setPlatform("Windows")
        .setPlatformVersion("10.0.0")
        .setArchitecture("x86")
        .setModel("")
        .setMobile(false)
        .setBitness(64)
        .setWow64(false)
        .build()
      WebSettingsCompat.setUserAgentMetadata(settings, metadata)
    }
    if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
      // 空集合 = 任何站点的请求都不带 X-Requested-With: <包名>
      WebSettingsCompat.setRequestedWithHeaderOriginAllowList(settings, emptySet())
    }
    settings.javaScriptEnabled = true
    settings.domStorageEnabled = true
    // 页面按 1366 CSS 像素宽布局（注入的 viewport），WebView 和屏幕一样大，由内核缩小到等宽、处理双指缩放。
    // 不再把 WebView 摆成 1366dp 再整体缩小：那样它有三千多像素宽，真机上图块画不过来会闪黑块
    settings.useWideViewPort = true
    settings.loadWithOverviewMode = true
    settings.setSupportZoom(true)
    settings.builtInZoomControls = true
    settings.displayZoomControls = false
    settings.textZoom = 100 // 不受系统字体大小影响
    settings.setSupportMultipleWindows(false)
    settings.mediaPlaybackRequiresUserGesture = true
    settings.allowFileAccess = false
    settings.allowContentAccess = false
    settings.setGeolocationEnabled(false)

    view.isVerticalScrollBarEnabled = false
    view.isHorizontalScrollBarEnabled = false
    view.overScrollMode = View.OVER_SCROLL_NEVER
    view.setBackgroundColor(Color.WHITE)
    view.isFocusable = true
    view.isFocusableInTouchMode = true

    if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
      WebViewCompat.addDocumentStartJavaScript(view, VIEWPORT_JS, setOf("*"))
    }
    view.webViewClient = Client()
    view.webChromeClient = Chrome()
  }

  private inner class Client : WebViewClient() {
    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
      // 唤起抖音 App 之类的自定义协议一律拦下不处理
      val scheme = request.url.scheme?.lowercase()
      if (scheme != "http" && scheme != "https") return true
      if (!request.isForMainFrame) return false
      // 主框架只留在抖音（和登录要经过的字节系域名）里。聊天里点开的站外链接交给系统浏览器，
      // 免得站外页面出现在"登录 / 查看"界面里，或者被当成抖音页面去判断登录、同步好友
      val host = request.url.host?.lowercase() ?: return true
      if (isAllowedHost(host)) return false
      runCatching { view.context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, request.url).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
      return true
    }

    private fun isAllowedHost(host: String): Boolean {
      val own = runCatching { java.net.URI(config.origin).host?.lowercase() }.getOrNull()
      if (host == own) return true
      if (config.demo) return false
      return ALLOWED_HOSTS.any { host == it || host.endsWith(".$it") }
    }

    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
      if (!config.demo) return null
      // 演示模式：任何请求都不出手机。这个回调在后台线程，不能碰 WebView
      return if (isChatUrl(request.url)) {
        WebResourceResponse("text/html", "utf-8", view.context.applicationContext.assets.open("demo/chat.html"))
      } else {
        WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
      }
    }

    override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
      frameError.value = null
      // 不支持文档开始脚本的老内核：尽早补一次
      if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) view.evaluateJavascript(VIEWPORT_JS, null)
    }

    override fun onPageFinished(view: WebView, url: String?) {
      view.evaluateJavascript(VIEWPORT_JS, null)
    }

    override fun onScaleChanged(view: WebView, oldScale: Float, newScale: Float) {
      (view as? SkWebView)?.onPageScale?.invoke()
    }

    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
      if (!request.isForMainFrame) return
      frameError.value = describeError(error.errorCode, error.description?.toString())
    }

    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
      Log.w(TAG, "渲染进程没了（crash=${detail.didCrash()}），会话标记为不可用")
      markClosed("网页渲染进程已退出")
      // 文档要求：渲染进程没了之后这个 WebView 不能再用，必须销毁。放到下一帧做，不在回调里直接拆
      view.post { destroy() }
      return true // 返回 true 表示已处理，App 不会跟着崩溃
    }
  }

  private inner class Chrome : WebChromeClient() {
    override fun onProgressChanged(view: WebView, newProgress: Int) {
      progress.value = newProgress.coerceIn(0, 100)
    }

    override fun onJsAlert(view: WebView, url: String?, message: String?, result: JsResult): Boolean {
      result.cancel()
      return true
    }

    override fun onJsConfirm(view: WebView, url: String?, message: String?, result: JsResult): Boolean {
      result.cancel()
      return true
    }

    override fun onJsPrompt(view: WebView, url: String?, message: String?, defaultValue: String?, result: JsPromptResult): Boolean {
      result.cancel()
      return true
    }

    override fun onJsBeforeUnload(view: WebView, url: String?, message: String?, result: JsResult): Boolean {
      // "取消"在离开确认框里的意思是留在页面上，这会把我们自己发起的跳转卡住，所以这里要放行
      result.confirm()
      return true
    }

    override fun onPermissionRequest(request: PermissionRequest) = request.deny()

    override fun onShowFileChooser(webView: WebView, filePathCallback: ValueCallback<Array<Uri>>, fileChooserParams: FileChooserParams): Boolean {
      filePathCallback.onReceiveValue(null)
      return true
    }

    override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message?): Boolean = false
  }

  private fun isChatUrl(url: Uri): Boolean {
    val chat = Uri.parse(config.chatUrl)
    return url.scheme == chat.scheme && url.authority == chat.authority && url.path == chat.path
  }

  private fun describeError(code: Int, description: String?): String =
    when (code) {
      WebViewClient.ERROR_HOST_LOOKUP, WebViewClient.ERROR_CONNECT, WebViewClient.ERROR_IO -> "网络不可用"
      WebViewClient.ERROR_TIMEOUT -> "连接超时"
      WebViewClient.ERROR_FAILED_SSL_HANDSHAKE -> "安全连接失败"
      WebViewClient.ERROR_PROXY_AUTHENTICATION -> "代理需要认证"
      WebViewClient.ERROR_TOO_MANY_REQUESTS -> "请求过于频繁"
      WebViewClient.ERROR_REDIRECT_LOOP -> "页面重定向次数过多"
      else -> "页面加载失败" + (description?.takeIf { it.isNotBlank() }?.let { "（$it）" } ?: "")
    }

  // ── 生命周期 ──────────────────────────────────────────────────────────

  private fun ensureAlive() {
    requireMain()
    if (closed) throw SessionClosedException("浏览器会话已关闭")
  }

  private fun markClosed(reason: String) {
    closed = true
    val waiting = pending.toList()
    pending.clear()
    for (cont in waiting) if (cont.isActive) cont.resumeWithException(SessionClosedException(reason))
  }

  /** 发起加载后立即返回（不等加载完成） */
  suspend fun load(url: String = config.chatUrl) {
    ensureAlive()
    frameError.value = null
    progress.value = 0
    view.loadUrl(url)
  }

  suspend fun reload() {
    ensureAlive()
    frameError.value = null
    progress.value = 0
    view.reload()
  }

  /** 该账号 Profile 的 cookie 里有 sessionid / sessionid_ss / sid_tt / sid_guard / uid_tt 任一个且有值 */
  fun hasSessionCookie(): Boolean {
    val raw = cookies.getCookie(config.origin) ?: return false
    return raw.split(';').any { pair ->
      val eq = pair.indexOf('=')
      eq > 0 && pair.substring(0, eq).trim() in SESSION_COOKIES && pair.substring(eq + 1).trim().isNotEmpty()
    }
  }

  /** 从父视图移除并销毁，可重复调用 */
  fun destroy() {
    requireMain()
    if (destroyed) return
    destroyed = true
    markClosed("浏览器会话已关闭")
    live -= this
    cookies.flush()
    (view.parent as? ViewGroup)?.removeView(view)
    runCatching {
      view.stopLoading()
      view.webChromeClient = null
      view.webViewClient = WebViewClient()
      view.destroy()
    }.onFailure { Log.w(TAG, "销毁 WebView 出错", it) }
  }

  // ── 执行脚本 ──────────────────────────────────────────────────────────

  /** 执行一段脚本，返回 evaluateJavascript 给的原始 JSON 文本 */
  private suspend fun evaluate(script: String): String {
    ensureAlive()
    val raw = withTimeoutOrNull(CALL_TIMEOUT_MS) {
      suspendCancellableCoroutine<String> { cont ->
        pending += cont
        cont.invokeOnCancellation { pending -= cont }
        view.evaluateJavascript(script) { value -> if (pending.remove(cont)) cont.resume(value ?: "null") }
      }
    }
    if (raw != null) return raw
    if (closed) throw SessionClosedException("浏览器会话已关闭")
    throw TimeoutException("页面 ${CALL_TIMEOUT_MS / 1000} 秒没有响应")
  }

  /** 执行任意脚本，返回 evaluateJavascript 的原始 JSON 文本。给 [WebTransport] 用 */
  internal suspend fun evaluateRaw(script: String): String = evaluate(script)

  /** 当前页面的地址（主线程） */
  internal val currentUrl: String? get() = view.url

  private suspend fun callOnce(expr: String): JSONObject {
    // 包一层 try：页面里的异常变成 {e}，没有 __sk 变成 {m}，正常结果是 {v}
    val raw = evaluate("(function(){try{if(!window.__sk)return{m:1};return{v:__sk.$expr}}catch(e){return{e:String((e&&e.message)||e)}}})()")
    return runCatching { JSONTokener(raw).nextValue() as? JSONObject }.getOrNull()
      ?: throw IllegalStateException("页面脚本没有返回结果（页面可能正在跳转）")
  }

  /**
   * 执行 `__sk.<expr>`，返回解析后的 JSON（JSONObject / JSONArray / String / Number / Boolean / null）。
   * 页面里还没有 __sk 时自动注入 automation.js 再重试；JS 抛错时抛 IllegalStateException；
   * 8 秒没回调抛 TimeoutException；会话已关闭抛 SessionClosedException。
   */
  suspend fun call(expr: String): Any? {
    var result = callOnce(expr)
    if (result.has("m")) {
      evaluate(automationJs)
      result = callOnce(expr)
      if (result.has("m")) throw IllegalStateException("自动化脚本注入失败")
    }
    if (result.has("e")) throw IllegalStateException("页面脚本出错：${result.optString("e")}")
    val value = result.opt("v")
    return if (value == null || value == JSONObject.NULL) null else value
  }

  // ── 真实的输入事件 ────────────────────────────────────────────────────

  /**
   * 用真实的触摸事件点一下，坐标是页面 CSS 像素（相对视口左上角）。
   * 页面由内核缩放显示，所以本地坐标 = CSS 像素 × 当前缩放 − 滚动位置；点之前确保这个点在 WebView 可见范围内。
   */
  @Suppress("DEPRECATION")
  suspend fun tap(xCss: Double, yCss: Double) {
    ensureAlive()
    var s = view.scale.toDouble()
    var x = xCss * s - view.scrollX
    var y = yCss * s - view.scrollY
    if (x < 1 || y < 1 || x > view.width - 1 || y > view.height - 1) {
      // 被缩放 / 滚动到可见范围外了：把这个点滚到中间再点
      view.scrollTo(maxOf(0, (xCss * s - view.width / 2.0).toInt()), maxOf(0, (yCss * s - view.height / 2.0).toInt()))
      delay(120)
      s = view.scale.toDouble()
      x = xCss * s - view.scrollX
      y = yCss * s - view.scrollY
    }
    val tx = x.toFloat()
    val ty = y.toFloat()
    if (!view.hasFocus()) view.requestFocus()
    val downTime = SystemClock.uptimeMillis()
    dispatchTouch(downTime, downTime, MotionEvent.ACTION_DOWN, tx, ty)
    delay(Random.nextLong(45, 95))
    if (closed) throw SessionClosedException("浏览器会话已关闭")
    dispatchTouch(downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, tx, ty)
  }

  private fun dispatchTouch(downTime: Long, eventTime: Long, action: Int, x: Float, y: Float) {
    val props = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER })
    val coords = arrayOf(MotionEvent.PointerCoords().apply { this.x = x; this.y = y; pressure = 1f; size = 1f })
    val event = MotionEvent.obtain(downTime, eventTime, action, 1, props, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
    try {
      view.dispatchTouchEvent(event)
    } finally {
      event.recycle()
    }
  }

  /**
   * 真实的按键事件（KeyEvent ENTER down/up），直接投递给 WebView，发给页面里当前聚焦的元素。
   * imeEnabled=true 时顺便把视图焦点要回来；imeEnabled=false 时视图不拿焦点（见 SkWebView），按键照样能到页面。
   * shift=true 是 Shift+Enter（在输入框里换行而不是发送）：像真键盘一样先按下 Shift，回车带着 Shift 状态，再松开。
   */
  suspend fun pressEnter(shift: Boolean = false) {
    ensureAlive()
    if (!view.hasFocus()) view.requestFocus()
    // imeEnabled=false 时视图平时不拿焦点，页面里 document.hasFocus() 为 false。真实的抖音输入框在这种状态下不理回车
    // （实测：字进了输入框，回车后原样留着）。所以按键期间和 commitText 一样临时借用焦点，按完再还回去。
    val borrowed = !view.isFocused && view.grabFocus()
    if (borrowed) delay(150) // 焦点状态传到渲染进程要一点时间
    try {
      dispatchEnter(shift)
      if (borrowed) delay(250) // 等页面处理完按键再失焦，免得 blur 抢在 keydown 前面
    } finally {
      if (borrowed && !closed) view.dropFocus()
    }
  }

  private suspend fun dispatchEnter(shift: Boolean) {
    val downTime = SystemClock.uptimeMillis()
    val meta = if (shift) KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON else 0
    val key = { action: Int, code: Int, state: Int ->
      KeyEvent(downTime, SystemClock.uptimeMillis(), action, code, 0, state, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD)
    }
    if (shift) view.dispatchKeyEvent(key(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SHIFT_LEFT, meta))
    view.dispatchKeyEvent(key(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, meta))
    delay(Random.nextLong(30, 70))
    if (closed) throw SessionClosedException("浏览器会话已关闭")
    view.dispatchKeyEvent(key(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER, meta))
    if (shift) view.dispatchKeyEvent(key(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SHIFT_LEFT, 0))
  }

  /**
   * 兜底的输入方式：通过输入法连接 commitText（即使 imeEnabled=false 也能用）。
   * 页面里要先有聚焦的可编辑元素。text 里不要带换行——内核会把单独的 "\n" 当成按回车。
   */
  suspend fun commitText(text: String): Boolean {
    ensureAlive()
    // 内核只在页面有焦点时才处理输入法提交的文字。imeEnabled=false 时视图平时不拿焦点，这里临时借用一下
    val borrowed = !view.isFocused
    if (borrowed) {
      if (!view.grabFocus()) return false
      delay(150) // 焦点状态传到渲染进程要一点时间
    }
    try {
      val connection = view.rawInputConnection() ?: return false
      val ok = connection.commitText(text, 1)
      // 内核把提交动作转到自己的线程再回到渲染进程，留一点时间
      delay(150)
      return ok
    } finally {
      if (borrowed && !closed) view.dropFocus()
    }
  }
}

package app.sparkkeeper.web

import android.util.Base64
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.json.JSONTokener

/**
 * 在一个不显示的网页里用浏览器自己的 fetch 调接口（相当于无头浏览器里直接发请求）。
 * 页面只是 www.douyin.com 下的一个轻量地址，不加载私信页、不点任何东西；
 * 好处是网络栈、TLS、cookie（包括 HttpOnly 的）、Origin / Sec-Fetch 等请求头都和电脑浏览器一致，不容易被网关拦。
 * 所有方法都在主线程调用。
 */
class WebTransport private constructor(private val session: WebSession) : ImApi.Transport {
  companion object {
    /** 只为拿到 https://www.douyin.com 这个源，内容无所谓 */
    const val ANCHOR_URL = "https://www.douyin.com/robots.txt"
    private const val ORIGIN = "https://www.douyin.com"
    private const val REQUEST_TIMEOUT_MS = 25_000L
    private val ids = AtomicLong(1)

    /** 打开锚点页。页面打不开时返回 null，调用方可以退回 [HttpTransport] */
    suspend fun open(session: WebSession, timeoutMs: Long = 20_000): WebTransport? {
      session.load(ANCHOR_URL)
      val ok = withTimeoutOrNull(timeoutMs) {
        while (true) {
          if (session.mainFrameError.value != null) return@withTimeoutOrNull false
          if (session.loadProgress.value >= 100) {
            val origin = runCatching { session.evaluateRaw("location.origin") }.getOrNull()
            if (origin == "\"$ORIGIN\"") return@withTimeoutOrNull true
          }
          delay(200)
        }
        @Suppress("UNREACHABLE_CODE") false
      }
      return if (ok == true) WebTransport(session) else null
    }

    /** 发起请求的脚本：结果放进 window.__skF[id]，之后轮询取 */
    internal fun startScript(id: Long, url: String, bodyB64: String?): String {
      val u = JSONObject.quote(url)
      val b = if (bodyB64 == null) "null" else JSONObject.quote(bodyB64)
      return """
        (function(id,u,b){
          var st=window.__skF||(window.__skF={});st[id]=null;
          var opt={method:b?'POST':'GET',credentials:'include',mode:'cors',cache:'no-store',referrer:'$ORIGIN/',headers:{}};
          if(b){var s=atob(b),a=new Uint8Array(s.length);for(var i=0;i<s.length;i++)a[i]=s.charCodeAt(i);
            opt.body=a;opt.headers['Content-Type']='application/x-protobuf';opt.headers['Accept']='application/x-protobuf';}
          else opt.headers['Accept']='application/json, text/plain, */*';
          var sent=0;
          try{fetch(u,opt).then(function(r){sent=1;return r.arrayBuffer().then(function(buf){
              var x=new Uint8Array(buf),t='';for(var i=0;i<x.length;i+=32768)t+=String.fromCharCode.apply(null,x.subarray(i,i+32768));
              st[id]={c:r.status,t:r.headers.get('content-type')||'',b:btoa(t)};});})
            .catch(function(e){st[id]={err:String((e&&e.message)||e),sent:sent,offline:navigator.onLine===false};});}
          catch(e){st[id]={err:String((e&&e.message)||e),early:1};}
          return 1;
        })($id,$u,$b)
      """.trimIndent()
    }

    internal fun pollScript(id: Long) = "(function(){var st=window.__skF;var v=st&&st[$id];if(!v)return null;delete st[$id];return v})()"
  }

  override suspend fun request(url: String, body: ByteArray?): ImApi.Raw {
    if (!session.alive) throw ImApi.ConnectFailedException("隐藏网页已关闭")
    val id = ids.getAndIncrement()
    val b64 = body?.let { Base64.encodeToString(it, Base64.NO_WRAP) }
    try {
      session.evaluateRaw(startScript(id, url, b64))
    } catch (e: kotlinx.coroutines.CancellationException) {
      throw e
    } catch (e: java.util.concurrent.TimeoutException) {
      // 回调超时不代表脚本没跑：请求可能已经发出去了
      throw IOException("隐藏网页没响应，请求可能已经发出：${e.message}")
    } catch (e: Exception) {
      // 会话已关闭等：脚本都没交给页面，请求肯定没发
      throw ImApi.ConnectFailedException("隐藏网页没响应：${e.message ?: e.javaClass.simpleName}")
    }
    val result = withTimeoutOrNull(REQUEST_TIMEOUT_MS) {
      while (true) {
        val raw = try {
          session.evaluateRaw(pollScript(id))
        } catch (e: SessionClosedException) {
          throw IOException("隐藏网页在请求途中关闭了")
        }
        val v = runCatching { JSONTokener(raw).nextValue() }.getOrNull()
        if (v is JSONObject) return@withTimeoutOrNull v
        delay(150)
      }
      @Suppress("UNREACHABLE_CODE") null
    } ?: throw IOException("请求 ${REQUEST_TIMEOUT_MS / 1000} 秒没有结果")
    if (result.has("err")) {
      val msg = result.optString("err")
      // 脚本里同步抛错，或者还没收到响应头时浏览器已知断网：请求没出手机。收到响应头之后才断的，服务端可能已经处理了
      if (result.has("early") || (result.optBoolean("offline") && result.optInt("sent") == 0)) throw ImApi.ConnectFailedException(if (result.optBoolean("offline")) "手机没有网络（$msg）" else msg)
      // fetch 失败可能是断网，也可能是服务端已处理但跨域读不到结果，分不清
      throw IOException("网络请求失败（$msg）")
    }
    val bytes = Base64.decode(result.optString("b"), Base64.DEFAULT)
    return ImApi.Raw(result.optInt("c"), result.optString("t"), bytes)
  }
}

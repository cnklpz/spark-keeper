package app.sparkkeeper.web

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/** 用本地假服务器验证请求编码、响应解析，以及"没发出 / 不确定"的区分。不连真实抖音。 */
class ImApiTest {
  private lateinit var server: HttpServer
  private val requests = mutableListOf<Pair<String, ByteArray>>()
  private val cookies = mutableListOf<String?>()
  /** path -> (HTTP 状态, 响应体) */
  private val replies = HashMap<String, Pair<Int, ByteArray>>()

  @Before
  fun start() {
    server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext("/") { ex ->
      val path = ex.requestURI.path.removePrefix("/")
      requests += path to ex.requestBody.readBytes()
      cookies += ex.requestHeaders.getFirst("Cookie")
      val (code, body) = replies[path] ?: (404 to ByteArray(0))
      ex.sendResponseHeaders(code, if (body.isEmpty()) -1 else body.size.toLong())
      if (body.isNotEmpty()) ex.responseBody.use { it.write(body) }
      ex.close()
    }
    server.start()
  }

  @After
  fun stop() = server.stop(0)

  private fun api() = ImApi(HttpTransport("sessionid=abc; ttwid=x", "UA"), "UA", "http://127.0.0.1:${server.address.port}/", "http://127.0.0.1:${server.address.port}/self")

  private fun response(statusCode: Long = 0, body: Pb.Writer? = null, errorDesc: String? = null): ByteArray {
    val w = Pb.Writer().int(1, 100).int(3, statusCode).string(4, errorDesc)
    if (body != null) w.message(6, body)
    return w.toByteArray()
  }

  private fun createOk(shortId: Long = 7_300_000_000_000_000_123L) =
    response(body = Pb.Writer().message(609, Pb.Writer().message(1, Pb.Writer().string(1, "0:1:11:22").int(2, shortId).string(4, "TICKET")).int(5, 0)))

  private fun sendReply(status: Long = 0, check: String? = null, id: Long = 7_400_000_000_000_000_001L) =
    response(body = Pb.Writer().message(100, Pb.Writer().int(1, id).int(3, status).string(6, check)))

  /** 把请求拆成 field -> 原始值列表，方便断言 */
  private fun fields(bytes: ByteArray): Map<Int, List<Any>> {
    val out = HashMap<Int, MutableList<Any>>()
    val r = Pb.Reader(bytes)
    while (!r.done) {
      val (f, w) = r.key()
      val v: Any = if (w == 0) r.varint() else r.bytes()
      out.getOrPut(f) { mutableListOf() } += v
    }
    return out
  }

  @Test
  fun 建会话再发文字_请求字段正确_大整数不丢精度() = runBlocking<Unit> {
    replies["v2/conversation/create"] = 200 to createOk()
    replies["v1/message/send"] = 200 to sendReply()
    val api = api()
    val conv = api.createConversation(11, 22)
    assertEquals(ImApi.Conversation("0:1:11:22", 7_300_000_000_000_000_123L, "TICKET"), conv)
    assertEquals("7400000000000000001", api.sendText(conv, "早上好 ☀️"))

    assertEquals(listOf("v2/conversation/create", "v1/message/send"), requests.map { it.first })
    assertTrue(cookies.all { it == "sessionid=abc; ttwid=x" })
    val create = fields(requests[0].second)
    assertEquals(609L, create.getValue(1)[0])
    val createBody = fields(fields(create.getValue(8)[0] as ByteArray).getValue(609)[0] as ByteArray)
    assertEquals(listOf<Any>(11L, 22L), createBody.getValue(2))

    val send = fields(requests[1].second)
    assertEquals(100L, send.getValue(1)[0])
    assertEquals("douyin_pc", String(send.getValue(11)[0] as ByteArray))
    val msg = fields(fields(send.getValue(8)[0] as ByteArray).getValue(100)[0] as ByteArray)
    assertEquals("0:1:11:22", String(msg.getValue(1)[0] as ByteArray))
    assertEquals(7_300_000_000_000_000_123L, msg.getValue(3)[0])
    assertEquals("TICKET", String(msg.getValue(7)[0] as ByteArray))
    val content = JSONObject(String(msg.getValue(4)[0] as ByteArray))
    assertEquals("早上好 ☀️", content.getString("text"))
    assertEquals(700, content.getInt("aweType"))
  }

  @Test
  fun 抖音拒绝发送时是没发出_带上原因() = runBlocking<Unit> {
    replies["v1/message/send"] = 200 to sendReply(status = 2, check = "对方设置了私信权限")
    try {
      api().sendText(ImApi.Conversation("0:1:11:22", 1, "T"), "hi")
      fail()
    } catch (e: ImApi.NotSentException) {
      assertTrue(e.message!!, e.message!!.contains("对方设置了私信权限"))
    }
  }

  @Test
  fun 未登录_空响应或4xx是没发出() = runBlocking<Unit> {
    replies["v1/message/send"] = 200 to ByteArray(0)
    try {
      api().sendText(ImApi.Conversation("0:1:11:22", 1, "T"), "hi")
      fail()
    } catch (e: ImApi.NotSentException) {
      assertTrue(e.message!!.contains("登录"))
    }
    replies["v1/message/send"] = 403 to "no".toByteArray()
    try {
      api().sendText(ImApi.Conversation("0:1:11:22", 1, "T"), "hi")
      fail()
    } catch (e: ImApi.NotSentException) {
      assertTrue(e.message!!.contains("403"))
    }
  }

  @Test
  fun 响应看不懂或5xx是不确定() = runBlocking<Unit> {
    replies["v1/message/send"] = 200 to byteArrayOf(0x0A, 0x7F)
    try {
      api().sendText(ImApi.Conversation("0:1:11:22", 1, "T"), "hi")
      fail()
    } catch (e: ImApi.UnknownResultException) {
    }
    replies["v1/message/send"] = 502 to "bad".toByteArray()
    try {
      api().sendText(ImApi.Conversation("0:1:11:22", 1, "T"), "hi")
      fail()
    } catch (e: ImApi.UnknownResultException) {
    }
  }

  @Test
  fun 建会话被拒绝是没发出() = runBlocking<Unit> {
    replies["v2/conversation/create"] = 200 to response(statusCode = 5, errorDesc = "invalid access param")
    try {
      api().createConversation(11, 22)
      fail()
    } catch (e: ImApi.NotSentException) {
      assertTrue(e.message!!, e.message!!.contains("invalid access param"))
    }
  }

  @Test
  fun 服务器连不上是没发出() = runBlocking<Unit> {
    val dead = ImApi(HttpTransport("sessionid=1", "UA"), "UA", "http://127.0.0.1:1/")
    try {
      dead.sendText(ImApi.Conversation("0:1:11:22", 1, "T"), "hi")
      fail()
    } catch (e: ImApi.NotSentException) {
    }
  }

  @Test
  fun 从会话ID推出自己和对方的uid() = runBlocking<Unit> {
    assertEquals(11L to 22L, ImApi.uidsOf("conv:0:1:11:22"))
    assertNull(ImApi.uidsOf("conv:7300000000057")) // 群聊
    assertNull(ImApi.uidsOf(null))
    assertEquals(11L, ImApi.selfUidFrom(listOf("conv:0:1:11:22", "conv:0:1:5:11", null, "conv:7300")))
    assertNull("只有一个会话时分不出哪个是自己", ImApi.selfUidFrom(listOf("conv:0:1:11:22")))
    assertEquals(22L, ImApi.peerUid("conv:0:1:11:22", 11))
    assertEquals(5L, ImApi.peerUid("conv:0:1:5:11", 11))
    assertNull(ImApi.peerUid("conv:0:1:5:6", 11))
  }

  @Test
  fun 读自己资料_已登录返回uid和昵称() = runBlocking<Unit> {
    replies["self"] = 200 to """{"status_code":0,"user":{"uid":"123456","nickname":"小明"}}""".toByteArray()
    val r = api().fetchSelf()
    assertEquals(ImApi.SelfResult.Ok(ImApi.Self(123456, "小明")), r)
    assertEquals("sessionid=abc; ttwid=x", cookies.last())
  }

  @Test
  fun 读自己资料_未登录() = runBlocking<Unit> {
    replies["self"] = 200 to """{"status_code":8,"status_msg":"user not login"}""".toByteArray()
    assertEquals(ImApi.SelfResult.NotLoggedIn, api().fetchSelf())
  }

  @Test
  fun 读自己资料_看不懂的响应算不确定() = runBlocking<Unit> {
    replies["self"] = 502 to "<html>bad gateway</html>".toByteArray()
    assertTrue(api().fetchSelf() is ImApi.SelfResult.Unknown)
  }

  @Test
  fun 建会话返回JSON时_失败原因里带上抖音给的状态() = runBlocking<Unit> {
    replies["v2/conversation/create"] = 200 to """{"status_code":2154,"status_msg":"请求太频繁"}""".toByteArray()
    try {
      api().createConversation(11, 22)
      fail()
    } catch (e: ImApi.NotSentException) {
      assertTrue(e.message!!, e.message!!.contains("status_code=2154") && e.message!!.contains("请求太频繁"))
    }
  }

  @Test
  fun 响应概括_网页取文字_二进制取开头字节() {
    val html = ImApi.describe(ImApi.Raw(200, "text/html; charset=utf-8", "<html><body>  验证 一下 </body></html>".toByteArray()))
    assertTrue(html, html.contains("text/html") && html.contains("验证 一下"))
    val bin = ImApi.describe(ImApi.Raw(200, "", byteArrayOf(0x0A, 0x7F, 0x00, 0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08, 0x09, 0x10)))
    assertTrue(bin, bin.contains("0a 7f 00"))
  }

  @Test
  fun 响应里夹着不认识的字段_照样能解析() = runBlocking<Unit> {
    // 真机上抖音的响应在已知字段前后还有字符串、子消息、定长字段（如 "OK"、log id、扩展信息）
    val conv = Pb.Writer().string(1, "0:1:11:22").int(2, 99).int(3, 1).string(4, "TICKET").string(6, "unknown").message(8, Pb.Writer().string(1, "x"))
    val create = Pb.Writer().message(1, conv).int(2, 0).string(4, "extra").int(5, 0)
    val body = Pb.Writer().string(1, "skip me").message(609, create)
    val bytes = Pb.Writer().int(1, 609).int(2, 10001).int(3, 0).string(4, "OK").int(5, 0).message(6, body).string(7, "20261208LOGID").toByteArray()
    replies["v2/conversation/create"] = 200 to bytes
    assertEquals(ImApi.Conversation("0:1:11:22", 99, "TICKET"), api().createConversation(11, 22))
  }

  @Test
  fun 建会话_服务器5xx或限流_算没发出且可以重试() = runBlocking<Unit> {
    for (code in listOf(502, 503, 429)) {
      replies["v2/conversation/create"] = code to "busy".toByteArray()
      try {
        api().createConversation(11, 22)
        fail()
      } catch (e: ImApi.NotSentException) {
        assertTrue("HTTP $code", e.retryable)
      }
    }
  }

  @Test
  fun 建会话_403是登录问题_不重试() = runBlocking<Unit> {
    replies["v2/conversation/create"] = 403 to "no".toByteArray()
    try {
      api().createConversation(11, 22)
      fail()
    } catch (e: ImApi.NotSentException) {
      assertTrue(e.loginLikely)
      assertTrue(!e.retryable)
    }
  }

  @Test
  fun 建会话_400只是这个会话的问题_不当成登录失效() = runBlocking<Unit> {
    replies["v2/conversation/create"] = 400 to "bad".toByteArray()
    try {
      api().createConversation(11, 22)
      fail()
    } catch (e: ImApi.NotSentException) {
      assertTrue(!e.loginLikely)
    }
  }

  @Test
  fun 发送回执没有消息ID_记为未确认() = runBlocking<Unit> {
    replies["v2/conversation/create"] = 200 to createOk()
    replies["v1/message/send"] = 200 to sendReply(id = 0)
    val api = api()
    val conv = api.createConversation(11, 22)
    try {
      api.sendText(conv, "🔥")
      fail()
    } catch (_: ImApi.UnknownResultException) {
    }
  }

  @Test
  fun 域名解析失败_算没发出_可以重试_原因是中文() = runBlocking<Unit> {
    val dead = ImApi(HttpTransport("sessionid=1", "UA"), "UA", "http://imapi.sparkkeeper.invalid/")
    try {
      dead.createConversation(11, 22)
      fail()
    } catch (e: ImApi.NotSentException) {
      assertTrue(e.retryable)
      assertTrue(e.message!!, e.message!!.contains("域名解析失败"))
    }
    try {
      dead.sendText(ImApi.Conversation("0:1:11:22", 1, "T"), "hi")
      fail()
    } catch (e: ImApi.NotSentException) {
      assertTrue("发送时连不上也是没发出", e.retryable)
    }
  }

  @Test
  fun 网络异常转中文() {
    assertTrue(ImApi.networkReason(java.net.UnknownHostException("Unable to resolve host \"imapi.douyin.com\"")).startsWith("域名解析失败"))
    assertTrue(ImApi.networkReason(java.net.SocketTimeoutException("timeout")).startsWith("连接超时"))
    assertTrue(ImApi.networkReason(java.io.IOException("网络请求失败（Failed to fetch）")).startsWith("网络连不上"))
    assertEquals("奇怪的错误", ImApi.networkReason(java.io.IOException("奇怪的错误")))
  }
}

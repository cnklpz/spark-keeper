package app.sparkkeeper.engine

import app.sparkkeeper.data.Friend
import app.sparkkeeper.data.SparkState
import app.sparkkeeper.web.ImApi
import app.sparkkeeper.web.Pb
import app.sparkkeeper.web.SendResult
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 用假的 Transport 跑 ApiSender：单聊 / 群聊 / 断网 / 登录失效 */
class ApiSenderTest {
  private val calls = mutableListOf<Pair<String, ByteArray?>>()

  /** 按 URL 结尾返回；值为 null 时模拟断网（连不上） */
  private fun transport(replies: Map<String, () -> ImApi.Raw>) = object : ImApi.Transport {
    override suspend fun request(url: String, body: ByteArray?): ImApi.Raw {
      calls += url to body
      val key = replies.keys.firstOrNull { url.endsWith(it) } ?: throw IOException("no reply for $url")
      return replies.getValue(key)()
    }
  }

  private fun ok(body: Pb.Writer) = ImApi.Raw(200, "application/x-protobuf", Pb.Writer().int(1, 0).int(3, 0).string(4, "OK").message(6, body).toByteArray())

  private val createOk = { ok(Pb.Writer().message(609, Pb.Writer().message(1, Pb.Writer().string(1, "0:1:11:22").int(2, 5).string(4, "T")).int(5, 0))) }
  private val sendOk = { ok(Pb.Writer().message(100, Pb.Writer().int(1, 777).int(3, 0))) }
  private val dns = { throw ImApi.ConnectFailedException("Unable to resolve host \"imapi.douyin.com\": No address associated with hostname") }

  private fun friend(extId: String?, group: Boolean = false, shortId: String? = null, ticket: String? = null) =
    Friend(1, 1, extId, group, false, "测试", 10, SparkState.LIT, true, null, null, null, null, null, false, shortId, ticket)

  private fun fields(bytes: ByteArray): Map<Int, List<Any>> {
    val out = HashMap<Int, MutableList<Any>>()
    val r = Pb.Reader(bytes)
    while (!r.done) {
      val (f, w) = r.key()
      out.getOrPut(f) { mutableListOf() } += if (w == 0) r.varint() else r.bytes()
    }
    return out
  }

  @Test
  fun 单聊_建会话再发() = runBlocking {
    val s = ApiSender.forTest(ImApi(transport(mapOf("create" to createOk, "send" to sendOk)), "UA", "https://x/"), 11)
    assertEquals(SendResult.Sent("api"), s.send(friend("conv:0:1:11:22"), "hi"))
    assertEquals(listOf("https://x/v2/conversation/create", "https://x/v1/message/send"), calls.map { it.first })
  }

  @Test
  fun 群聊_不建会话_用存下的shortId和ticket发_会话类型是2() = runBlocking {
    val s = ApiSender.forTest(ImApi(transport(mapOf("send" to sendOk)), "UA", "https://x/"), 11)
    assertEquals(SendResult.Sent("api"), s.send(friend("conv:7000000000000000042", group = true, shortId = "7000000000000000042", ticket = "TK"), "hi"))
    assertEquals(listOf("https://x/v1/message/send"), calls.map { it.first })
    val msg = fields(fields(fields(calls[0].second!!).getValue(8)[0] as ByteArray).getValue(100)[0] as ByteArray)
    assertEquals("7000000000000000042", String(msg.getValue(1)[0] as ByteArray))
    assertEquals(2L, msg.getValue(2)[0])
    assertEquals(7000000000000000042L, msg.getValue(3)[0])
    assertEquals("TK", String(msg.getValue(7)[0] as ByteArray))
  }

  @Test
  fun 群聊_没同步到ticket_失败且提示去同步_不重试() = runBlocking {
    val s = ApiSender.forTest(ImApi(transport(emptyMap()), "UA", "https://x/"), 11)
    val r = s.send(friend("conv:7000000000000000042", group = true), "hi") as SendResult.Failed
    assertTrue(r.reason.contains("同步"))
    assertFalse(r.retryable)
    assertTrue(calls.isEmpty())
  }

  @Test
  fun 断网_DNS失败_算没发出_可以重试() = runBlocking {
    val s = ApiSender.forTest(ImApi(transport(mapOf("create" to dns)), "UA", "https://x/"), 11)
    val r = s.send(friend("conv:0:1:11:22"), "hi") as SendResult.Failed
    assertTrue(r.retryable)
    assertTrue(r.reason, r.reason.contains("域名解析失败"))
    assertEquals(0, s.loginRejectedInARow)
  }

  @Test
  fun 发送时连不上_算没发出_可以重试() = runBlocking {
    val s = ApiSender.forTest(ImApi(transport(mapOf("create" to createOk, "send" to dns)), "UA", "https://x/"), 11)
    val r = s.send(friend("conv:0:1:11:22"), "hi") as SendResult.Failed
    assertTrue(r.retryable)
  }

  @Test
  fun 发送请求发出后断了_算未确认() = runBlocking {
    val s = ApiSender.forTest(ImApi(transport(mapOf("create" to createOk, "send" to { throw IOException("网络请求失败（Failed to fetch）") })), "UA", "https://x/"), 11)
    assertTrue(s.send(friend("conv:0:1:11:22"), "hi") is SendResult.Uncertain)
  }

  @Test
  fun 会话缓存_同一个人第二次不再建会话() = runBlocking {
    val s = ApiSender.forTest(ImApi(transport(mapOf("create" to createOk, "send" to sendOk)), "UA", "https://x/"), 11)
    s.send(friend("conv:0:1:11:22"), "a")
    s.send(friend("conv:0:1:11:22"), "b")
    assertEquals(1, calls.count { it.first.endsWith("create") })
  }

  @Test
  fun 服务端不认登录_连续计数_成功后清零() = runBlocking {
    var authed = false
    val s = ApiSender.forTest(
      ImApi(transport(mapOf("create" to { if (authed) createOk() else ImApi.Raw(200, "", ByteArray(0)) }, "send" to sendOk)), "UA", "https://x/"),
      11,
    )
    val first = s.send(friend("conv:0:1:11:22"), "a") as SendResult.Failed
    assertFalse("登录问题重试没用", first.retryable)
    s.send(friend("conv:0:1:11:33"), "a")
    assertEquals(2, s.loginRejectedInARow)
    authed = true
    s.send(friend("conv:0:1:11:44"), "a")
    assertEquals(0, s.loginRejectedInARow)
  }

  @Test
  fun 没有会话ID_失败不重试() = runBlocking {
    val s = ApiSender.forTest(ImApi(transport(emptyMap()), "UA", "https://x/"), 11)
    val r = s.send(friend(null), "hi") as SendResult.Failed
    assertFalse(r.retryable)
  }

  @Test
  fun 发送回了JSON_记为未确认_并能查出登录被踢() = runBlocking {
    val odd = { ImApi.Raw(200, "application/x-protobuf", """{"code":-1,"msg":""}""".toByteArray()) }
    val self = { ImApi.Raw(200, "application/json", """{"status_code":8,"status_msg":"user not login"}""".toByteArray()) }
    val s = ApiSender.forTest(ImApi(transport(mapOf("create" to createOk, "send" to odd, "self" to self)), "UA", "https://x/", "https://x/self"), 11)
    val r = s.send(friend("conv:0:1:11:22"), "hi")
    assertTrue(r.toString(), r is SendResult.Uncertain && r.reason.contains("""{"code":-1,"msg":""}"""))
    assertEquals(1, s.oddRepliesInARow)
    assertEquals(false, s.stillLoggedIn())
    s.send(friend("conv:0:1:11:22"), "hi")
    assertEquals(2, s.oddRepliesInARow)
  }
}

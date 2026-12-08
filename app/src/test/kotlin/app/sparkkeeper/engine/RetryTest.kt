package app.sparkkeeper.engine

import app.sparkkeeper.web.SendResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RetryTest {
  private val slept = mutableListOf<Long>()
  private val retries = mutableListOf<String>()

  private fun retry(online: Boolean = true) = Retry(listOf(5_000, 15_000, 30_000), awaitOnline = { online }, sleep = { slept += it })

  private val listener = Retry.Listener { attempt, waitMs, reason, online -> retries += "$attempt/$waitMs/$online/$reason" }

  private fun sequence(vararg results: SendResult): Pair<() -> Int, suspend () -> SendResult> {
    var i = 0
    return { i } to { results[minOf(i++, results.lastIndex)] }
  }

  @Test
  fun 一次就成功_不重试() = runBlocking {
    val (calls, block) = sequence(SendResult.Sent("api"))
    val out = retry().run(listener, block = block)
    assertEquals(SendResult.Sent("api"), out.result)
    assertEquals(0, out.retries)
    assertEquals(1, calls())
    assertTrue(slept.isEmpty())
  }

  @Test
  fun 断网失败后恢复_第二次成功() = runBlocking {
    val (calls, block) = sequence(SendResult.Failed("建立会话时网络出错：域名解析失败", retryable = true), SendResult.Sent("api"))
    val out = retry().run(listener, block = block)
    assertEquals(SendResult.Sent("api"), out.result)
    assertEquals(1, out.retries)
    assertEquals(2, calls())
    assertEquals(listOf(5_000L), slept)
    assertEquals(listOf("1/5000/true/建立会话时网络出错：域名解析失败"), retries)
  }

  @Test
  fun 一直失败_按5_15_30秒重试3次后放弃_原因里写上重试次数() = runBlocking {
    val (calls, block) = sequence(SendResult.Failed("网络连不上", retryable = true))
    val out = retry().run(listener, block = block)
    assertEquals(4, calls())
    assertEquals(listOf(5_000L, 15_000L, 30_000L), slept)
    val r = out.result as SendResult.Failed
    assertEquals("网络连不上（已自动重试 3 次）", r.reason)
    assertEquals(3, out.retries)
  }

  @Test
  fun 不是临时问题的失败_不重试() = runBlocking {
    val (calls, block) = sequence(SendResult.Failed("抖音拒绝了这条消息：对方设置了私信权限"))
    val out = retry().run(listener, block = block)
    assertEquals(1, calls())
    assertEquals("抖音拒绝了这条消息：对方设置了私信权限", (out.result as SendResult.Failed).reason)
  }

  @Test
  fun 未确认_绝不重发() = runBlocking {
    val (calls, block) = sequence(SendResult.Uncertain("发送请求后网络出错"), SendResult.Sent("api"))
    val out = retry().run(listener, block = block)
    assertEquals(1, calls())
    assertTrue(out.result is SendResult.Uncertain)
  }

  @Test
  fun 重试后变成未确认_停下且不加重试说明() = runBlocking {
    val (calls, block) = sequence(SendResult.Failed("x", retryable = true), SendResult.Uncertain("y"))
    val out = retry().run(listener, block = block)
    assertEquals(2, calls())
    assertEquals(SendResult.Uncertain("y"), out.result)
  }

  @Test
  fun 用户点了停止_不再重试() = runBlocking {
    var stop = false
    val (calls, block) = sequence(SendResult.Failed("x", retryable = true))
    val out = retry().run(Retry.Listener { _, _, _, _ -> stop = true }, stopRequested = { stop }, block = block)
    assertEquals(1, calls())
    assertTrue(out.result is SendResult.Failed)
  }

  @Test
  fun 网络一直没恢复_仍按次数重试并告诉界面没网() = runBlocking {
    val (calls, block) = sequence(SendResult.Failed("x", retryable = true))
    retry(online = false).run(listener, block = block)
    assertEquals(4, calls())
    assertTrue(retries.all { it.contains("/false/") })
  }
}

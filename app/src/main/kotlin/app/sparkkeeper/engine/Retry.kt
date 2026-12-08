package app.sparkkeeper.engine

import app.sparkkeeper.web.SendResult
import kotlinx.coroutines.delay

/**
 * 发送失败后的自动重试。只重试"确认没发出、而且是临时问题"的失败（[SendResult.Failed.retryable]）：
 * 断网、DNS 失败、服务器 5xx、限流。"未确认"不重试（可能已经发出，重发会让对方收到两条），
 * 其它失败（对方关了私信、缺会话信息、登录失效）重试也没用。
 *
 * 每次重试前先等网络恢复（[awaitOnline]），再按 [delaysMs] 依次等待。
 */
class Retry(
  val delaysMs: List<Long> = listOf(5_000, 15_000, 30_000),
  private val awaitOnline: suspend () -> Boolean = { true },
  private val sleep: suspend (Long) -> Unit = { delay(it) },
) {
  /** 第 [attempt] 次重试前回调（从 1 开始），[waitMs] 是这次要等的毫秒数，[online] 表示等完网络后是否有网 */
  fun interface Listener {
    suspend fun onRetry(attempt: Int, waitMs: Long, reason: String, online: Boolean)
  }

  data class Outcome(val result: SendResult, val retries: Int)

  suspend fun run(
    listener: Listener = Listener { _, _, _, _ -> },
    stopRequested: () -> Boolean = { false },
    block: suspend () -> SendResult,
  ): Outcome {
    var result = block()
    var retries = 0
    while (result is SendResult.Failed && result.retryable && retries < delaysMs.size && !stopRequested()) {
      val wait = delaysMs[retries]
      retries++
      val online = awaitOnline()
      listener.onRetry(retries, wait, result.reason, online)
      sleep(wait)
      if (stopRequested()) break
      result = block()
    }
    val final = result
    if (retries > 0 && final is SendResult.Failed) {
      return Outcome(final.copy(reason = "${final.reason}（已自动重试 $retries 次）"), retries)
    }
    return Outcome(final, retries)
  }
}

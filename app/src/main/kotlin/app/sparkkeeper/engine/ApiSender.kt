package app.sparkkeeper.engine

import android.content.Context
import android.webkit.WebSettings
import app.sparkkeeper.data.Friend
import app.sparkkeeper.web.HttpTransport
import app.sparkkeeper.web.ImApi
import app.sparkkeeper.web.SendResult
import app.sparkkeeper.web.WebProfiles
import app.sparkkeeper.web.WebSession
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 一个账号这一轮的接口发送，不打开私信页、不点页面：
 * 读自己的资料确认登录 → 按好友的会话 ID 找到对方 uid → 建会话再发。
 * 请求经由 [ImApi.Transport] 发出（App 里是隐藏网页里的 fetch）。
 */
class ApiSender private constructor(private val api: ImApi) {
  sealed interface Prepared {
    data class Ready(val nickname: String?) : Prepared

    /** 登录失效，要重新登录 */
    data class LoginRequired(val reason: String) : Prepared

    /** 其它原因用不了（网络等） */
    data class Unavailable(val reason: String) : Prepared
  }

  /** 这个账号实际登录的抖音 uid，[prepare] 成功后才有 */
  var selfUid: Long = 0
    private set
  private val conversations = HashMap<Long, ImApi.Conversation>()

  /** 连续几次收到看不懂的发送回复（网关拦截） */
  var oddRepliesInARow = 0
    private set

  /** 连续几次被服务端当成没登录 */
  var loginRejectedInARow = 0
    private set

  /** 确认登录并拿到自己的 uid。读资料失败时退而从已同步好友的会话 ID 里推。 */
  suspend fun prepare(knownExtIds: List<String?>): Prepared {
    val fallback = ImApi.selfUidFrom(knownExtIds)
    return when (val r = api.fetchSelf()) {
      is ImApi.SelfResult.Ok -> {
        selfUid = r.self.uid
        Prepared.Ready(r.self.nickname)
      }
      is ImApi.SelfResult.NotLoggedIn -> Prepared.LoginRequired("抖音登录已失效，请重新登录")
      is ImApi.SelfResult.Unknown ->
        if (fallback != null) {
          selfUid = fallback
          Prepared.Ready(null)
        } else {
          Prepared.Unavailable("读不到自己的抖音账号信息（${r.reason}），可能是网络问题")
        }
    }
  }

  suspend fun send(friend: Friend, text: String): SendResult {
    val group = if (friend.isGroup) groupConversation(friend) ?: return SendResult.Failed("缺少这个群的会话信息，请到「好友」页同步一次再发") else null
    val peer = if (group == null) {
      ImApi.peerUid(friend.extId, selfUid) ?: return SendResult.Failed("没有这个好友的会话 ID，请到「好友」页同步一次再发")
    } else {
      0L
    }
    return try {
      val conv = group ?: conversations[peer] ?: api.createConversation(selfUid, peer).also { conversations[peer] = it }
      api.sendText(conv, text)
      loginRejectedInARow = 0
      oddRepliesInARow = 0
      SendResult.Sent("api")
    } catch (e: ImApi.NotSentException) {
      loginRejectedInARow = if (e.loginLikely) loginRejectedInARow + 1 else 0
      SendResult.Failed(e.message ?: "没有发出", retryable = e.retryable)
    } catch (e: ImApi.UnknownResultException) {
      loginRejectedInARow = 0
      oddRepliesInARow = if (e.oddReply) oddRepliesInARow + 1 else 0
      SendResult.Uncertain(e.message ?: "无法确认是否发出")
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      loginRejectedInARow = 0
      SendResult.Uncertain("发送时出错，无法确认是否发出：${e.message ?: e.javaClass.simpleName}")
    }
  }

  /** 重新读一次自己的资料：确认没登录返回 false，读到了返回 true，读不准返回 null */
  suspend fun stillLoggedIn(): Boolean? =
    when (api.fetchSelf()) {
      is ImApi.SelfResult.Ok -> true
      is ImApi.SelfResult.NotLoggedIn -> false
      is ImApi.SelfResult.Unknown -> null
    }

  /** 群聊不能现建会话，用同步时存下的 shortId / ticket */
  private fun groupConversation(friend: Friend): ImApi.Conversation? {
    val id = friend.extId?.removePrefix("conv:")?.takeIf { it.isNotEmpty() } ?: return null
    val shortId = friend.groupShortId?.toLongOrNull() ?: return null
    val ticket = friend.groupTicket?.takeIf { it.isNotEmpty() } ?: return null
    return ImApi.Conversation(id, shortId, ticket, ImApi.CONVERSATION_GROUP)
  }

  companion object {
    /** 单元测试用：直接给 ImApi 和自己的 uid，跳过 cookie / 资料 */
    internal fun forTest(api: ImApi, selfUid: Long) = ApiSender(api).also { it.selfUid = selfUid }

    /** 这个账号在手机上没有登录 cookie 时返回 null。transport 为 null 时用 [HttpTransport] 直连 */
    suspend fun create(context: Context, accountId: Long, transport: ImApi.Transport?): ApiSender? {
      val cookieFor: suspend (String) -> String? = { url ->
        withContext(Dispatchers.Main) { runCatching { WebProfiles.cookieManager(accountId).getCookie(url) }.getOrNull() }
      }
      val cookie = cookieFor("https://www.douyin.com")
      if (cookie.isNullOrBlank() || !cookie.contains("sessionid")) return null
      val ua = WebSession.desktopUserAgent(WebSession.chromeMajor(runCatching { WebSettings.getDefaultUserAgent(context) }.getOrDefault("")))
      return ApiSender(ImApi(DebugFaults.wrap(context, transport ?: HttpTransport(cookieFor, ua)), ua))
    }
  }
}

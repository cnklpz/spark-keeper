package app.sparkkeeper.web

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * 直接调用抖音网页版私信用的接口发文字消息（和网页里点发送时发出的是同一种请求），不去点页面。
 *
 * 协议参考开源项目 FlechazoPh/douyin-im-send 与 xxcodev/relationship-stabilizer 的抓包结论：
 * - POST https://imapi.douyin.com/v2/conversation/create（cmd 609）：建 / 取 1 对 1 会话，拿到 conversation_id、short_id、ticket
 * - POST https://imapi.douyin.com/v1/message/send（cmd 100）：发文本（aweType 700），返回 server_message_id
 * 请求体是 protobuf，鉴权靠登录 cookie（sessionid 等），不需要 a_bogus 之类的签名。
 *
 * 请求怎么发出去由 [Transport] 决定：App 里用隐藏网页里的 fetch（[WebTransport]，网络栈、cookie、请求头都和浏览器一致），
 * 单元测试和兜底用 [HttpTransport]。
 */
class ImApi(
  private val transport: Transport,
  private val userAgent: String,
  private val baseUrl: String = "https://imapi.douyin.com/",
  private val profileUrl: String = PROFILE_URL,
) {
  /** [type]：1 单聊，2 群聊 */
  data class Conversation(val id: String, val shortId: Long, val ticket: String, val type: Long = CONVERSATION_ONE_TO_ONE)

  /**
   * 消息肯定没发出去。
   * [loginLikely]：服务端不认这个登录（4xx / 空响应 / 明说没登录），多半是登录失效了。
   * [retryable]：断网、DNS 失败、服务器 5xx / 限流这类临时问题，过一会儿重试大概率能成。
   */
  class NotSentException(message: String, val loginLikely: Boolean = false, val retryable: Boolean = false) : Exception(message)

  /**
   * 发送请求已经发出，但拿不到明确结果。
   * [oddReply]：服务端回了不是 protobuf 的东西（JSON / 网页），多半是网关拦下了，可能是登录被踢或风控。
   */
  class UnknownResultException(message: String, val oddReply: Boolean = false) : Exception(message)

  /** 自己的账号信息 */
  data class Self(val uid: Long, val nickname: String?)

  sealed interface SelfResult {
    data class Ok(val self: Self) : SelfResult

    /** 抖音明确说没登录 */
    data object NotLoggedIn : SelfResult

    /** 网络问题等，判断不了 */
    data class Unknown(val reason: String) : SelfResult
  }

  /** 一次 HTTP 往返的原始结果 */
  class Raw(val code: Int, val contentType: String, val bytes: ByteArray)

  /** 连接都没建起来，请求肯定没到服务端 */
  class ConnectFailedException(message: String, cause: Throwable? = null) : IOException(message, cause)

  /**
   * 发请求。body 为 null 时是 GET（读 JSON），否则是 POST protobuf。
   * 请求肯定没发出去时抛 [ConnectFailedException]；发出后出错抛其它 IOException。
   */
  interface Transport {
    suspend fun request(url: String, body: ByteArray?): Raw
  }

  private var sequence = 10_001L

  /** 建 / 取和 peerUid 的 1 对 1 会话 */
  suspend fun createConversation(selfUid: Long, peerUid: Long): Conversation {
    val body = Pb.Writer().message(609, Pb.Writer().int(1, CONVERSATION_ONE_TO_ONE).int(2, selfUid).int(2, peerUid))
    // 建会话可以放心重试（同一对人只有一个会话），还没到发消息这一步，任何出错都算"没发出"
    val raw = try {
      transport.request(baseUrl + "v2/conversation/create", envelope(CMD_CREATE_CONVERSATION, body))
    } catch (e: kotlinx.coroutines.CancellationException) {
      throw e
    } catch (e: IOException) {
      throw NotSentException("建立会话时网络出错：${networkReason(e)}", retryable = true)
    } catch (e: Exception) {
      throw NotSentException("建立会话时出错：${e.message ?: e.javaClass.simpleName}", retryable = true)
    }
    rejectedBeforeHandling(raw, "建立会话")?.let { throw it }
    if (raw.code !in 200..299) throw NotSentException("建立会话时服务器出错（HTTP ${raw.code}）", retryable = true)
    val res = try {
      decode(raw.bytes)
    } catch (e: Exception) {
      throw NotSentException("建立会话的响应看不懂：${describe(raw)}", loginLikely = looksLikeLogin(raw))
    }
    val create = res.create
    if (res.statusCode != 0 || create == null || create.status != 0) {
      val why = create?.checkMessage?.ifEmpty { null } ?: res.errorDesc.ifEmpty { null } ?: "status=${create?.status ?: res.statusCode}"
      throw NotSentException("抖音拒绝建立会话：$why")
    }
    val conv = create.conversation ?: throw NotSentException("建立会话没有返回会话信息")
    if (conv.id.isEmpty() || conv.ticket.isEmpty()) throw NotSentException("建立会话没有返回会话 ID 或 ticket")
    return conv
  }

  /**
   * 发一条文字。返回服务端分配的消息 ID。
   * 服务端明确拒绝时抛 [NotSentException]（带抖音给的原因）；请求发出后断网 / 响应看不懂时抛 [UnknownResultException]。
   */
  suspend fun sendText(conv: Conversation, text: String): String {
    val content = JSONObject()
      .put("mention_users", org.json.JSONArray())
      .put("aweType", AWE_TYPE_TEXT)
      .put("richTextInfos", org.json.JSONArray())
      .put("text", text)
      .toString()
    val message = Pb.Writer()
      .string(1, conv.id)
      .int(2, conv.type)
      .int(3, conv.shortId)
      .string(4, content)
      .int(6, MESSAGE_TYPE_TEXT)
      .string(7, conv.ticket)
      .string(8, UUID.randomUUID().toString())
    val payload = envelope(CMD_SEND_MESSAGE, Pb.Writer().message(100, message))
    val raw = try {
      transport.request(baseUrl + "v1/message/send", payload)
    } catch (e: ConnectFailedException) {
      throw NotSentException("连不上抖音私信服务器：${networkReason(e)}", retryable = true)
    } catch (e: IOException) {
      throw UnknownResultException("发送请求后网络出错，无法确认是否发出：${networkReason(e)}")
    }
    rejectedBeforeHandling(raw, "发送")?.let { throw it }
    if (raw.code !in 200..299) throw UnknownResultException("发送接口返回 HTTP ${raw.code}，无法确认是否发出")
    val res = try {
      decode(raw.bytes)
    } catch (e: Exception) {
      // 服务端没按 protobuf 回，多半是网关直接挡下（JSON / 网页），按没发出处理会重发，太冒险，记为不确定
      throw UnknownResultException("发送接口的响应看不懂，无法确认是否发出：${describe(raw)}", oddReply = true)
    }
    val send = res.send ?: throw UnknownResultException(if (res.statusCode != 0) "发送接口返回错误：${res.errorDesc.ifEmpty { "status=${res.statusCode}" }}" else "发送接口没有返回结果")
    if (res.statusCode != 0 || send.status != 0) {
      val why = send.checkMessage.ifEmpty { null } ?: res.errorDesc.ifEmpty { null } ?: "status=${send.status}"
      throw NotSentException("抖音拒绝了这条消息：$why")
    }
    // 没有消息 ID 的"成功"不算数：可能是缺字段的回执，记为未确认
    return send.serverMessageId.takeIf { it.isNotEmpty() && it != "0" } ?: throw UnknownResultException("发送接口没有返回消息 ID，无法确认是否发出")
  }

  /** 读自己的资料，顺便确认登录状态 */
  suspend fun fetchSelf(): SelfResult {
    val raw = try {
      transport.request(profileUrl, null)
    } catch (e: Exception) {
      return SelfResult.Unknown(e.message ?: e.javaClass.simpleName)
    }
    val json = runCatching { JSONObject(String(raw.bytes, Charsets.UTF_8)) }.getOrNull()
    val user = json?.optJSONObject("user")
    val uid = (user?.optString("uid")?.ifEmpty { null } ?: user?.optString("user_id"))?.toLongOrNull()
    return when {
      uid != null && uid > 0 -> SelfResult.Ok(Self(uid, user!!.optString("nickname").ifEmpty { null }))
      // 未登录时这个接口返回 status_code 8（not login）之类的非 0 状态
      json != null && json.optInt("status_code", 0) == 8 -> SelfResult.NotLoggedIn
      json != null && json.optString("status_msg").contains("login", ignoreCase = true) -> SelfResult.NotLoggedIn
      else -> SelfResult.Unknown(describe(raw))
    }
  }

  // ── 请求 ──────────────────────────────────────────────────────────────

  private fun envelope(cmd: Int, body: Pb.Writer): ByteArray {
    val w = Pb.Writer()
      .int(1, cmd.toLong())
      .int(2, sequence++)
      .string(3, SDK_VERSION)
      .int(5, REFER_PC)
      .int(6, 0)
      .string(7, BUILD_NUMBER)
      .message(8, body)
      .string(9, "0")
      .string(11, "douyin_pc")
      .string(14, VERSION_CODE)
    val headers = linkedMapOf(
      "session_aid" to "6383",
      "session_did" to "0",
      "app_name" to "douyin_pc",
      "priority_region" to "cn",
      "user_agent" to userAgent,
      "cookie_enabled" to "true",
      "browser_language" to "zh-CN",
      "browser_platform" to "Win32",
      "browser_name" to "Mozilla",
      "browser_version" to userAgent,
      "browser_online" to "true",
      "screen_width" to "1366",
      "screen_height" to "860",
      "referer" to "https://www.douyin.com/chat",
      "timezone_name" to "Asia/Shanghai",
      "deviceId" to "0",
      "is-retry" to "0",
    )
    for ((k, v) in headers) w.message(15, Pb.Writer().string(1, k).string(2, v))
    w.int(18, AUTH_SESSION).string(21, "douyin_web").string(22, "web_sdk")
    return w.toByteArray()
  }

  /** 4xx 和空响应（未登录时就是 200 + 0 字节）说明服务端没受理 */
  private fun rejectedBeforeHandling(raw: Raw, what: String): NotSentException? =
    when {
      raw.code == 429 -> NotSentException("抖音提示请求太频繁（HTTP 429）", retryable = true)
      raw.code == 401 || raw.code == 403 -> NotSentException("抖音私信服务器拒绝了${what}请求（HTTP ${raw.code}），登录可能已失效", loginLikely = true)
      // 其它 4xx 多半是这个会话 / 参数的问题，只算这一个好友失败，不当成整个账号登录失效
      raw.code in 400..499 -> NotSentException("抖音私信服务器拒绝了${what}请求（HTTP ${raw.code}）")
      raw.code in 200..299 && raw.bytes.isEmpty() -> NotSentException("抖音私信服务器返回空响应，登录可能已失效", loginLikely = true)
      else -> null
    }

  private fun looksLikeLogin(raw: Raw): Boolean {
    val json = runCatching { JSONObject(String(raw.bytes, Charsets.UTF_8)) }.getOrNull() ?: return false
    return json.optInt("status_code", 0) == 8 || json.optString("status_msg").contains("login", ignoreCase = true)
  }

  // ── 响应 ──────────────────────────────────────────────────────────────

  private class CreateBody(val conversation: Conversation?, val status: Int, val checkMessage: String)

  private class SendBody(val serverMessageId: String, val status: Int, val checkMessage: String)

  private class Response(val statusCode: Int, val errorDesc: String, val create: CreateBody?, val send: SendBody?)

  private fun decode(bytes: ByteArray): Response {
    var statusCode = 0
    var errorDesc = ""
    var create: CreateBody? = null
    var send: SendBody? = null
    val r = Pb.Reader(bytes)
    while (!r.done) {
      val (field, wire) = r.key()
      when {
        field == 3 && wire == 0 -> statusCode = r.varint().toInt()
        field == 4 && wire == 2 -> errorDesc = r.string()
        field == 6 && wire == 2 -> {
          val body = r.message()
          while (!body.done) {
            val (f, w) = body.key()
            when {
              f == 609 && w == 2 -> create = decodeCreate(body.message())
              f == 100 && w == 2 -> send = decodeSend(body.message())
              else -> body.skip(w)
            }
          }
        }
        else -> r.skip(wire)
      }
    }
    return Response(statusCode, errorDesc, create, send)
  }

  private fun decodeCreate(r: Pb.Reader): CreateBody {
    var conv: Conversation? = null
    var status = 0
    var check = ""
    while (!r.done) {
      val (f, w) = r.key()
      when {
        f == 1 && w == 2 -> {
          val c = r.message()
          var id = ""
          var shortId = 0L
          var ticket = ""
          while (!c.done) {
            val (cf, cw) = c.key()
            when {
              cf == 1 && cw == 2 -> id = c.string()
              cf == 2 && cw == 0 -> shortId = c.varint()
              cf == 4 && cw == 2 -> ticket = c.string()
              else -> c.skip(cw)
            }
          }
          conv = Conversation(id, shortId, ticket)
        }
        f == 3 && w == 2 -> check = r.string()
        f == 5 && w == 0 -> status = r.varint().toInt()
        else -> r.skip(w)
      }
    }
    return CreateBody(conv, status, check)
  }

  private fun decodeSend(r: Pb.Reader): SendBody {
    var id = ""
    var status = 0
    var check = ""
    while (!r.done) {
      val (f, w) = r.key()
      when {
        f == 1 && w == 0 -> id = java.lang.Long.toUnsignedString(r.varint())
        f == 3 && w == 0 -> status = r.varint().toInt()
        f == 6 && w == 2 -> check = r.string()
        else -> r.skip(w)
      }
    }
    return SendBody(id, status, check)
  }

  companion object {
    const val PROFILE_URL = "https://www.douyin.com/aweme/v1/web/user/profile/self/?device_platform=webapp&aid=6383&channel=channel_pc_web&publish_video_strategy_type=2"
    const val SDK_VERSION = "0.1.8"
    const val BUILD_NUMBER = "0d50935:feat/pc-im-group"
    const val VERSION_CODE = "360000"
    const val REFER_PC = 3L
    const val AUTH_SESSION = 1L
    const val CMD_SEND_MESSAGE = 100
    const val CMD_CREATE_CONVERSATION = 609
    const val CONVERSATION_ONE_TO_ONE = 1L
    const val CONVERSATION_GROUP = 2L
    const val MESSAGE_TYPE_TEXT = 7L
    const val AWE_TYPE_TEXT = 700

    /**
     * 从会话 ID 里取出两个人的 uid。抖音 1 对 1 会话的 ID 形如 "0:1:<uidA>:<uidB>"；群聊等其它格式返回 null。
     * extId 是我们存的 "conv:<会话ID>"。
     */
    fun uidsOf(extId: String?): Pair<Long, Long>? {
      val id = extId?.removePrefix("conv:") ?: return null
      val parts = id.split(':')
      if (parts.size != 4 || parts[0] != "0" || parts[1] != "1") return null
      val a = parts[2].toLongOrNull() ?: return null
      val b = parts[3].toLongOrNull() ?: return null
      if (a <= 0 || b <= 0 || a == b) return null
      return a to b
    }

    /** 所有 1 对 1 会话里都出现的那个 uid 就是自己。至少要两个不同的会话才能确定。 */
    fun selfUidFrom(extIds: Collection<String?>): Long? {
      val pairs = extIds.mapNotNull { uidsOf(it) }.distinct()
      if (pairs.size < 2) return null
      var common = setOf(pairs[0].first, pairs[0].second)
      for (p in pairs.drop(1)) common = common intersect setOf(p.first, p.second)
      return common.singleOrNull()
    }

    /** 网络异常转成看得懂的中文，原始信息放括号里 */
    fun networkReason(e: Throwable): String {
      val msg = e.message ?: e.javaClass.simpleName
      val chain = generateSequence(e) { it.cause }.take(5).toList()
      val text = chain.joinToString(" ") { it.message.orEmpty() }
      val kind = when {
        chain.any { it is java.net.UnknownHostException } || text.contains("resolve host", true) || text.contains("ERR_NAME_NOT_RESOLVED") -> "域名解析失败，手机可能断网了"
        chain.any { it is java.net.SocketTimeoutException } || text.contains("timeout", true) || text.contains("timed out", true) -> "连接超时"
        chain.any { it is java.net.ConnectException } || text.contains("ERR_INTERNET_DISCONNECTED") || text.contains("Failed to fetch") || text.contains("没有网络") -> "网络连不上"
        else -> null
      }
      return if (kind == null) msg else "$kind（$msg）"
    }

    /** 把看不懂的响应概括成一句话写进失败原因：HTTP 状态、类型、开头一小段（JSON 只取状态字段） */
    fun describe(raw: Raw): String {
      val type = raw.contentType.substringBefore(';').trim().ifEmpty { "未知类型" }
      val text = String(raw.bytes, Charsets.UTF_8)
      val json = runCatching { JSONObject(text) }.getOrNull()
      val gist = when {
        raw.bytes.isEmpty() -> "空"
        // 短 JSON 原样给出（网关的错误回复往往就是 {"code":..,"msg":..} 这种几十字节的东西）
        json != null && text.length <= 160 -> text.replace(Regex("\\s+"), " ").trim()
        json != null -> listOf("status_code", "status_msg", "message", "error_code", "description", "code", "msg", "err_no", "err_msg")
          .filter { json.has(it) }.joinToString("，") { "$it=${json.opt(it).toString().take(60)}" }.ifEmpty { "JSON" }
        text.count { it == '\uFFFD' || (it < ' ' && it !in "\r\n\t") } > text.length / 10 ->
          raw.bytes.take(12).joinToString(" ") { "%02x".format(it) } + "…"
        else -> text.replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ").trim().take(80)
      }
      return "HTTP ${raw.code}，$type，${raw.bytes.size} 字节：$gist"
    }

    fun peerUid(extId: String?, selfUid: Long): Long? {
      val (a, b) = uidsOf(extId) ?: return null
      return when (selfUid) {
        a -> b
        b -> a
        else -> null
      }
    }
  }
}

/** 用 HttpURLConnection 直接发。单元测试和网页打不开时兜底用。 */
class HttpTransport(private val cookieFor: suspend (url: String) -> String?, private val userAgent: String) : ImApi.Transport {
  /** 单元测试用：所有地址都带同一串 cookie */
  constructor(cookie: String, userAgent: String) : this({ _ -> cookie }, userAgent)

  override suspend fun request(url: String, body: ByteArray?): ImApi.Raw {
    // 按目标地址取 cookie，让 cookie 自己的域 / 路径规则生效，不把主站的整串带到别的主机
    val cookie = cookieFor(url)
    return send(url, body, cookie)
  }

  private suspend fun send(url: String, body: ByteArray?, cookie: String?): ImApi.Raw = withContext(Dispatchers.IO) {
    val conn = URL(url).openConnection() as HttpURLConnection
    try {
      conn.connectTimeout = 15_000
      conn.readTimeout = 20_000
      conn.instanceFollowRedirects = false
      if (!cookie.isNullOrEmpty()) conn.setRequestProperty("Cookie", cookie)
      conn.setRequestProperty("Origin", "https://www.douyin.com")
      conn.setRequestProperty("Referer", "https://www.douyin.com/")
      conn.setRequestProperty("User-Agent", userAgent)
      if (body != null) {
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Accept", "application/x-protobuf")
        conn.setRequestProperty("Content-Type", "application/x-protobuf")
      } else {
        conn.setRequestProperty("Accept", "application/json")
      }
      try {
        conn.connect()
      } catch (e: IOException) {
        throw ImApi.ConnectFailedException(e.message ?: e.javaClass.simpleName, e)
      }
      if (body != null) conn.outputStream.use { it.write(body) }
      val code = conn.responseCode
      val stream = if (code in 200..299) conn.inputStream else conn.errorStream
      val bytes = stream?.use { input -> ByteArrayOutputStream().also { input.copyTo(it) }.toByteArray() } ?: ByteArray(0)
      ImApi.Raw(code, conn.contentType.orEmpty(), bytes)
    } finally {
      conn.disconnect()
    }
  }
}

/** 最小的 protobuf 编解码，只用到 varint 和长度分隔两种类型 */
internal object Pb {
  class Writer {
    private val out = ByteArrayOutputStream()

    fun toByteArray(): ByteArray = out.toByteArray()

    private fun varint(value: Long) {
      var v = value
      while (true) {
        if (v and 0x7FL.inv() == 0L) {
          out.write(v.toInt())
          return
        }
        out.write(((v and 0x7F) or 0x80).toInt())
        v = v ushr 7
      }
    }

    private fun key(field: Int, wire: Int) = varint(((field shl 3) or wire).toLong())

    fun int(field: Int, value: Long): Writer {
      key(field, 0)
      varint(value)
      return this
    }

    fun bytes(field: Int, value: ByteArray): Writer {
      key(field, 2)
      varint(value.size.toLong())
      out.write(value)
      return this
    }

    fun string(field: Int, value: String?): Writer = if (value.isNullOrEmpty()) this else bytes(field, value.toByteArray(Charsets.UTF_8))

    fun message(field: Int, w: Writer): Writer = bytes(field, w.toByteArray())
  }

  class Reader(private val buf: ByteArray, private var pos: Int = 0, private val end: Int = buf.size) {
    val done: Boolean get() = pos >= end

    fun varint(): Long {
      var result = 0L
      var shift = 0
      while (pos < end) {
        val b = buf[pos++].toInt() and 0xFF
        result = result or ((b and 0x7F).toLong() shl shift)
        if (b and 0x80 == 0) return result
        shift += 7
        if (shift > 63) throw IllegalStateException("varint too long")
      }
      throw IllegalStateException("truncated varint")
    }

    fun key(): Pair<Int, Int> {
      val k = varint()
      return (k ushr 3).toInt() to (k and 7).toInt()
    }

    private fun length(): Int {
      val n = varint()
      if (n < 0 || pos + n > end) throw IllegalStateException("bad length")
      return n.toInt()
    }

    fun bytes(): ByteArray {
      val n = length()
      val out = buf.copyOfRange(pos, pos + n)
      pos += n
      return out
    }

    fun string(): String = String(bytes(), Charsets.UTF_8)

    fun message(): Reader {
      val n = length()
      val r = Reader(buf, pos, pos + n)
      pos += n
      return r
    }

    fun skip(wire: Int) {
      when (wire) {
        0 -> varint()
        1 -> pos += 8
        2 -> {
          val n = length() // 先读长度（会移动 pos），再跳过；写成 pos += length() 会用到旧的 pos
          pos += n
        }
        5 -> pos += 4
        else -> throw IllegalStateException("unsupported wire type $wire")
      }
      if (pos > end) throw IllegalStateException("truncated")
    }
  }
}

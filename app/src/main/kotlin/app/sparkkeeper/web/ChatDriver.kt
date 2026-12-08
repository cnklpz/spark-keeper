package app.sparkkeeper.web

import android.graphics.RectF
import android.os.SystemClock
import app.sparkkeeper.core.TextMatch
import app.sparkkeeper.data.ScrapedFriend
import app.sparkkeeper.data.SparkState
import kotlin.coroutines.cancellation.CancellationException
import kotlin.random.Random
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

enum class PageState { READY, LOGIN, CHALLENGE, LOADING }

/** rect 的单位是 CSS 像素 */
data class PageProbe(val state: PageState, val detail: String?, val loginRect: RectF?, val focusRect: RectF?)

data class SendTarget(val extId: String?, val name: String)

sealed interface SendResult {
  /** via = "bubble"：在聊天记录里看到了这条新消息 */
  data class Sent(val via: String) : SendResult

  /** 确认没发出去，可以安全重试。[retryable]：网络之类的临时问题，等一会儿再试大概率能成 */
  data class Failed(val reason: String, val retryable: Boolean = false) : SendResult

  /** 已按下发送但无法确认，上层不会重发 */
  data class Uncertain(val reason: String) : SendResult
}

/**
 * 私信页的操作流程：判断页面状态、扫描会话、打开会话、输入、发送、校验。
 * 从桌面版 server/douyin/chat.ts 移植；读页面用 assets/automation.js 里的 __sk，点击和回车用真实的触摸 / 按键事件。
 */
class ChatDriver(private val session: WebSession) {
  /** 只是这一个好友的这一步没做成（不是整个页面出了问题） */
  private class StepError(message: String) : Exception(message)

  /** 还没按发送，但消息有可能已经被页面发出去了 */
  private class MaybeSent(message: String) : Exception(message)

  private class Row(
    val extId: String?,
    val isGroup: Boolean,
    val shortId: String?,
    val ticket: String?,
    val name: String,
    val streakDays: Int?,
    val sparkState: SparkState,
    val current: Boolean,
    /** 这一行在整个列表里的位置，用来区分同名的两行 */
    val pos: String,
  )

  private class Scan(val rows: List<Row>, val targetMatches: Int, val targetPoint: Pair<Double, Double>?, val header: String?)

  private class EditorState(val found: Boolean, val point: Pair<Double, Double>?, val text: String, val hasMedia: Boolean, val focused: Boolean)

  private class Bubbles(val fresh: String?, val freshFailed: Boolean)

  // ── 小工具 ────────────────────────────────────────────────────────────

  private fun now() = SystemClock.elapsedRealtime()

  private suspend fun pause(minMs: Long, maxMs: Long = minMs) = delay(if (maxMs > minMs) Random.nextLong(minMs, maxMs + 1) else minMs)

  private fun JSONObject.str(key: String): String? = if (isNull(key)) null else optString(key)

  private fun JSONObject.point(key: String): Pair<Double, Double>? = optJSONObject(key)?.let { it.optDouble("x") to it.optDouble("y") }

  private fun JSONObject.rect(key: String): RectF? =
    optJSONObject(key)?.let {
      val x = it.optDouble("x").toFloat()
      val y = it.optDouble("y").toFloat()
      RectF(x, y, x + it.optDouble("w").toFloat(), y + it.optDouble("h").toFloat())
    }

  private suspend fun callObject(expr: String): JSONObject = session.call(expr) as? JSONObject ?: throw IllegalStateException("页面脚本返回了意外的结果：$expr")

  private suspend fun tap(point: Pair<Double, Double>) = session.tap(point.first, point.second)

  /** 这些异常代表整个页面 / 协程出了问题，任何"兜住继续"的地方都要原样放行 */
  private fun isFatal(e: Throwable) = e is CancellationException || e is SessionClosedException || e is ChallengeException || e is LoginRequiredException

  // ── 页面状态 ──────────────────────────────────────────────────────────

  /** 把登录框改成适合手机的样子，返回改完后登录框的位置（CSS 像素）；没有登录框或页面在跳转时返回 null */
  suspend fun styleLogin(): RectF? =
    try {
      callObject("styleLogin()").rect("rect")
    } catch (e: Exception) {
      if (e is CancellationException || e is SessionClosedException) throw e
      null
    }

  /** 抖音网页登录表单的状态（CSS 像素坐标） */
  data class LoginForm(
    val phone: RectF?,
    val code: RectF?,
    val send: RectF,
    val sendText: String,
    val submit: RectF,
    val phoneValue: String,
    val codeValue: String,
    val error: String?,
  ) {
    /** "获取验证码"按钮在倒计时（验证码已经发出）时返回剩余秒数 */
    val resendIn: Int? get() = Regex("""(\d+)\s*(s|秒)""").find(sendText)?.groupValues?.get(1)?.toIntOrNull()
  }

  /** 读登录表单；没有登录框、或表单结构认不出来时返回 null（这时只能用网页登录） */
  suspend fun loginForm(): LoginForm? =
    try {
      val o = callObject("loginForm()")
      if (!o.optBoolean("ok")) null
      else LoginForm(o.rect("phone"), o.rect("code"), o.rect("send") ?: return null, o.optString("sendText"), o.rect("submit") ?: return null, o.optString("phoneValue"), o.optString("codeValue"), o.str("error"))
    } catch (e: Exception) {
      if (e is CancellationException || e is SessionClosedException) throw e
      null
    }

  /**
   * 往登录框的手机号 / 验证码输入框里填字：先清空，点一下输入框，再用输入法提交文字（和真人打字一样）。
   * 输入法没生效时退回直接写值。返回输入框里最终的内容（去掉空格）是否和要填的一致。
   */
  suspend fun fillLogin(which: String, value: String): Boolean {
    session.call("setLoginInput(${JSONObject.quote(which)}, '')")
    val rect = loginForm()?.let { if (which == "phone") it.phone else it.code } ?: return false
    session.tap(rect.centerX().toDouble(), rect.centerY().toDouble())
    pause(150, 250)
    session.commitText(value)
    pause(200)
    fun digits(s: String?) = s.orEmpty().filter { it.isLetterOrDigit() }
    val now = loginForm()?.let { if (which == "phone") it.phoneValue else it.codeValue }
    if (digits(now) == digits(value)) return true
    val forced = session.call("setLoginInput(${JSONObject.quote(which)}, ${JSONObject.quote(value)})") as? String
    return digits(forced) == digits(value)
  }

  /** 真实触摸点一下某个区域的中心 */
  suspend fun tapRect(rect: RectF) = session.tap(rect.centerX().toDouble(), rect.centerY().toDouble())

  /**
   * 「在网页里查看」时把私信页排成手机 App 的单栏样子（重复调用没关系，键盘弹出后也会跟着改尺寸）。
   * 返回 null 表示没排成（私信容器没找到 / 页面在跳转），这时保持电脑版页面；否则返回现在是不是在看某个聊天。
   */
  suspend fun styleView(): Boolean? =
    try {
      val o = callObject("styleView()")
      if (o.optBoolean("ok")) o.optBoolean("chat") else null
    } catch (e: Exception) {
      if (e is CancellationException || e is SessionClosedException) throw e
      null
    }

  /** 正在看某个聊天时回到会话列表，返回 true；本来就在列表（或没排版）返回 false */
  suspend fun viewBack(): Boolean =
    try {
      session.call("viewBack()") == true
    } catch (e: Exception) {
      if (e is CancellationException) throw e
      false
    }

  suspend fun pageState(): PageProbe {
    val cookie = runCatching { session.hasSessionCookie() }.getOrDefault(false)
    val dom = try {
      callObject("probe()")
    } catch (e: Exception) {
      if (e is CancellationException || e is SessionClosedException) throw e
      null // 页面正在跳转
    } ?: return PageProbe(PageState.LOADING, null, null, null)
    val loginRect = dom.rect("loginRect")
    val focusRect = dom.rect("focusRect")
    val challenge = dom.str("challenge")
    val login = dom.optBoolean("login")
    val state = when {
      challenge != null -> PageState.CHALLENGE
      login -> PageState.LOGIN
      !cookie -> PageState.LOADING
      dom.optBoolean("ready") -> PageState.READY
      else -> PageState.LOADING
    }
    return PageProbe(state, if (state == PageState.CHALLENGE) challenge else null, loginRect, focusRect)
  }

  /**
   * 加载私信页并等它稳定。单页应用加载过程中会短暂闪过登录框，所以 LOGIN / CHALLENGE 要连续看到几次才算数：
   * READY 立即返回；CHALLENGE 连续 2 次、LOGIN 连续 4 次；一直 LOADING 满 25 秒重新加载一次；
   * 超时且带着登录 cookie 时抛异常，没有 cookie 返回 LOGIN。
   */
  suspend fun gotoChat(timeoutMs: Long = 60_000, onWait: (Int) -> Unit = {}): PageProbe {
    session.load()
    val startedAt = now()
    val deadline = startedAt + timeoutMs
    var streakState = PageState.LOADING
    var streakCount = 0
    var reloaded = false
    var last: PageProbe? = null
    while (now() < deadline) {
      delay(1000)
      onWait(((now() - startedAt) / 1000).toInt())
      val current = pageState()
      last = current
      streakCount = if (current.state == streakState) streakCount + 1 else 1
      streakState = current.state
      if (current.state == PageState.READY) return current
      if (current.state == PageState.CHALLENGE && streakCount >= 2) return current
      if (current.state == PageState.LOGIN && streakCount >= 4) return current
      if (current.state == PageState.LOADING && !reloaded && now() - startedAt > 25_000) {
        reloaded = true
        session.reload()
      }
    }
    if (!session.hasSessionCookie()) return PageProbe(PageState.LOGIN, null, last?.loginRect, last?.focusRect)
    val cause = session.mainFrameError.value
    throw IllegalStateException(if (cause != null) "私信页面加载超时：$cause" else "私信页面加载超时，可能是网络问题或抖音页面改版")
  }

  /** 页面被登录框或安全验证挡住时抛对应异常 */
  suspend fun throwIfBlocked() {
    val probe = pageState()
    if (probe.state == PageState.CHALLENGE) throw ChallengeException("抖音要求安全验证（${probe.detail ?: "验证"}）")
    if (probe.state == PageState.LOGIN) throw LoginRequiredException("登录已失效")
  }

  suspend fun selfName(): String? =
    try {
      (session.call("selfName()") as? String)?.trim()?.takeIf { it.isNotEmpty() }
    } catch (e: Exception) {
      if (e is CancellationException || e is SessionClosedException) throw e
      null
    }

  // ── 会话列表 ──────────────────────────────────────────────────────────

  private suspend fun scan(target: SendTarget?): Scan {
    val arg = if (target == null) "null" else JSONObject().put("extId", target.extId ?: JSONObject.NULL).put("name", target.name).toString()
    val result = callObject("scan($arg, ${System.currentTimeMillis() / 1000})")
    val list = result.optJSONArray("rows") ?: JSONArray()
    val rows = ArrayList<Row>(list.length())
    for (i in 0 until list.length()) {
      val o = list.optJSONObject(i) ?: continue
      rows += Row(
        extId = o.str("extId"),
        isGroup = o.optBoolean("isGroup"),
        shortId = o.str("shortId"),
        ticket = o.str("ticket"),
        name = o.optString("name"),
        streakDays = if (o.isNull("streakDays")) null else o.optInt("streakDays"),
        sparkState = when (o.optString("sparkState")) {
          "lit" -> SparkState.LIT
          "fading" -> SparkState.FADING
          "none" -> SparkState.NONE
          else -> SparkState.UNKNOWN
        },
        current = o.optBoolean("current"),
        pos = o.optString("pos"),
      )
    }
    return Scan(rows, result.optInt("targetMatches"), result.point("targetPoint"), result.str("header"))
  }

  /** 把会话列表滚到顶（top）或往下滚一段（down），返回是否真的滚动了 */
  private suspend fun scroll(to: String): Boolean = callObject("scroll('$to')").optBoolean("moved")

  /** 上一次 [scrapeFriends] 是不是确实滚到了底。到了条数 / 轮数上限就是 false，这时没读到的会话不能当成"不见了" */
  var lastScrapeComplete = true
    private set

  /** 从上到下滚完虚拟列表收集所有会话；onProgress 回调当前已收集的数量 */
  suspend fun scrapeFriends(limit: Int = 500, onProgress: (Int) -> Unit = {}): List<ScrapedFriend> {
    // 等会话列表渲染出来（最多 12 秒，等不到也照常往下走）
    val waitUntil = now() + 12_000
    while (now() < waitUntil) {
      val ready = try {
        callObject("probe()").optBoolean("ready")
      } catch (e: Exception) {
        if (isFatal(e)) throw e
        false
      }
      if (ready) break
      delay(300)
    }
    scroll("top")
    delay(500)

    val seen = LinkedHashMap<String, Row>()
    // 读不到会话 ID 的行只能按昵称记，这里记下每个昵称出现在几个不同位置，用来发现重名
    val namePositions = HashMap<String, MutableSet<String>>()
    var stuck = 0
    var round = 0
    var reachedEnd = false
    lastScrapeComplete = false
    while (round++ < 400 && seen.size < limit) {
      for (row in scan(null).rows) {
        val key = row.extId ?: "name:${row.name}"
        if (row.extId == null) namePositions.getOrPut(row.name) { HashSet() }.add(row.pos)
        // 同一行滚动过程中会被读到多次，保留信息更全的那次
        val previous = seen[key]
        if (previous == null || (previous.streakDays == null && row.streakDays != null)) seen[key] = row
      }
      onProgress(seen.size)
      if (scroll("down")) {
        stuck = 0
        pause(350, 600)
      } else {
        // 到底后前端会延迟加载下一页，多等两轮确认真的没有了
        if (++stuck >= 3) {
          reachedEnd = true
          break
        }
        delay(1000)
      }
    }
    lastScrapeComplete = reachedEnd
    try {
      scroll("top")
    } catch (e: Exception) {
      if (isFatal(e)) throw e
    }
    return seen.values.map {
      ScrapedFriend(
        extId = it.extId,
        isGroup = it.isGroup,
        groupShortId = it.shortId,
        groupTicket = it.ticket,
        duplicateName = it.extId == null && (namePositions[it.name]?.size ?: 0) > 1,
        name = it.name,
        streakDays = it.streakDays,
        sparkState = it.sparkState,
      )
    }
  }

  // ── 打开会话 ──────────────────────────────────────────────────────────

  /** 当前打开的会话是不是目标。能读到会话 ID 就按 ID 比，读不到才退回到按名字比。 */
  private suspend fun isTargetOpen(target: SendTarget): Boolean {
    val result = scan(null)
    val current = result.rows.filter { it.current }
    if (current.size == 1) {
      val row = current[0]
      if (target.extId != null && row.extId != null) return row.extId == target.extId
      return row.name == target.name
    }
    // 选中态的类名读不到时，只能看右侧标题栏
    if (current.isEmpty() && result.header != null) return TextMatch.normalize(result.header).contains(TextMatch.normalize(target.name))
    return false
  }

  /** 上一个好友如果是靠搜索打开的，搜索框里还留着字，会话列表可能被搜索结果盖住，先清掉。 */
  private suspend fun clearSearch() {
    val box = callObject("searchBox()")
    if (!box.optBoolean("found") || box.optString("value").isEmpty()) return
    session.call("setSearch('')")
    delay(400)
  }

  /** 在会话列表里找到目标并点开。找不到时用搜索框再试一次。 */
  private suspend fun openConversation(target: SendTarget) {
    val alreadyOpen = try {
      isTargetOpen(target)
    } catch (e: Exception) {
      if (isFatal(e)) throw e
      false
    }
    if (alreadyOpen) return

    clearSearch()
    scroll("top")
    delay(400)
    val deadline = now() + 45_000
    var stuck = 0
    var covered = 0
    var clicked = false
    while (now() < deadline) {
      val result = scan(target)
      if (result.targetMatches > 1) throw StepError("会话列表里有 ${result.targetMatches} 个叫\"${target.name}\"的会话，无法区分，请重新同步好友")
      if (result.targetMatches == 1) {
        val point = result.targetPoint
        if (point == null) {
          // 行只露出一部分或被挡住，扫描时已把它滚到中间，等列表重新渲染后再扫一次。
          // 一直点不到多半是被弹层盖住了：是登录框 / 验证就立刻抛出，不是的话也别干等到超时
          if (++covered % 4 == 0) throwIfBlocked()
          if (covered >= 12) throw StepError("\"${target.name}\"的会话被页面上的其它内容挡住，无法点击")
          delay(350)
          continue
        }
        // 抖音的会话行是在 mousedown 时切换的；内核会把一次真实的点按合成为 mousedown / mouseup / click
        tap(point)
        clicked = true
        break
      }
      if (scroll("down")) {
        stuck = 0
        pause(300, 500)
      } else {
        if (++stuck >= 3) break
        delay(1000)
      }
    }

    if (!clicked) openBySearch(target)

    repeat(12) {
      delay(500)
      if (isTargetOpen(target)) return
    }
    throw StepError("点开会话后无法确认当前会话就是目标好友，已放弃发送")
  }

  private suspend fun openBySearch(target: SendTarget) {
    val box = callObject("searchBox()")
    if (!box.optBoolean("found")) throw StepError("会话列表里没有找到\"${target.name}\"")
    box.point("point")?.let { tap(it) }
    delay(300)
    session.call("setSearch(${JSONObject.quote(target.name)})")
    delay(1800)
    val results = session.call("searchResults(${JSONObject.quote(target.name)})") as? JSONArray ?: JSONArray()
    if (results.length() != 1) {
      try {
        session.call("setSearch('')")
      } catch (e: Exception) {
        if (isFatal(e)) throw e
      }
      // 搜索结果只有昵称可比，出现两个同名的就分不清哪个才是目标
      if (results.length() > 1) throw StepError("搜索到 ${results.length()} 个叫\"${target.name}\"的人，无法区分，已放弃发送")
      throw StepError("会话列表和搜索结果里都没有找到\"${target.name}\"")
    }
    val point = results.optJSONObject(0)?.point("point") ?: throw StepError("搜索到了\"${target.name}\"，但结果被挡住无法点击")
    tap(point)
  }

  // ── 输入 ──────────────────────────────────────────────────────────────

  private suspend fun editorState(): EditorState {
    val o = try {
      callObject("editor()")
    } catch (e: Exception) {
      if (isFatal(e)) throw e
      return EditorState(found = false, point = null, text = "", hasMedia = false, focused = false)
    }
    return EditorState(o.optBoolean("found"), o.point("point"), o.optString("text"), o.optBoolean("hasMedia"), o.optBoolean("focused"))
  }

  /** 输入框里是不是正好是这段文字。忽略表情和 [表情] 代码（可能被渲染成图片），但输入框不能是空的。 */
  private suspend fun editorHolds(text: String): Boolean {
    val state = editorState()
    return state.found && TextMatch.plain(state.text) == TextMatch.plain(text) && (TextMatch.normalize(state.text).isNotEmpty() || state.hasMedia)
  }

  private suspend fun editorIsEmpty(): Boolean {
    val state = editorState()
    return TextMatch.normalize(state.text).isEmpty() && !state.hasMedia
  }

  private suspend fun clearEditor() {
    try {
      session.call("clearEditor()")
    } catch (e: Exception) {
      if (isFatal(e)) throw e
    }
  }

  /** 让输入框获得焦点：优先真实点一下，点不到或没点上再用脚本聚焦 */
  private suspend fun focusEditor(editor: EditorState) {
    if (editor.point != null) {
      tap(editor.point)
      delay(350)
      if (editorState().focused) return
    }
    session.call("focusEditor()")
    delay(100)
  }

  /**
   * 逐行放进输入框，行与行之间按真实的 Shift+Enter 换行（和桌面版一致；富文本编辑器通常只认按键换行）。
   * 万一页面把 Shift+Enter 也当成了发送（输入框里原来有字、按完变空了），前半截可能已经发出去了，抛 [MaybeSent]。
   */
  private suspend fun enterLines(text: String, insert: suspend (String) -> Unit) {
    val lines = text.split('\n')
    for ((i, line) in lines.withIndex()) {
      if (line.isNotEmpty()) insert(line)
      if (i == lines.size - 1) break
      val before = editorState()
      if (!before.focused) session.call("focusEditor()")
      session.pressEnter(shift = true)
      delay(150)
      val after = editorState()
      val hadContent = TextMatch.normalize(before.text).isNotEmpty() || before.hasMedia
      if (hadContent && TextMatch.normalize(after.text).isEmpty() && !after.hasMedia) {
        throw MaybeSent("换行时输入框被清空，消息的前半部分可能已经发出")
      }
    }
  }

  private suspend fun typeMessage(editor: EditorState, text: String): Boolean {
    focusEditor(editor)

    // 首选：浏览器的编辑命令，一行一次放进去（页面收到的是正常的 beforeinput / input 事件）
    session.call("clearEditor()")
    pause(150, 400)
    enterLines(text) { line -> session.call("insertText(${JSONObject.quote(line)})") }
    delay(400)
    if (editorHolds(text)) return true

    // 没进去就清空，改走输入法连接提交再试一次
    session.call("clearEditor()")
    delay(200)
    enterLines(text) { line -> session.commitText(line) }
    delay(400)
    if (editorHolds(text)) return true

    clearEditor()
    return false
  }

  private suspend fun bubbles(mark: Boolean): Bubbles {
    val o = callObject("bubbles($mark)")
    return Bubbles(o.str("fresh"), o.optBoolean("freshFailed"))
  }

  /**
   * 某个好友这一步出错了：如果其实是整个页面出了问题（会话被关、掉登录、弹出验证），就把错误抛出去让整轮停下；
   * 否则只是这一个好友的问题，返回可以展示的原因，其余好友照常继续。
   */
  private suspend fun reasonOrThrow(err: Exception): String {
    if (isFatal(err)) throw err
    if (!session.alive) throw SessionClosedException("浏览器会话已关闭")
    throwIfBlocked()
    return (err.message ?: err.toString()).lineSequence().first().trim()
  }

  // ── 发送 ──────────────────────────────────────────────────────────────

  /**
   * 给一个好友发一条文字消息。
   * 只有确认没发出去才返回 Failed；按下回车之后结果不明的一律是 Uncertain，由上层决定不重发。
   * 页面被登录框 / 验证挡住或会话已关闭时抛对应异常。
   */
  suspend fun sendMessage(target: SendTarget, text: String): SendResult {
    // 按回车之前：任何一步出错都确定没发出去
    try {
      // 验证层 / 登录框盖着的时候脚本照样能往输入框里放字，所以动手前先看一眼
      throwIfBlocked()
      openConversation(target)
      pause(600, 1400)
      val editor = editorState()
      if (!editor.found) {
        throwIfBlocked()
        return SendResult.Failed("没有找到消息输入框（可能对方不可私信，或抖音页面改版）")
      }
      if (!typeMessage(editor, text)) return SendResult.Failed("消息没有进入输入框")
      // 输入期间会话可能被新消息顶走或被弹窗切换，按回车前再确认一次
      if (!isTargetOpen(target)) {
        clearEditor()
        return SendResult.Failed("输入过程中当前会话发生了变化，已取消发送")
      }
      // 回车是发给"当前有焦点的元素"的，焦点不在输入框里就先放回去
      if (!editorState().focused) session.call("focusEditor()")
      bubbles(mark = true)
    } catch (e: MaybeSent) {
      if (!session.alive) throw SessionClosedException("浏览器会话已关闭")
      return SendResult.Uncertain(e.message ?: "消息可能已经发出")
    } catch (e: Exception) {
      return SendResult.Failed(reasonOrThrow(e))
    }

    // 按回车之后：除非看到明确的失败，否则都可能已经发出去了
    try {
      session.pressEnter()
      val head = TextMatch.plain(text).take(8)
      val startedAt = now()
      var nudged = false
      var bubbleSeenAt = 0L

      while (now() - startedAt < 20_000) {
        delay(400)
        val cleared = editorIsEmpty()
        val snapshot = try {
          bubbles(mark = false)
        } catch (e: Exception) {
          if (isFatal(e)) throw e
          null
        }
        // 输入框清空了，并且聊天记录里多出一条自己发的、内容对得上的消息
        val fresh = snapshot?.fresh
        val newBubble = cleared && fresh != null && (head.isEmpty() || TextMatch.plain(fresh).startsWith(head))
        if (newBubble && snapshot.freshFailed) return SendResult.Failed("抖音提示发送失败")
        if (newBubble) {
          // 气泡先出现、发送状态稍后才定，留两秒看有没有变成失败
          if (bubbleSeenAt == 0L) bubbleSeenAt = now()
          if (now() - bubbleSeenAt >= 2000) return SendResult.Sent("bubble")
          continue
        }

        val elapsed = now() - startedAt
        if (!cleared && !nudged && elapsed > 4000) {
          // 回车没生效（多半是焦点问题）：有发送按钮就点按钮，没有就把焦点放回输入框再按一次
          nudged = true
          try {
            val button = (session.call("sendButton()") as? JSONObject)?.let { it.optDouble("x") to it.optDouble("y") }
            if (button != null) {
              tap(button)
            } else {
              session.view.requestFocus()
              session.call("focusEditor()")
              session.pressEnter()
            }
          } catch (e: Exception) {
            if (isFatal(e)) throw e
          }
        }
        if (!cleared && elapsed > 10_000) {
          throwIfBlocked()
          clearEditor()
          return SendResult.Failed("按下发送后消息仍留在输入框里，没有发出")
        }
      }
      throwIfBlocked()
      return SendResult.Uncertain("消息已提交，但没有在聊天记录里看到它")
    } catch (e: Exception) {
      val reason = reasonOrThrow(e)
      return SendResult.Uncertain("按下发送后出错，无法确认是否发出：$reason")
    }
  }
}

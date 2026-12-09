package app.sparkkeeper.engine

import android.content.Context
import app.sparkkeeper.core.Days
import app.sparkkeeper.core.Hitokoto
import app.sparkkeeper.core.TemplateContext
import app.sparkkeeper.core.Templates
import app.sparkkeeper.data.Account
import app.sparkkeeper.data.AccountStatus
import app.sparkkeeper.data.Friend
import app.sparkkeeper.data.ItemStatus
import app.sparkkeeper.data.Repo
import app.sparkkeeper.data.RunItem
import app.sparkkeeper.data.RunStatus
import app.sparkkeeper.host.StageController
import app.sparkkeeper.ui.BrowserPhase
import app.sparkkeeper.ui.BrowserPurpose
import app.sparkkeeper.ui.BrowserState
import app.sparkkeeper.ui.LoginStep
import app.sparkkeeper.ui.NativeLogin
import app.sparkkeeper.ui.RunPhase
import app.sparkkeeper.ui.RunProgress
import app.sparkkeeper.ui.SyncProgress
import app.sparkkeeper.ui.UiEvent
import app.sparkkeeper.web.ChallengeException
import app.sparkkeeper.web.ChatConfig
import app.sparkkeeper.web.ChatDriver
import app.sparkkeeper.web.LoginRequiredException
import app.sparkkeeper.web.PageState
import app.sparkkeeper.web.SendResult
import app.sparkkeeper.web.SendTarget
import app.sparkkeeper.web.SessionClosedException
import app.sparkkeeper.web.WebSession
import app.sparkkeeper.web.WebTransport
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * 一键续火花、同步好友、登录这些需要打开网页的事都在这里。同一时间只做一件。
 * 所有方法都在主线程调用；数据库读写由 [Repo] 切到后台线程。
 */
class Engine(private val repo: Repo, private val scope: CoroutineScope) {

  /** 承载网页的 Activity。Activity 不在时（比如被系统回收）需要网页的操作会等它回来。 */
  interface Host {
    val context: Context
    val stage: StageController
  }

  private val host = MutableStateFlow<Host?>(null)

  /** 临时失败（断网、DNS、5xx）的自动重试：等网络恢复后隔 5 / 15 / 30 秒再试 */
  private val retry = Retry(awaitOnline = { Network.awaitOnline(repo.context) })

  /** 开始前先确认有网：没网就等最多 1 分钟，还没有就整轮失败，不去一个个撞 */
  private suspend fun awaitOnlineOrFail() {
    if (Network.online(repo.context)) return
    progress { copy(text = "手机没有网络，等待网络连接") }
    if (!Network.awaitOnline(repo.context)) throw IllegalStateException("手机没有网络，请联网后再试")
  }

  fun setHost(value: Host?) {
    host.value = value
  }

  private val _run = MutableStateFlow<RunProgress?>(null)
  val run: StateFlow<RunProgress?> = _run.asStateFlow()

  private val _sync = MutableStateFlow<SyncProgress?>(null)
  val sync: StateFlow<SyncProgress?> = _sync.asStateFlow()

  private val _browser = MutableStateFlow<BrowserState?>(null)
  val browser: StateFlow<BrowserState?> = _browser.asStateFlow()

  private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 16)
  val events: SharedFlow<UiEvent> = _events.asSharedFlow()

  /** App 在前台。切到后台时发送会在下一个好友之前暂停，因为后台的网页可能被系统限速。 */
  val foreground = MutableStateFlow(true)

  private var job: Job? = null
  private var stopRequested = false
  private var browserSession: WebSession? = null
  /** 「查看」页已排成手机样式时的驱动，返回键先回会话列表 */
  private var viewDriver: ChatDriver? = null
  /** 当前网页的驱动（App 登录界面用它操作网页里的登录表单） */
  private var loginDriver: ChatDriver? = null
  /** 这次打开的网页已经改用网页登录（用户选的，或遇到验证 / 表单认不出），不再显示 App 登录界面 */
  private var nativeLoginOff = false
  private var loginJob: Job? = null
  private var countdownJob: Job? = null
  /** 从 App 登录界面切回网页时置位：背后点输入框时页面可能滚走了，要重新对准登录框 */
  private var loginRefocus = false
  private var browserUserMoved = false
  /** 当前这次网页页面的标记；重开 / 关闭后旧的那次收尾时不能把新的状态清掉 */
  private var browserToken: Any? = null

  val busy: Boolean get() = job?.isActive == true

  /** 正在用这个账号的网页（删除账号前要检查） */
  fun usingAccount(accountId: Long): Boolean =
    busy && (_run.value?.accountId == accountId || _sync.value?.accountId == accountId || _browser.value?.accountId == accountId)

  private fun event(text: String, kind: UiEvent.Kind = UiEvent.Kind.INFO) {
    _events.tryEmit(UiEvent(text, kind))
  }

  private fun config(): ChatConfig = if (repo.settings.value.demoMode) ChatConfig.demo(DEMO_QUERY) else ChatConfig.REAL

  private suspend fun openSession(accountId: Long, interactive: Boolean): Pair<WebSession, Host> {
    val h = host.filterNotNull().first()
    val session = WebSession.create(h.context, accountId, config())
    session.view.imeEnabled = interactive
    h.stage.attach(session.view)
    return session to h
  }

  private fun closeSession(session: WebSession?, h: Host?) {
    if (session == null) return
    h?.stage?.detach(session.view)
    session.destroy()
  }

  private fun guardIdle(): Boolean {
    if (!busy) return true
    event(
      when {
        _run.value != null -> "正在续火花，等这一轮结束或先停止"
        _sync.value != null -> "正在同步好友，稍等一下"
        else -> "先关闭当前打开的网页"
      },
      UiEvent.Kind.ERROR,
    )
    return false
  }

  // ── 一键续火花 ─────────────────────────────────────────────────────────

  /** 给所有能发的账号依次发；accountIds 不为空时只发这些账号 */
  fun startRun(accountIds: List<Long>? = null) {
    if (!guardIdle()) return
    job = scope.launch { runAll(accountIds = accountIds, friendIds = null) }
  }

  /** 只给某个账号的这几个好友发（今天发过的也再发一次） */
  fun sendToFriends(accountId: Long, friendIds: List<Long>) {
    if (friendIds.isEmpty() || !guardIdle()) return
    job = scope.launch { runAll(accountIds = listOf(accountId), friendIds = friendIds) }
  }

  fun stopRun() {
    val current = _run.value ?: return
    if (current.phase == RunPhase.STOPPING) return
    stopRequested = true
    _run.value = current.copy(phase = RunPhase.STOPPING, text = "正在停止…")
    // 正在发某个好友时等这一条处理完（中途打断就不知道发没发出去了），其它阶段直接停
    if (current.phase != RunPhase.SENDING) job?.cancel(StopRequested())
  }

  /** Activity 要销毁了：立刻停掉一切（网页挂在 Activity 上，留不住） */
  fun cancelAll() {
    stopRequested = true
    browserToken = null
    job?.cancel(StopRequested())
    _browser.value = null
  }

  private class StopRequested : CancellationException("已停止")

  private class Totals(var ok: Int = 0, var fail: Int = 0, var uncertain: Int = 0, var accountFail: Int = 0)

  private suspend fun runAll(accountIds: List<Long>?, friendIds: List<Long>?) {
    stopRequested = false
    val day = Days.dayOf()
    val views = repo.read { it.accountViews(day) }
    val chosen =
      if (friendIds != null) views.filter { it.account.id in accountIds.orEmpty() && it.usable }
      else views.filter { it.account.enabled && it.usable && it.pendingToday > 0 && (accountIds == null || it.account.id in accountIds) }
    if (chosen.isEmpty()) {
      event(noRunReason(views, accountIds), UiEvent.Kind.ERROR)
      return
    }
    val totals = Totals()
    var stopped = false
    try {
      for ((index, view) in chosen.withIndex()) {
        if (stopRequested) break
        stopped = runAccount(view.account, index + 1, chosen.size, friendIds, totals) || stopped
      }
    } finally {
      _run.value = null
      val stoppedNow = stopped || stopRequested
      val parts = buildList {
        add("成功 ${totals.ok}")
        if (totals.uncertain > 0) add("未确认 ${totals.uncertain}")
        if (totals.fail > 0) add("失败 ${totals.fail}")
        if (totals.accountFail > 0) add("${totals.accountFail} 个账号没发成")
      }.joinToString("，")
      val bad = totals.fail > 0 || totals.accountFail > 0
      val head = if (stoppedNow) "已停止" else if (!bad && totals.uncertain == 0) "续火花完成" else "续火花结束"
      event("$head：$parts", if (bad) UiEvent.Kind.ERROR else if (stoppedNow) UiEvent.Kind.INFO else UiEvent.Kind.SUCCESS)
    }
  }

  private fun noRunReason(views: List<app.sparkkeeper.data.AccountView>, accountIds: List<Long>?): String {
    val pool = views.filter { accountIds == null || it.account.id in accountIds }
    return when {
      pool.isEmpty() -> "还没有账号，先添加一个"
      pool.none { it.usable } -> "账号需要先登录"
      pool.none { it.account.enabled || accountIds != null } -> "账号都已暂停"
      pool.all { it.friendEnabled == 0 } -> "先在好友页勾选要续火花的好友"
      else -> "今天的火花都续上了"
    }
  }

  /**
   * 生成发给这个好友的文字：专属文案优先，否则从文案库挑一条（避开最近发过的）。
   * 用到 {hitokoto} 时现取一句一言，取不到用内置句子；演示模式不联网。
   */
  private suspend fun composeMessage(friend: Friend, pool: List<String>, demo: Boolean): String? {
    val ctx = TemplateContext(friend.name, friend.streakDays)
    val custom = friend.customMessage?.trim()?.ifEmpty { null }
    val raw = custom ?: Templates.choose(pool, ctx, recent = repo.read { it.recentMessagesTo(friend.id) }) ?: return null
    val full = if (Templates.usesHitokoto(raw) && !demo) ctx.copy(hitokoto = Hitokoto.fetch()) else ctx
    return Templates.render(raw, full).ifEmpty { null }
  }

  private fun progress(update: RunProgress.() -> RunProgress) {
    _run.value = _run.value?.update()
  }

  /** 处理一个账号。返回是否被用户停止。 */
  private suspend fun runAccount(account: Account, index: Int, count: Int, friendIds: List<Long>?, totals: Totals): Boolean {
    val day = Days.dayOf()
    val settings = repo.settings.value
    var targets: List<Friend> =
      if (friendIds != null) repo.read { db -> friendIds.mapNotNull { db.friend(it) }.filter { it.accountId == account.id } }
      else repo.read { it.pendingFriends(account.id, day) }
    val runId = repo.write { it.createRun(account.id, day, targets.size) }
    _run.value =
      RunProgress(
        phase = RunPhase.PREPARING,
        accountIndex = index,
        accountCount = count,
        accountId = account.id,
        accountName = account.name,
        total = targets.size,
        done = 0,
        ok = totals.ok,
        fail = totals.fail,
        uncertain = totals.uncertain,
        text = "正在准备「${account.name}」",
        recent = _run.value?.recent.orEmpty(),
      )

    var session: WebSession? = null
    var h: Host? = null
    var fatal: String? = null
    var stopped = false
    var done = 0
    try {
      var driver: ChatDriver? = null
      var api: ApiSender? = null
      if (settings.demoMode) {
        // 演示模式没有真实接口：在内置的模拟页面上点
        awaitForeground()
        val opened = openSession(account.id, interactive = false)
        session = opened.first
        h = opened.second
        val d = ChatDriver(opened.first)
        driver = d
        progress { copy(phase = RunPhase.OPENING, text = "正在打开演示页面", viewable = true) }
        val probe = withTimeout(OPEN_TIMEOUT_MS) { d.gotoChat(onWait = { sec -> progress { copy(text = "正在打开演示页面（${sec} 秒）") } }) }
        when (probe.state) {
          PageState.LOGIN -> throw LoginRequiredException("登录已失效，请重新登录")
          PageState.CHALLENGE -> throw ChallengeException("抖音要求安全验证（${probe.detail ?: "验证"}）")
          else -> Unit
        }
        if (settings.syncBeforeRun && friendIds == null) {
          progress { copy(phase = RunPhase.SYNCING, text = "正在同步好友列表") }
          val scraped = d.scrapeFriends { n -> progress { copy(text = "正在同步好友列表（已找到 $n 个）") } }
          if (scraped.isNotEmpty()) {
            repo.write {
              it.mergeFriends(account.id, scraped, settings.autoEnableSparkFriends, complete = d.lastScrapeComplete)
              it.updateAccount(account.id, lastSyncAt = System.currentTimeMillis())
            }
            targets = repo.read { it.pendingFriends(account.id, day) }
            repo.write { it.setRunTotal(runId, targets.size) }
            progress { copy(total = targets.size) }
          }
        }
      } else {
        // 真实抖音：不打开私信页、不点页面。开一个隐藏的空白抖音页，用浏览器自己的 fetch 直接调私信接口
        progress { copy(phase = RunPhase.OPENING, text = "正在准备发送通道") }
        awaitOnlineOrFail()
        awaitForeground()
        val opened = openSession(account.id, interactive = false)
        session = opened.first
        h = opened.second
        // 隐藏网页打不开多半是网络抖动：等网络、隔几秒再开，最多 3 次
        var transport: WebTransport? = null
        for (attempt in 0..retry.delaysMs.lastIndex) {
          if (stopRequested) throw StopRequested()
          transport = WebTransport.open(opened.first)
          if (transport != null || attempt == retry.delaysMs.lastIndex) break
          val wait = retry.delaysMs[attempt]
          progress { copy(text = "发送通道没打开，${wait / 1000} 秒后第 ${attempt + 1} 次重试") }
          Network.awaitOnline(repo.context)
          delay(wait)
        }
        if (transport == null) event("「${account.name}」的隐藏网页没打开，改用直连发送")
        progress { copy(text = "正在检查登录状态") }
        android.util.Log.i("SkRun", "「${account.name}」发送通道：${if (transport != null) "隐藏网页" else "直连"}")
        val sender = ApiSender.create(repo.context, account.id, transport) ?: throw LoginRequiredException("这台手机上没有这个账号的登录信息，请重新登录")
        val known = repo.read { db -> db.friends(account.id).map { it.extId } }
        var prepared = sender.prepare(known)
        for (attempt in 0..retry.delaysMs.lastIndex) {
          if (prepared !is ApiSender.Prepared.Unavailable || stopRequested) break
          val wait = retry.delaysMs[attempt]
          progress { copy(text = "读不到账号信息，${wait / 1000} 秒后第 ${attempt + 1} 次重试") }
          Network.awaitOnline(repo.context)
          delay(wait)
          prepared = sender.prepare(known)
        }
        when (val p = prepared) {
          is ApiSender.Prepared.LoginRequired -> throw LoginRequiredException(p.reason)
          is ApiSender.Prepared.Unavailable -> throw IllegalStateException(p.reason + "（已自动重试 ${retry.delaysMs.size} 次）")
          is ApiSender.Prepared.Ready -> repo.write { it.updateAccount(account.id, nickname = p.nickname, douyinUid = sender.selfUid.takeIf { uid -> uid != 0L }?.toString()) }
        }
        api = sender
      }

      val pool = repo.read { it.enabledMessageTexts() }
      val order = targets.shuffled()
      for ((i, queued) in order.withIndex()) {
        if (stopRequested) {
          stopped = true
          break
        }
        // 切到后台就停在这里，回到 App 再发下一条（已经发出的请求照常收回执）
        awaitForeground()
        // 每次派发前重读：等待间隔里用户可能取消了勾选、暂停了账号；跨过零点就按新的一天去重
        val sendDay = Days.dayOf()
        val friend = repo.read { it.friend(queued.id) }
        val skip =
          when {
            friend == null || friend.accountId != account.id -> true
            friendIds != null -> false
            else -> !friend.enabled || friend.lastSentDay == sendDay || repo.read { it.account(account.id) }?.enabled != true || sentByTwin(account.id, api, friend, sendDay)
          }
        if (friend == null || skip) {
          done++
          progress { copy(done = done) }
          continue
        }
        progress { copy(phase = RunPhase.SENDING, friendName = friend.name, text = "正在发给 ${friend.name}") }
        val text = composeMessage(friend, pool, demo = settings.demoMode)
        val sendingText = "正在发给 ${friend.name}"
        // 先把这位好友记成"今天已处理、结果未确认"再发：发送途中进程被杀或协程被取消，重启后也不会再自动发一遍
        if (text != null && !friend.duplicateName) repo.write { it.markFriendResult(friend.id, ItemStatus.UNCERTAIN, sendDay, "发送过程中被中断，结果未确认") }
        val result: SendResult =
          retry.run(
            listener = { attempt, waitMs, reason, online ->
              val why = if (online) reason.substringBefore('：') else "手机没有网络"
              progress { copy(phase = RunPhase.WAITING, text = "${friend.name}：$why，${waitMs / 1000} 秒后第 $attempt 次重试") }
            },
            stopRequested = { stopRequested },
          ) {
            progress { copy(phase = RunPhase.SENDING, text = sendingText) }
            when {
              text == null -> SendResult.Failed("文案库里没有启用的文案")
              friend.duplicateName -> SendResult.Failed("会话列表里有同名的另一个人，又读不到会话 ID，无法确定发给谁")
              api != null -> api.send(friend, text)
              else -> driver!!.sendMessage(SendTarget(friend.extId, friend.name), text)
            }
          }.result
        val (status, reason) =
          when (result) {
            is SendResult.Sent -> ItemStatus.SENT to null
            is SendResult.Failed -> ItemStatus.FAILED to result.reason
            is SendResult.Uncertain -> ItemStatus.UNCERTAIN to result.reason
          }
        repo.write { it.recordResult(runId, friend, text.orEmpty(), status, reason, sendDay) }
        done++
        when (status) {
          ItemStatus.SENT -> totals.ok++
          ItemStatus.FAILED -> totals.fail++
          ItemStatus.UNCERTAIN -> totals.uncertain++
        }
        val item = RunItem(0, runId, friend.id, friend.name, text.orEmpty(), status, reason, System.currentTimeMillis())
        progress {
          copy(done = done, ok = totals.ok, fail = totals.fail, uncertain = totals.uncertain, friendName = null, recent = (listOf(item) + recent).take(5))
        }
        // 连续两次被接口以登录问题拒绝：登录多半失效了，别再一个个试
        if (api != null && api.loginRejectedInARow >= 2) throw LoginRequiredException("抖音登录已失效，请重新登录")
        // 发送接口回了看不懂的东西（网关拦截）：先确认登录是不是被抖音踢了；没踢但连续两次也停下，继续硬发只会加重风控
        if (api != null && api.oddRepliesInARow > 0) {
          if (api.stillLoggedIn() == false) throw LoginRequiredException("发送时抖音把这个账号的网页登录退出了，请重新登录")
          if (api.oddRepliesInARow >= 2) throw OddReplyException("抖音连续两次拦下了发送请求，已停止这个账号，避免触发风控。过一段时间再试，或在网页里手动发一条")
        }
        if (i < order.lastIndex && !stopRequested) {
          val wait = Random.nextLong(settings.sendDelayMinSec * 1000L, settings.sendDelayMaxSec * 1000L + 1)
          progress { copy(phase = RunPhase.WAITING, text = "等待 ${(wait + 999) / 1000} 秒后发下一个") }
          delay(wait)
        }
      }
      if (stopRequested && done < order.size) stopped = true
    } catch (e: TimeoutCancellationException) {
      fatal = "打开演示页面超时"
    } catch (e: StopRequested) {
      stopped = true
    } catch (e: CancellationException) {
      stopped = true
      withContext(NonCancellable) { finishRun(runId, account, fatal = "已中断", stopped = true, done = done, targetCount = targets.size, session = session, h = h) }
      throw e
    } catch (e: LoginRequiredException) {
      fatal = e.message ?: "登录已失效"
      repo.write { it.updateAccount(account.id, status = AccountStatus.EXPIRED) }
    } catch (e: ChallengeException) {
      fatal = (e.message ?: "抖音要求安全验证") + "，请在首页点「去验证」手动完成"
      repo.write { it.updateAccount(account.id, status = AccountStatus.CHALLENGE) }
    } catch (e: SessionClosedException) {
      fatal = "网页意外关闭：${e.message}"
    } catch (e: Exception) {
      fatal = firstLine(e)
    }
    if (fatal != null && !stopped) totals.accountFail++
    withContext(NonCancellable) { finishRun(runId, account, fatal, stopped, done, targets.size, session, h) }
    return stopped
  }

  /** 另一个本地账号登录的是同一个抖音号、今天已经给这个会话发过：别从同一个号再发一条 */
  private suspend fun sentByTwin(accountId: Long, api: ApiSender?, friend: Friend, day: String): Boolean {
    val uid = api?.selfUid?.takeIf { it != 0L }?.toString() ?: return false
    val extId = friend.extId ?: return false
    val twin = repo.read { it.sentTodayByTwin(accountId, uid, extId, day) } ?: return false
    // 同一个抖音号，对方确实收到过了：这边也记成今天已发，首页计数才对
    repo.write { it.markFriendResult(friend.id, ItemStatus.SENT, day, null) }
    android.util.Log.i("SkRun", "跳过：「$twin」登录的是同一个抖音号，今天已经发过")
    return true
  }

  private suspend fun finishRun(
    runId: Long,
    account: Account,
    fatal: String?,
    stopped: Boolean,
    done: Int,
    targetCount: Int,
    session: WebSession?,
    h: Host?,
  ) {
    closeSession(session, h)
    val record = repo.read { it.run(runId) } ?: return
    val nothingSent = record.ok + record.uncertain == 0
    val status =
      when {
        stopped -> RunStatus.CANCELLED
        nothingSent && (fatal != null || record.fail > 0) -> RunStatus.FAILED
        fatal != null || record.fail > 0 || done < targetCount -> RunStatus.PARTIAL
        else -> RunStatus.SUCCESS
      }
    repo.write { it.finishRun(runId, status, if (stopped) null else fatal) }
    if (fatal != null && !stopped) event("「${account.name}」：$fatal", UiEvent.Kind.ERROR)
  }

  private suspend fun awaitForeground() {
    if (foreground.value) return
    val before = _run.value
    progress { copy(phase = RunPhase.PAUSED, text = "已暂停：回到火花管家后继续") }
    foreground.first { it }
    if (before != null) progress { copy(phase = if (stopRequested) RunPhase.STOPPING else before.phase, text = before.text) }
  }

  // ── 同步好友 ───────────────────────────────────────────────────────────

  fun syncFriends(accountId: Long) {
    if (!guardIdle()) return
    job = scope.launch { doSync(accountId) }
  }

  private suspend fun doSync(accountId: Long) {
    val account = repo.read { it.account(accountId) } ?: return
    if (account.status != AccountStatus.ACTIVE) {
      event(if (account.status == AccountStatus.CHALLENGE) "先完成安全验证" else "账号需要先登录", UiEvent.Kind.ERROR)
      return
    }
    _sync.value = SyncProgress(accountId, account.name, 0, "正在打开抖音私信页")
    var session: WebSession? = null
    var h: Host? = null
    try {
      val opened = openSession(accountId, interactive = false)
      session = opened.first
      h = opened.second
      val driver = ChatDriver(session)
      val probe = withTimeout(OPEN_TIMEOUT_MS) { driver.gotoChat() }
      when (probe.state) {
        PageState.LOGIN -> throw LoginRequiredException("登录已失效，请重新登录")
        PageState.CHALLENGE -> throw ChallengeException("抖音要求安全验证（${probe.detail ?: "验证"}）")
        else -> Unit
      }
      _sync.value = SyncProgress(accountId, account.name, 0, "正在读取会话列表")
      val scraped = driver.scrapeFriends { n -> _sync.value = SyncProgress(accountId, account.name, n, "已找到 $n 个会话") }
      if (scraped.isEmpty()) {
        event("没有读到任何会话，列表可能还没加载出来，稍后再试", UiEvent.Kind.ERROR)
        return
      }
      val settings = repo.settings.value
      val merged = repo.write {
        val result = it.mergeFriends(accountId, scraped, settings.autoEnableSparkFriends, complete = driver.lastScrapeComplete)
        it.updateAccount(accountId, lastSyncAt = System.currentTimeMillis())
        result
      }
      if (driver.lastScrapeComplete) event("同步完成：${merged.total} 个会话，新增 ${merged.added} 个", UiEvent.Kind.SUCCESS)
      else event("会话太多，这次只读到前 ${merged.total} 个（新增 ${merged.added} 个）。后面没读到的好友保留原来的设置", UiEvent.Kind.INFO)
    } catch (e: TimeoutCancellationException) {
      event("打开私信页超时，可能是网络不好", UiEvent.Kind.ERROR)
    } catch (e: CancellationException) {
      throw e
    } catch (e: LoginRequiredException) {
      repo.write { it.updateAccount(accountId, status = AccountStatus.EXPIRED) }
      event("「${account.name}」登录已失效，请重新登录", UiEvent.Kind.ERROR)
    } catch (e: ChallengeException) {
      repo.write { it.updateAccount(accountId, status = AccountStatus.CHALLENGE) }
      event("「${account.name}」需要安全验证，请点「去验证」", UiEvent.Kind.ERROR)
    } catch (e: Exception) {
      event("同步失败：${firstLine(e)}", UiEvent.Kind.ERROR)
    } finally {
      withContext(NonCancellable) { closeSession(session, h) }
      _sync.value = null
    }
  }

  // ── 网页：登录 / 验证 / 查看 ────────────────────────────────────────────

  fun openBrowser(accountId: Long, purpose: BrowserPurpose) {
    if (!guardIdle()) return
    job = scope.launch { doBrowser(accountId, purpose) }
  }

  fun closeBrowser() {
    if (_browser.value == null) return
    val view = viewDriver
    if (view != null) {
      // 正在看某个聊天：先回到会话列表，再按一次才关
      scope.launch { if (!view.viewBack() && viewDriver === view) closeNow() }
      return
    }
    closeNow()
  }

  private fun closeNow() {
    if (_browser.value == null) return
    viewDriver = null
    browserToken = null
    job?.cancel()
    _browser.value = null
  }

  /** 「查看」页开始被盖住的时间 */
  @Volatile private var veilSince = 0L

  fun reloadBrowser() {
    val state = _browser.value ?: return
    val session = browserSession
    if (session == null || !session.alive) {
      // 网页已经没了（比如渲染进程崩溃），整个重开
      job?.cancel()
      job = scope.launch { doBrowser(state.accountId, state.purpose) }
      return
    }
    // 「查看」页刷新后样式会丢，重新盖住等排版
    val veil = state.purpose == BrowserPurpose.VIEW
    if (veil) {
      viewDriver = null
      veilSince = System.currentTimeMillis()
    }
    _browser.value = state.copy(phase = BrowserPhase.LOADING, text = "正在刷新…", progress = 0, veiled = veil)
    scope.launch { runCatching { session.reload() } }
  }

  fun fitBrowser() {
    browserUserMoved = true // 用户主动调整过，之后不再自动缩放
    host.value?.stage?.host?.fitWidth()
  }

  // ── App 自己的登录界面 ─────────────────────────────────────────────────
  // 界面是 App 画的，背后在隐藏的网页登录表单里填手机号、点"获取验证码"、填验证码、点"登录"，全部用真实的输入法和触摸。
  // 出现滑块等安全验证、表单认不出、或者用户自己选择时，切回网页登录，由用户在网页里完成。

  private fun nativeLogin(update: NativeLogin.() -> NativeLogin) {
    browserState { copy(nativeLogin = nativeLogin?.update()) }
  }

  /** 切回网页登录。reason 不为 null 时在提示条里说明原因 */
  private fun fallbackToWeb(reason: String?) {
    nativeLoginOff = true
    loginRefocus = true
    loginJob?.cancel()
    countdownJob?.cancel()
    browserState { copy(nativeLogin = null, text = reason ?: text) }
  }

  fun loginUseWeb() = fallbackToWeb(null)

  fun loginSendCode(phone: String) {
    val d = loginDriver ?: return
    if (_browser.value?.nativeLogin?.busy != false || loginJob?.isActive == true) return
    loginJob = scope.launch { sendLoginCode(d, phone) }
  }

  fun loginSubmit(code: String) {
    val d = loginDriver ?: return
    if (_browser.value?.nativeLogin?.busy != false || loginJob?.isActive == true) return
    loginJob = scope.launch { submitLoginCode(d, code) }
  }

  private suspend fun sendLoginCode(d: ChatDriver, phone: String) {
    nativeLogin { copy(busy = true, error = null) }
    try {
      if (d.loginForm() == null) return fallbackToWeb("登录表单和预期的不一样，请直接在网页里登录")
      if (!d.fillLogin("phone", phone)) return fallbackToWeb("没能把手机号填进网页，请直接在网页里登录")
      delay(300)
      val form = d.loginForm() ?: return fallbackToWeb("登录表单和预期的不一样，请直接在网页里登录")
      d.tapRect(form.send)
      // 等结果：按钮开始倒计时 = 验证码发出了；出现错误提示 = 显示出来；弹出验证 = 主循环会切回网页
      val until = android.os.SystemClock.elapsedRealtime() + LOGIN_WAIT_MS
      while (android.os.SystemClock.elapsedRealtime() < until) {
        delay(400)
        if (_browser.value?.nativeLogin == null) return
        val f = d.loginForm() ?: continue
        // 先看倒计时：开始倒计时就是发出去了
        val left = f.resendIn
        if (left != null) {
          nativeLogin { copy(busy = false, step = LoginStep.CODE, phone = phone, resendIn = left) }
          startResendCountdown(left)
          return
        }
        if (f.error != null) return nativeLogin { copy(busy = false, error = f.error) }
      }
      nativeLogin { copy(busy = false, error = "没等到抖音的回应，可以再试一次，或改用网页登录") }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      nativeLogin { copy(busy = false, error = "出错了：${firstLine(e)}") }
    }
  }

  private fun startResendCountdown(seconds: Int) {
    countdownJob?.cancel()
    countdownJob = scope.launch {
      var left = seconds
      while (left > 0) {
        delay(1000)
        left--
        nativeLogin { copy(resendIn = left) }
      }
    }
  }

  private suspend fun submitLoginCode(d: ChatDriver, code: String) {
    nativeLogin { copy(busy = true, error = null) }
    try {
      if (!d.fillLogin("code", code)) return fallbackToWeb("没能把验证码填进网页，请直接在网页里登录")
      delay(300)
      val form = d.loginForm() ?: return // 表单已经没了：多半是登录成功正在跳转，主循环会接手
      d.tapRect(form.submit)
      val until = android.os.SystemClock.elapsedRealtime() + LOGIN_WAIT_MS
      while (android.os.SystemClock.elapsedRealtime() < until) {
        delay(400)
        val b = _browser.value ?: return
        if (b.nativeLogin == null || b.phase == BrowserPhase.READY || b.phase == BrowserPhase.SYNCING) return
        val f = d.loginForm() ?: continue // 登录框消失：在跳转，等主循环看到登录成功
        if (f.error != null) return nativeLogin { copy(busy = false, error = f.error) }
      }
      nativeLogin { copy(busy = false, error = "没等到登录结果，可以再试一次，或改用网页登录") }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      nativeLogin { copy(busy = false, error = "出错了：${firstLine(e)}") }
    }
  }

  private fun browserState(update: BrowserState.() -> BrowserState) {
    _browser.value = _browser.value?.update()
  }

  private suspend fun doBrowser(accountId: Long, purpose: BrowserPurpose) {
    val account = repo.read { it.account(accountId) } ?: return
    val token = Any()
    browserToken = token
    _browser.value =
      BrowserState(accountId, account.name, purpose, BrowserPhase.LOADING, text = "正在打开抖音…", progress = 0, interactive = true, veiled = purpose == BrowserPurpose.VIEW)
    veilSince = System.currentTimeMillis()
    var session: WebSession? = null
    var h: Host? = null
    var progressJob: Job? = null
    try {
      val opened = openSession(accountId, interactive = true)
      session = opened.first
      h = opened.second
      browserSession = session
      browserUserMoved = false
      h.stage.host.onUserTransform = { browserUserMoved = true }
      val s = session
      progressJob = scope.launch { s.loadProgress.collect { p -> if (browserSession === s) browserState { copy(progress = p) } } }
      session.load()
      h.stage.host.fitWidth(animate = false)
      val driver = ChatDriver(session)
      loginDriver = driver
      nativeLoginOff = false

      var readyCount = 0
      // 页面加载过程中会短暂闪过登录框，连续看到几次才算真的要登录
      var loginCount = 0
      var markedExpired = false
      var zoomedToLogin = false
      var lastLoginRect: android.graphics.RectF? = null
      var lastHostHeight = 0
      var lastFocus: android.graphics.RectF? = null
      while (scope.isActive) {
        // 「查看」页排版好之前网页被盖住，轮询快一点，排好就马上露出来
        delay(if (_browser.value?.veiled == true) VEIL_POLL_MS else POLL_MS)
        if (!session.alive) {
          browserState { copy(phase = BrowserPhase.ERROR, text = "网页意外关闭了，点「刷新」重新打开", progress = 100) }
          continue
        }
        val error = session.mainFrameError.value
        if (error != null) {
          readyCount = 0
          browserState { copy(phase = BrowserPhase.ERROR, text = "网页打不开：$error", progress = 100, veiled = false) }
          continue
        }
        val probe = runCatching { driver.pageState() }.getOrNull() ?: continue
        // 盖着的网页：要登录 / 验证时必须露出来；等太久也露出来（宁可看电脑版，也别一直转圈）
        if (_browser.value?.veiled == true && (probe.state == PageState.LOGIN || probe.state == PageState.CHALLENGE || System.currentTimeMillis() - veilSince > VEIL_MAX_MS)) {
          browserState { copy(veiled = false) }
        }
        when (probe.state) {
          PageState.LOGIN -> {
            readyCount = 0
            loginCount++
            if (loginCount < 3 && _browser.value?.phase == BrowserPhase.LOADING) continue
            browserState { copy(phase = BrowserPhase.NEED_LOGIN, text = if (nativeLogin != null) "用手机号登录这个抖音账号" else "在网页里登录这个抖音账号") }
            // 认得出登录表单就换成 App 自己的登录界面；认不出就留在网页
            if (!nativeLoginOff && _browser.value?.nativeLogin == null && driver.loginForm() != null) {
              browserState { copy(nativeLogin = NativeLogin(), text = "用手机号登录这个抖音账号") }
            }
            if (account.status == AccountStatus.ACTIVE && !markedExpired && loginCount >= 4) {
              markedExpired = true
              repo.write { it.updateAccount(accountId, status = AccountStatus.EXPIRED) }
            }
            // 登录框按手机排版后放大到屏幕宽度；框的大小变了（比如排版刚生效）就重新对准，用户自己缩放过就不动
            if (loginRefocus) {
              loginRefocus = false
              lastLoginRect = null
              browserUserMoved = false
            }
            val rect = driver.styleLogin() ?: probe.loginRect
            if (!browserUserMoved && rect != null && (lastLoginRect == null || kotlin.math.abs(rect.width() - lastLoginRect!!.width()) > 2f)) {
              h.stage.host.focusOn(rect, animate = zoomedToLogin)
              zoomedToLogin = true
              lastLoginRect = rect
            }
          }
          PageState.CHALLENGE -> {
            readyCount = 0
            loginCount = 0
            // 验证必须用户自己在网页里做：App 登录界面让出位置
            if (_browser.value?.nativeLogin != null) fallbackToWeb(null)
            browserState { copy(phase = BrowserPhase.NEED_VERIFY, text = "抖音要求安全验证（${probe.detail ?: "验证"}），请在网页里完成") }
          }
          PageState.READY -> {
            loginCount = 0
            // 登录完成：查看 / 验证页面接着显示网页（登录页随后自己关掉，同步好友的进度留在 App 界面上）
            if (purpose != BrowserPurpose.LOGIN && _browser.value?.nativeLogin != null) {
              countdownJob?.cancel()
              browserState { copy(nativeLogin = null) }
            }
            readyCount++
            if (readyCount == 2) {
              if (zoomedToLogin) h.stage.host.fitWidth()
              if (onReady(account, purpose, driver)) return
            }
            // 「查看」：一就绪就排成手机样式，之后每轮确认一次（刷新后页面里的样式没了，要重新排），排不成就保持电脑版
            if (purpose == BrowserPurpose.VIEW) {
              val chat = driver.styleView()
              if (chat != null && viewDriver == null) {
                viewDriver = driver
                if (!browserUserMoved) h.stage.host.fitWidth(animate = false)
                browserState { copy(text = VIEW_HINT, veiled = false) }
              } else if (chat == null && viewDriver != null && readyCount >= 2) {
                viewDriver = null
                browserState { copy(text = "已登录。看完点左上角关闭") }
              }
            }
          }
          PageState.LOADING -> {
            val phase = _browser.value?.phase
            if (phase == BrowserPhase.LOADING || phase == BrowserPhase.ERROR) browserState { copy(phase = BrowserPhase.LOADING, text = "正在加载…") }
          }
        }
        // 软键盘弹出后，让正在输入的框留在可见范围里。登录框放大时横向按整个登录框对齐，免得画面左右跑偏
        val focus = probe.focusRect
        val loginBox = lastLoginRect
        val inLogin = zoomedToLogin && loginBox != null && probe.state == PageState.LOGIN
        if (focus != null && focus != lastFocus) {
          h.stage.host.ensureVisible(if (inLogin) android.graphics.RectF(loginBox!!.left, focus.top, loginBox.right, focus.bottom) else focus)
        }
        lastFocus = focus
        // 软键盘收起（画面变高）后，把登录框重新摆回中间
        val hostHeight = h.stage.host.height
        if (inLogin && !browserUserMoved && lastHostHeight > 0 && hostHeight > lastHostHeight + 100) h.stage.host.focusOn(loginBox!!)
        lastHostHeight = hostHeight
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      browserState { copy(phase = BrowserPhase.ERROR, text = "出错了：${firstLine(e)}", progress = 100) }
      // 停在错误页，等用户刷新或关闭
      kotlinx.coroutines.awaitCancellation()
    } finally {
      progressJob?.cancel()
      withContext(NonCancellable) {
        if (browserSession === session) {
          browserSession = null
          viewDriver = null
          loginDriver = null
          loginJob?.cancel()
          countdownJob?.cancel()
          h?.stage?.host?.onUserTransform = null
        }
        closeSession(session, h)
      }
      if (browserToken === token) {
        browserToken = null
        _browser.value = null
      }
    }
  }

  /** 页面已登录并就绪。返回 true 表示任务完成、网页可以关了。 */
  private suspend fun onReady(account: Account, purpose: BrowserPurpose, driver: ChatDriver): Boolean {
    val nickname = runCatching { driver.selfName() }.getOrNull()
    val wasLoggedIn = account.status == AccountStatus.ACTIVE
    repo.write {
      it.updateAccount(
        account.id,
        nickname = nickname,
        status = AccountStatus.ACTIVE,
        lastLoginAt = if (!wasLoggedIn || purpose == BrowserPurpose.LOGIN) System.currentTimeMillis() else null,
      )
    }
    when (purpose) {
      BrowserPurpose.VIEW -> {
        browserState { copy(phase = BrowserPhase.READY, text = if (viewDriver != null) VIEW_HINT else "已登录。看完点左上角关闭") }
        return false
      }
      BrowserPurpose.VERIFY -> {
        browserState { copy(phase = BrowserPhase.READY, text = "验证完成") }
        event("「${account.name}」验证完成，可以继续续火花了", UiEvent.Kind.SUCCESS)
        delay(800)
        return true
      }
      BrowserPurpose.LOGIN -> {
        browserState { copy(phase = BrowserPhase.SYNCING, text = "登录成功，正在同步好友…") }
        val scraped =
          runCatching { driver.scrapeFriends { n -> browserState { copy(text = "登录成功，正在同步好友（已找到 $n 个）") } } }
            .getOrElse { e ->
              if (e is CancellationException) throw e
              emptyList()
            }
        val settings = repo.settings.value
        if (scraped.isNotEmpty()) {
          val merged = repo.write {
            val result = it.mergeFriends(account.id, scraped, settings.autoEnableSparkFriends, complete = driver.lastScrapeComplete)
            it.updateAccount(account.id, lastSyncAt = System.currentTimeMillis())
            result
          }
          event("登录成功，同步到 ${merged.total} 个会话", UiEvent.Kind.SUCCESS)
        } else {
          event("登录成功。会话列表没读到，稍后在好友页点「同步好友」", UiEvent.Kind.INFO)
        }
        return true
      }
    }
  }

  companion object {
    private const val POLL_MS = 1200L
    private const val VEIL_POLL_MS = 400L
    /** 「查看」页最多盖这么久，排版还没好就直接显示网页 */
    private const val VEIL_MAX_MS = 25_000L
    private const val VIEW_HINT = "点会话看聊天记录，返回键回到列表"
    /** App 登录界面点"获取验证码" / "登录"后最多等多久 */
    private const val LOGIN_WAIT_MS = 15_000L
    private const val OPEN_TIMEOUT_MS = 90_000L

    /** 真实抖音：网页只用来同步好友，最多等这么久 */
    /** 演示页面：16 个像样的昵称，先显示登录框 */
    const val DEMO_QUERY = "n=16&names=demo&login=0"

    fun firstLine(e: Throwable): String = (e.message ?: e.javaClass.simpleName).lineSequence().first().trim()
  }
}

/** 发送接口连续被网关拦下，停止这个账号 */
private class OddReplyException(message: String) : Exception(message)

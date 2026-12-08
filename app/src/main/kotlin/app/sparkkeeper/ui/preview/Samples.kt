package app.sparkkeeper.ui.preview

import app.sparkkeeper.core.Days
import app.sparkkeeper.data.Account
import app.sparkkeeper.data.AccountStatus
import app.sparkkeeper.data.AccountView
import app.sparkkeeper.data.Friend
import app.sparkkeeper.data.ItemStatus
import app.sparkkeeper.data.MessageTemplate
import app.sparkkeeper.data.RunItem
import app.sparkkeeper.data.RunRecord
import app.sparkkeeper.data.RunStatus
import app.sparkkeeper.data.Settings
import app.sparkkeeper.data.SparkState
import app.sparkkeeper.ui.AppState
import app.sparkkeeper.ui.BrowserPhase
import app.sparkkeeper.ui.BrowserPurpose
import app.sparkkeeper.ui.BrowserState
import app.sparkkeeper.ui.RunPhase
import app.sparkkeeper.ui.RunProgress
import app.sparkkeeper.ui.SyncProgress
import java.time.ZonedDateTime

/** 预览和界面测试用的示例数据：像真的一样的中文昵称、火花天数和错误原因。 */
object Samples {
  const val TODAY = "2026-12-08"
  const val YESTERDAY = "2026-12-07"
  const val DAY_6 = "2026-12-06"

  /** 北京时间某天某时刻的毫秒数 */
  fun at(day: String, h: Int, m: Int, s: Int = 0): Long {
    val (y, mo, d) = day.split("-").map { it.toInt() }
    return ZonedDateTime.of(y, mo, d, h, m, s, 0, Days.zone).toInstant().toEpochMilli()
  }

  const val LONG_ERROR = "没找到输入框：页面可能改版了，或者对方设置了「仅互相关注的人可以私信」（已重试 2 次）"
  const val LONG_NAME = "一只每天都在努力减肥但总是失败的小胖橘猫"

  val accounts =
    listOf(
      Account(1, "大号", "林间有风", AccountStatus.ACTIVE, true, at(TODAY, 8, 1), at(TODAY, 8, 2), at("2026-11-02", 10, 0)),
      Account(2, "小号", "周末不加班", AccountStatus.ACTIVE, true, at(YESTERDAY, 21, 0), at(YESTERDAY, 21, 1), at("2026-11-10", 10, 0)),
      Account(3, "工作号", "陈老师的数学课", AccountStatus.EXPIRED, true, at("2026-12-01", 9, 0), at("2026-12-01", 9, 1), at("2026-11-20", 10, 0)),
    )

  private var nextId = 100L

  private fun fr(
    acc: Long,
    name: String,
    days: Int?,
    spark: SparkState = if (days != null) SparkState.LIT else SparkState.NONE,
    enabled: Boolean = true,
    today: ItemStatus? = null,
    error: String? = null,
    group: Boolean = false,
    dup: Boolean = false,
    missing: Boolean = false,
    custom: String? = null,
  ): Friend {
    val id = nextId++
    val sentToday = today == ItemStatus.SENT || today == ItemStatus.UNCERTAIN
    return Friend(
      id = id,
      accountId = acc,
      extId = if (dup) null else "conv:$id",
      isGroup = group,
      duplicateName = dup,
      name = name,
      streakDays = days,
      sparkState = spark,
      enabled = enabled,
      customMessage = custom,
      lastSentDay = if (sentToday) TODAY else YESTERDAY,
      lastStatus = today ?: ItemStatus.SENT,
      lastError = if (today == ItemStatus.FAILED) error ?: LONG_ERROR else null,
      lastAttemptDay = if (today != null) TODAY else YESTERDAY,
      missing = missing,
    )
  }

  val friendsMain: List<Friend> =
    listOf(
      fr(1, "小明", 128, today = ItemStatus.SENT, custom = "{name}，第 {days} 天，火花续上啦"),
      fr(1, "王小美", 365, today = ItemStatus.SENT),
      fr(1, "阿杰", 42, today = ItemStatus.UNCERTAIN),
      fr(1, "老妈", 211, today = ItemStatus.SENT, custom = "妈，今天降温了记得加衣服"),
      fr(1, LONG_NAME, 9, today = ItemStatus.FAILED),
      fr(1, "相亲相爱一家人", 88, group = true, today = ItemStatus.SENT),
      fr(1, "林深时见鹿", 3, spark = SparkState.FADING),
      fr(1, "晴天", 57, dup = true),
      fr(1, "晴天", 12, dup = true, enabled = false),
      fr(1, "奶茶续命中", 150),
      fr(1, "Kevin", 27, today = ItemStatus.FAILED, error = "抖音提示「发送太频繁，请稍后再试」"),
      fr(1, "大学 302 宿舍", 640, group = true),
      fr(1, "周末去哪儿", null, enabled = false),
      fr(1, "小鱼干", 75),
      fr(1, "张师傅修手机", null, enabled = false, missing = true),
      fr(1, "Momo", 19, today = ItemStatus.SENT),
      fr(1, "阿哲", 1, spark = SparkState.FADING),
      fr(1, "隔壁老王", null, enabled = false),
      fr(1, "健身搭子", 33),
      fr(1, "表姐", 402, today = ItemStatus.SENT),
    )

  val friendsAlt: List<Friend> =
    listOf(
      fr(2, "游戏开黑群", 96, group = true, today = ItemStatus.SENT),
      fr(2, "胖虎", 14, today = ItemStatus.SENT),
      fr(2, "一颗柠檬", 230),
      fr(2, "江南", 8),
      fr(2, "夏天的风", null, enabled = false),
    )

  val friendsWork: List<Friend> = listOf(fr(3, "教研组", 21, group = true), fr(3, "李主任", 5))

  val friends: Map<Long, List<Friend>> = mapOf(1L to friendsMain, 2L to friendsAlt, 3L to friendsWork)

  fun view(a: Account, list: List<Friend>): AccountView =
    AccountView(
      account = a,
      friendTotal = list.size,
      friendEnabled = list.count { it.enabled },
      sentToday = list.count { it.enabled && it.lastSentDay == TODAY },
      failedToday = list.count { it.enabled && it.lastSentDay != TODAY && it.lastStatus == ItemStatus.FAILED && it.lastAttemptDay == TODAY },
    )

  fun views(accts: List<Account> = accounts, fr: Map<Long, List<Friend>> = friends) = accts.map { view(it, fr[it.id].orEmpty()) }

  val messages =
    listOf(
      MessageTemplate(1, "续火花🔥", true),
      MessageTemplate(2, "{name}，第 {days} 天，继续冲", true),
      MessageTemplate(3, "早呀，今天也要开心", true),
      MessageTemplate(4, "{date} {weekday}打卡，火花不能断", false),
      MessageTemplate(5, "今天的火花我先续上了，你忙完记得回我一下，不然明天又要从头开始了哈哈哈", true),
    )

  val runs =
    listOf(
      RunRecord(31, 1, "大号", TODAY, RunStatus.PARTIAL, at(TODAY, 8, 3), at(TODAY, 8, 9), 9, 6, 2, 1, "2 个好友发送失败，可以在好友页查看原因"),
      RunRecord(30, 2, "小号", TODAY, RunStatus.SUCCESS, at(TODAY, 8, 10), at(TODAY, 8, 12), 2, 2, 0, 0, null),
      RunRecord(29, 1, "大号", YESTERDAY, RunStatus.SUCCESS, at(YESTERDAY, 21, 30), at(YESTERDAY, 21, 36), 14, 14, 0, 0, null),
      RunRecord(28, 3, "工作号", YESTERDAY, RunStatus.FAILED, at(YESTERDAY, 21, 37), at(YESTERDAY, 21, 37), 2, 0, 2, 0, "登录已失效，需要重新登录"),
      RunRecord(27, 2, "小号", YESTERDAY, RunStatus.CANCELLED, at(YESTERDAY, 21, 38), at(YESTERDAY, 21, 39), 4, 1, 0, 0, "手动停止"),
      RunRecord(26, 1, "大号", DAY_6, RunStatus.SUCCESS, at(DAY_6, 20, 2), at(DAY_6, 20, 8), 13, 13, 0, 0, null),
      RunRecord(25, 2, "小号", DAY_6, RunStatus.SUCCESS, at(DAY_6, 20, 9), at(DAY_6, 20, 10), 3, 3, 0, 0, null),
    )

  val runItems: Map<Long, List<RunItem>> =
    mapOf(
      31L to
        listOf(
          RunItem(1, 31, 100, "小明", "小明，第 128 天，火花续上啦", ItemStatus.SENT, null, at(TODAY, 8, 3, 20)),
          RunItem(2, 31, 101, "王小美", "续火花🔥", ItemStatus.SENT, null, at(TODAY, 8, 3, 31)),
          RunItem(3, 31, 102, "阿杰", "早呀，今天也要开心", ItemStatus.UNCERTAIN, "发出后没在聊天记录里看到这条消息，可能还在发送中", at(TODAY, 8, 4, 2)),
          RunItem(4, 31, 103, "老妈", "妈，今天降温了记得加衣服", ItemStatus.SENT, null, at(TODAY, 8, 4, 40)),
          RunItem(5, 31, 104, LONG_NAME, "续火花🔥", ItemStatus.FAILED, LONG_ERROR, at(TODAY, 8, 5, 12)),
          RunItem(6, 31, 105, "相亲相爱一家人", "早呀，今天也要开心", ItemStatus.SENT, null, at(TODAY, 8, 5, 50)),
          RunItem(7, 31, 110, "Kevin", "", ItemStatus.FAILED, "抖音提示「发送太频繁，请稍后再试」", at(TODAY, 8, 6, 30)),
          RunItem(8, 31, 115, "Momo", "Momo，第 19 天，继续冲", ItemStatus.SENT, null, at(TODAY, 8, 7, 10)),
          RunItem(9, 31, 119, "表姐", "续火花🔥", ItemStatus.SENT, null, at(TODAY, 8, 8, 1)),
        )
    )

  val settings = Settings(introSeen = true, reminderEnabled = true, reminderMinute = 21 * 60 + 30)

  val normal: AppState =
    AppState(
      loading = false,
      day = TODAY,
      accounts = views(),
      messages = messages,
      runs = runs,
      settings = settings,
      webViewVersion = "131.0.6778.135",
    )

  val loading = AppState(loading = true, day = TODAY)

  val empty = normal.copy(accounts = emptyList(), runs = emptyList())

  /** 所有勾选的好友今天都发完了 */
  val allDoneFriends: Map<Long, List<Friend>> = friends.mapValues { (_, l) -> l.map { if (it.enabled) it.copy(lastSentDay = TODAY, lastStatus = ItemStatus.SENT) else it } }
  val allDone: AppState = normal.copy(accounts = views(accounts.take(2), allDoneFriends))

  val recent =
    listOf(
      RunItem(9, 32, 119, "表姐", "续火花🔥", ItemStatus.SENT, null, at(TODAY, 20, 8, 1)),
      RunItem(8, 32, 115, "奶茶续命中", "续火花🔥", ItemStatus.SENT, null, at(TODAY, 20, 7, 40)),
      RunItem(7, 32, 110, "Kevin", "", ItemStatus.FAILED, "发送太频繁", at(TODAY, 20, 7, 10)),
      RunItem(6, 32, 103, LONG_NAME, "续火花🔥", ItemStatus.UNCERTAIN, null, at(TODAY, 20, 6, 30)),
    )

  val running: AppState =
    normal.copy(
      run =
        RunProgress(
          phase = RunPhase.SENDING,
          accountIndex = 1,
          accountCount = 2,
          accountId = 1,
          accountName = "大号",
          total = 12,
          done = 5,
          ok = 3,
          fail = 1,
          uncertain = 1,
          friendName = "健身搭子",
          text = "正在输入文案并发送",
          recent = recent,
          viewable = true,
        )
    )

  val paused: AppState = running.copy(run = running.run!!.copy(phase = RunPhase.PAUSED, text = "App 切到了后台，已暂停", friendName = null))

  val stopping: AppState = running.copy(run = running.run!!.copy(phase = RunPhase.STOPPING, text = "等这一条发完就停", viewable = false))

  val syncing: AppState = normal.copy(sync = SyncProgress(1, "大号", 37, "正在滚动会话列表"))

  /** 只有一个账号、而且系统 WebView 不支持多账号 */
  val singleNoMulti: AppState = normal.copy(accounts = views(accounts.take(1)), multiAccount = false, webViewVersion = "83.0.4103.106")

  val loggedOut: AppState = normal.copy(accounts = views(listOf(accounts[0].copy(status = AccountStatus.NEW, nickname = null)), emptyMap()))

  fun browser(phase: BrowserPhase, purpose: BrowserPurpose = BrowserPurpose.LOGIN, progress: Int = 100): AppState {
    val text =
      when (phase) {
        BrowserPhase.LOADING -> "正在打开抖音网页版"
        BrowserPhase.NEED_LOGIN -> "请在下方网页里登录抖音"
        BrowserPhase.NEED_VERIFY -> "抖音要求安全验证，请在下方完成"
        BrowserPhase.SYNCING -> "登录成功，正在同步好友 · 已找到 23 个会话"
        BrowserPhase.READY -> "已登录，可以在网页里查看私信"
        BrowserPhase.ERROR -> "网页打不开：网络连接已断开（ERR_INTERNET_DISCONNECTED）"
      }
    return normal.copy(browser = BrowserState(2, "小号", purpose, phase, text, progress, interactive = purpose != BrowserPurpose.VIEW))
  }
}

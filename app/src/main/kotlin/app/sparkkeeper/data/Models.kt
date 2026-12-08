package app.sparkkeeper.data

enum class AccountStatus { NEW, ACTIVE, EXPIRED, CHALLENGE }

enum class SparkState { LIT, FADING, NONE, UNKNOWN }

enum class ItemStatus { SENT, UNCERTAIN, FAILED }

enum class RunStatus { RUNNING, SUCCESS, PARTIAL, FAILED, CANCELLED }

data class Account(
  val id: Long,
  val name: String,
  val nickname: String?,
  val status: AccountStatus,
  /** 是否参与"一键续火花" */
  val enabled: Boolean,
  val lastLoginAt: Long?,
  val lastSyncAt: Long?,
  val createdAt: Long,
  /** 实际登录的抖音 uid（发送时读到才有） */
  val douyinUid: String? = null,
)

/** 账号加上首页要显示的今日统计 */
data class AccountView(
  val account: Account,
  val friendTotal: Int,
  val friendEnabled: Int,
  val sentToday: Int,
  val failedToday: Int,
) {
  val pendingToday: Int get() = (friendEnabled - sentToday).coerceAtLeast(0)
  val usable: Boolean get() = account.status == AccountStatus.ACTIVE
}

data class Friend(
  val id: Long,
  val accountId: Long,
  /** 会话 ID（conv:xxx）；页面读不到时为 null，此时只能按昵称匹配 */
  val extId: String?,
  val isGroup: Boolean,
  /** 会话列表里有同名的另一个人，又读不到会话 ID：发送时会跳过 */
  val duplicateName: Boolean,
  val name: String,
  val streakDays: Int?,
  val sparkState: SparkState,
  val enabled: Boolean,
  val customMessage: String?,
  val lastSentDay: String?,
  val lastStatus: ItemStatus?,
  val lastError: String?,
  val lastAttemptDay: String?,
  /** 最近一次同步时没在会话列表里看到 */
  val missing: Boolean,
  /** 群聊发消息要用的会话 shortId 和 ticket（同步时从页面读到）；单聊为 null */
  val groupShortId: String? = null,
  val groupTicket: String? = null,
)

enum class TodayState { SENT, UNCERTAIN, FAILED, PENDING, OFF }

fun Friend.todayState(day: String): TodayState =
  when {
    lastSentDay == day -> if (lastStatus == ItemStatus.UNCERTAIN) TodayState.UNCERTAIN else TodayState.SENT
    !enabled -> TodayState.OFF
    lastStatus == ItemStatus.FAILED && lastAttemptDay == day -> TodayState.FAILED
    else -> TodayState.PENDING
  }

data class ScrapedFriend(
  val extId: String?,
  val isGroup: Boolean,
  val groupShortId: String? = null,
  val groupTicket: String? = null,
  val duplicateName: Boolean,
  val name: String,
  val streakDays: Int?,
  val sparkState: SparkState,
)

data class MessageTemplate(val id: Long, val text: String, val enabled: Boolean)

data class RunRecord(
  val id: Long,
  val accountId: Long,
  val accountName: String,
  val day: String,
  val status: RunStatus,
  val startedAt: Long,
  val finishedAt: Long?,
  val total: Int,
  val ok: Int,
  val fail: Int,
  val uncertain: Int,
  val error: String?,
)

data class RunItem(
  val id: Long,
  val runId: Long,
  val friendId: Long?,
  val friendName: String,
  val message: String,
  val status: ItemStatus,
  val error: String?,
  val at: Long,
)

data class Settings(
  val sendDelayMinSec: Int = 3,
  val sendDelayMaxSec: Int = 8,
  val syncBeforeRun: Boolean = true,
  val autoEnableSparkFriends: Boolean = true,
  val reminderEnabled: Boolean = false,
  /** 每日提醒时间，当天的第几分钟（北京时间以外的时区按手机本地时间） */
  val reminderMinute: Int = 20 * 60,
  /** 首次打开时的使用说明已经看过 */
  val introSeen: Boolean = false,
  /** 演示模式：用内置的模拟页面，不访问抖音，不会真的发消息 */
  val demoMode: Boolean = false,
)

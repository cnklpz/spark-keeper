package app.sparkkeeper.ui

import androidx.compose.runtime.Immutable
import app.sparkkeeper.data.AccountView
import app.sparkkeeper.data.Friend
import app.sparkkeeper.data.MessageTemplate
import app.sparkkeeper.data.RunItem
import app.sparkkeeper.data.RunRecord
import app.sparkkeeper.data.Settings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * 界面和逻辑之间的约定。界面只读 [AppModel.state]、只调用 [AppModel] 上的方法，
 * 不直接碰数据库和 WebView。实现见 AppViewModel；预览和界面测试用 FakeAppModel。
 */
@Immutable
data class AppState(
  /** 首次从数据库读完之前为 true，界面显示骨架屏 */
  val loading: Boolean = true,
  /** 北京时间的今天，yyyy-MM-dd */
  val day: String = "",
  val accounts: List<AccountView> = emptyList(),
  val messages: List<MessageTemplate> = emptyList(),
  /** 最近的发送记录，新的在前 */
  val runs: List<RunRecord> = emptyList(),
  val settings: Settings = Settings(),
  /** 正在进行的一键续火花；没有时为 null */
  val run: RunProgress? = null,
  /** 正在同步好友的账号；同一时间最多一个 */
  val sync: SyncProgress? = null,
  /** 登录 / 验证 / 查看网页的全屏页面；没有时为 null */
  val browser: BrowserState? = null,
  /** 系统 WebView 支持多账号隔离（不支持时最多只能添加一个账号） */
  val multiAccount: Boolean = true,
  /** 系统 WebView 版本，设置页"关于"里显示 */
  val webViewVersion: String? = null,
  /** 应用内更新 */
  val update: UpdateState = UpdateState(),
) {
  val totalEnabled: Int get() = accounts.filter { it.account.enabled }.sumOf { it.friendEnabled }
  val totalSent: Int get() = accounts.filter { it.account.enabled }.sumOf { it.sentToday }
  val totalFailed: Int get() = accounts.filter { it.account.enabled }.sumOf { it.failedToday }
  /** 能参与一键续火花、而且今天还有没发的好友的账号 */
  val runnableAccounts: List<AccountView> get() = accounts.filter { it.account.enabled && it.usable && it.pendingToday > 0 }
  val busy: Boolean get() = run != null || sync != null || browser != null
}

enum class RunPhase {
  /** 排队，准备打开下一个账号 */
  PREPARING,
  /** 打开抖音私信页 */
  OPENING,
  /** 发送前同步好友列表 */
  SYNCING,
  /** 正在给某个好友发 */
  SENDING,
  /** 两个好友之间的随机等待 */
  WAITING,
  /** App 被切到后台，已暂停；回到前台自动继续 */
  PAUSED,
  /** 正在停止（用户点了停止，等当前这一步结束） */
  STOPPING,
}

@Immutable
data class RunProgress(
  val phase: RunPhase,
  /** 本次一共要处理的账号数，和当前是第几个（从 1 开始） */
  val accountIndex: Int,
  val accountCount: Int,
  val accountId: Long,
  val accountName: String,
  /** 当前账号要发的好友数、已处理数 */
  val total: Int,
  val done: Int,
  /** 本次（所有账号累计）的结果 */
  val ok: Int,
  val fail: Int,
  val uncertain: Int,
  /** 正在发的好友 */
  val friendName: String? = null,
  /** 一句话说明当前在干什么，例如"正在打开抖音私信页" */
  val text: String,
  /** 最近处理完的几条结果，新的在前，最多 5 条 */
  val recent: List<RunItem> = emptyList(),
  /** 网页画面能不能看（会话已打开时为 true） */
  val viewable: Boolean = false,
)

@Immutable
data class SyncProgress(val accountId: Long, val accountName: String, val found: Int, val text: String)

enum class BrowserPurpose {
  /** 新账号登录 / 登录失效后重新登录 */
  LOGIN,
  /** 抖音要求安全验证，用户手动完成 */
  VERIFY,
  /** 用户主动打开网页看看（比如确认消息有没有发出去） */
  VIEW,
}

enum class BrowserPhase {
  /** 正在加载页面 */
  LOADING,
  /** 等用户在网页里登录 */
  NEED_LOGIN,
  /** 等用户完成验证 */
  NEED_VERIFY,
  /** 登录成功，正在同步好友（完成后自动关闭） */
  SYNCING,
  /** 已登录，页面可以正常使用 */
  READY,
  /** 页面打不开（断网等），text 里是原因 */
  ERROR,
}

@Immutable
data class BrowserState(
  val accountId: Long,
  val accountName: String,
  val purpose: BrowserPurpose,
  val phase: BrowserPhase,
  /** 顶部提示条的文字 */
  val text: String,
  /** 页面加载进度 0..100，100 时不显示进度条 */
  val progress: Int,
  /** 用户可以在网页上打字（会弹软键盘）；只看的时候为 false */
  val interactive: Boolean = true,
  /** 不为 null 时显示 App 自己的手机号登录界面（背后操作网页里的登录表单）；为 null 时显示网页 */
  val nativeLogin: NativeLogin? = null,
  /** 网页还没排成手机样式：先用占位盖住，不让电脑版页面闪一下 */
  val veiled: Boolean = false,
)

enum class LoginStep { PHONE, CODE }

data class NativeLogin(
  val step: LoginStep = LoginStep.PHONE,
  /** 已经提交给网页的手机号 */
  val phone: String = "",
  /** 正在获取验证码 / 正在登录 */
  val busy: Boolean = false,
  val error: String? = null,
  /** 多少秒后可以重新获取验证码 */
  val resendIn: Int = 0,
)

enum class UpdatePhase {
  /** 还没查过 */
  IDLE,
  CHECKING,
  /** 已经是最新版 */
  LATEST,
  /** 有新版本，还没下载 */
  AVAILABLE,
  DOWNLOADING,
  /** 下载并校验好了，等用户在系统安装器里确认 */
  READY,
  /** 查询、下载或校验失败，原因在 error 里 */
  FAILED,
}

@Immutable
data class UpdateState(
  val phase: UpdatePhase = UpdatePhase.IDLE,
  /** 新版本号，例如 1.1.0 */
  val version: String? = null,
  /** 更新说明（纯文本） */
  val notes: String = "",
  /** 安装包大小，字节；未知为 0 */
  val size: Long = 0,
  /** 下载进度 0..1；不知道总大小时为 null */
  val progress: Float? = 0f,
  val error: String? = null,
  /** 更新弹层是否打开 */
  val sheet: Boolean = false,
  /** 要先去系统设置里允许"安装未知应用" */
  val needPermission: Boolean = false,
)

/** 一次性的提示，界面用 Toast 样式显示 */
@Immutable
data class UiEvent(val text: String, val kind: Kind = Kind.INFO) {
  enum class Kind { INFO, SUCCESS, ERROR }
}

interface AppModel {
  val state: StateFlow<AppState>
  val events: Flow<UiEvent>

  /** 读某个账号的好友列表（会随同步、发送自动更新） */
  fun friends(accountId: Long): Flow<List<Friend>>

  /** 读某次发送的明细 */
  suspend fun runItems(runId: Long): List<RunItem>

  // ── 一键续火花 ──
  /** 给所有能发的账号依次发；传 accountIds 只发这些账号 */
  fun startRun(accountIds: List<Long>? = null)
  /** 只给这几个好友发（今天已经发过的也再发一次） */
  fun sendToFriends(accountId: Long, friendIds: List<Long>)
  fun stopRun()

  // ── 账号 ──
  /** 新建账号并直接打开登录页面 */
  fun addAccount(name: String)
  fun renameAccount(accountId: Long, name: String)
  fun setAccountEnabled(accountId: Long, enabled: Boolean)
  /** 删除账号和它在手机上的登录数据 */
  fun deleteAccount(accountId: Long)
  fun syncFriends(accountId: Long)

  // ── 网页（登录 / 验证 / 查看） ──
  fun openBrowser(accountId: Long, purpose: BrowserPurpose)
  fun closeBrowser()
  fun reloadBrowser()
  /** 网页缩放到正好和屏幕等宽 */
  fun fitBrowser()

  /** App 登录界面：让抖音给这个手机号发验证码 */
  fun loginSendCode(phone: String) {}

  /** App 登录界面：用验证码登录 */
  fun loginSubmit(code: String) {}

  /** 改用网页登录 */
  fun loginUseWeb() {}

  // ── 好友 ──
  fun setFriendsEnabled(friendIds: List<Long>, enabled: Boolean)
  /** null 或空串表示改回用文案库 */
  fun setFriendMessage(friendId: Long, text: String?)
  fun deleteFriend(friendId: Long)

  // ── 文案 ──
  fun addMessage(text: String)
  fun updateMessage(id: Long, text: String? = null, enabled: Boolean? = null)
  fun deleteMessage(id: Long)
  /** 撤销刚删除的文案 */
  fun restoreMessage(message: MessageTemplate)

  // ── 设置 ──
  fun updateSettings(settings: Settings)

  // ── 应用内更新（默认空实现，预览和界面测试不用管） ──
  /** 查新版本。[manual] 为 true 时（设置里点的）结果都会提示；自动检查只在有新版本时弹出 */
  fun checkUpdate(manual: Boolean = true) {}
  /** 下载新版本，下载校验完自动打开系统安装器 */
  fun downloadUpdate() {}
  /** 再次打开系统安装器（用户在安装器里点了取消、或刚开完"安装未知应用"权限） */
  fun installUpdate() {}
  fun cancelUpdate() {}
  /** App 回到前台时调用：刚在系统设置里允许了安装，就接着装 */
  fun onUpdateResume() {}
  /** 打开更新弹层（已知有新版本时） */
  fun showUpdate() {}
  fun hideUpdate() {}
  /** 用浏览器打开 GitHub 发布页 */
  fun openReleasePage() {}
}

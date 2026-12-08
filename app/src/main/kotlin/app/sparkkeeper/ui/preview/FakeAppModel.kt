package app.sparkkeeper.ui.preview

import app.sparkkeeper.data.Account
import app.sparkkeeper.data.AccountStatus
import app.sparkkeeper.data.Friend
import app.sparkkeeper.data.ItemStatus
import app.sparkkeeper.data.MessageTemplate
import app.sparkkeeper.data.RunItem
import app.sparkkeeper.data.RunRecord
import app.sparkkeeper.data.RunStatus
import app.sparkkeeper.data.Settings
import app.sparkkeeper.ui.AppModel
import app.sparkkeeper.ui.AppState
import app.sparkkeeper.ui.BrowserPhase
import app.sparkkeeper.ui.BrowserPurpose
import app.sparkkeeper.ui.BrowserState
import app.sparkkeeper.ui.RunPhase
import app.sparkkeeper.ui.RunProgress
import app.sparkkeeper.ui.SyncProgress
import app.sparkkeeper.ui.UiEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 内存里的假实现：预览和界面测试用。方法调用会真的改状态（勾选好友、增删文案、改设置……）。
 * 传入 [scope] 时，一键续火花和同步好友会按 [stepMs] 的节奏模拟进度；不传时只切换到对应状态。
 * [calls] 记下每次方法调用，方便测试断言。
 */
class FakeAppModel(
  initial: AppState = Samples.normal,
  friends: Map<Long, List<Friend>> = Samples.friends,
  private val items: Map<Long, List<RunItem>> = Samples.runItems,
  private val scope: CoroutineScope? = null,
  private val stepMs: Long = 600,
  /** runItems 的模拟延迟，用来看加载骨架 */
  private val itemsDelayMs: Long = 0,
) : AppModel {
  private val _state = MutableStateFlow(initial)
  override val state: StateFlow<AppState> = _state.asStateFlow()

  private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 16)
  override val events: Flow<UiEvent> = _events

  private val friendFlows = mutableMapOf<Long, MutableStateFlow<List<Friend>>>()
  private var nextId = 10_000L
  private var runJob: Job? = null
  val calls = mutableListOf<String>()

  init {
    friends.forEach { (id, list) -> friendFlows[id] = MutableStateFlow(list) }
  }

  private fun flowOf(accountId: Long) = friendFlows.getOrPut(accountId) { MutableStateFlow(emptyList()) }

  private fun emit(text: String, kind: UiEvent.Kind = UiEvent.Kind.INFO) {
    _events.tryEmit(UiEvent(text, kind))
  }

  /** 好友变了以后重新算首页的今日统计 */
  private fun recount() {
    _state.update { s -> s.copy(accounts = s.accounts.map { Samples.view(it.account, flowOf(it.account.id).value) }) }
  }

  private fun editFriends(ids: Collection<Long>, f: (Friend) -> Friend) {
    friendFlows.values.forEach { flow -> flow.update { list -> list.map { if (it.id in ids) f(it) else it } } }
    recount()
  }

  private fun editAccount(id: Long, f: (Account) -> Account) {
    _state.update { s -> s.copy(accounts = s.accounts.map { if (it.account.id == id) it.copy(account = f(it.account)) else it }) }
  }

  override fun friends(accountId: Long): StateFlow<List<Friend>> = flowOf(accountId).asStateFlow()

  override suspend fun runItems(runId: Long): List<RunItem> {
    if (itemsDelayMs > 0) delay(itemsDelayMs)
    return items[runId].orEmpty()
  }

  // ── 一键续火花 ──

  override fun startRun(accountIds: List<Long>?) {
    calls += "startRun($accountIds)"
    val s = _state.value
    val targets = s.runnableAccounts.filter { accountIds == null || it.account.id in accountIds }
    if (targets.isEmpty() || s.run != null) return
    val plan = targets.map { a -> a.account to flowOf(a.account.id).value.filter { it.enabled && it.lastSentDay != s.day && !it.duplicateName } }
    simulate(plan)
  }

  override fun sendToFriends(accountId: Long, friendIds: List<Long>) {
    calls += "sendToFriends($accountId, $friendIds)"
    val acc = _state.value.accounts.find { it.account.id == accountId }?.account ?: return
    if (_state.value.run != null) return
    simulate(listOf(acc to flowOf(accountId).value.filter { it.id in friendIds }))
  }

  private fun simulate(plan: List<Pair<Account, List<Friend>>>) {
    val first = plan.first()
    _state.update {
      it.copy(run = RunProgress(RunPhase.PREPARING, 1, plan.size, first.first.id, first.first.name, first.second.size, 0, 0, 0, 0, text = "准备中"))
    }
    val sc = scope ?: return
    runJob =
      sc.launch {
        var ok = 0
        var fail = 0
        val recent = ArrayDeque<RunItem>()
        plan.forEachIndexed { i, (acc, list) ->
          val runId = nextId++
          val base = RunProgress(RunPhase.OPENING, i + 1, plan.size, acc.id, acc.name, list.size, 0, ok, fail, 0, text = "正在打开抖音私信页", recent = recent.toList())
          _state.update { it.copy(run = base) }
          delay(stepMs)
          list.forEachIndexed { j, f ->
            if (_state.value.run?.phase == RunPhase.STOPPING) return@forEachIndexed
            _state.update { it.copy(run = it.run?.copy(phase = RunPhase.SENDING, done = j, friendName = f.name, text = "正在输入文案并发送", viewable = true)) }
            delay(stepMs)
            val good = f.name.length < 15
            if (good) ok++ else fail++
            recent.addFirst(RunItem(nextId++, runId, f.id, f.name, "续火花🔥", if (good) ItemStatus.SENT else ItemStatus.FAILED, if (good) null else "没找到输入框", System.currentTimeMillis()))
            while (recent.size > 5) recent.removeLast()
            editFriends(listOf(f.id)) {
              if (good) it.copy(lastSentDay = _state.value.day, lastStatus = ItemStatus.SENT, lastAttemptDay = _state.value.day, lastError = null)
              else it.copy(lastStatus = ItemStatus.FAILED, lastAttemptDay = _state.value.day, lastError = "没找到输入框")
            }
            _state.update { it.copy(run = it.run?.copy(phase = RunPhase.WAITING, done = j + 1, ok = ok, fail = fail, recent = recent.toList(), text = "随机等待几秒再发下一个")) }
            delay(stepMs)
          }
          _state.update { s ->
            s.copy(runs = listOf(RunRecord(runId, acc.id, acc.name, s.day, if (fail > 0) RunStatus.PARTIAL else RunStatus.SUCCESS, System.currentTimeMillis(), System.currentTimeMillis(), list.size, ok, fail, 0, null)) + s.runs)
          }
        }
        _state.update { it.copy(run = null) }
        emit("发送完成：成功 $ok，失败 $fail", if (fail > 0) UiEvent.Kind.ERROR else UiEvent.Kind.SUCCESS)
      }
  }

  override fun stopRun() {
    calls += "stopRun"
    val run = _state.value.run ?: return
    _state.update { it.copy(run = run.copy(phase = RunPhase.STOPPING, text = "等这一条发完就停")) }
    if (scope == null) return
    scope.launch {
      delay(stepMs)
      runJob?.cancel()
      _state.update { it.copy(run = null) }
      emit("已停止")
    }
  }

  // ── 账号 ──

  override fun addAccount(name: String) {
    calls += "addAccount($name)"
    val id = nextId++
    val acc = Account(id, name, null, AccountStatus.NEW, true, null, null, System.currentTimeMillis())
    flowOf(id)
    _state.update { it.copy(accounts = it.accounts + Samples.view(acc, emptyList())) }
    openBrowser(id, BrowserPurpose.LOGIN)
  }

  override fun renameAccount(accountId: Long, name: String) {
    calls += "renameAccount($accountId, $name)"
    editAccount(accountId) { it.copy(name = name) }
  }

  override fun setAccountEnabled(accountId: Long, enabled: Boolean) {
    calls += "setAccountEnabled($accountId, $enabled)"
    editAccount(accountId) { it.copy(enabled = enabled) }
  }

  override fun deleteAccount(accountId: Long) {
    calls += "deleteAccount($accountId)"
    friendFlows.remove(accountId)
    _state.update { s -> s.copy(accounts = s.accounts.filter { it.account.id != accountId }) }
    emit("已删除账号", UiEvent.Kind.SUCCESS)
  }

  override fun syncFriends(accountId: Long) {
    calls += "syncFriends($accountId)"
    val acc = _state.value.accounts.find { it.account.id == accountId }?.account ?: return
    if (_state.value.sync != null) return
    _state.update { it.copy(sync = SyncProgress(accountId, acc.name, 0, "正在打开会话列表")) }
    val sc = scope ?: return
    sc.launch {
      val total = flowOf(accountId).value.size.coerceAtLeast(6)
      for (n in 0..total step 3) {
        _state.update { it.copy(sync = it.sync?.copy(found = n, text = "正在滚动会话列表")) }
        delay(stepMs / 2)
      }
      _state.update { it.copy(sync = null) }
      emit("同步完成，共 $total 个会话", UiEvent.Kind.SUCCESS)
    }
  }

  // ── 网页 ──

  override fun openBrowser(accountId: Long, purpose: BrowserPurpose) {
    calls += "openBrowser($accountId, $purpose)"
    val acc = _state.value.accounts.find { it.account.id == accountId }?.account ?: return
    _state.update { it.copy(browser = BrowserState(accountId, acc.name, purpose, BrowserPhase.LOADING, "正在打开抖音网页版", 30, interactive = purpose != BrowserPurpose.VIEW)) }
    val sc = scope ?: return
    sc.launch {
      delay(stepMs)
      val phase =
        when (purpose) {
          BrowserPurpose.LOGIN -> BrowserPhase.NEED_LOGIN
          BrowserPurpose.VERIFY -> BrowserPhase.NEED_VERIFY
          BrowserPurpose.VIEW -> BrowserPhase.READY
        }
      val text =
        when (phase) {
          BrowserPhase.NEED_LOGIN -> "请在下方网页里登录抖音"
          BrowserPhase.NEED_VERIFY -> "抖音要求安全验证，请在下方完成"
          else -> "已登录，可以在网页里查看私信"
        }
      _state.update { s -> s.copy(browser = s.browser?.copy(phase = phase, text = text, progress = 100)) }
    }
  }

  override fun closeBrowser() {
    calls += "closeBrowser"
    _state.update { it.copy(browser = null) }
  }

  override fun reloadBrowser() {
    calls += "reloadBrowser"
    _state.update { s -> s.copy(browser = s.browser?.copy(phase = BrowserPhase.LOADING, text = "正在重新加载", progress = 10)) }
  }

  override fun fitBrowser() {
    calls += "fitBrowser"
  }

  // ── 好友 ──

  override fun setFriendsEnabled(friendIds: List<Long>, enabled: Boolean) {
    calls += "setFriendsEnabled(${friendIds.size}, $enabled)"
    editFriends(friendIds.toSet()) { it.copy(enabled = enabled) }
  }

  override fun setFriendMessage(friendId: Long, text: String?) {
    calls += "setFriendMessage($friendId)"
    editFriends(setOf(friendId)) { it.copy(customMessage = text?.takeIf { t -> t.isNotBlank() }) }
  }

  override fun deleteFriend(friendId: Long) {
    calls += "deleteFriend($friendId)"
    friendFlows.values.forEach { flow -> flow.update { list -> list.filter { it.id != friendId } } }
    recount()
  }

  // ── 文案 ──

  override fun addMessage(text: String) {
    calls += "addMessage"
    _state.update { it.copy(messages = it.messages + MessageTemplate(nextId++, text, true)) }
  }

  override fun updateMessage(id: Long, text: String?, enabled: Boolean?) {
    calls += "updateMessage($id)"
    _state.update { s -> s.copy(messages = s.messages.map { if (it.id == id) it.copy(text = text ?: it.text, enabled = enabled ?: it.enabled) else it }) }
  }

  override fun deleteMessage(id: Long) {
    calls += "deleteMessage($id)"
    _state.update { s -> s.copy(messages = s.messages.filter { it.id != id }) }
  }

  override fun restoreMessage(message: MessageTemplate) {
    calls += "restoreMessage(${message.id})"
    _state.update { s -> s.copy(messages = (s.messages + message).sortedBy { it.id }) }
  }

  // ── 设置 ──

  override fun updateSettings(settings: Settings) {
    calls += "updateSettings"
    _state.update { it.copy(settings = settings) }
  }
}

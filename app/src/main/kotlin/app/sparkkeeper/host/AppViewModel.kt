package app.sparkkeeper.host

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.webkit.WebViewCompat
import app.sparkkeeper.core.Days
import app.sparkkeeper.data.Friend
import app.sparkkeeper.data.MessageTemplate
import app.sparkkeeper.data.Repo
import app.sparkkeeper.data.RunItem
import app.sparkkeeper.data.Settings
import app.sparkkeeper.engine.Engine
import app.sparkkeeper.engine.Reminder
import app.sparkkeeper.engine.Updater
import app.sparkkeeper.ui.UpdatePhase
import app.sparkkeeper.ui.UpdateState
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import app.sparkkeeper.ui.AppModel
import app.sparkkeeper.ui.AppState
import app.sparkkeeper.ui.BrowserPurpose
import app.sparkkeeper.ui.UiEvent
import app.sparkkeeper.web.WebProfiles
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch

/** [AppModel] 的实现：把数据库、设置和 [Engine] 的状态合成一个 [AppState]。 */
class AppViewModel(app: Application) : AndroidViewModel(app), AppModel {
  val repo = Repo(app)
  val engine = Engine(repo, viewModelScope)

  private val _state = MutableStateFlow(AppState())
  override val state: StateFlow<AppState> = _state.asStateFlow()

  private val localEvents = MutableSharedFlow<UiEvent>(extraBufferCapacity = 16)
  override val events: Flow<UiEvent> = merge(localEvents, engine.events)

  private val multiAccount: Boolean = runCatching { WebProfiles.multiProfileSupported() }.getOrDefault(false)
  private val webViewVersion: String? = runCatching { WebViewCompat.getCurrentWebViewPackage(app)?.versionName }.getOrNull()

  /** 北京时间的日期，跨过零点时变化，触发"今天"相关的数字重新计算 */
  private val today: Flow<String> =
    flow {
        while (true) {
          emit(Days.dayOf())
          delay(30_000)
        }
      }
      .distinctUntilChanged()

  private var autoRunRequested = false

  init {
    viewModelScope.launch {
      repo.write { it.housekeeping() }
      Reminder.schedule(app, repo.settings.value)
    }
    viewModelScope.launch {
      combine(repo.version, repo.settings, today) { _, settings, day -> settings to day }
        .mapLatest { (settings, day) ->
          repo.read { db -> Snapshot(day, db.accountViews(day), db.messages(), db.runs(), settings) }
        }
        .collect { snap ->
          _state.value =
            _state.value.copy(
              loading = false,
              day = snap.day,
              accounts = snap.accounts,
              messages = snap.messages,
              runs = snap.runs,
              settings = snap.settings,
              multiAccount = multiAccount,
              webViewVersion = webViewVersion,
            )
          maybeAutoRun()
        }
    }
    viewModelScope.launch { engine.run.collect { run -> _state.value = _state.value.copy(run = run) } }
    viewModelScope.launch { engine.sync.collect { sync -> _state.value = _state.value.copy(sync = sync) } }
    viewModelScope.launch { engine.browser.collect { browser -> _state.value = _state.value.copy(browser = browser) } }
    // 启动后过几秒在后台查一次更新（6 小时内查过就跳过），有新版本才弹出
    viewModelScope.launch {
      // 上次下载的安装包装完后就没用了
      kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { File(app.cacheDir, "updates").deleteRecursively() }
      delay(3_000)
      val last = updatePrefs.getLong("last_check", 0)
      if (System.currentTimeMillis() - last > 6 * 3600_000L) checkUpdate(manual = false)
    }
  }

  private data class Snapshot(
    val day: String,
    val accounts: List<app.sparkkeeper.data.AccountView>,
    val messages: List<MessageTemplate>,
    val runs: List<app.sparkkeeper.data.RunRecord>,
    val settings: Settings,
  )

  private fun say(text: String, kind: UiEvent.Kind = UiEvent.Kind.INFO) {
    localEvents.tryEmit(UiEvent(text, kind))
  }

  /** 从提醒通知点进来：数据读完、看过使用说明后自动开始一键续火花 */
  fun requestAutoRun() {
    autoRunRequested = true
    Reminder.cancelShown(getApplication())
    maybeAutoRun()
  }

  private fun maybeAutoRun() {
    val s = _state.value
    if (!autoRunRequested || s.loading || !s.settings.introSeen) return
    autoRunRequested = false
    if (s.busy) return
    if (s.runnableAccounts.isEmpty()) {
      say(if (s.totalEnabled > 0 && s.totalSent >= s.totalEnabled) "今天的火花都续上了" else "现在没有可以续的火花")
      return
    }
    engine.startRun()
  }

  override fun friends(accountId: Long): Flow<List<Friend>> =
    combine(repo.version, repo.settings) { v, _ -> v }.mapLatest { repo.read { it.friends(accountId) } }

  override suspend fun runItems(runId: Long): List<RunItem> = repo.read { it.runItems(runId) }

  // ── 一键续火花 ──

  override fun startRun(accountIds: List<Long>?) = engine.startRun(accountIds)

  override fun sendToFriends(accountId: Long, friendIds: List<Long>) = engine.sendToFriends(accountId, friendIds)

  override fun stopRun() = engine.stopRun()

  // ── 账号 ──

  override fun addAccount(name: String) {
    val clean = name.trim().take(20)
    if (clean.isEmpty()) {
      say("请填写账号备注", UiEvent.Kind.ERROR)
      return
    }
    if (!multiAccount && _state.value.accounts.isNotEmpty()) {
      say("当前系统 WebView 不支持多账号隔离，只能添加一个账号", UiEvent.Kind.ERROR)
      return
    }
    if (engine.busy) {
      say("先等当前的操作结束", UiEvent.Kind.ERROR)
      return
    }
    viewModelScope.launch {
      val id = repo.write { it.createAccount(clean) }
      engine.openBrowser(id, BrowserPurpose.LOGIN)
    }
  }

  override fun renameAccount(accountId: Long, name: String) {
    val clean = name.trim().take(20)
    if (clean.isEmpty()) return
    viewModelScope.launch { repo.write { it.updateAccount(accountId, name = clean) } }
  }

  override fun setAccountEnabled(accountId: Long, enabled: Boolean) {
    viewModelScope.launch { repo.write { it.updateAccount(accountId, enabled = enabled) } }
  }

  override fun deleteAccount(accountId: Long) {
    if (engine.usingAccount(accountId)) {
      say("这个账号正在使用中，先停止或关闭网页", UiEvent.Kind.ERROR)
      return
    }
    viewModelScope.launch {
      val demo = repo.settings.value.demoMode
      runCatching { WebProfiles.delete(accountId, demoOrigin = if (demo) app.sparkkeeper.web.ChatConfig.demo().origin else null) }
      repo.write { it.deleteAccount(accountId) }
      say("账号已删除")
    }
  }

  override fun syncFriends(accountId: Long) = engine.syncFriends(accountId)

  // ── 网页 ──

  override fun openBrowser(accountId: Long, purpose: BrowserPurpose) = engine.openBrowser(accountId, purpose)

  override fun closeBrowser() = engine.closeBrowser()

  override fun reloadBrowser() = engine.reloadBrowser()

  override fun fitBrowser() = engine.fitBrowser()

  override fun loginSendCode(phone: String) = engine.loginSendCode(phone)

  override fun loginSubmit(code: String) = engine.loginSubmit(code)

  override fun loginUseWeb() = engine.loginUseWeb()

  // ── 好友 ──

  override fun setFriendsEnabled(friendIds: List<Long>, enabled: Boolean) {
    viewModelScope.launch { repo.write { it.setFriendEnabled(friendIds, enabled) } }
  }

  override fun setFriendMessage(friendId: Long, text: String?) {
    viewModelScope.launch { repo.write { it.setFriendMessage(friendId, text?.take(200)) } }
  }

  override fun deleteFriend(friendId: Long) {
    viewModelScope.launch { repo.write { it.deleteFriend(friendId) } }
  }

  // ── 文案 ──

  override fun addMessage(text: String) {
    val clean = text.trim().take(200)
    if (clean.isEmpty()) return
    viewModelScope.launch { repo.write { it.createMessage(clean) } }
  }

  override fun updateMessage(id: Long, text: String?, enabled: Boolean?) {
    val clean = text?.trim()?.take(200)
    if (clean != null && clean.isEmpty()) return
    viewModelScope.launch { repo.write { it.updateMessage(id, clean, enabled) } }
  }

  override fun deleteMessage(id: Long) {
    viewModelScope.launch { repo.write { it.deleteMessage(id) } }
  }

  override fun restoreMessage(message: MessageTemplate) {
    viewModelScope.launch {
      repo.write { db ->
        runCatching { db.createMessage(message.text, message.enabled, id = message.id) }.getOrElse { db.createMessage(message.text, message.enabled) }
      }
    }
  }

  // ── 设置 ──

  override fun updateSettings(settings: Settings) {
    val current = repo.settings.value
    if (settings.demoMode != current.demoMode && engine.busy) {
      say("先等当前的操作结束再切换演示模式", UiEvent.Kind.ERROR)
      return
    }
    repo.updateSettings(settings)
    if (settings.reminderEnabled != current.reminderEnabled || settings.reminderMinute != current.reminderMinute) {
      Reminder.schedule(getApplication(), repo.settings.value)
    }
    if (settings.demoMode != current.demoMode) say(if (settings.demoMode) "已进入演示模式：使用模拟页面，不会访问抖音" else "已退出演示模式")
  }

  // ── 应用内更新 ──

  private val updatePrefs = app.getSharedPreferences("update", android.content.Context.MODE_PRIVATE)
  private var release: Updater.Release? = null
  private var apk: File? = null
  private var updateJob: Job? = null

  private fun setUpdate(f: UpdateState.() -> UpdateState) {
    _state.value = _state.value.copy(update = _state.value.update.f())
  }

  override fun checkUpdate(manual: Boolean) {
    val phase = _state.value.update.phase
    if (phase == UpdatePhase.CHECKING || phase == UpdatePhase.DOWNLOADING) {
      if (manual) setUpdate { copy(sheet = true) }
      return
    }
    if (manual && (phase == UpdatePhase.AVAILABLE || phase == UpdatePhase.READY)) {
      setUpdate { copy(sheet = true) }
      return
    }
    setUpdate { copy(phase = UpdatePhase.CHECKING, error = null) }
    updateJob =
      viewModelScope.launch {
        val r = runCatching { Updater.fetchLatest(getApplication()) }
        val ctx = getApplication<Application>()
        updatePrefs.edit().putLong("last_check", System.currentTimeMillis()).apply()
        r.onFailure { e ->
          if (e is CancellationException) throw e
          setUpdate { copy(phase = UpdatePhase.FAILED, error = "检查更新失败：${e.message}") }
          if (manual) say("检查更新失败：${e.message}", UiEvent.Kind.ERROR)
        }
        r.onSuccess { latest ->
          val current = app.sparkkeeper.BuildConfig.VERSION_NAME
          if (latest == null || !Updater.isNewer(latest.version, current)) {
            release = null
            setUpdate { UpdateState(phase = UpdatePhase.LATEST) }
            if (manual) say("已经是最新版本 $current", UiEvent.Kind.SUCCESS)
            return@onSuccess
          }
          release = latest
          // 自动检查时，同一个版本用户关过一次弹层就不再主动弹，设置里仍然能看到
          val dismissed = updatePrefs.getString("dismissed", null) == latest.version
          setUpdate {
            UpdateState(
              phase = UpdatePhase.AVAILABLE,
              version = latest.version,
              notes = Updater.plainNotes(latest.notes),
              size = latest.size,
              sheet = manual || !dismissed,
              needPermission = !Updater.canInstall(ctx),
            )
          }
        }
      }
  }

  override fun downloadUpdate() {
    val r = release ?: return checkUpdate(manual = true)
    if (_state.value.update.phase == UpdatePhase.DOWNLOADING) return
    setUpdate { copy(phase = UpdatePhase.DOWNLOADING, progress = 0f, error = null) }
    updateJob =
      viewModelScope.launch {
        val ctx = getApplication<Application>()
        try {
          val file = Updater.download(ctx, r) { p -> viewModelScope.launch { if (_state.value.update.phase == UpdatePhase.DOWNLOADING) setUpdate { copy(progress = p) } } }
          val bad = Updater.verify(ctx, file)
          if (bad != null) {
            file.delete()
            setUpdate { copy(phase = UpdatePhase.FAILED, error = bad) }
            return@launch
          }
          apk = file
          setUpdate { copy(phase = UpdatePhase.READY, progress = 1f) }
          installUpdate()
        } catch (e: CancellationException) {
          setUpdate { copy(phase = UpdatePhase.AVAILABLE, progress = 0f) }
          throw e
        } catch (e: Exception) {
          setUpdate { copy(phase = UpdatePhase.FAILED, error = e.message ?: "下载失败") }
        }
      }
  }

  override fun installUpdate() {
    val ctx = getApplication<Application>()
    val file = apk?.takeIf { it.exists() } ?: return downloadUpdate()
    if (!Updater.canInstall(ctx)) {
      setUpdate { copy(needPermission = true, sheet = true) }
      Updater.openInstallPermission(ctx)
      return
    }
    setUpdate { copy(needPermission = false) }
    runCatching { Updater.install(ctx, file) }.onFailure { setUpdate { copy(phase = UpdatePhase.FAILED, error = "打不开系统安装器：${it.message}") } }
  }

  override fun onUpdateResume() {
    val u = _state.value.update
    if (!u.needPermission || !Updater.canInstall(getApplication())) return
    setUpdate { copy(needPermission = false) }
    if (u.phase == UpdatePhase.READY) installUpdate()
  }

  override fun cancelUpdate() {
    updateJob?.cancel()
  }

  override fun showUpdate() {
    val u = _state.value.update
    if (u.phase == UpdatePhase.IDLE || u.phase == UpdatePhase.LATEST || (u.phase == UpdatePhase.FAILED && release == null)) checkUpdate(manual = true)
    else setUpdate { copy(sheet = true, needPermission = needPermission && !Updater.canInstall(getApplication())) }
  }

  override fun hideUpdate() {
    _state.value.update.version?.let { updatePrefs.edit().putString("dismissed", it).apply() }
    setUpdate { copy(sheet = false) }
  }

  override fun openReleasePage() {
    Updater.openPage(getApplication(), release?.pageUrl ?: Updater.RELEASES_PAGE)
  }

  override fun onCleared() {
    engine.setHost(null)
    repo.close()
  }
}

package app.sparkkeeper

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.sparkkeeper.engine.Engine
import app.sparkkeeper.engine.Reminder
import app.sparkkeeper.host.AppViewModel
import app.sparkkeeper.host.StageController
import app.sparkkeeper.ui.LocalStageSlot
import app.sparkkeeper.ui.SparkApp
import app.sparkkeeper.web.StageHost
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * 唯一的 Activity。界面（Compose）铺满屏幕，网页画面（[StageHost]）作为兄弟视图叠在上面，
 * 由 [StageController] 摆到界面里 StageSlot 的位置；不需要显示时退到界面后面继续工作。
 */
class MainActivity : ComponentActivity() {
  private companion object {
    @Volatile var purged = false
  }

  /**
   * 已删除账号留下的空 Profile 只能在本进程还没加载它之前删掉，所以每个进程第一次进来、
   * 还没建任何 WebView 时做一次。账号 ID 取真实库和演示库的并集；读库出错就跳过，绝不误删。
   */
  private fun purgeOrphanProfilesOnce() {
    if (purged) return
    purged = true
    if (!app.sparkkeeper.web.WebProfiles.multiProfileSupported()) return
    try {
      val keep = mutableSetOf<Long>()
      for (name in listOf("spark.db", "spark-demo.db")) {
        val file = getDatabasePath(name)
        if (!file.exists()) continue
        android.database.sqlite.SQLiteDatabase.openDatabase(file.path, null, android.database.sqlite.SQLiteDatabase.OPEN_READONLY).use { db ->
          db.rawQuery("SELECT id FROM accounts", null).use { c -> while (c.moveToNext()) keep += c.getLong(0) }
        }
      }
      app.sparkkeeper.web.WebProfiles.purgeOrphans(keep)
    } catch (e: Exception) {
      android.util.Log.w("SparkKeeper", "purge profiles skipped", e)
    }
  }

  private val model: AppViewModel by viewModels()
  private lateinit var stage: StageController

  override fun onCreate(savedInstanceState: Bundle?) {
    enableEdgeToEdge(
      statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
      navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
    )
    super.onCreate(savedInstanceState)
    purgeOrphanProfilesOnce()

    val root = FrameLayout(this)
    stage = StageController(StageHost(this))
    val compose =
      ComposeView(this).apply {
        setContent { CompositionLocalProvider(LocalStageSlot provides stage.slotImpl) { SparkApp(model) } }
      }
    root.addView(compose, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    root.addView(stage.host, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    setContentView(root)

    val activity = this
    model.engine.setHost(
      object : Engine.Host {
        override val context = activity
        override val stage = activity.stage
      }
    )

    // 正在续火花时按返回键不退出（退出会中断发送），只退到后台；回来后自动继续
    val keepRunning =
      object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
          moveTaskToBack(true)
        }
      }
    onBackPressedDispatcher.addCallback(this, keepRunning)

    lifecycleScope.launch {
      repeatOnLifecycle(Lifecycle.State.CREATED) {
        model.state.map { it.run != null || it.sync != null || it.browser != null }.distinctUntilChanged().collect { busy ->
          keepRunning.isEnabled = model.state.value.run != null
          // 发送和同步期间保持亮屏：锁屏后网页会被系统限速，发送就停了
          if (busy) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
          else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
      }
    }
    handleIntent(intent)
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    handleIntent(intent)
  }

  private fun handleIntent(intent: Intent?) {
    // 只认通知走的那个不导出的入口；外部应用带同样的 action 启动 MainActivity 不会触发发送
    if (intent?.action == Reminder.ACTION_RUN && intent.component?.className == Reminder.RUN_ALIAS) {
      intent.action = null
      model.requestAutoRun()
    }
  }

  override fun onStart() {
    super.onStart()
    model.engine.foreground.value = true
  }

  override fun onStop() {
    model.engine.foreground.value = false
    super.onStop()
  }

  override fun onDestroy() {
    // 网页是挂在这个 Activity 上的，Activity 没了网页也得关
    model.engine.cancelAll()
    model.engine.setHost(null)
    super.onDestroy()
  }
}

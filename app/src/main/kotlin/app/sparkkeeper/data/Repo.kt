package app.sparkkeeper.data

import android.content.Context
import android.content.SharedPreferences
import app.sparkkeeper.core.Days
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * 数据入口。所有数据库操作都在同一条后台线程上串行执行；每次写入后 [version] 加一，界面据此重新读取。
 * 演示模式用另一个数据库文件，账号编号从 1000001 开始，和真实账号的浏览器数据完全分开。
 */
class Repo(val context: Context) {
  private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "spark-db").apply { isDaemon = true } }
  val io: CoroutineDispatcher = executor.asCoroutineDispatcher()

  private val prefs: SharedPreferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
  private val _settings = MutableStateFlow(readSettings())
  val settings: StateFlow<Settings> = _settings.asStateFlow()

  private val _version = MutableStateFlow(0L)
  /** 数据库内容的版本号，任何写入之后都会变 */
  val version: StateFlow<Long> = _version.asStateFlow()

  private var realDb: Db? = null
  private var demoDb: Db? = null

  /** 当前生效的数据库（只能在 io 线程上用） */
  private fun db(): Db =
    if (_settings.value.demoMode) demoDb ?: DemoDb(context).also { demoDb = it } else realDb ?: Db(context).also { realDb = it }

  /** ViewModel 释放时调用：排在已提交的读写之后关掉数据库，再停掉线程 */
  fun close() {
    runCatching {
      executor.execute {
        realDb?.close()
        demoDb?.close()
        realDb = null
        demoDb = null
      }
    }
    executor.shutdown()
  }

  /** 只读操作 */
  suspend fun <T> read(block: (Db) -> T): T = withContext(io) { block(db()) }

  /** 写操作：执行完通知界面刷新 */
  suspend fun <T> write(block: (Db) -> T): T =
    withContext(io) {
      val result = block(db())
      _version.value++
      result
    }

  fun today(): String = Days.dayOf()

  // ── 设置（存在 SharedPreferences 里，读写都很快，直接在调用线程上做） ──

  fun updateSettings(next: Settings) {
    val clean = sanitize(next)
    val switchedDb = clean.demoMode != _settings.value.demoMode
    prefs
      .edit()
      .putInt("sendDelayMinSec", clean.sendDelayMinSec)
      .putInt("sendDelayMaxSec", clean.sendDelayMaxSec)
      .putBoolean("syncBeforeRun", clean.syncBeforeRun)
      .putBoolean("autoEnableSparkFriends", clean.autoEnableSparkFriends)
      .putBoolean("reminderEnabled", clean.reminderEnabled)
      .putInt("reminderMinute", clean.reminderMinute)
      .putBoolean("introSeen", clean.introSeen)
      .putBoolean("demoMode", clean.demoMode)
      .apply()
    _settings.value = clean
    if (switchedDb) _version.value++
  }

  private fun readSettings(): Settings {
    val d = Settings()
    return sanitize(
      Settings(
        sendDelayMinSec = prefs.getInt("sendDelayMinSec", d.sendDelayMinSec),
        sendDelayMaxSec = prefs.getInt("sendDelayMaxSec", d.sendDelayMaxSec),
        syncBeforeRun = prefs.getBoolean("syncBeforeRun", d.syncBeforeRun),
        autoEnableSparkFriends = prefs.getBoolean("autoEnableSparkFriends", d.autoEnableSparkFriends),
        reminderEnabled = prefs.getBoolean("reminderEnabled", d.reminderEnabled),
        reminderMinute = prefs.getInt("reminderMinute", d.reminderMinute),
        introSeen = prefs.getBoolean("introSeen", d.introSeen),
        demoMode = prefs.getBoolean("demoMode", d.demoMode),
      )
    )
  }

  companion object {
    fun sanitize(s: Settings): Settings {
      val min = s.sendDelayMinSec.coerceIn(1, 120)
      val max = s.sendDelayMaxSec.coerceIn(1, 120).coerceAtLeast(min)
      return s.copy(sendDelayMinSec = min, sendDelayMaxSec = max, reminderMinute = s.reminderMinute.coerceIn(0, 24 * 60 - 1))
    }
  }
}

/** 演示模式的数据库：账号编号从 1000001 开始，这样浏览器数据（按账号编号隔离）不会和真实账号混用 */
private class DemoDb(context: Context) : Db(context, "spark-demo.db") {
  override fun onCreate(db: android.database.sqlite.SQLiteDatabase) {
    super.onCreate(db)
    db.execSQL("INSERT INTO sqlite_sequence (name, seq) VALUES ('accounts', 1000000)")
  }
}

package app.sparkkeeper.engine

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.sparkkeeper.R
import app.sparkkeeper.core.Days
import app.sparkkeeper.data.Db
import app.sparkkeeper.data.Settings
import java.time.Duration
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 每日提醒：到点时如果还有没续的火花，发一条通知，点一下打开 App 并直接开始一键续火花。
 *
 * 为什么不在后台直接发：发消息要靠一个真正显示着的网页，手机锁屏或 App 在后台时系统会限制网页运行，
 * 结果不可靠；所以只提醒，由用户点开后在前台完成。
 */
object Reminder {
  private const val WORK = "daily-reminder"
  private const val CHANNEL = "reminder"
  private const val NOTIFICATION_ID = 1001
  const val ACTION_RUN = "app.sparkkeeper.action.RUN"
  /** AndroidManifest 里不导出的 activity-alias，通知只通过它打开 App */
  const val RUN_ALIAS = "app.sparkkeeper.RunFromReminder"

  /** 按设置安排下一次提醒；关掉时取消。App 启动和改设置时都会调用。 */
  fun schedule(context: Context, settings: Settings, afterFiring: Boolean = false) {
    val wm = WorkManager.getInstance(context)
    if (!settings.reminderEnabled) {
      wm.cancelUniqueWork(WORK)
      return
    }
    val delay = delayUntil(settings.reminderMinute, LocalDateTime.now(ZoneId.systemDefault()), if (afterFiring) 30 else 0)
    val request = OneTimeWorkRequestBuilder<ReminderWorker>().setInitialDelay(delay.toMillis(), TimeUnit.MILLISECONDS).build()
    wm.enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, request)
  }

  /**
   * 距离下一个"每天 minuteOfDay"还有多久（手机本地时间）；正好是现在或已过则排到明天。
   * 提醒刚响完再排时传 [leadSec]=30，免得提早几秒被唤醒又排到今天；App 启动时按真实时间算，不跳过今天的。
   */
  fun delayUntil(minuteOfDay: Int, now: LocalDateTime, leadSec: Long = 0): Duration {
    val time = LocalTime.of(minuteOfDay / 60, minuteOfDay % 60)
    var next = LocalDateTime.of(now.toLocalDate(), time)
    if (!next.isAfter(now.plusSeconds(leadSec))) next = LocalDateTime.of(now.toLocalDate().plusDays(1), time)
    return Duration.between(now, next)
  }

  fun canNotify(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
      ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

  fun ensureChannel(context: Context) {
    val manager = context.getSystemService(NotificationManager::class.java)
    if (manager.getNotificationChannel(CHANNEL) == null) {
      manager.createNotificationChannel(
        NotificationChannel(CHANNEL, "每日提醒", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "到点时提醒还有哪些火花没续" }
      )
    }
  }

  fun show(context: Context, pending: Int, accounts: Int) {
    if (!canNotify(context)) return
    ensureChannel(context)
    val intent =
      Intent().setClassName(context, RUN_ALIAS).apply {
        action = ACTION_RUN
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
      }
    val pi = PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    val text = if (accounts > 1) "$accounts 个账号共 $pending 个好友今天还没续，点一下开始" else "$pending 个好友今天还没续，点一下开始"
    val notification =
      NotificationCompat.Builder(context, CHANNEL)
        .setSmallIcon(R.drawable.ic_stat_flame)
        .setContentTitle("今天的火花还没续")
        .setContentText(text)
        .setContentIntent(pi)
        .setAutoCancel(true)
        .setCategory(NotificationCompat.CATEGORY_REMINDER)
        .build()
    try {
      NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
    } catch (_: SecurityException) {
      // 权限在这期间被收回了
    }
  }

  fun cancelShown(context: Context) {
    NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
  }
}

class ReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
  override suspend fun doWork(): Result {
    val prefs = applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
    val enabled = prefs.getBoolean("reminderEnabled", false)
    val demo = prefs.getBoolean("demoMode", false)
    if (!enabled) return Result.success()
    if (!demo) {
      // 读库偶尔失败也不能断掉之后的提醒：这次没提醒成，照样排明天的
      runCatching {
        val (pending, accounts) =
          withContext(Dispatchers.IO) {
            Db(applicationContext).use { db ->
              val views = db.accountViews(Days.dayOf()).filter { it.account.enabled && it.usable && it.pendingToday > 0 }
              views.sumOf { it.pendingToday } to views.size
            }
          }
        if (pending > 0) Reminder.show(applicationContext, pending, accounts)
      }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it else android.util.Log.w("SkReminder", "提醒没发出：$it") }
    }
    // 安排明天的
    val minute = prefs.getInt("reminderMinute", Settings().reminderMinute)
    Reminder.schedule(applicationContext, Settings(reminderEnabled = true, reminderMinute = minute), afterFiring = true)
    return Result.success()
  }
}

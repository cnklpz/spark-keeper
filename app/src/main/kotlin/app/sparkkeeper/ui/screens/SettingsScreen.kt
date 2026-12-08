package app.sparkkeeper.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import app.sparkkeeper.BuildConfig
import app.sparkkeeper.data.Settings
import app.sparkkeeper.ui.AppModel
import app.sparkkeeper.ui.AppState
import app.sparkkeeper.ui.UpdatePhase
import app.sparkkeeper.ui.kit.Spinner
import androidx.compose.foundation.background
import app.sparkkeeper.ui.kit.ButtonKind
import app.sparkkeeper.ui.kit.ButtonSize
import app.sparkkeeper.ui.kit.Icon
import app.sparkkeeper.ui.kit.Icons
import app.sparkkeeper.ui.kit.ListRow
import app.sparkkeeper.ui.kit.Notice
import app.sparkkeeper.ui.kit.SectionTitle
import app.sparkkeeper.ui.kit.Sheet
import app.sparkkeeper.ui.kit.SkeletonRows
import app.sparkkeeper.ui.kit.SparkButton
import app.sparkkeeper.ui.kit.SparkColors
import app.sparkkeeper.ui.kit.SparkMotion
import app.sparkkeeper.ui.kit.SparkSpace
import app.sparkkeeper.ui.kit.SparkType
import app.sparkkeeper.ui.kit.Stepper
import app.sparkkeeper.ui.kit.Switch
import app.sparkkeeper.ui.kit.TopBar
import app.sparkkeeper.ui.kit.Txt
import app.sparkkeeper.ui.kit.motionTween

private fun hhmm(minute: Int) = "%02d:%02d".format(minute / 60, minute % 60)

@Composable
fun SettingsScreen(state: AppState, model: AppModel, onShowIntro: () -> Unit, modifier: Modifier = Modifier) {
  val s = state.settings
  val scroll = rememberScrollState()
  val context = LocalContext.current
  val inspection = LocalInspectionMode.current
  fun update(next: Settings) = model.updateSettings(next)

  // ── 通知权限（Android 13+）：打开提醒时先申请；被拒绝时开关回弹并说明 ──
  var asking by remember { mutableStateOf(false) }
  var denied by remember { mutableStateOf(false) }
  val canLaunch = !inspection && LocalActivityResultRegistryOwner.current != null
  val launcher =
    if (canLaunch) {
      rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        asking = false
        denied = !granted
        if (granted) update(state.settings.copy(reminderEnabled = true))
      }
    } else null
  fun notificationsGranted(): Boolean =
    Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
  fun setReminder(on: Boolean) {
    if (!on) {
      denied = false
      update(s.copy(reminderEnabled = false))
      return
    }
    if (inspection || notificationsGranted() || launcher == null) {
      denied = false
      update(s.copy(reminderEnabled = true))
    } else {
      asking = true
      launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
  }
  var editTime by remember { mutableStateOf(false) }

  Column(modifier.fillMaxSize()) {
    TopBar("设置", scrolled = scroll.value > 0, large = true)
    if (state.loading) {
      SkeletonRows(6, Modifier.padding(top = SparkSpace.l), avatar = false)
      return@Column
    }
    Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(bottom = SparkSpace.xl)) {
      SectionTitle("发送", Modifier.padding(top = 0.dp))
      Column(Modifier.padding(horizontal = SparkSpace.page)) {
        Txt("发送间隔", style = SparkType.body)
        Txt("两个好友之间随机等待，间隔太短容易被抖音限制", style = SparkType.caption)
        Spacer(Modifier.height(SparkSpace.m))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Stepper(s.sendDelayMinSec, { v -> update(s.copy(sendDelayMinSec = v, sendDelayMaxSec = maxOf(v, s.sendDelayMaxSec))) }, 1..60, suffix = "秒", label = "最短间隔")
          Txt("到", style = SparkType.caption)
          Stepper(s.sendDelayMaxSec, { v -> update(s.copy(sendDelayMaxSec = v, sendDelayMinSec = minOf(v, s.sendDelayMinSec))) }, 1..120, suffix = "秒", label = "最长间隔")
        }
      }
      Spacer(Modifier.height(SparkSpace.s))
      ListRow("自动勾选有火花的新好友", subtitle = "同步到新的、带火花的好友时直接勾选") {
        Switch(s.autoEnableSparkFriends, { update(s.copy(autoEnableSparkFriends = it)) }, contentDescription = "自动勾选有火花的新好友")
      }

      SectionTitle("提醒")
      ListRow("每日提醒", subtitle = if (s.reminderEnabled) "每天 ${hhmm(s.reminderMinute)} 提醒还没续的火花" else "到点提醒你回来续火花") {
        Switch(s.reminderEnabled || asking, { setReminder(it) }, contentDescription = "每日提醒")
      }
      AnimatedVisibility(denied, enter = expandVertically(motionTween(SparkMotion.normal)) + fadeIn(motionTween(SparkMotion.normal)), exit = shrinkVertically(motionTween(SparkMotion.normal)) + fadeOut(motionTween(SparkMotion.fast))) {
        Column(Modifier.padding(horizontal = SparkSpace.page).padding(bottom = SparkSpace.s)) {
          Notice("没有通知权限，提醒发不出来。可以在系统设置里给火花管家打开通知。", icon = Icons.Bell) {
            SparkButton(
              "去设置",
              {
                runCatching {
                  context.startActivity(Intent(AndroidSettings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(AndroidSettings.EXTRA_APP_PACKAGE, context.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
              },
              kind = ButtonKind.Text,
              size = ButtonSize.Small,
            )
          }
        }
      }
      ListRow("提醒时间", subtitle = if (s.reminderEnabled) null else "打开每日提醒后生效", onClick = { editTime = true }, leading = null) {
        Txt(hhmm(s.reminderMinute), style = SparkType.bodyStrong, color = if (s.reminderEnabled) SparkColors.ink else SparkColors.ink3)
        Icon(Icons.ChevronRight, null, tint = SparkColors.ink3, size = 18.dp, modifier = Modifier.padding(start = 4.dp))
      }

      SectionTitle("体验")
      ListRow("演示模式", subtitle = "用内置的模拟页面体验流程，不会访问抖音，也不会真的发消息") {
        Switch(s.demoMode, { update(s.copy(demoMode = it)) }, contentDescription = "演示模式", enabled = state.run == null)
      }
      AnimatedVisibility(s.demoMode, enter = expandVertically(motionTween(SparkMotion.normal)) + fadeIn(motionTween(SparkMotion.normal)), exit = shrinkVertically(motionTween(SparkMotion.normal)) + fadeOut(motionTween(SparkMotion.fast))) {
        Notice("演示模式已打开：发送都在模拟页面里进行", Modifier.padding(horizontal = SparkSpace.page), icon = Icons.Sparkles)
      }

      SectionTitle("关于")
      ListRow("使用说明", onClick = onShowIntro, leading = Icons.Help) {
        Icon(Icons.ChevronRight, null, tint = SparkColors.ink3, size = 18.dp)
      }
      ListRow("版本", leading = Icons.Info) { Txt(BuildConfig.VERSION_NAME, style = SparkType.caption) }
      val u = state.update
      ListRow(
        "检查更新",
        leading = Icons.Refresh,
        subtitle =
          when (u.phase) {
            UpdatePhase.AVAILABLE, UpdatePhase.READY -> "有新版本 ${u.version}，点这里更新"
            UpdatePhase.DOWNLOADING -> "正在下载 ${u.version}"
            UpdatePhase.LATEST -> "已经是最新版本"
            UpdatePhase.FAILED -> u.error
            else -> "从 GitHub 下载新版本，覆盖安装不丢数据"
          },
        onClick = { model.showUpdate() },
      ) {
        when (u.phase) {
          UpdatePhase.CHECKING, UpdatePhase.DOWNLOADING -> Spinner(size = 16.dp)
          UpdatePhase.AVAILABLE, UpdatePhase.READY -> Txt("新", style = SparkType.small, color = SparkColors.white, modifier = Modifier.background(SparkColors.ink, androidx.compose.foundation.shape.CircleShape).padding(horizontal = 8.dp, vertical = 2.dp))
          else -> Icon(Icons.ChevronRight, null, tint = SparkColors.ink3, size = 18.dp)
        }
      }
      ListRow("系统 WebView", leading = Icons.Monitor, subtitle = if (!state.multiAccount) "这个版本不支持多账号隔离" else null) {
        Txt(state.webViewVersion ?: "未知", style = SparkType.caption, maxLines = 1)
      }
    }
  }

  ReminderTimeSheet(editTime, s.reminderMinute, onDismiss = { editTime = false }) {
    update(s.copy(reminderMinute = it))
    editTime = false
  }
}

@Composable
private fun ReminderTimeSheet(visible: Boolean, minute: Int, onDismiss: () -> Unit, onSave: (Int) -> Unit) {
  var h by remember(visible) { mutableStateOf(minute / 60) }
  var m by remember(visible) { mutableStateOf(minute % 60 / 5 * 5) }
  Sheet(visible, onDismiss, title = "提醒时间") {
    Column(Modifier.padding(horizontal = SparkSpace.page)) {
      Txt(hhmm(h * 60 + m), style = SparkType.display, modifier = Modifier.padding(vertical = SparkSpace.s))
      Spacer(Modifier.height(SparkSpace.m))
      Row(verticalAlignment = Alignment.CenterVertically) {
        Txt("时", style = SparkType.body, modifier = Modifier.width(40.dp))
        Stepper(h, { h = it }, 0..23, label = "小时")
      }
      Spacer(Modifier.height(SparkSpace.m))
      Row(verticalAlignment = Alignment.CenterVertically) {
        Txt("分", style = SparkType.body, modifier = Modifier.width(40.dp))
        Stepper(m, { m = it }, 0..55, step = 5, label = "分钟")
      }
      Spacer(Modifier.height(SparkSpace.s))
      Txt("火花按北京时间零点结算，建议留出时间在睡前发完。", style = SparkType.caption)
      Spacer(Modifier.height(SparkSpace.xl))
      SparkButton("保存", { onSave(h * 60 + m) }, fill = true, size = ButtonSize.Large)
    }
  }
}

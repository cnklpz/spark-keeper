package app.sparkkeeper.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.sparkkeeper.BuildConfig
import app.sparkkeeper.ui.AppModel
import app.sparkkeeper.ui.UpdatePhase
import app.sparkkeeper.ui.UpdateState
import app.sparkkeeper.ui.kit.ButtonKind
import app.sparkkeeper.ui.kit.ButtonSize
import app.sparkkeeper.ui.kit.Icons
import app.sparkkeeper.ui.kit.Notice
import app.sparkkeeper.ui.kit.ProgressBar
import app.sparkkeeper.ui.kit.Sheet
import app.sparkkeeper.ui.kit.SparkButton
import app.sparkkeeper.ui.kit.SparkColors
import app.sparkkeeper.ui.kit.SparkMotion
import app.sparkkeeper.ui.kit.SparkSpace
import app.sparkkeeper.ui.kit.SparkType
import app.sparkkeeper.ui.kit.Txt
import app.sparkkeeper.ui.kit.LocalReduceMotion
import app.sparkkeeper.ui.kit.tw

internal fun sizeLabel(bytes: Long): String =
  when {
    bytes <= 0 -> ""
    bytes < 1024 * 1024 -> "${(bytes + 1023) / 1024} KB"
    else -> "%.1f MB".format(bytes / 1024.0 / 1024.0)
  }

/** 更新弹层：版本、更新说明、下载进度、安装。下载中不能下滑关掉，避免误触后以为没在下。 */
@Composable
fun UpdateSheet(u: UpdateState, model: AppModel) {
  val downloading = u.phase == UpdatePhase.DOWNLOADING
  val owner = LocalLifecycleOwner.current
  DisposableEffect(owner) {
    val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) model.onUpdateResume() }
    owner.lifecycle.addObserver(obs)
    onDispose { owner.lifecycle.removeObserver(obs) }
  }
  Sheet(u.sheet, onDismiss = { model.hideUpdate() }, title = if (u.version != null) "新版本 ${u.version}" else "检查更新", dismissible = !downloading) {
    Column(Modifier.padding(horizontal = SparkSpace.page)) {
      val meta = listOfNotNull("当前 ${BuildConfig.VERSION_NAME}", sizeLabel(u.size).ifEmpty { null }).joinToString(" · ")
      Txt(meta, style = SparkType.caption)
      if (u.notes.isNotBlank()) {
        Spacer(Modifier.height(SparkSpace.m))
        Column(Modifier.fillMaxWidth().heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
          Txt(u.notes, style = SparkType.body, color = SparkColors.ink2)
        }
      }
      Spacer(Modifier.height(SparkSpace.l))

      val rm = LocalReduceMotion.current
      AnimatedContent(
        targetState = u.phase,
        transitionSpec = { fadeIn(tw(SparkMotion.normal, rm)).togetherWith(fadeOut(tw(SparkMotion.fast, rm))) },
        label = "updatePhase",
      ) { phase ->
        Column(Modifier.fillMaxWidth()) {
          when (phase) {
            UpdatePhase.IDLE, UpdatePhase.CHECKING -> {
              ProgressBar(null)
              Spacer(Modifier.height(SparkSpace.s))
              Txt("正在查询 GitHub 上的最新版本…", style = SparkType.caption)
            }
            UpdatePhase.LATEST -> {
              Notice("已经是最新版本", icon = Icons.CheckCircle)
              Spacer(Modifier.height(SparkSpace.l))
              SparkButton("好的", { model.hideUpdate() }, fill = true, size = ButtonSize.Large, kind = ButtonKind.Secondary)
            }
            UpdatePhase.AVAILABLE -> {
              if (u.needPermission) {
                Notice("安装前需要允许火花管家「安装未知应用」，点下面的按钮会先打开系统设置。", icon = Icons.Shield)
                Spacer(Modifier.height(SparkSpace.m))
              }
              SparkButton("下载并安装", { model.downloadUpdate() }, fill = true, size = ButtonSize.Large, icon = Icons.Send)
              Spacer(Modifier.height(SparkSpace.s))
              Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                SparkButton("稍后", { model.hideUpdate() }, kind = ButtonKind.Text)
                SparkButton("在 GitHub 查看", { model.openReleasePage() }, kind = ButtonKind.Text)
              }
            }
            UpdatePhase.DOWNLOADING -> {
              ProgressBar(u.progress, height = 6.dp)
              Spacer(Modifier.height(SparkSpace.s))
              Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Txt(u.progress?.let { "正在下载 ${(it * 100).toInt()}%" } ?: "正在下载…", style = SparkType.caption)
                SparkButton("取消", { model.cancelUpdate() }, kind = ButtonKind.Text, size = ButtonSize.Small)
              }
            }
            UpdatePhase.READY -> {
              Txt(
                if (u.needPermission) "安装包已下载并校验。请在刚打开的系统设置里允许「安装未知应用」，返回后会自动继续安装。"
                else "安装包已下载并校验，在系统安装界面点「更新」即可。登录状态和数据都会保留。",
                style = SparkType.caption,
              )
              Spacer(Modifier.height(SparkSpace.m))
              SparkButton("安装", { model.installUpdate() }, fill = true, size = ButtonSize.Large)
            }
            UpdatePhase.FAILED -> {
              Notice(u.error ?: "更新失败", icon = Icons.Warning)
              Spacer(Modifier.height(SparkSpace.l))
              SparkButton(if (u.version != null) "重新下载" else "重新检查", { if (u.version != null) model.downloadUpdate() else model.checkUpdate(true) }, fill = true, size = ButtonSize.Large, icon = Icons.Refresh)
              Spacer(Modifier.height(SparkSpace.s))
              Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                SparkButton("关闭", { model.hideUpdate() }, kind = ButtonKind.Text)
                SparkButton("在 GitHub 查看", { model.openReleasePage() }, kind = ButtonKind.Text)
              }
            }
          }
        }
      }
    }
  }
}

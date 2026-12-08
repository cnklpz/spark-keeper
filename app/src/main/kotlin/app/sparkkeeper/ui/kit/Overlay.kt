package app.sparkkeeper.ui.kit

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 浮层宿主：弹层、对话框画在整个 App 最上层（盖住底部导航），但声明它们的代码留在各自页面里。
 * 不用 Dialog / Popup 窗口，这样预览和截图里也能看到。
 */
class OverlayHost {
  internal val entries = mutableStateListOf<Pair<Any, State<@Composable () -> Unit>>>()
}

val LocalOverlayHost = staticCompositionLocalOf<OverlayHost?> { null }

@Composable
fun OverlayHostBox(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
  val host = remember { OverlayHost() }
  androidx.compose.runtime.CompositionLocalProvider(LocalOverlayHost provides host) {
    Box(modifier) {
      content()
      host.entries.forEach { (k, c) -> key(k) { c.value() } }
    }
  }
}

/** 把内容挂到最上层。没有宿主时就地画。 */
@Composable
fun Overlay(content: @Composable () -> Unit) {
  val host = LocalOverlayHost.current
  if (host == null) {
    content()
    return
  }
  val latest = rememberUpdatedState(content)
  val entry = remember { Any() to latest }
  DisposableEffect(host) {
    host.entries.add(entry)
    onDispose { host.entries.remove(entry) }
  }
}

/** 进入时的可见状态：预览 / 移除动画时直接是终态 */
@Composable
private fun rememberVisibleState(visible: Boolean): MutableTransitionState<Boolean> {
  val reduce = LocalReduceMotion.current
  val s = remember { MutableTransitionState(reduce && visible) }
  s.targetState = visible
  return s
}

/**
 * 底部弹层：遮罩淡入、面板从下滑入。返回键 / 点遮罩关闭。键盘弹出时面板跟着上移（imePadding）。
 * 调用方要一直把 Sheet 留在组合里，用 [visible] 控制显示，这样关闭时才有退出动画。
 */
@Composable
fun Sheet(visible: Boolean, onDismiss: () -> Unit, title: String? = null, dismissible: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
  Overlay {
    val vis = rememberVisibleState(visible)
    val reduce = LocalReduceMotion.current
    SafeBackHandler(visible && dismissible) { onDismiss() }
    if (vis.currentState || vis.targetState) {
      Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(vis, enter = if (reduce) fadeIn(motionTween(0)) else fadeIn(motionTween(SparkMotion.sheet)), exit = fadeOut(motionTween(SparkMotion.normal))) {
          Box(
            Modifier
              .fillMaxSize()
              .background(SparkColors.scrim)
              .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, enabled = dismissible, onClickLabel = "关闭") { onDismiss() }
              .semantics { contentDescription = "关闭弹层" }
          )
        }
        AnimatedVisibility(
          vis,
          modifier = Modifier.align(Alignment.BottomCenter),
          enter = slideInVertically(motionTween(SparkMotion.sheet)) { it },
          exit = slideOutVertically(motionTween(SparkMotion.normal)) { it },
        ) {
          val shape = RoundedCornerShape(topStart = SparkRadius.sheet, topEnd = SparkRadius.sheet)
          Column(
            Modifier
              .fillMaxWidth()
              .windowInsetsPadding(WindowInsets.statusBars)
              .padding(top = 40.dp)
              .clip(shape)
              .background(SparkColors.bg)
              // 吃掉点击，免得点到面板空白处时穿透到遮罩把弹层关掉
              .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, enabled = true, role = null) {}
              .windowInsetsPadding(WindowInsets.navigationBars)
              .imePadding()
          ) {
            // 拖动条（视觉提示，可以点遮罩或返回键关闭）
            Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) {
              Box(Modifier.size(width = 36.dp, height = 4.dp).clip(RoundedCornerShape(2.dp)).background(SparkColors.lineStrong))
            }
            if (title != null) {
              Row(Modifier.fillMaxWidth().padding(start = SparkSpace.page, end = 8.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Txt(title, style = SparkType.headline, modifier = Modifier.weight(1f), maxLines = 2)
                if (dismissible) IconButton(Icons.Close, "关闭", onDismiss, iconSize = 20.dp)
              }
            } else {
              Spacer(Modifier.height(8.dp))
            }
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = SparkSpace.l)) { content() }
          }
        }
      }
    }
  }
}

/** 针对某个对象的弹层：对象变成 null 时关闭，退出动画期间仍显示上一个对象。 */
@Composable
fun <T : Any> SheetFor(item: T?, onDismiss: () -> Unit, title: (T) -> String?, content: @Composable ColumnScope.(T) -> Unit) {
  val last = remember { arrayOfNulls<Any>(1) }
  if (item != null) last[0] = item
  @Suppress("UNCHECKED_CAST")
  val shown = (item ?: last[0]) as T?
  Sheet(visible = item != null, onDismiss = onDismiss, title = shown?.let(title)) { if (shown != null) content(shown) }
}

/** 菜单项（用在动作弹层里） */
@Composable
fun MenuItem(text: String, icon: ImageVector, onClick: () -> Unit, enabled: Boolean = true, note: String? = null) {
  ListRow(title = text, subtitle = note, leading = icon, onClick = onClick, enabled = enabled)
}

/**
 * 确认对话框：危险操作的二次确认。居中卡片，遮罩淡入、卡片轻微放大进入。
 * 确认按钮是黑色描边（不用红色）。
 */
@Composable
fun ConfirmDialog(
  visible: Boolean,
  title: String,
  body: String?,
  confirmText: String,
  onConfirm: () -> Unit,
  onDismiss: () -> Unit,
  danger: Boolean = true,
) {
  Overlay {
    val vis = rememberVisibleState(visible)
    SafeBackHandler(visible) { onDismiss() }
    if (vis.currentState || vis.targetState) {
      Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars), contentAlignment = Alignment.Center) {
        AnimatedVisibility(vis, enter = fadeIn(motionTween(SparkMotion.normal)), exit = fadeOut(motionTween(SparkMotion.fast))) {
          Box(Modifier.fillMaxSize().background(SparkColors.scrim).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onDismiss() })
        }
        AnimatedVisibility(
          vis,
          enter = fadeIn(motionTween(SparkMotion.normal)) + scaleIn(motionTween(SparkMotion.normal), initialScale = 0.96f),
          exit = fadeOut(motionTween(SparkMotion.fast)) + scaleOut(motionTween(SparkMotion.fast), targetScale = 0.96f),
        ) {
          Column(
            Modifier
              .padding(horizontal = 28.dp)
              .fillMaxWidth()
              .clip(RoundedCornerShape(SparkRadius.card))
              .background(SparkColors.bg)
              .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
              .padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 16.dp)
          ) {
            Txt(title, style = SparkType.headline)
            if (body != null) {
              Spacer(Modifier.height(8.dp))
              Txt(body, style = SparkType.body.copy(fontSize = 14.sp, lineHeight = 21.sp), color = SparkColors.ink2)
            }
            Spacer(Modifier.height(20.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
              SparkButton("取消", onDismiss, Modifier.weight(1f), kind = ButtonKind.Secondary, fill = true)
              SparkButton(confirmText, { onConfirm() }, Modifier.weight(1f), kind = if (danger) ButtonKind.Danger else ButtonKind.Primary, fill = true)
            }
          }
        }
      }
    }
  }
}

/** 顶栏：标题 + 右侧操作；内容滚动后底部出现分隔线。自带状态栏留白。 */
@Composable
fun TopBar(
  title: String,
  modifier: Modifier = Modifier,
  scrolled: Boolean = false,
  subtitle: String? = null,
  navigation: (@Composable () -> Unit)? = null,
  large: Boolean = false,
  actions: @Composable RowScope.() -> Unit = {},
) {
  val lineAlpha by animateFloatAsState(if (scrolled) 1f else 0f, motionTween(SparkMotion.normal), label = "topbarLine")
  Column(modifier.fillMaxWidth().background(SparkColors.bg).windowInsetsPadding(WindowInsets.statusBars)) {
    Row(
      Modifier.fillMaxWidth().heightIn(min = if (large) 64.dp else 56.dp).padding(start = if (navigation != null) 4.dp else SparkSpace.page, end = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      if (navigation != null) {
        navigation()
        Spacer(Modifier.width(4.dp))
      }
      Column(Modifier.weight(1f)) {
        Txt(title, style = if (large) SparkType.title else SparkType.headline, maxLines = 1)
        if (subtitle != null) Txt(subtitle, style = SparkType.caption, maxLines = 1)
      }
      actions()
    }
    Divider(Modifier.graphicsLayer { alpha = lineAlpha })
  }
}

/** 黑底白字的提示条 / 灰底提示条 */
@Composable
fun Notice(text: String, modifier: Modifier = Modifier, icon: ImageVector = Icons.Info, strong: Boolean = false, action: (@Composable () -> Unit)? = null) {
  val shape = RoundedCornerShape(SparkRadius.button)
  Row(
    modifier.fillMaxWidth().clip(shape).background(if (strong) SparkColors.ink else SparkColors.surface2).padding(start = 14.dp, end = if (action != null) 4.dp else 14.dp, top = 12.dp, bottom = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(icon, null, tint = if (strong) SparkColors.white else SparkColors.ink, size = 18.dp)
    Spacer(Modifier.width(10.dp))
    Txt(text, style = SparkType.caption.copy(fontSize = 14.sp, lineHeight = 20.sp), color = if (strong) SparkColors.white else SparkColors.ink, modifier = Modifier.weight(1f))
    if (action != null) action()
  }
}

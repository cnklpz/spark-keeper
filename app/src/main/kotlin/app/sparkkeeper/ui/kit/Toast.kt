package app.sparkkeeper.ui.kit

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

enum class ToastKind { INFO, SUCCESS, ERROR }

class ToastData(val text: String, val kind: ToastKind = ToastKind.INFO, val actionLabel: String? = null, val onAction: (() -> Unit)? = null) {
  internal val id = nextId++

  private companion object {
    var nextId = 0L
  }
}

/** Toast 队列：一次显示一条，2.5 秒（带操作的 4 秒）后自动消失，可上滑关掉。 */
class Toaster {
  internal val queue = mutableStateListOf<ToastData>()

  fun show(text: String, kind: ToastKind = ToastKind.INFO, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
    // 同样的话连着出现时不重复排队
    if (queue.lastOrNull()?.text == text && actionLabel == null) return
    queue.add(ToastData(text, kind, actionLabel, onAction))
  }

  internal fun dismiss(t: ToastData) {
    queue.remove(t)
  }
}

val LocalToaster = staticCompositionLocalOf { Toaster() }

@Composable
fun ToastHost(toaster: Toaster, modifier: Modifier = Modifier) {
  val rm = LocalReduceMotion.current
  val current = toaster.queue.firstOrNull()
  LaunchedEffect(current?.id) {
    val c = current ?: return@LaunchedEffect
    delay(if (c.actionLabel != null) 4000 else 2500)
    toaster.dismiss(c)
  }
  AnimatedContent(
    targetState = current,
    modifier = modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars),
    contentAlignment = Alignment.TopCenter,
    transitionSpec = {
      (slideInVertically(tw(SparkMotion.page, rm)) { -it } + fadeIn(tw(SparkMotion.page, rm)))
        .togetherWith(slideOutVertically(tw(SparkMotion.normal, rm)) { -it } + fadeOut(tw(SparkMotion.normal, rm)))
    },
    label = "toast",
  ) { t ->
    if (t != null) ToastCard(t) { toaster.dismiss(t) } else Box(Modifier.fillMaxWidth())
  }
}

@Composable
fun ToastCard(t: ToastData, onDismiss: () -> Unit) {
  var drag by remember(t.id) { mutableFloatStateOf(0f) }
  val threshold = with(LocalDensity.current) { 24.dp.toPx() }
  val shape = RoundedCornerShape(14.dp)
  Row(
    Modifier
      .padding(horizontal = 16.dp, vertical = 8.dp)
      .fillMaxWidth()
      .graphicsLayer { translationY = drag.coerceAtMost(0f); alpha = 1f + (drag / (threshold * 4)).coerceIn(-0.6f, 0f) }
      .draggable(
        rememberDraggableState { d -> drag += d },
        Orientation.Vertical,
        onDragStopped = { if (drag < -threshold) onDismiss() else drag = 0f },
      )
      .clip(shape)
      .background(SparkColors.ink)
      .heightIn(min = 52.dp)
      .padding(start = 14.dp, end = if (t.actionLabel != null) 4.dp else 16.dp)
      .semantics { liveRegion = LiveRegionMode.Polite },
    verticalAlignment = Alignment.CenterVertically,
  ) {
    when (t.kind) {
      ToastKind.SUCCESS ->
        Box(Modifier.size(20.dp).background(SparkColors.white, CircleShape), contentAlignment = Alignment.Center) {
          Icon(Icons.Check, null, tint = SparkColors.ink, size = 13.dp)
        }
      ToastKind.ERROR -> Icon(Icons.Warning, null, tint = SparkColors.white, size = 20.dp)
      ToastKind.INFO -> Icon(Icons.Info, null, tint = SparkColors.white, size = 20.dp)
    }
    Spacer(Modifier.width(12.dp))
    Txt(t.text, style = SparkType.body.copy(fontSize = 14.sp, lineHeight = 20.sp), color = SparkColors.white, modifier = Modifier.weight(1f).padding(vertical = 14.dp), maxLines = 3)
    if (t.actionLabel != null) {
      Box(
        Modifier
          .heightIn(min = 48.dp)
          .clip(RoundedCornerShape(10.dp))
          .pressable(pressedColor = SparkColors.inkPressed) {
            t.onAction?.invoke()
            onDismiss()
          }
          .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
      ) {
        Txt(t.actionLabel, style = SparkType.label.copy(fontSize = 14.sp), color = SparkColors.white)
      }
    }
  }
}

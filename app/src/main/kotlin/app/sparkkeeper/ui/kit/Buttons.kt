package app.sparkkeeper.ui.kit

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

enum class ButtonKind {
  /** 黑底白字，一屏最多一个 */
  Primary,
  /** 灰色描边 */
  Secondary,
  /** 无底无框 */
  Text,
  /** 危险操作：黑色粗描边（不用红色），配合二次确认 */
  Danger,
}

enum class ButtonSize(val height: Dp, val hPad: Dp, val textSize: Int) {
  Large(56.dp, 24.dp, 17),
  Medium(48.dp, 20.dp, 15),
  /** 视觉 36dp，触摸区仍是 48dp（上下各留 6dp） */
  Small(36.dp, 14.dp, 14),
}

/**
 * 统一按钮。[loading] 时显示转圈并不可点；[enabled] = false 时变灰。
 * 禁用原因由调用方在旁边用一行小字说明（见 [DisabledReason]）。
 */
@Composable
fun SparkButton(
  text: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  kind: ButtonKind = ButtonKind.Primary,
  size: ButtonSize = ButtonSize.Medium,
  enabled: Boolean = true,
  loading: Boolean = false,
  icon: ImageVector? = null,
  fill: Boolean = false,
) {
  val source = remember { MutableInteractionSource() }
  val pressed by source.collectIsPressedAsState()
  val active = enabled && !loading
  val reduce = LocalReduceMotion.current
  val scale by animateFloatAsState(if (pressed && active) 0.97f else 1f, motionTween(SparkMotion.fast), label = "btnScale")
  val shape = RoundedCornerShape(SparkRadius.button)
  val targetBg =
    when (kind) {
      ButtonKind.Primary -> if (!enabled) SparkColors.disabledFill else if (pressed && active) SparkColors.inkPressed else SparkColors.ink
      else -> if (pressed && active) SparkColors.pressed else Color.Transparent
    }
  val bg by animateColorAsState(targetBg, motionTween(SparkMotion.fast), label = "btnBg")
  val fg =
    when {
      kind == ButtonKind.Primary && enabled -> SparkColors.white
      !enabled -> SparkColors.ink3
      else -> SparkColors.ink
    }
  val border =
    when (kind) {
      ButtonKind.Secondary -> Modifier.border(1.dp, if (enabled) SparkColors.lineStrong else SparkColors.line, shape)
      ButtonKind.Danger -> Modifier.border(1.5.dp, if (enabled) SparkColors.ink else SparkColors.lineStrong, shape)
      else -> Modifier
    }
  val touchPad = ((SparkSpace.touch - size.height) / 2).coerceAtLeast(0.dp)
  Box(
    modifier
      .then(if (fill) Modifier.fillMaxWidth() else Modifier)
      .clickable(interactionSource = source, indication = null, enabled = active, role = Role.Button, onClick = onClick)
      .semantics { if (loading) stateDescription = "进行中" }
      .padding(vertical = touchPad)
      .graphicsLayer { if (!reduce) { scaleX = scale; scaleY = scale } }
      .heightIn(min = size.height)
      .clip(shape)
      .background(bg)
      .then(border)
      .padding(horizontal = if (kind == ButtonKind.Text) 12.dp else size.hPad),
    contentAlignment = Alignment.Center,
  ) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
      val iconSize = if (size == ButtonSize.Large) 20.dp else 18.dp
      if (loading) {
        Spinner(size = iconSize, color = fg, stroke = 2.dp)
        Spacer(Modifier.width(8.dp))
      } else if (icon != null) {
        Icon(icon, null, tint = fg, size = iconSize)
        Spacer(Modifier.width(8.dp))
      }
      Txt(text, style = SparkType.label.copy(fontSize = size.textSize.sp, lineHeight = (size.textSize + 6).sp), color = fg, maxLines = 1)
    }
  }
}

/** 按钮下面那一行"为什么不能点"。 */
@Composable
fun DisabledReason(text: String?, modifier: Modifier = Modifier, icon: ImageVector = Icons.Info) {
  if (text == null) return
  Row(modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    Icon(icon, null, tint = SparkColors.ink2, size = 14.dp)
    Spacer(Modifier.width(6.dp))
    Txt(text, style = SparkType.caption)
  }
}

/** 图标按钮：视觉 40dp 圆，触摸区 48dp。必须给中文 contentDescription。 */
@Composable
fun IconButton(
  icon: ImageVector,
  contentDescription: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  loading: Boolean = false,
  tint: Color = SparkColors.ink,
  iconSize: Dp = 22.dp,
) {
  Box(
    modifier
      .size(SparkSpace.touch)
      .clip(CircleShape)
      .pressable(enabled = enabled && !loading, shape = CircleShape, onClick = onClick)
      .semantics { this.contentDescription = contentDescription },
    contentAlignment = Alignment.Center,
  ) {
    if (loading) Spinner(size = 18.dp) else Icon(icon, null, tint = if (enabled) tint else SparkColors.ink3, size = iconSize)
  }
}

/** 小胶囊标签（筛选、变量插入）。选中 = 黑底白字。 */
@Composable
fun Chip(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
  val shape = RoundedCornerShape(50)
  val bg by animateColorAsState(if (selected) SparkColors.ink else Color.Transparent, motionTween(SparkMotion.normal), label = "chipBg")
  val fg by animateColorAsState(if (selected) SparkColors.white else if (enabled) SparkColors.ink else SparkColors.ink3, motionTween(SparkMotion.normal), label = "chipFg")
  val source = remember { MutableInteractionSource() }
  val pressed by source.collectIsPressedAsState()
  val scale by animateFloatAsState(if (pressed) 0.97f else 1f, motionTween(SparkMotion.fast), label = "chipScale")
  Box(
    modifier
      .height(SparkSpace.touch)
      .clickable(interactionSource = source, indication = null, enabled = enabled, role = Role.Tab, onClick = onClick)
      .padding(vertical = 8.dp)
      .graphicsLayer { scaleX = scale; scaleY = scale },
    contentAlignment = Alignment.Center,
  ) {
    Box(
      Modifier
        .height(32.dp)
        .clip(shape)
        .background(bg)
        .then(if (!selected) Modifier.border(1.dp, SparkColors.lineStrong, shape) else Modifier)
        .padding(horizontal = 12.dp),
      contentAlignment = Alignment.Center,
    ) {
      Txt(text, style = SparkType.caption.copy(fontSize = 13.sp), color = fg, maxLines = 1)
    }
  }
}

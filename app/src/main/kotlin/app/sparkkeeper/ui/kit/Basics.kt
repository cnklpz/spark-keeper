package app.sparkkeeper.ui.kit

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** 文字。默认正文样式；颜色单独传，免得每处 copy。 */
@Composable
fun Txt(
  text: String,
  modifier: Modifier = Modifier,
  style: TextStyle = SparkType.body,
  color: Color = Color.Unspecified,
  maxLines: Int = Int.MAX_VALUE,
  align: TextAlign? = null,
) {
  val s = if (color != Color.Unspecified) style.copy(color = color) else style
  BasicText(
    text = text,
    modifier = modifier,
    style = if (align != null) s.copy(textAlign = align) else s,
    maxLines = maxLines,
    overflow = if (maxLines == Int.MAX_VALUE) TextOverflow.Clip else TextOverflow.Ellipsis,
  )
}

/** 线条图标。Icons 里的图标都是黑色描边，这里统一着色。 */
@Composable
fun Icon(icon: ImageVector, contentDescription: String?, modifier: Modifier = Modifier, tint: Color = SparkColors.ink, size: Dp = 20.dp) {
  Image(imageVector = icon, contentDescription = contentDescription, modifier = modifier.size(size), colorFilter = ColorFilter.tint(tint))
}

/** 1dp 分隔线 */
@Composable
fun Divider(modifier: Modifier = Modifier, color: Color = SparkColors.line) {
  Box(modifier.fillMaxWidth().height(1.dp).background(color))
}

/**
 * 可点区域的统一反馈：按下时缩放到 0.97、底色变成按下态。没有涟漪（不用 Material）。
 * [pressedColor] 为 null 时只缩放不变色（比如黑底按钮自己处理底色）。
 */
fun Modifier.pressable(
  enabled: Boolean = true,
  shape: Shape? = null,
  pressedColor: Color? = SparkColors.pressed,
  scaleDown: Boolean = true,
  role: Role? = Role.Button,
  label: String? = null,
  onClick: () -> Unit,
): Modifier = composed {
  val source = remember { MutableInteractionSource() }
  val pressed by source.collectIsPressedAsState()
  val reduce = LocalReduceMotion.current
  val scale by animateFloatAsState(if (pressed && enabled && scaleDown) 0.97f else 1f, motionTween(SparkMotion.fast), label = "press")
  val bg by animateColorAsState(if (pressed && enabled && pressedColor != null) pressedColor else Color.Transparent, motionTween(SparkMotion.fast), label = "pressBg")
  this
    .then(if (scaleDown && !reduce) Modifier.graphicsLayer { scaleX = scale; scaleY = scale } else Modifier)
    .then(if (shape != null) Modifier.background(bg, shape) else Modifier.background(bg))
    .clickable(interactionSource = source, indication = null, enabled = enabled, role = role, onClickLabel = label, onClick = onClick)
}

/** 预览里没有 OnBackPressedDispatcherOwner，直接用 BackHandler 会崩，这里包一层。 */
@Composable
fun SafeBackHandler(enabled: Boolean = true, onBack: () -> Unit) {
  if (LocalOnBackPressedDispatcherOwner.current != null) BackHandler(enabled && !LocalBackSuspended.current, onBack)
}

/** 上面盖着全屏层（网页、引导页）时为 true：下层的弹窗不再抢返回键。 */
val LocalBackSuspended = androidx.compose.runtime.compositionLocalOf { false }

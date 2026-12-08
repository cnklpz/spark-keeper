package app.sparkkeeper.ui.kit

import androidx.compose.animation.animateColorAsState
import androidx.compose.ui.focus.focusRequester
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 开关：开 = 黑底白点，关 = 浅灰底白点。滑块有弹性。 */
@Composable
fun Switch(checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, contentDescription: String? = null) {
  val reduce = LocalReduceMotion.current
  val x by animateDpAsState(if (checked) 20.dp else 0.dp, if (reduce) snap() else spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMediumLow), label = "thumb")
  val track by animateColorAsState(if (checked) SparkColors.ink else SparkColors.lineStrong, motionTween(SparkMotion.normal), label = "track")
  Box(
    modifier
      .size(width = 56.dp, height = SparkSpace.touch)
      .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, enabled = enabled, role = Role.Switch) { onChange(!checked) }
      .semantics {
        if (contentDescription != null) this.contentDescription = contentDescription
        stateDescription = if (checked) "已开启" else "已关闭"
      },
    // 滑轨靠右对齐，和行内其他内容的右边缘对齐；左边多出的部分仍算触摸区
    contentAlignment = Alignment.CenterEnd,
  ) {
    Box(Modifier.size(width = 44.dp, height = 24.dp).clip(CircleShape).background(if (enabled) track else track.copy(alpha = 0.4f))) {
      Box(Modifier.padding(2.dp).offset(x = x).size(20.dp).background(SparkColors.white, CircleShape))
    }
  }
}

/** 复选框：勾选 = 黑底白勾方块，未勾 = 灰色描边方块。触摸区 48dp。 */
@Composable
fun Checkbox(checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, contentDescription: String? = null) {
  val bg by animateColorAsState(if (checked) SparkColors.ink else Color.Transparent, motionTween(SparkMotion.fast), label = "cb")
  Box(
    modifier
      .size(SparkSpace.touch)
      .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, enabled = enabled, role = Role.Checkbox) { onChange(!checked) }
      .semantics {
        if (contentDescription != null) this.contentDescription = contentDescription
        stateDescription = if (checked) "已勾选" else "未勾选"
      },
    contentAlignment = Alignment.Center,
  ) {
    val shape = RoundedCornerShape(6.dp)
    Box(
      Modifier.size(22.dp).clip(shape).background(bg).then(if (!checked) Modifier.border(1.5.dp, if (enabled) SparkColors.ink3 else SparkColors.line, shape) else Modifier),
      contentAlignment = Alignment.Center,
    ) {
      if (checked) Icon(Icons.Check, null, tint = SparkColors.white, size = 15.dp)
    }
  }
}

/** 分段选择：灰底，选中段是白色块 + 1dp 描边，滑块平移。 */
@Composable
fun <T> Segmented(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
  val index = options.indexOfFirst { it.first == selected }.coerceAtLeast(0)
  BoxWithConstraints(modifier.fillMaxWidth().height(SparkSpace.touch).clip(RoundedCornerShape(SparkRadius.button)).background(SparkColors.surface2).padding(4.dp)) {
    val segW = maxWidth / options.size
    val x by animateDpAsState(segW * index, motionTween(SparkMotion.normal), label = "seg")
    Box(Modifier.offset(x = x).width(segW).fillMaxHeight().clip(RoundedCornerShape(9.dp)).background(SparkColors.white).border(1.dp, SparkColors.line, RoundedCornerShape(9.dp)))
    Row(Modifier.fillMaxWidth().fillMaxHeight()) {
      options.forEachIndexed { i, (value, label) ->
        Box(
          Modifier
            .weight(1f)
            .fillMaxHeight()
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, role = Role.Tab) { onSelect(value) },
          contentAlignment = Alignment.Center,
        ) {
          Txt(label, style = SparkType.label.copy(fontSize = 14.sp), color = if (i == index) SparkColors.ink else SparkColors.ink2, maxLines = 1)
        }
      }
    }
  }
}

/** 步进器：− 数字 + */
@Composable
fun Stepper(value: Int, onChange: (Int) -> Unit, range: IntRange, modifier: Modifier = Modifier, suffix: String = "", step: Int = 1, label: String = "") {
  Row(modifier.height(SparkSpace.touch).border(1.dp, SparkColors.line, RoundedCornerShape(SparkRadius.button)), verticalAlignment = Alignment.CenterVertically) {
    IconButton(Icons.Minus, "减少$label", { onChange((value - step).coerceIn(range)) }, enabled = value > range.first, iconSize = 18.dp)
    Row(Modifier.width(56.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
      AnimatedNumber(value, SparkType.label)
      if (suffix.isNotEmpty()) Txt(suffix, style = SparkType.caption, modifier = Modifier.padding(start = 2.dp))
    }
    IconButton(Icons.Plus, "增加$label", { onChange((value + step).coerceIn(range)) }, enabled = value < range.last, iconSize = 18.dp)
  }
}

/**
 * 输入框：浅灰底，聚焦时 1dp 黑框。[error] 不为 null 时下方显示一行提示。
 * 用 TextFieldValue 以便在光标处插入变量。
 */
@Composable
fun TextInput(
  value: TextFieldValue,
  onChange: (TextFieldValue) -> Unit,
  modifier: Modifier = Modifier,
  placeholder: String = "",
  singleLine: Boolean = true,
  minLines: Int = 1,
  maxLength: Int = Int.MAX_VALUE,
  error: String? = null,
  hint: String? = null,
  leading: ImageVector? = null,
  trailing: (@Composable () -> Unit)? = null,
  keyboard: KeyboardOptions = KeyboardOptions.Default,
  label: String? = null,
  autoFocus: Boolean = false,
) {
  var focused by remember { mutableStateOf(false) }
  val focusRequester = remember { androidx.compose.ui.focus.FocusRequester() }
  if (autoFocus) {
    androidx.compose.runtime.LaunchedEffect(Unit) {
      // 等弹层进场动画走完再要焦点，键盘和弹层不会同时跳
      kotlinx.coroutines.delay(280)
      runCatching { focusRequester.requestFocus() }
    }
  }
  val borderColor by animateColorAsState(
    when {
      error != null -> SparkColors.ink
      focused -> SparkColors.ink
      else -> Color.Transparent
    },
    motionTween(SparkMotion.fast),
    label = "fieldBorder",
  )
  val shape = RoundedCornerShape(SparkRadius.field)
  Column(modifier) {
    if (label != null) {
      Txt(label, style = SparkType.caption.copy(color = SparkColors.ink), modifier = Modifier.padding(bottom = 8.dp))
    }
    Row(
      Modifier
        .fillMaxWidth()
        .heightIn(min = SparkSpace.touch)
        .clip(shape)
        .background(SparkColors.surface2)
        .border(1.dp, borderColor, shape)
        .padding(start = if (leading != null) 12.dp else 14.dp, end = if (trailing != null) 0.dp else 14.dp),
      verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top,
    ) {
      if (leading != null) {
        Icon(leading, null, tint = SparkColors.ink2, size = 18.dp, modifier = Modifier.padding(top = if (singleLine) 0.dp else 14.dp))
        Spacer(Modifier.width(8.dp))
      }
      Box(Modifier.weight(1f).padding(vertical = if (singleLine) 0.dp else 12.dp)) {
        if (value.text.isEmpty()) Txt(placeholder, style = SparkType.body, color = SparkColors.ink3, maxLines = if (singleLine) 1 else Int.MAX_VALUE)
        BasicTextField(
          value = value,
          onValueChange = { if (it.text.length <= maxLength) onChange(it) },
          modifier = Modifier.fillMaxWidth().focusRequester(focusRequester).onFocusChanged { focused = it.isFocused }.semantics { if (label != null) contentDescription = label },
          textStyle = SparkType.body,
          singleLine = singleLine,
          minLines = minLines,
          cursorBrush = SolidColor(SparkColors.ink),
          keyboardOptions = keyboard,
        )
      }
      if (trailing != null) trailing()
    }
    val below = error ?: hint
    if (below != null) {
      Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (error != null) {
          Icon(Icons.Alert, null, size = 14.dp)
          Spacer(Modifier.width(6.dp))
        }
        Txt(below, style = SparkType.caption, color = if (error != null) SparkColors.ink else SparkColors.ink2)
      }
    }
  }
}

/** 卡片：白底 + 1dp 描边，圆角 16，不用阴影。 */
@Composable
fun Card(modifier: Modifier = Modifier, padding: Dp = SparkSpace.l, onClick: (() -> Unit)? = null, clickLabel: String? = null, content: @Composable () -> Unit) {
  val shape = RoundedCornerShape(SparkRadius.card)
  Box(
    modifier
      .fillMaxWidth()
      .clip(shape)
      .background(SparkColors.bg)
      .border(1.dp, SparkColors.line, shape)
      .then(if (onClick != null) Modifier.pressable(shape = shape, scaleDown = false, label = clickLabel, onClick = onClick) else Modifier)
      .padding(padding)
  ) { content() }
}

/** 列表行：标题 + 副标题 + 右侧控件。整行可点时有按下底色。 */
@Composable
fun ListRow(
  title: String,
  modifier: Modifier = Modifier,
  subtitle: String? = null,
  leading: ImageVector? = null,
  onClick: (() -> Unit)? = null,
  enabled: Boolean = true,
  trailing: (@Composable RowScope.() -> Unit)? = null,
) {
  Row(
    modifier
      .fillMaxWidth()
      .heightIn(min = 56.dp)
      .then(if (onClick != null) Modifier.pressable(enabled = enabled, scaleDown = false, onClick = onClick) else Modifier)
      .padding(horizontal = SparkSpace.page, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    if (leading != null) {
      Icon(leading, null, tint = if (enabled) SparkColors.ink else SparkColors.ink3, size = 20.dp)
      Spacer(Modifier.width(14.dp))
    }
    Column(Modifier.weight(1f)) {
      Txt(title, style = SparkType.body, color = if (enabled) SparkColors.ink else SparkColors.ink3)
      if (subtitle != null) {
        Spacer(Modifier.height(2.dp))
        Txt(subtitle, style = SparkType.caption)
      }
    }
    if (trailing != null) {
      Spacer(Modifier.width(SparkSpace.m))
      trailing()
    }
  }
}

/** 分组标题（小号灰字） */
@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null) {
  Row(modifier.fillMaxWidth().padding(start = SparkSpace.page, end = if (trailing != null) 8.dp else SparkSpace.page, top = SparkSpace.xl, bottom = SparkSpace.s), verticalAlignment = Alignment.CenterVertically) {
    Txt(text, style = SparkType.caption.copy(fontSize = 13.sp), color = SparkColors.ink2, modifier = Modifier.weight(1f))
    if (trailing != null) trailing()
  }
}

/** 首字头像：灰底黑字。人是圆形，群聊是圆角方形。 */
@Composable
fun Avatar(initial: String, modifier: Modifier = Modifier, square: Boolean = false, size: Dp = 40.dp, dim: Boolean = false) {
  val shape = if (square) RoundedCornerShape(10.dp) else CircleShape
  Box(modifier.size(size).clip(shape).background(SparkColors.surface2).border(1.dp, SparkColors.line, shape), contentAlignment = Alignment.Center) {
    Txt(initial, style = SparkType.label.copy(fontSize = (size.value * 0.4f).sp), color = if (dim) SparkColors.ink3 else SparkColors.ink, align = TextAlign.Center)
  }
}

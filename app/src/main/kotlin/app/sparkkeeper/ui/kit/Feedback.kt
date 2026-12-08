package app.sparkkeeper.ui.kit

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** 加载转圈：一段黑色细弧匀速旋转。 */
@Composable
fun Spinner(modifier: Modifier = Modifier, size: Dp = 18.dp, color: Color = SparkColors.ink, stroke: Dp = 2.dp) {
  val reduce = LocalReduceMotion.current
  val angle =
    if (reduce) {
      300f
    } else {
      val t = rememberInfiniteTransition(label = "spin")
      t.animateFloat(0f, 360f, infiniteRepeatable(tween(800, easing = LinearEasing)), label = "spinAngle").value
    }
  Canvas(modifier.size(size).semantics { contentDescription = "加载中" }) {
    val w = stroke.toPx()
    drawArc(color.copy(alpha = 0.15f), 0f, 360f, false, style = Stroke(w))
    drawArc(color, angle, 90f, false, style = Stroke(w, cap = StrokeCap.Round))
  }
}

/** 骨架块：灰色纯色块，透明度呼吸（不用渐变扫光）。 */
@Composable
fun Skeleton(modifier: Modifier = Modifier, shape: RoundedCornerShape = RoundedCornerShape(SparkRadius.small)) {
  val reduce = LocalReduceMotion.current
  val alpha =
    if (reduce) {
      1f
    } else {
      val t = rememberInfiniteTransition(label = "skeleton")
      t.animateFloat(1f, 0.45f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "skeletonAlpha").value
    }
  Box(modifier.graphicsLayer { this.alpha = alpha }.background(SparkColors.surface2, shape))
}

/** 细进度条。[progress] 为 null 时是不确定进度：一小段来回移动。 */
@Composable
fun ProgressBar(progress: Float?, modifier: Modifier = Modifier, height: Dp = 4.dp, track: Color = SparkColors.line) {
  val reduce = LocalReduceMotion.current
  BoxWithConstraints(modifier.fillMaxWidth().height(height).clip(CircleShape).background(track)) {
    if (progress != null) {
      val p by animateFloatAsState(progress.coerceIn(0f, 1f), motionTween(400), label = "progress")
      Box(Modifier.fillMaxHeight().fillMaxWidth(p).clip(CircleShape).background(SparkColors.ink))
    } else {
      val seg = maxWidth * 0.3f
      val x =
        if (reduce) {
          0.35f
        } else {
          val t = rememberInfiniteTransition(label = "indeterminate")
          t.animateFloat(-0.3f, 1f, infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "indeterminateX").value
        }
      Box(Modifier.fillMaxHeight().width(seg).graphicsLayer { translationX = x * maxWidth.toPx() }.clip(CircleShape).background(SparkColors.ink))
    }
  }
}

/** 进度环：灰色底环 + 黑色进度弧，平滑过渡。 */
@Composable
fun ProgressRing(progress: Float, modifier: Modifier = Modifier, size: Dp = 112.dp, stroke: Dp = 8.dp, content: @Composable () -> Unit = {}) {
  val p by animateFloatAsState(progress.coerceIn(0f, 1f), motionTween(600), label = "ring")
  Box(modifier.size(size), contentAlignment = Alignment.Center) {
    Canvas(Modifier.size(size)) {
      val w = stroke.toPx()
      val inset = w / 2
      val arcSize = Size(this.size.width - w, this.size.height - w)
      val topLeft = Offset(inset, inset)
      drawArc(SparkColors.line, 0f, 360f, false, topLeft, arcSize, style = Stroke(w))
      if (p > 0f) drawArc(SparkColors.ink, -90f, 360f * p, false, topLeft, arcSize, style = Stroke(w, cap = StrokeCap.Round))
    }
    content()
  }
}

/** 数字变化时上下滚动 + 淡变；移除动画时直接换。 */
@Composable
fun AnimatedNumber(value: Int, style: TextStyle = SparkType.number, modifier: Modifier = Modifier, color: Color = Color.Unspecified) {
  val reduce = LocalReduceMotion.current
  if (reduce) {
    Txt(value.toString(), modifier, style, color)
    return
  }
  AnimatedContent(
    targetState = value,
    modifier = modifier,
    transitionSpec = {
      val up = targetState > initialState
      (slideInVertically(tween(SparkMotion.normal)) { if (up) it / 2 else -it / 2 } + fadeIn(tween(SparkMotion.normal)))
        .togetherWith(slideOutVertically(tween(SparkMotion.normal)) { if (up) -it / 2 else it / 2 } + fadeOut(tween(SparkMotion.fast)))
    },
    label = "number",
  ) { v ->
    Txt(v.toString(), style = style, color = color)
  }
}

/** 小徽标：实心（黑底白字）或描边（灰框黑字）。 */
@Composable
fun Badge(text: String, modifier: Modifier = Modifier, filled: Boolean = false, dashed: Boolean = false) {
  val shape = RoundedCornerShape(SparkRadius.badge)
  val base =
    when {
      filled -> modifier.background(SparkColors.ink, shape)
      dashed -> modifier.dashedBorder(SparkColors.ink3, SparkRadius.badge)
      else -> modifier.border(1.dp, SparkColors.lineStrong, shape)
    }
  Txt(text, base.padding(horizontal = 6.dp, vertical = 1.dp), SparkType.small, if (filled) SparkColors.white else SparkColors.ink)
}

/** 状态标记的形状：已成功 = 黑底白勾实心圆；失败 = 描边警告；未确认 = 虚线圆 + 问号；待发 = 灰色描边空心圆 */
enum class Mark { DONE, FAILED, UNCERTAIN, PENDING, STOPPED, RUNNING }

@Composable
fun StatusMark(mark: Mark, modifier: Modifier = Modifier, size: Dp = 18.dp) {
  when (mark) {
    Mark.DONE ->
      Box(modifier.size(size).background(SparkColors.ink, CircleShape), contentAlignment = Alignment.Center) {
        Icon(Icons.Check, null, tint = SparkColors.white, size = size * 0.62f)
      }
    Mark.FAILED -> Icon(Icons.Warning, null, modifier, SparkColors.ink, size)
    Mark.UNCERTAIN ->
      Box(modifier.size(size).dashedBorder(SparkColors.ink, size / 2, 1.5.dp), contentAlignment = Alignment.Center) {
        Txt("?", style = SparkType.small.copy(fontSize = (size.value * 0.55f).sp, lineHeight = (size.value * 0.6f).sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = SparkColors.ink)
      }
    Mark.PENDING -> Box(modifier.size(size).padding(1.dp).border(1.5.dp, SparkColors.ink3, CircleShape))
    Mark.STOPPED -> Box(modifier.size(size).border(1.5.dp, SparkColors.ink, CircleShape), contentAlignment = Alignment.Center) { Box(Modifier.size(size * 0.36f).background(SparkColors.ink, RoundedCornerShape(1.dp))) }
    Mark.RUNNING -> Spinner(modifier, size = size, stroke = 1.5.dp)
  }
}

/** 虚线描边（未确认、占位） */
fun Modifier.dashedBorder(color: Color, radius: Dp, width: Dp = 1.dp): Modifier =
  this.drawBehind {
    val sw = width.toPx()
    drawRoundRect(
      color = color,
      topLeft = Offset(sw / 2, sw / 2),
      size = Size(size.width - sw, size.height - sw),
      cornerRadius = CornerRadius(radius.toPx()),
      style = Stroke(sw, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.5.dp.toPx()))),
    )
  }

/** 空状态：图标 + 一句话 + 可选的说明和操作。 */
@Composable
fun EmptyState(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  title: String,
  modifier: Modifier = Modifier,
  body: String? = null,
  action: (@Composable () -> Unit)? = null,
) {
  Column(modifier.fillMaxWidth().padding(horizontal = SparkSpace.xl, vertical = SparkSpace.xxl), horizontalAlignment = Alignment.CenterHorizontally) {
    Box(Modifier.size(56.dp).border(1.dp, SparkColors.line, CircleShape), contentAlignment = Alignment.Center) { Icon(icon, null, size = 24.dp) }
    Spacer(Modifier.height(SparkSpace.l))
    Txt(title, style = SparkType.headline, align = TextAlign.Center)
    if (body != null) {
      Spacer(Modifier.height(SparkSpace.s))
      Txt(body, style = SparkType.caption, align = TextAlign.Center)
    }
    if (action != null) {
      Spacer(Modifier.height(SparkSpace.xl))
      action()
    }
  }
}

/** 几行骨架：列表加载占位 */
@Composable
fun SkeletonRows(count: Int = 6, modifier: Modifier = Modifier, avatar: Boolean = true) {
  Column(modifier.fillMaxWidth().padding(horizontal = SparkSpace.page), verticalArrangement = Arrangement.spacedBy(SparkSpace.l)) {
    repeat(count) { i ->
      Row(verticalAlignment = Alignment.CenterVertically) {
        if (avatar) {
          Skeleton(Modifier.size(40.dp), RoundedCornerShape(50))
          Spacer(Modifier.width(SparkSpace.m))
        }
        Column(Modifier.weight(1f)) {
          Skeleton(Modifier.fillMaxWidth(if (i % 2 == 0) 0.55f else 0.4f).height(14.dp))
          Spacer(Modifier.height(SparkSpace.s))
          Skeleton(Modifier.fillMaxWidth(if (i % 3 == 0) 0.3f else 0.45f).height(10.dp))
        }
      }
    }
  }
}

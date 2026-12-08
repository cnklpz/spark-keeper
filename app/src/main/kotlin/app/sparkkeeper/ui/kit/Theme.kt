package app.sparkkeeper.ui.kit

import android.provider.Settings
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 颜色 token。只有黑白灰，唯一的强调色是黑色 [ink]。
 * 状态不用颜色区分，靠图标形状（实心 / 描边 / 虚线）加文字。
 */
object SparkColors {
  /** 页面背景 */
  val bg = Color(0xFFFFFFFF)
  /** 次级面：输入框、分段选择底、骨架块 */
  val surface2 = Color(0xFFF5F5F5)
  /** 分隔线、卡片描边 */
  val line = Color(0xFFEAEAEA)
  /** 稍重一点的描边：未选中的复选框、次按钮 */
  val lineStrong = Color(0xFFD4D4D4)
  /** 主文字，也是唯一的强调色 */
  val ink = Color(0xFF111111)
  /** 次要文字 */
  val ink2 = Color(0xFF6B6B6B)
  /** 弱文字、占位符、禁用 */
  val ink3 = Color(0xFFA3A3A3)
  /** 按下态底色 */
  val pressed = Color(0xFFEDEDED)
  /** 黑底上的按下态 */
  val inkPressed = Color(0xFF2B2B2B)
  /** 禁用的主按钮底色 */
  val disabledFill = Color(0xFFE5E5E5)
  /** 遮罩（纯色半透明黑，不是渐变） */
  val scrim = Color(0x66000000)
  val white = Color(0xFFFFFFFF)
}

/** 圆角：卡片 16dp，按钮 12dp，输入框 12dp，小徽标 6dp */
object SparkRadius {
  val card = 16.dp
  val button = 12.dp
  val field = 12.dp
  val small = 8.dp
  val badge = 6.dp
  val sheet = 20.dp
}

/** 间距 */
object SparkSpace {
  /** 页面左右留白 */
  val page = 20.dp
  val xs = 4.dp
  val s = 8.dp
  val m = 12.dp
  val l = 16.dp
  val xl = 24.dp
  val xxl = 32.dp
  /** 最小触摸区 */
  val touch = 48.dp
}

/** 字号。字体用系统默认；数字一律等宽（tnum），计数跳动时不抖。 */
object SparkType {
  private const val TNUM = "tnum"
  val display = TextStyle(fontSize = 44.sp, lineHeight = 48.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = TNUM, color = SparkColors.ink, letterSpacing = (-0.5).sp)
  val title = TextStyle(fontSize = 24.sp, lineHeight = 32.sp, fontWeight = FontWeight.SemiBold, color = SparkColors.ink)
  val headline = TextStyle(fontSize = 17.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = TNUM, color = SparkColors.ink)
  val body = TextStyle(fontSize = 15.sp, lineHeight = 22.sp, fontFeatureSettings = TNUM, color = SparkColors.ink)
  val bodyStrong = body.copy(fontWeight = FontWeight.Medium)
  val label = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = TNUM, color = SparkColors.ink)
  val caption = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontFeatureSettings = TNUM, color = SparkColors.ink2)
  val small = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontFeatureSettings = TNUM, color = SparkColors.ink2)
  val number = TextStyle(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = TNUM, color = SparkColors.ink)
}

/** 动效时长（毫秒）。克制：页面 220，组件 160，弹层 260。 */
object SparkMotion {
  const val fast = 120
  const val normal = 180
  const val page = 220
  const val sheet = 260
  val easing = FastOutSlowInEasing
}

/** 系统"移除动画"打开时为 true：所有动画直接跳到终态。预览里也直接画终态。 */
val LocalReduceMotion = staticCompositionLocalOf { false }

/** 按当前是否移除动画，给出补间或直接跳变 */
@Composable
@ReadOnlyComposable
fun <T> motionTween(durationMs: Int = SparkMotion.normal, delayMs: Int = 0): FiniteAnimationSpec<T> = tw(durationMs, LocalReduceMotion.current, delayMs)

/** 非 Composable 版本：在 transitionSpec 这类普通 lambda 里用，[reduce] 由外面读好传进来 */
fun <T> tw(durationMs: Int, reduce: Boolean, delayMs: Int = 0): FiniteAnimationSpec<T> = if (reduce) snap() else tween(durationMs, delayMs, SparkMotion.easing)

@Composable
fun SparkTheme(content: @Composable () -> Unit) {
  val context = LocalContext.current
  val inspection = LocalInspectionMode.current
  val reduce =
    remember(context, inspection) {
      inspection ||
        runCatching { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false)
    }
  CompositionLocalProvider(
    LocalReduceMotion provides reduce,
    LocalTextSelectionColors provides TextSelectionColors(handleColor = SparkColors.ink, backgroundColor = SparkColors.ink.copy(alpha = 0.18f)),
    content = content,
  )
}

package app.sparkkeeper.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.text.TextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

/** 网页画面在这一块里怎么响应触摸 */
enum class StageMode {
  /** 可以点、可以打字，双指缩放 */
  INTERACTIVE,
  /** 只看：单指拖动、双指缩放，不会点到网页 */
  VIEW_ONLY,
}

/**
 * 网页画面占位。界面在需要显示网页的地方放一个 StageSlot，真正的 WebView 由 Activity 摆到这块区域的位置上。
 * 实现由 [LocalStageSlot] 提供；没有提供时（预览、界面测试）画一个灰色占位块。
 */
fun interface StageSlotImpl {
  @Composable fun Content(modifier: Modifier, mode: StageMode)
}

val LocalStageSlot = staticCompositionLocalOf<StageSlotImpl?> { null }

@Composable
fun StageSlot(modifier: Modifier, mode: StageMode) {
  val impl = LocalStageSlot.current
  if (impl != null) {
    impl.Content(modifier, mode)
  } else {
    Box(modifier.background(Color(0xFFEDEDED)), contentAlignment = Alignment.Center) { BasicText("网页画面", style = TextStyle(color = Color(0xFF8A8A8A))) }
  }
}

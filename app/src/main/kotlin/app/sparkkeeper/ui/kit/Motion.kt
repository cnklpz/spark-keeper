package app.sparkkeeper.ui.kit

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier

/** 第一次出现时从上方轻轻滑入并展开（运行面板里的"最近结果"逐条出现用）。 */
@Composable
fun AppearIn(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
  val reduce = LocalReduceMotion.current
  val state = remember { MutableTransitionState(reduce).apply { targetState = true } }
  AnimatedVisibility(
    state,
    modifier = modifier,
    enter = expandVertically(motionTween(SparkMotion.normal)) + slideInVertically(motionTween(SparkMotion.page)) { -it / 3 } + fadeIn(motionTween(SparkMotion.page)),
  ) {
    content()
  }
}

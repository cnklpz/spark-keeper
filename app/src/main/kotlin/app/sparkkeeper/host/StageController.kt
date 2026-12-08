package app.sparkkeeper.host

import android.view.View
import android.widget.FrameLayout
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import app.sparkkeeper.ui.StageMode
import app.sparkkeeper.ui.StageSlotImpl
import app.sparkkeeper.web.SkWebView
import app.sparkkeeper.web.StageHost
import kotlin.math.roundToInt

/**
 * 管理网页画面摆在哪儿。
 *
 * 界面层（Compose）在需要显示网页的地方放一个 StageSlot，这里把真正的 [StageHost] 摆到那块区域的正上方，
 * 并切换成可操作 / 只看。没有任何 StageSlot 时，StageHost 退到界面后面（仍然铺满屏幕、仍是"可见"状态，
 * 网页照常渲染和响应自动化操作，只是被界面盖住、收不到触摸）。
 */
class StageController(val host: StageHost) {
  private data class Slot(val bounds: Rect, val mode: StageMode)

  private val slots = LinkedHashMap<Any, Slot>()
  private var attached: SkWebView? = null

  init {
    host.outlineProvider = null // translationZ 不要带阴影
    host.mode = StageHost.Mode.COVERED
    host.translationZ = BEHIND
  }

  fun attach(view: SkWebView) {
    if (attached === view) return
    host.attach(view)
    attached = view
  }

  fun detach(view: SkWebView?) {
    if (view != null && attached !== view) return
    host.detach()
    attached = null
  }

  val slotImpl =
    StageSlotImpl { modifier, mode ->
      val key = remember { Any() }
      DisposableEffect(key) { onDispose { removeSlot(key) } }
      Box(modifier.onGloballyPositioned { coords -> updateSlot(key, coords.boundsInRoot(), mode) })
    }

  private fun updateSlot(key: Any, bounds: Rect, mode: StageMode) {
    val next = Slot(bounds, mode)
    if (slots[key] == next) return
    slots.remove(key)
    slots[key] = next // 最后出现的那块优先
    apply()
  }

  private fun removeSlot(key: Any) {
    if (slots.remove(key) != null) apply()
  }

  private fun apply() {
    val slot = slots.values.lastOrNull()?.takeIf { it.bounds.width >= 1f && it.bounds.height >= 1f }
    val params = host.layoutParams as? FrameLayout.LayoutParams ?: FrameLayout.LayoutParams(0, 0)
    if (slot == null) {
      host.mode = StageHost.Mode.COVERED
      host.translationZ = BEHIND
      setBounds(params, FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT, 0, 0)
      return
    }
    host.mode = if (slot.mode == StageMode.INTERACTIVE) StageHost.Mode.INTERACTIVE else StageHost.Mode.VIEW_ONLY
    host.translationZ = FRONT
    setBounds(
      params,
      slot.bounds.width.roundToInt(),
      slot.bounds.height.roundToInt(),
      slot.bounds.left.roundToInt(),
      slot.bounds.top.roundToInt(),
    )
  }

  private fun setBounds(params: FrameLayout.LayoutParams, width: Int, height: Int, left: Int, top: Int) {
    if (params.width == width && params.height == height && params.leftMargin == left && params.topMargin == top && host.layoutParams != null) return
    params.width = width
    params.height = height
    params.leftMargin = left
    params.topMargin = top
    host.layoutParams = params
    if (host.visibility != View.VISIBLE) host.visibility = View.VISIBLE
  }

  private companion object {
    const val BEHIND = -10f
    const val FRONT = 10f
  }
}

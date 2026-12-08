package app.sparkkeeper.web

import android.content.Context
import android.graphics.RectF
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 承载 WebView 的容器。
 *
 * 页面按 1366 CSS 像素宽的"桌面窗口"布局（WebSession 注入 width=1366 的 viewport），WebView 本身和容器一样大，
 * 由内核自己把页面缩小到等宽显示、自己处理双指缩放——和 Chrome 的"桌面版网站"一样。
 *
 * 以前的做法是把 WebView 按 1366dp 摆好再用 View 变换整体缩小。那样 WebView 有三千多像素宽，
 * 真机上内核的图块内存放不下，没画好的区域会一闪一闪地露出黑块。现在 WebView 只有屏幕那么大，没有这个问题。
 */
class StageHost(context: Context) : FrameLayout(context) {
  enum class Mode {
    /** 被界面盖住，不接收触摸 */
    COVERED,

    /** 直接操作网页（点按、输入、双指缩放、拖动都交给 WebView） */
    INTERACTIVE,

    /** 只看不操作：单指拖动、双指缩放，不会点到网页里的东西 */
    VIEW_ONLY,
  }

  companion object {
    const val STAGE_WIDTH_CSS = 1366

    /** 缩放上限：1 CSS 像素最多放大到 1.6 个 dp */
    private const val MAX_DP_PER_CSS = 1.6f
  }

  var mode: Mode = Mode.COVERED
    set(value) {
      if (field == value) return
      field = value
      if (childHasTouch) cancelChildTouch()
      gesturing = false
    }

  /** 用户手动缩放 / 平移过（外层据此停止自动聚焦） */
  var onUserTransform: (() -> Unit)? = null

  private val density = resources.displayMetrics.density
  private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
  private val focusMargin = 12f * density

  private var child: SkWebView? = null
  private var pendingFit = true
  private var pendingFocus: RectF? = null

  init {
    clipChildren = true
    clipToPadding = true
    isMotionEventSplittingEnabled = false
  }

  /** 当前 1 个 CSS 像素对应多少个 WebView 物理像素 */
  @Suppress("DEPRECATION")
  val pxPerCss: Float get() = child?.scale?.takeIf { it > 0f } ?: (width.toFloat() / STAGE_WIDTH_CSS)

  // ── 挂载 ──────────────────────────────────────────────────────────────

  fun attach(view: SkWebView) {
    if (child === view && view.parent === this) return
    detach()
    (view.parent as? ViewGroup)?.removeView(view)
    addView(view, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    child = view
    view.onPageScale = { if (pendingFit) post { fitWidth(animate = false) } }
    if (width > 0 && height > 0) fitWidth(animate = false) else pendingFit = true
  }

  fun detach() {
    val view = child ?: return
    child = null
    childHasTouch = false
    gesturing = false
    view.onPageScale = null
    if (view.parent === this) removeView(view)
  }

  override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
    super.onSizeChanged(w, h, oldw, oldh)
    if (w <= 0 || h <= 0) return
    val focus = pendingFocus
    when {
      focus != null -> {
        pendingFocus = null
        post { focusOn(focus, animate = false) }
      }
      pendingFit || oldw <= 0 || oldh <= 0 || w != oldw -> post { fitWidth(animate = false) }
    }
  }

  // ── 缩放 / 平移（都交给内核） ─────────────────────────────────────────

  private fun minPx(): Float = width.toFloat() / STAGE_WIDTH_CSS

  private fun maxPx(): Float = max(MAX_DP_PER_CSS * density, minPx())

  /** 缩放到 [targetPx]，再把页面的 (cssX, cssY) 放到容器的 (atX, atY)。缩放由内核异步完成，滚动等它生效后再做。 */
  private fun zoomAndScroll(targetPx: Float, cssX: Float, cssY: Float, atX: Float, atY: Float) {
    val view = child ?: return
    val target = targetPx.coerceIn(minPx(), maxPx())
    val factor = (target / pxPerCss).coerceIn(0.01f, 100f)
    if (abs(factor - 1f) > 0.01f) view.zoomBy(factor)
    var tries = 0
    fun scrollWhenReady() {
      val now = pxPerCss
      if (abs(now - target) / target > 0.02f && tries++ < 10) {
        postDelayed({ scrollWhenReady() }, 32)
        return
      }
      view.scrollTo(max(0f, cssX * now - atX).roundToInt(), max(0f, cssY * now - atY).roundToInt())
    }
    post { scrollWhenReady() }
  }

  /** 缩放到正好和容器等宽，贴顶 */
  @Suppress("UNUSED_PARAMETER")
  fun fitWidth(animate: Boolean = true) {
    pendingFocus = null
    if (width <= 0 || height <= 0 || child == null) {
      pendingFit = true
      return
    }
    pendingFit = false
    zoomAndScroll(minPx(), 0f, 0f, 0f, 0f)
  }

  /** 缩放平移到让这个页面区域（CSS 像素）左右留一点边、尽量填满容器宽度、居中靠上 */
  @Suppress("UNUSED_PARAMETER")
  fun focusOn(rectCss: RectF, animate: Boolean = true) {
    if (width <= 0 || height <= 0 || child == null) {
      pendingFocus = RectF(rectCss)
      return
    }
    pendingFit = false
    val s = ((width - 2 * focusMargin) / max(1f, rectCss.width())).coerceIn(minPx(), maxPx())
    val w = rectCss.width() * s
    val h = rectCss.height() * s
    val atX = (width - w) / 2f
    val atY = if (h + 2 * focusMargin <= height) (height - h) / 3f else focusMargin
    zoomAndScroll(s, rectCss.left, rectCss.top, atX, atY)
  }

  /** 最小幅度滚动，让这个区域落在容器可视范围内（软键盘弹出后跟随输入框） */
  fun ensureVisible(rectCss: RectF) {
    val view = child ?: return
    if (width <= 0 || height <= 0) return
    val shown = mapToHost(rectCss)
    val pad = min(focusMargin, min(width, height) / 8f)
    var dx = 0f
    var dy = 0f
    if (shown.left < pad || shown.width() > width - 2 * pad) dx = shown.left - pad else if (shown.right > width - pad) dx = shown.right - (width - pad)
    if (shown.top < pad || shown.height() > height - 2 * pad) dy = shown.top - pad else if (shown.bottom > height - pad) dy = shown.bottom - (height - pad)
    if (dx == 0f && dy == 0f) return
    view.scrollTo(max(0, view.scrollX + dx.roundToInt()), max(0, view.scrollY + dy.roundToInt()))
  }

  /** 页面里的一个区域（CSS 像素，相对页面左上角）现在落在容器的什么位置（容器像素） */
  fun mapToHost(rectCss: RectF): RectF {
    val view = child ?: return RectF()
    val s = pxPerCss
    return RectF(rectCss.left * s - view.scrollX, rectCss.top * s - view.scrollY, rectCss.right * s - view.scrollX, rectCss.bottom * s - view.scrollY)
  }

  // ── 触摸 ──────────────────────────────────────────────────────────────

  private var childHasTouch = false
  private var gesturing = false
  private var dragging = false
  private var downX = 0f
  private var downY = 0f
  private var lastX = 0f
  private var lastY = 0f
  private var lastSpan = 0f
  private var lastCount = 0
  private var reported = false

  override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
    val action = ev.actionMasked
    when (mode) {
      Mode.COVERED -> return false
      Mode.VIEW_ONLY -> {
        if (action == MotionEvent.ACTION_DOWN) {
          gesturing = true
          dragging = false
          lastCount = 0
          downX = ev.x
          downY = ev.y
        }
        if (gesturing) viewOnlyGesture(ev)
        return true
      }
      Mode.INTERACTIVE -> {
        // 全部交给 WebView（点按、输入、拖动、双指缩放都由内核处理）；只记一下用户有没有自己动过画面
        if (action == MotionEvent.ACTION_DOWN) {
          reported = false
          downX = ev.x
          downY = ev.y
        }
        if (!reported && (action == MotionEvent.ACTION_POINTER_DOWN || (action == MotionEvent.ACTION_MOVE && (abs(ev.x - downX) > touchSlop || abs(ev.y - downY) > touchSlop)))) {
          reported = true
          onUserTransform?.invoke()
        }
        childHasTouch = action != MotionEvent.ACTION_UP && action != MotionEvent.ACTION_CANCEL
        super.dispatchTouchEvent(ev)
        return true
      }
    }
  }

  private fun cancelChildTouch() {
    if (!childHasTouch) return
    childHasTouch = false
    val cancel = MotionEvent.obtain(0L, android.os.SystemClock.uptimeMillis(), MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
    super.dispatchTouchEvent(cancel)
    cancel.recycle()
  }

  /** 只看模式：自己处理拖动和双指缩放，不把触摸交给网页 */
  private fun viewOnlyGesture(ev: MotionEvent) {
    val view = child ?: return
    val action = ev.actionMasked
    if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
      gesturing = false
      return
    }
    val skip = if (action == MotionEvent.ACTION_POINTER_UP) ev.actionIndex else -1
    var count = 0
    var fx = 0f
    var fy = 0f
    for (i in 0 until ev.pointerCount) {
      if (i == skip) continue
      fx += ev.getX(i)
      fy += ev.getY(i)
      count++
    }
    if (count == 0) return
    fx /= count
    fy /= count
    var span = 0f
    if (count >= 2) {
      for (i in 0 until ev.pointerCount) if (i != skip) span += hypot(ev.getX(i) - fx, ev.getY(i) - fy)
      span /= count
    }
    if (count != lastCount || action != MotionEvent.ACTION_MOVE) {
      lastCount = count
      lastX = fx
      lastY = fy
      lastSpan = span
      return
    }
    if (count == 1 && !dragging) {
      if (abs(fx - downX) < touchSlop && abs(fy - downY) < touchSlop) return
      dragging = true
      lastX = fx
      lastY = fy
      return
    }
    if (count >= 2 && lastSpan > 1f && span > 1f && abs(span - lastSpan) > 1f) {
      val target = (pxPerCss * span / lastSpan).coerceIn(minPx(), maxPx())
      val factor = target / pxPerCss
      if (abs(factor - 1f) > 0.005f) view.zoomBy(factor.coerceIn(0.01f, 100f))
      lastSpan = span
    }
    val dx = (lastX - fx).roundToInt()
    val dy = (lastY - fy).roundToInt()
    if (dx != 0 || dy != 0) view.scrollBy(dx, dy)
    lastX = fx
    lastY = fy
    onUserTransform?.invoke()
  }
}

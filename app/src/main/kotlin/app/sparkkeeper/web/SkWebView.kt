package app.sparkkeeper.web

import android.content.Context
import android.graphics.Rect
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.webkit.WebView

/**
 * WebView 子类，只多一个开关：imeEnabled=false 时不创建输入法连接，
 * 自动发送时点输入框不会弹出软键盘；登录时设为 true 让用户能打字。
 *
 * 光让 onCreateInputConnection 返回 null 挡不住软键盘：内核在输入框被点到时直接调 InputMethodManager.showSoftInput，
 * 系统对"没有输入法连接的焦点视图"照样会把键盘弹出来（Android 16 模拟器上实测，给窗口加 FLAG_ALT_FOCUSABLE_IM 也挡不住）。
 * 系统只接受"当前持有焦点的视图"发起的弹键盘请求，所以 imeEnabled=false 时本视图干脆不接受 Android 视图焦点：
 * 弹键盘的请求会被系统忽略，也不会把焦点从 App 自己的界面上抢走。触摸、按键、脚本都是直接投递给本视图的，不依赖视图焦点。
 * 代价是页面认为自己所在的窗口不在前台（document.hasFocus() 为 false，元素不触发 focus 事件）。
 *
 * 注意：这里不能有 init 块去调任何 WebView 方法——多 Profile 要求 setProfile 是构造后的第一个调用。
 */
class SkWebView(context: Context) : WebView(context) {
  /** 内核改了页面缩放（StageHost 用来在页面第一次排好版后等宽显示） */
  internal var onPageScale: (() -> Unit)? = null

  var imeEnabled: Boolean = false
    set(value) {
      if (field == value) return
      field = value
      if (value) {
        if (isAttachedToWindow) inputMethodManager()?.restartInput(this)
      } else {
        // 关掉时把已有的焦点和键盘都放掉
        inputMethodManager()?.hideSoftInputFromWindow(windowToken, 0)
        if (isFocused) clearFocus()
      }
    }

  override fun requestFocus(direction: Int, previouslyFocusedRect: Rect?): Boolean =
    if (imeEnabled) super.requestFocus(direction, previouslyFocusedRect) else false

  /**
   * 不管 imeEnabled，临时把视图焦点拿过来（WebSession.commitText 用：内核只在页面有焦点时才处理输入法提交的文字）。
   * 用完要调 [dropFocus]。
   */
  internal fun grabFocus(): Boolean = isFocused || super.requestFocus(FOCUS_DOWN, null)

  /** 放掉 [grabFocus] 拿到的焦点；万一这期间键盘被叫出来了也一并收起 */
  internal fun dropFocus() {
    if (imeEnabled) return
    inputMethodManager()?.hideSoftInputFromWindow(windowToken, 0)
    if (isFocused) clearFocus()
  }

  override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? =
    if (imeEnabled) super.onCreateInputConnection(outAttrs) else null

  override fun onCheckIsTextEditor(): Boolean = imeEnabled && super.onCheckIsTextEditor()

  /** 绕过 imeEnabled 直接向内核要一个输入法连接，给 WebSession.commitText 兜底用；页面里没有聚焦的可编辑元素时为 null */
  internal fun rawInputConnection(): InputConnection? = super.onCreateInputConnection(EditorInfo())

  private fun inputMethodManager(): InputMethodManager? = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
}

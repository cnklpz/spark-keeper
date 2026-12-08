package app.sparkkeeper.web

import java.net.URI

/**
 * 驱动哪个页面。
 * demo=true 时所有网络请求都不出手机：chatUrl 命中时返回 assets/demo/chat.html，其余请求一律返回空响应。
 */
data class ChatConfig(val chatUrl: String, val demo: Boolean) {
  /** 例如 https://www.douyin.com */
  val origin: String = URI(chatUrl).let { "${it.scheme}://${it.rawAuthority}" }

  companion object {
    val REAL = ChatConfig("https://www.douyin.com/chat?isPopup=1", demo = false)

    /** 演示 / 测试用：域名是保留的 .invalid，不会和抖音的 cookie 混在一起 */
    fun demo(query: String = "n=16&names=demo&login=0") = ChatConfig("https://demo.sparkkeeper.invalid/chat?$query", demo = true)
  }
}

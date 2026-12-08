package app.sparkkeeper.web

import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.webkit.Profile
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewFeature

/** 每个账号一套独立的 cookie / 本地存储（androidx.webkit 的 Profile，多账号的基础） */
object WebProfiles {
  private const val TAG = "SkWeb"
  private const val PREFIX = "sk-account-"

  fun multiProfileSupported(): Boolean = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

  /** 不支持多 Profile 时所有账号都用默认 Profile（上层会限制只能有一个账号） */
  fun nameFor(accountId: Long): String = if (multiProfileSupported()) "$PREFIX$accountId" else Profile.DEFAULT_PROFILE_NAME

  /** 该账号的 cookie 存储 */
  internal fun cookieManager(accountId: Long): CookieManager =
    if (multiProfileSupported()) ProfileStore.getInstance().getOrCreateProfile(nameFor(accountId)).cookieManager
    else CookieManager.getInstance()

  /**
   * 删除账号时清掉它的登录数据。还在用这个 Profile 的会话会先被销毁。
   *
   * 内核的限制：Profile 只要在本进程里被加载过（哪怕 WebView 已经全部销毁），deleteProfile 就会抛 IllegalStateException，
   * 要到下次进程启动才能真正删掉。所以这里删不掉时退而清空它的 cookie 和网页存储（登录态立即失效），
   * 残留的空 Profile 由 [purgeOrphans] 在下次启动时清理。
   */
  fun delete(accountId: Long, demoOrigin: String? = null) {
    WebSession.destroyAllFor(accountId)
    if (!multiProfileSupported()) {
      // 老 WebView 所有账号共用一份 cookie。删演示账号时只清演示域名的，不能把真实账号的登录一起清掉
      if (demoOrigin != null) {
        expireCookies(CookieManager.getInstance(), demoOrigin)
        WebStorage.getInstance().deleteOrigin(demoOrigin)
        return
      }
      CookieManager.getInstance().apply { removeAllCookies(null); flush() }
      WebStorage.getInstance().deleteAllData()
      return
    }
    val name = nameFor(accountId)
    val store = ProfileStore.getInstance()
    if (name !in store.allProfileNames) return
    try {
      if (store.deleteProfile(name)) return
    } catch (e: IllegalStateException) {
      Log.i(TAG, "Profile $name 已在本进程加载过，改为清空数据：${e.message}")
    }
    val profile = store.getProfile(name) ?: return
    profile.cookieManager.apply { removeAllCookies(null); flush() }
    profile.webStorage.deleteAllData()
  }

  /** 把某个站点下能读到的 cookie 都设成已过期 */
  private fun expireCookies(cm: CookieManager, origin: String) {
    val names = cm.getCookie(origin).orEmpty().split(';').map { it.substringBefore('=').trim() }.filter { it.isNotEmpty() }
    for (n in names) cm.setCookie(origin, "$n=; Max-Age=0; Path=/")
    cm.flush()
  }

  /**
   * 删除不属于任何现存账号的 Profile。要在进程启动后、创建任何 WebView 之前调用（此时 Profile 都还没加载，能真正删除）。
   * 返回删掉的个数。
   */
  fun purgeOrphans(keepAccountIds: Set<Long>): Int {
    if (!multiProfileSupported()) return 0
    val keep = keepAccountIds.map { nameFor(it) }.toSet()
    val store = ProfileStore.getInstance()
    var removed = 0
    for (name in store.allProfileNames) {
      if (!name.startsWith(PREFIX) || name in keep) continue
      try {
        if (store.deleteProfile(name)) removed++
      } catch (e: IllegalStateException) {
        Log.i(TAG, "Profile $name 正在使用，留到下次启动再删")
      }
    }
    return removed
  }
}

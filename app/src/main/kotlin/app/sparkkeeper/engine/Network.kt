package app.sparkkeeper.engine

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/** 手机当前是否有能上网的网络 */
object Network {
  fun online(context: Context): Boolean {
    val cm = context.getSystemService(ConnectivityManager::class.java) ?: return true
    val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return false) ?: return false
    return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
  }

  /** 等到有网或超时。返回最后是否有网 */
  suspend fun awaitOnline(context: Context, timeoutMs: Long = 60_000): Boolean {
    if (online(context)) return true
    return withTimeoutOrNull(timeoutMs) {
      while (!online(context)) delay(1_000)
      true
    } ?: false
  }
}

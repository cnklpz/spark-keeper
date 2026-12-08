package app.sparkkeeper.core

import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * 一言（hitokoto.cn）：随机取一句话。分类只要文学、诗词、网易云、哲学，长度不超过 30 字，适合当私信。
 * 拿不到（断网、接口挂了、超时）时返回 null，调用方用内置句子代替，不影响发送。
 */
object Hitokoto {
  const val URL_DEFAULT = "https://v1.hitokoto.cn/?encode=json&max_length=30&c=d&c=i&c=j&c=k"

  suspend fun fetch(url: String = URL_DEFAULT, timeoutMs: Int = 5_000): String? =
    withContext(Dispatchers.IO) {
      try {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
          conn.connectTimeout = timeoutMs
          conn.readTimeout = timeoutMs
          conn.setRequestProperty("Accept", "application/json")
          if (conn.responseCode !in 200..299) return@withContext null
          val text = conn.inputStream.bufferedReader().use { it.readText() }
          parse(text)
        } finally {
          conn.disconnect()
        }
      } catch (e: Exception) {
        null
      }
    }

  /** 取出句子，去掉首尾空白；空的或超长的（接口没按 max_length 过滤时）算没拿到 */
  fun parse(json: String): String? {
    val s = runCatching { JSONObject(json).optString("hitokoto") }.getOrNull()?.trim().orEmpty()
    return s.takeIf { it.isNotEmpty() && it.length <= 60 }
  }
}

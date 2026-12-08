package app.sparkkeeper.engine

import android.content.Context
import app.sparkkeeper.BuildConfig
import app.sparkkeeper.web.ImApi
import java.io.File

/**
 * 只在调试版生效的故障注入，用来在真机上测自动重试和单个重试：
 * adb shell run-as app.sparkkeeper sh -c 'echo N > files/debug_fail_sends' 写一个数字 N，
 * 接下来 N 次私信接口请求会像断网一样直接失败（请求不发出去），每用掉一次减一。
 * 发布版里 wrap 原样返回，不读文件。
 */
object DebugFaults {
  fun wrap(context: Context, transport: ImApi.Transport): ImApi.Transport {
    if (!BuildConfig.DEBUG) return transport
    val file = File(context.filesDir, "debug_fail_sends")
    return object : ImApi.Transport {
      override suspend fun request(url: String, body: ByteArray?): ImApi.Raw {
        if (body != null && url.contains("imapi.douyin.com")) {
          val left = runCatching { file.readText().trim().toInt() }.getOrDefault(0)
          if (left > 0) {
            file.writeText((left - 1).toString())
            throw ImApi.ConnectFailedException("模拟断网（调试）", java.net.UnknownHostException("Unable to resolve host \"imapi.douyin.com\""))
          }
        }
        return transport.request(url, body)
      }
    }
  }
}

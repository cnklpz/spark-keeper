package app.sparkkeeper.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdaterTest {
  @Test
  fun 版本号按数字比较() {
    assertTrue(Updater.isNewer("1.1.0", "1.0.7"))
    assertTrue(Updater.isNewer("v1.10.0", "1.9.9"))
    assertTrue(Updater.isNewer("2", "1.9.9"))
    assertFalse(Updater.isNewer("1.0.7", "1.0.7"))
    assertFalse(Updater.isNewer("1.0", "1.0.0"))
    assertFalse(Updater.isNewer("1.0.6", "1.0.7"))
    assertFalse(Updater.isNewer("1.1.0-beta", "1.1.0"))
    assertEquals(0, Updater.compare("V1.2.3", "1.2.3"))
  }

  private fun release(tag: String = "v1.1.0", assets: String = """[{"name":"spark-keeper-1.1.0.apk","size":1500000,"browser_download_url":"https://github.com/x/y/releases/download/v1.1.0/spark-keeper-1.1.0.apk"}]""", extra: String = "") =
    """{"tag_name":"$tag","name":"火花管家 1.1.0","body":"## 更新\n- 自动重试","html_url":"https://github.com/x/y/releases/tag/v1.1.0","assets":$assets$extra}"""

  @Test
  fun 解析最新发布() {
    val r = Updater.parse(release())!!
    assertEquals("1.1.0", r.version)
    assertEquals(1500000L, r.size)
    assertTrue(r.apkUrl.endsWith("spark-keeper-1.1.0.apk"))
    assertEquals("https://github.com/x/y/releases/tag/v1.1.0", r.pageUrl)
  }

  @Test
  fun 只挑apk附件() {
    val assets = """[{"name":"checksums.txt","size":10,"browser_download_url":"https://a/c.txt"},{"name":"app.APK","size":7,"browser_download_url":"https://a/app.APK"}]"""
    assertEquals("https://a/app.APK", Updater.parse(release(assets = assets))!!.apkUrl)
  }

  @Test
  fun 不能用的发布返回null() {
    assertNull(Updater.parse(release(assets = "[]")))
    assertNull(Updater.parse(release(tag = "")))
    assertNull(Updater.parse(release(tag = "latest")))
    assertNull(Updater.parse(release(extra = ""","prerelease":true""")))
    assertNull(Updater.parse(release(extra = ""","draft":true""")))
    assertNull(Updater.parse("<html>rate limited</html>"))
    val http = """[{"name":"a.apk","size":1,"browser_download_url":"http://127.0.0.1/a.apk"}]"""
    assertNull("正式检查只认 https", Updater.parse(release(assets = http)))
    assertEquals("http://127.0.0.1/a.apk", Updater.parse(release(assets = http), allowHttp = true)!!.apkUrl)
  }

  @Test
  fun 更新说明去掉markdown记号() {
    assertEquals("更新\n· 自动重试\n· 修复 days", Updater.plainNotes("## 更新\r\n- 自动重试\r\n* 修复 `days`"))
    assertEquals("a\n\nb", Updater.plainNotes("a\n\n\n\nb"))
    assertTrue(Updater.plainNotes("长".repeat(2000), max = 100).endsWith("…"))
  }
}

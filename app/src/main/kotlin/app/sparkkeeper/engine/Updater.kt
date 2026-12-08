package app.sparkkeeper.engine

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import app.sparkkeeper.BuildConfig
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * 应用内更新：查 GitHub Releases 最新的正式版，有新版本就下载里面的 APK，校验后交给系统安装器。
 * 系统安装器本身也会拒绝签名不同的覆盖安装；这里先查一遍，是为了给出能看懂的原因。
 */
object Updater {
  const val REPO = "cnklpz/spark-keeper"
  const val LATEST_URL = "https://api.github.com/repos/$REPO/releases/latest"
  const val RELEASES_PAGE = "https://github.com/$REPO/releases"

  data class Release(val version: String, val notes: String, val apkUrl: String, val size: Long, val pageUrl: String)

  // ── 纯函数（单元测试覆盖） ──

  /** 版本号比较："1.10.0" > "1.9.3"，前缀 v 和 -beta 这类后缀不影响数字部分；缺的段按 0 算 */
  fun compare(a: String, b: String): Int {
    fun parts(v: String) = v.trim().removePrefix("v").removePrefix("V").substringBefore('-').substringBefore('+').split('.').map { it.toIntOrNull() ?: 0 }
    val x = parts(a)
    val y = parts(b)
    for (i in 0 until maxOf(x.size, y.size)) {
      val d = x.getOrElse(i) { 0 }.compareTo(y.getOrElse(i) { 0 })
      if (d != 0) return d
    }
    return 0
  }

  fun isNewer(remote: String, current: String) = compare(remote, current) > 0

  /**
   * 解析 releases/latest 的返回。没有 APK 附件、版本号为空、草稿或预发布、下载地址不是 https 时返回 null。
   * [allowHttp] 只给调试版的本地测试用。
   */
  fun parse(json: String, allowHttp: Boolean = false): Release? =
    runCatching {
        val o = JSONObject(json)
        if (o.optBoolean("draft") || o.optBoolean("prerelease")) return null
        val version = o.optString("tag_name").trim().removePrefix("v").removePrefix("V")
        if (version.isEmpty() || version.none { it.isDigit() }) return null
        val assets = o.optJSONArray("assets") ?: return null
        var url: String? = null
        var size = 0L
        for (i in 0 until assets.length()) {
          val a = assets.getJSONObject(i)
          if (a.optString("name").endsWith(".apk", ignoreCase = true)) {
            url = a.optString("browser_download_url")
            size = a.optLong("size")
            break
          }
        }
        val ok = url != null && (url.startsWith("https://") || (allowHttp && url.startsWith("http://")))
        if (!ok) return null
        Release(version, o.optString("body").trim(), url!!, size, o.optString("html_url").ifBlank { RELEASES_PAGE })
      }
      .getOrNull()

  /** 更新说明里的 Markdown 记号去掉一些，界面里按纯文本显示 */
  fun plainNotes(body: String, max: Int = 1200): String {
    val text =
      body
        .replace("\r\n", "\n")
        .lines()
        .joinToString("\n") { line -> line.replace(Regex("^#{1,6}\\s*"), "").replace(Regex("^\\s*[-*]\\s+"), "· ").replace("**", "").replace("`", "") }
        .replace(Regex("\n{3,}"), "\n\n")
        .trim()
    return if (text.length <= max) text else text.take(max).trimEnd() + "…"
  }

  // ── 联网 ──

  /** 调试版可以在 files/debug_update_url 里写一个地址，代替 GitHub 接口做本地测试；发布版不读 */
  private fun latestUrl(context: Context): Pair<String, Boolean> {
    if (BuildConfig.DEBUG) {
      val f = File(context.filesDir, "debug_update_url")
      val u = runCatching { f.readText().trim() }.getOrNull()
      if (!u.isNullOrEmpty()) return u to true
    }
    return LATEST_URL to false
  }

  /** 查最新版本。返回 null 表示没有可用的发布；网络错误抛 IOException，带中文原因 */
  suspend fun fetchLatest(context: Context): Release? =
    withContext(Dispatchers.IO) {
      val (url, debug) = latestUrl(context)
      val conn = open(url)
      try {
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        when (val code = conn.responseCode) {
          200 -> parse(conn.inputStream.bufferedReader().use { it.readText() }, allowHttp = debug)
          404 -> null
          403, 429 -> throw IOException("GitHub 暂时限制了查询次数，过一会儿再试")
          else -> throw IOException("GitHub 返回 HTTP $code")
        }
      } catch (e: IOException) {
        throw IOException(readable(e), e)
      } finally {
        conn.disconnect()
      }
    }

  /** 下载到 cache/updates/，[onProgress] 给 0..1（不知道总大小时给 null）。大小对不上时删掉文件并报错 */
  suspend fun download(context: Context, release: Release, onProgress: (Float?) -> Unit): File =
    withContext(Dispatchers.IO) {
      val dir = File(context.cacheDir, "updates").apply { mkdirs() }
      dir.listFiles()?.forEach { it.delete() }
      val target = File(dir, "spark-keeper-${release.version}.apk")
      val part = File(dir, target.name + ".part")
      val conn = open(release.apkUrl, readTimeoutMs = 30_000)
      try {
        if (conn.responseCode !in 200..299) throw IOException("下载失败：HTTP ${conn.responseCode}")
        val total = conn.contentLengthLong.takeIf { it > 0 } ?: release.size.takeIf { it > 0 }
        var got = 0L
        var lastReport = -1
        conn.inputStream.use { input ->
          part.outputStream().use { out ->
            val buf = ByteArray(64 * 1024)
            while (true) {
              coroutineContext.ensureActive()
              val n = input.read(buf)
              if (n < 0) break
              out.write(buf, 0, n)
              got += n
              val pct = if (total != null) (got * 100 / total).toInt() else -1
              if (pct != lastReport) {
                lastReport = pct
                onProgress(if (total != null) got.toFloat() / total else null)
              }
            }
          }
        }
        if (release.size > 0 && got != release.size) throw IOException("下载的文件不完整（$got / ${release.size} 字节），请重试")
        if (!part.renameTo(target)) throw IOException("保存安装包失败")
        target
      } catch (e: IOException) {
        throw IOException(readable(e), e)
      } finally {
        // 失败、取消都会走到这里：没改名成功的半截文件一律删掉
        if (part.exists()) part.delete()
        conn.disconnect()
      }
    }

  private fun open(url: String, readTimeoutMs: Int = 15_000): HttpURLConnection =
    (URL(url).openConnection() as HttpURLConnection).apply {
      connectTimeout = 15_000
      readTimeout = readTimeoutMs
      instanceFollowRedirects = true
      setRequestProperty("User-Agent", "SparkKeeper/${BuildConfig.VERSION_NAME} (Android)")
    }

  private fun readable(e: IOException): String {
    val m = e.message.orEmpty()
    return when {
      m.contains("GitHub") || m.contains("下载") || m.contains("安装包") -> m
      else -> app.sparkkeeper.web.ImApi.networkReason(e)
    }
  }

  // ── 校验和安装 ──

  /** 检查下载的安装包：包名一致、版本更新、签名和已安装的相同。没问题返回 null，否则返回原因 */
  fun verify(context: Context, file: File): String? {
    val pm = context.packageManager
    @Suppress("DEPRECATION")
    val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
    val archive = pm.getPackageArchiveInfo(file.path, flags) ?: return "下载的文件不是有效的安装包，请重试"
    if (archive.packageName != context.packageName) return "安装包不是火花管家，已停止安装"
    // 下面任何一项读不到都按校验失败处理，不放行
    val installed = runCatching { pm.getPackageInfo(context.packageName, flags) }.getOrNull() ?: return "读不到现在装的版本信息，已停止安装"
    if (PackageInfoCompat.getLongVersionCode(archive) <= PackageInfoCompat.getLongVersionCode(installed)) return "安装包的版本不比现在的新"
    val installedNow = signers(installed, current = true)
    val archiveNow = signers(archive, current = true)
    if (installedNow.isEmpty() || archiveNow.isEmpty()) return "读不到安装包的签名，已停止安装"
    val ok =
      if (installedNow.size > 1 || archiveNow.size > 1) archiveNow == installedNow // 多签名：两边必须完全一样
      else installedNow.all { it in archiveNow || it in signers(archive, current = false) } // 单签名：新包的签名谱系里要有现在的签名（支持轮换）
    if (!ok) {
      return "安装包的签名和现在装的不一样（比如现在装的是自己编译的版本），系统不允许直接覆盖。" +
        "想保留账号和记录，请继续用同一来源的版本；改装 GitHub 版本要先卸载，会清空这台手机上的抖音登录、好友勾选、文案和发送记录"
    }
    return null
  }

  /** 签名证书的 SHA-256。current=true 取当前签名，false 取签名谱系（含轮换前的旧证书） */
  @Suppress("DEPRECATION")
  private fun signers(info: PackageInfo, current: Boolean): Set<String> {
    val sigs =
      if (Build.VERSION.SDK_INT >= 28) {
        info.signingInfo?.let { if (it.hasMultipleSigners() || current) it.apkContentsSigners else it.signingCertificateHistory }
      } else {
        info.signatures
      }
    return sigs.orEmpty().map { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).joinToString("") { b -> "%02x".format(b) } }.toSet()
  }

  /** 能不能直接拉起安装器（Android 8+ 要用户允许"安装未知应用"） */
  fun canInstall(context: Context): Boolean = context.packageManager.canRequestPackageInstalls()

  /** 打开系统里"允许安装未知应用"的设置页 */
  fun openInstallPermission(context: Context) {
    val i = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(i) }
  }

  /** 拉起系统安装器 */
  fun install(context: Context, file: File) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val i =
      Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, "application/vnd.android.package-archive")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    context.startActivity(i)
  }

  fun openPage(context: Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
  }
}

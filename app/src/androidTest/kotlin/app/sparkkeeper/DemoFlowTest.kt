package app.sparkkeeper

import android.view.View
import android.view.ViewGroup
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.sparkkeeper.data.AccountStatus
import app.sparkkeeper.data.ItemStatus
import app.sparkkeeper.data.RunStatus
import app.sparkkeeper.host.AppViewModel
import app.sparkkeeper.ui.BrowserPhase
import app.sparkkeeper.web.SkWebView
import app.sparkkeeper.web.WebProfiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 整个 App 的端到端流程，用演示模式（内置模拟页面，不访问抖音）：
 * 添加账号 → 在网页里登录 → 自动同步好友 → 一键续火花 → 检查记录 → 不重复发 → 单独重发一个好友。
 */
@RunWith(AndroidJUnit4::class)
class DemoFlowTest {
  private val instrumentation = InstrumentationRegistry.getInstrumentation()
  private val context = instrumentation.targetContext

  private fun waitUntil(label: String, timeoutMs: Long, check: () -> Boolean) {
    val deadline = System.currentTimeMillis() + timeoutMs
    while (System.currentTimeMillis() < deadline) {
      var ok = false
      instrumentation.runOnMainSync { ok = check() }
      if (ok) return
      Thread.sleep(300)
    }
    throw AssertionError("等待超时：$label")
  }

  private fun findWebView(view: View): SkWebView? {
    if (view is SkWebView) return view
    if (view is ViewGroup) for (i in 0 until view.childCount) findWebView(view.getChildAt(i))?.let { return it }
    return null
  }

  @Test
  fun 演示模式完整流程() {
    // 干净的演示数据：演示库里第一个账号的编号是 1000001
    context.deleteDatabase("spark-demo.db")
    // 跑完把设置原样还回去：在已经登录真实账号的手机上跑测试，不能留下演示模式和 1 秒间隔
    val prefs = context.getSharedPreferences("settings", 0)
    val backup = prefs.all.toMap()
    try {
      demoFlow(prefs)
    } finally {
      prefs.edit().clear().apply {
        for ((k, v) in backup) {
          when (v) {
            is Boolean -> putBoolean(k, v)
            is Int -> putInt(k, v)
            is Long -> putLong(k, v)
            is Float -> putFloat(k, v)
            is String -> putString(k, v)
            is Set<*> -> putStringSet(k, v.filterIsInstance<String>().toSet())
          }
        }
      }.commit()
    }
  }

  private fun demoFlow(prefs: android.content.SharedPreferences) {
    prefs
      .edit()
      .clear()
      .putBoolean("demoMode", true)
      .putBoolean("introSeen", true)
      .putInt("sendDelayMinSec", 1)
      .putInt("sendDelayMaxSec", 1)
      .commit()

    ActivityScenario.launch(MainActivity::class.java).use { scenario ->
      lateinit var model: AppViewModel
      scenario.onActivity { activity ->
        WebProfiles.delete(1_000_001)
        model = ViewModelProvider(activity)[AppViewModel::class.java]
      }
      waitUntil("数据读完", 10_000) { !model.state.value.loading }

      // 添加账号后自动打开登录页
      instrumentation.runOnMainSync { model.addAccount("演示号") }
      waitUntil("出现登录框", 30_000) { model.state.value.browser?.phase == BrowserPhase.NEED_LOGIN }
      scenario.onActivity { activity ->
        findWebView(activity.window.decorView)!!.evaluateJavascript("document.getElementById('doLogin').click()", null)
      }
      // 登录成功 → 自动同步好友 → 自动关闭网页
      waitUntil("登录并同步完成", 90_000) {
        val s = model.state.value
        s.browser == null && s.accounts.singleOrNull()?.let { it.account.status == AccountStatus.ACTIVE && it.friendTotal == 16 } == true
      }
      val account = model.state.value.accounts.single()
      assertEquals("有火花的 6 个好友默认勾选", 6, account.friendEnabled)

      // 一键续火花
      instrumentation.runOnMainSync { model.startRun() }
      waitUntil("开始发送", 10_000) { model.state.value.run != null }
      waitUntil("发送完成", 300_000) { model.state.value.run == null && model.state.value.runs.isNotEmpty() }
      val after = model.state.value.accounts.single()
      assertEquals(6, after.sentToday)
      assertEquals(0, after.failedToday)
      val run = model.state.value.runs.first()
      assertEquals(RunStatus.SUCCESS, run.status)
      assertEquals(6, run.ok)

      // 今天都发过了：不会重复发
      instrumentation.runOnMainSync { model.startRun() }
      Thread.sleep(1500)
      assertEquals(1, model.state.value.runs.size)

      // 单独给一个好友重发
      val friendId = kotlinx.coroutines.runBlocking { model.repo.read { db -> db.friends(account.account.id).first { it.enabled }.id } }
      instrumentation.runOnMainSync { model.sendToFriends(account.account.id, listOf(friendId)) }
      waitUntil("单独重发完成", 120_000) { model.state.value.run == null && model.state.value.runs.size == 2 }
      val resend = model.state.value.runs.first()
      assertEquals(RunStatus.SUCCESS, resend.status)
      val items = kotlinx.coroutines.runBlocking { model.runItems(resend.id) }
      assertEquals(listOf(ItemStatus.SENT), items.map { it.status })
      assertTrue(items.single().message.isNotBlank())
    }
  }
}

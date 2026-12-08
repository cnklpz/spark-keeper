package app.sparkkeeper.web

import android.graphics.RectF
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.view.inputmethod.EditorInfo
import androidx.activity.ComponentActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.sparkkeeper.data.SparkState
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 对着 assets/demo/chat.html（模拟抖音私信页的结构）在真机 / 模拟器的 WebView 里跑：
 * 页面状态、会话扫描、切换、输入、发送校验、多账号隔离、软键盘、舞台缩放。
 * 用例从桌面版 server/douyin/chat.test.ts 移植。这只能证明程序逻辑和 WebView 行为正确；
 * 真实页面的选择器是否仍然有效，要用真实账号跑过才知道。
 */
@RunWith(AndroidJUnit4::class)
class ChatDriverTest {
  private companion object {
    const val TAG = "SkWebTest"
    const val A = 990_001L
    const val B = 990_002L
  }

  private lateinit var scenario: ActivityScenario<ComponentActivity>
  private lateinit var activity: ComponentActivity
  private lateinit var host: StageHost
  private val sessions = ArrayList<WebSession>()

  @Before
  fun setUp() {
    // 屏幕要亮着且没有锁屏，窗口才有焦点（按键事件要靠它）
    val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
    automation.executeShellCommand("input keyevent KEYCODE_WAKEUP").close()
    automation.executeShellCommand("wm dismiss-keyguard").close()
    scenario = ActivityScenario.launch(ComponentActivity::class.java)
    scenario.onActivity {
      activity = it
      host = StageHost(it)
      host.mode = StageHost.Mode.INTERACTIVE
      it.setContentView(host)
      // 每个用例都从"没有登录数据"开始
      WebProfiles.delete(A)
      WebProfiles.delete(B)
    }
  }

  @After
  fun tearDown() {
    scenario.onActivity { sessions.forEach { s -> s.destroy() } }
    scenario.close()
  }

  // ── 工具 ──────────────────────────────────────────────────────────────

  private fun main(timeoutMs: Long = 150_000, block: suspend CoroutineScope.() -> Unit) = runBlocking(Dispatchers.Main) { withTimeout(timeoutMs) { block() } }

  private fun newSession(query: String, accountId: Long = A): WebSession {
    val session = WebSession.create(activity, accountId, ChatConfig.demo(query))
    sessions += session
    host.attach(session.view)
    return session
  }

  /** 打开模拟页面并等它稳定（相当于桌面版测试里的 openMock） */
  private suspend fun open(query: String, accountId: Long = A): Pair<WebSession, ChatDriver> {
    val session = newSession(query, accountId)
    val driver = ChatDriver(session)
    assertEquals(PageState.READY, driver.gotoChat(15_000).state)
    return session to driver
  }

  /** 直接在页面里执行脚本（读 __sent、设 __mode 之类），不经过 __sk */
  private suspend fun js(session: WebSession, script: String): Any? =
    suspendCancellableCoroutine { cont ->
      session.view.evaluateJavascript(script) { raw ->
        val value = JSONTokener(raw ?: "null").nextValue()
        cont.resume(if (value == JSONObject.NULL) null else value)
      }
    }

  private suspend fun sentLog(session: WebSession): List<JSONObject> {
    val list = js(session, "window.__sent") as JSONArray
    return (0 until list.length()).map { list.getJSONObject(it) }
  }

  private suspend fun setMode(session: WebSession, mode: String) {
    js(session, "window.__mode = '$mode'")
  }

  private suspend fun editorText(session: WebSession): String = (js(session, "document.querySelector('[contenteditable]').innerText") as String).trim()

  private suspend fun centerOf(session: WebSession, selector: String): Pair<Double, Double> {
    val r = js(session, "(function(){var r=document.querySelector(${JSONObject.quote(selector)}).getBoundingClientRect();return {x:r.left+r.width/2,y:r.top+r.height/2}})()") as JSONObject
    return r.getDouble("x") to r.getDouble("y")
  }

  private suspend fun rectOf(session: WebSession, selector: String): RectF {
    val r = js(session, "(function(){var r=document.querySelector(${JSONObject.quote(selector)}).getBoundingClientRect();return {l:r.left,t:r.top,r:r.right,b:r.bottom}})()") as JSONObject
    return RectF(r.getDouble("l").toFloat(), r.getDouble("t").toFloat(), r.getDouble("r").toFloat(), r.getDouble("b").toFloat())
  }

  private suspend fun waitFor(timeoutMs: Long = 8_000, what: String, check: suspend () -> Boolean) {
    val deadline = SystemClock.elapsedRealtime() + timeoutMs
    while (SystemClock.elapsedRealtime() < deadline) {
      if (check()) return
      delay(150)
    }
    throw AssertionError("等待超时：$what")
  }

  private fun imeVisible(): Boolean = ViewCompat.getRootWindowInsets(host)?.isVisible(WindowInsetsCompat.Type.ime()) ?: false

  private fun target(index: Int, name: String = "好友%02d".format(index)) = SendTarget("conv:0:1:100:${2000 + index}", name)

  // ── 页面状态 ──────────────────────────────────────────────────────────

  @Test
  fun 已登录且会话列表已渲染时判定为READY() = main {
    val (session, driver) = open("n=60")
    assertEquals(PageState.READY, driver.pageState().state)
    assertTrue(session.hasSessionCookie())
    assertEquals(100, session.loadProgress.value)
    assertNull(session.mainFrameError.value)
  }

  @Test
  fun 未登录判定为LOGIN_点登录按钮后变READY并带上cookie() = main {
    val session = newSession("n=16&names=demo&login=0")
    val driver = ChatDriver(session)
    val probe = driver.gotoChat(15_000)
    assertEquals(PageState.LOGIN, probe.state)
    assertNotNull("登录面板的位置", probe.loginRect)
    assertTrue(probe.loginRect!!.width() > 100)
    assertFalse(session.hasSessionCookie())
    try {
      driver.throwIfBlocked()
      throw AssertionError("应当抛 LoginRequiredException")
    } catch (e: LoginRequiredException) {
      // 预期
    }

    val (x, y) = centerOf(session, "#doLogin")
    session.tap(x, y)
    waitFor(what = "登录后页面就绪") { driver.pageState().state == PageState.READY }
    assertTrue(session.hasSessionCookie())
    driver.throwIfBlocked()
  }

  // ── 会话列表 ──────────────────────────────────────────────────────────

  @Test
  fun 滚完虚拟列表_读到全部会话_会话ID_火花天数和群聊标记() = main {
    val (_, driver) = open("n=60")
    var lastProgress = 0
    val friends = driver.scrapeFriends { lastProgress = it }
    assertEquals(60, friends.size)
    assertEquals(60, lastProgress)
    assertEquals(60, friends.map { it.extId }.toSet().size)
    val f00 = friends.first { it.name == "好友00" }
    assertEquals("conv:0:1:100:2000", f00.extId)
    assertEquals(3, f00.streakDays)
    assertEquals(SparkState.LIT, f00.sparkState)
    assertFalse(f00.isGroup)
    val f01 = friends.first { it.name == "好友01" }
    assertNull(f01.streakDays)
    assertEquals(SparkState.NONE, f01.sparkState)
    val group = friends.first { it.name == "好友57" }
    assertTrue(group.isGroup)
    // 群聊发消息要用的 shortId / ticket 同步时一起读到；单聊不读
    assertEquals(group.extId!!.removePrefix("conv:"), group.groupShortId)
    assertEquals("demo-ticket-" + group.extId!!.removePrefix("conv:"), group.groupTicket)
    assertNull(f00.groupShortId)
    assertNull(f00.groupTicket)
  }

  @Test
  fun 标题区挤着火花角标和时间时_只读出昵称() = main {
    val (session, driver) = open("n=16&names=demo&rowlayout=real&noids=1")
    val friends = driver.scrapeFriends()
    val expected = listOf("小满", "阿杰", "一只鹿", "周周", "夏天的风", "Momo", "橙子汽水", "大刘", "林深时见鹿", "老张", "柚子", "南风知我意", "豆包", "Kiki", "陈皮", "阿宁")
    assertEquals(expected.toSet(), friends.map { it.name }.toSet())
    assertEquals(3, friends.first { it.name == "小满" }.streakDays)
    // 读不到会话 ID 时全靠昵称认人，干净的昵称要能确认打开的就是目标
    assertEquals(SendResult.Sent("bubble"), driver.sendMessage(SendTarget(null, "夏天的风"), "hi"))
    assertEquals(listOf("夏天的风"), sentLog(session).map { it.getString("to") })
  }

  // ── 发送 ──────────────────────────────────────────────────────────────

  @Test
  fun 页面没有焦点时不理回车的输入框_也能发出去且不弹键盘() = main {
    val (session, driver) = open("n=10&needfocus=1")
    assertEquals(SendResult.Sent("bubble"), driver.sendMessage(target(3), "早上好"))
    assertEquals(1, sentLog(session).size)
    assertFalse("软键盘不应弹出", imeVisible())
    assertFalse("发完要把焦点还回去", session.view.isFocused)
  }

  @Test
  fun 给列表深处的好友发消息_发到了对的人_并通过气泡确认() = main {
    val (session, driver) = open("n=60")
    assertFalse(session.view.imeEnabled)
    val result = driver.sendMessage(target(48), "续火花~ 🔥")
    assertEquals(SendResult.Sent("bubble"), result)
    val log = sentLog(session)
    assertEquals(1, log.size)
    assertEquals("好友48", log[0].getString("to"))
    assertEquals("0:1:100:2048", log[0].getString("id"))
    assertEquals("续火花~ 🔥", log[0].getString("text"))
    // 自动发送全程没有输入法连接，软键盘不会弹出
    assertNull(session.view.onCreateInputConnection(EditorInfo()))
    assertFalse(session.view.onCheckIsTextEditor())
    assertFalse("软键盘不应弹出", imeVisible())
  }

  @Test
  fun 连续发给两个人_各自只收到自己的那条_多行文案作为一条消息() = main {
    val (session, driver) = open("n=60")
    assertEquals(SendResult.Sent("bubble"), driver.sendMessage(target(30), "第一行\n第二行"))
    assertEquals(SendResult.Sent("bubble"), driver.sendMessage(target(2), "早上好"))
    val log = sentLog(session)
    assertEquals(2, log.size)
    assertEquals("好友30", log[0].getString("to"))
    assertEquals("第一行第二行", log[0].getString("text").replace(Regex("\\s+"), ""))
    assertTrue("两行之间应有换行", log[0].getString("text").contains("\n"))
    assertEquals("好友02", log[1].getString("to"))
    assertEquals("0:1:100:2002", log[1].getString("id"))
    assertEquals("早上好", log[1].getString("text"))
  }

  @Test
  fun 昵称变了也按会话ID找到人() = main {
    val (session, driver) = open("n=20")
    assertEquals(SendResult.Sent("bubble"), driver.sendMessage(target(7, "旧昵称"), "hi"))
    assertEquals("好友07", sentLog(session)[0].getString("to"))
  }

  @Test
  fun 没有会话ID时按昵称匹配_同步时标出不在同一屏的重名() = main {
    val (session, driver) = open("n=60&noids=1&dup=1")
    val friends = driver.scrapeFriends()
    assertEquals(59, friends.size) // 两个重名的合并成一条
    assertTrue(friends.all { it.extId == null })
    assertTrue(friends.first { it.name == "重名的人" }.duplicateName)
    assertEquals(1, friends.count { it.duplicateName })
    assertEquals(SendResult.Sent("bubble"), driver.sendMessage(SendTarget(null, "好友12"), "hi"))
    assertEquals(listOf("好友12"), sentLog(session).map { it.getString("to") })
  }

  @Test
  fun 有会话ID时同名的两个人互不影响() = main {
    val (session, driver) = open("n=60&dup=1")
    val friends = driver.scrapeFriends()
    assertEquals(2, friends.count { it.name == "重名的人" })
    assertFalse(friends.any { it.duplicateName })
    assertEquals(SendResult.Sent("bubble"), driver.sendMessage(target(40, "重名的人"), "hi"))
    assertEquals("0:1:100:2040", sentLog(session)[0].getString("id"))
  }

  @Test
  fun 找不到好友时返回Failed_不会发给别人() = main {
    val (session, driver) = open("n=15")
    val result = driver.sendMessage(SendTarget("conv:0:1:100:9999", "不存在的人"), "hi")
    assertTrue("$result", result is SendResult.Failed)
    assertTrue("$result", (result as SendResult.Failed).reason.contains("没有找到"))
    assertEquals(0, sentLog(session).size)
    // 搜索兜底用过之后搜索框要清空
    assertEquals("", js(session, "document.querySelector('.side input').value"))
  }

  @Test
  fun 抖音标出发送失败时返回Failed() = main {
    val (session, driver) = open("n=10")
    setMode(session, "fail")
    assertEquals(SendResult.Failed("抖音提示发送失败"), driver.sendMessage(target(1), "hi"))
  }

  @Test
  fun 回车没反应_消息留在输入框里时返回Failed并清空输入框() = main {
    val (session, driver) = open("n=10")
    setMode(session, "swallow")
    // 记下页面收到了几次回车：第一次是正常发送，4 秒后的兜底（模拟页面没有发送按钮）应当再按一次
    js(session, "window.__enters = 0; document.querySelector('[contenteditable]').addEventListener('keydown', function(e){ if (e.key === 'Enter') window.__enters++ })")
    val result = driver.sendMessage(target(1), "hi")
    assertEquals(SendResult.Failed("按下发送后消息仍留在输入框里，没有发出"), result)
    assertEquals("", editorText(session))
    assertEquals(2, (js(session, "window.__enters") as Number).toInt())
    assertEquals(0, sentLog(session).size)
  }

  @Test
  fun 输入框清空但没有气泡时返回Uncertain() = main {
    val (session, driver) = open("n=10")
    setMode(session, "silent")
    val result = driver.sendMessage(target(1), "hi")
    assertTrue("$result", result is SendResult.Uncertain)
  }

  @Test
  fun 只有表情的文案也能确认发出() = main {
    val (session, driver) = open("n=10")
    assertEquals(SendResult.Sent("bubble"), driver.sendMessage(target(3), "🔥"))
    assertEquals("🔥", sentLog(session)[0].getString("text").trim())
  }

  @Test
  fun 气泡里的表情被渲染成图片时仍然能确认发出() = main {
    val (session, driver) = open("n=10&emoji=img")
    assertEquals(SendResult.Sent("bubble"), driver.sendMessage(target(3), "续火花~ 🔥"))
    assertEquals(SendResult.Sent("bubble"), driver.sendMessage(target(4), "🔥"))
    assertEquals(2, sentLog(session).size)
  }

  @Test
  fun 聊天记录里已有同样内容的旧消息时_不会把它当成这次发出的() = main {
    val (session, driver) = open("n=10&history=1")
    setMode(session, "silent")
    assertTrue(driver.sendMessage(target(1), "hi") is SendResult.Uncertain)
    setMode(session, "ok")
    // 同一个会话里连发两条一样的，第二条也要靠它自己的新气泡确认
    assertEquals(SendResult.Sent("bubble"), driver.sendMessage(target(1), "hi"))
    assertEquals(SendResult.Sent("bubble"), driver.sendMessage(target(1), "hi"))
    assertEquals(2, sentLog(session).size)
  }

  @Test
  fun 晚加载出来的历史消息不会被当成这次发出的() = main {
    val (session, driver) = open("n=10&history=late")
    setMode(session, "silent")
    assertTrue(driver.sendMessage(target(1), "hi") is SendResult.Uncertain)
    // 确认晚到的那几条确实加载出来了
    assertEquals(4, (js(session, "document.querySelectorAll('[data-e2e=\"msg-item-content\"]').length") as Number).toInt())
  }

  @Test
  fun 会话里没有输入框时返回Failed_不抛错() = main {
    val (session, driver) = open("n=10&noeditor=1")
    val result = driver.sendMessage(target(1), "hi")
    assertTrue("$result", result is SendResult.Failed)
    assertTrue("$result", (result as SendResult.Failed).reason.contains("输入框"))
    assertEquals(0, sentLog(session).size)
  }

  @Test
  fun 发出一条后弹出验证_再发时抛ChallengeException() = main {
    val (session, driver) = open("n=10&challengeAfter=1")
    assertEquals(SendResult.Sent("bubble"), driver.sendMessage(target(1), "hi"))
    val probe = driver.pageState()
    assertEquals(PageState.CHALLENGE, probe.state)
    assertEquals("验证码", probe.detail)
    for (next in listOf(target(2), target(1))) { // 换一个人、同一个人都不能再发
      try {
        val result = driver.sendMessage(next, "第二条")
        throw AssertionError("应当抛 ChallengeException，实际返回 $result")
      } catch (e: ChallengeException) {
        // 预期
      }
    }
    assertEquals(1, sentLog(session).size)
    assertEquals("", editorText(session))
  }

  @Test
  fun 会话中途被销毁时抛SessionClosedException() = main {
    val (session, driver) = open("n=60")
    val pending = async { runCatching { driver.sendMessage(target(55), "hi") } }
    delay(300)
    session.destroy()
    session.destroy() // 可重复调用
    val outcome = pending.await()
    assertTrue("$outcome", outcome.exceptionOrNull() is SessionClosedException)
    assertFalse(session.alive)
    assertNull(session.view.parent)
    try {
      session.call("probe()")
      throw AssertionError("销毁后 call 应当抛 SessionClosedException")
    } catch (e: SessionClosedException) {
      // 预期
    }
  }

  // ── 多账号 ────────────────────────────────────────────────────────────

  @Test
  fun 两个账号的cookie互不可见_删除账号后回到LOGIN() = main(200_000) {
    assumeTrue("系统 WebView 不支持多 Profile", WebProfiles.multiProfileSupported())
    assertNotEquals(WebProfiles.nameFor(A), WebProfiles.nameFor(B))
    val query = "n=16&names=demo&login=0"

    val a = newSession(query, A)
    val driverA = ChatDriver(a)
    assertEquals(PageState.LOGIN, driverA.gotoChat(15_000).state)
    val (x, y) = centerOf(a, "#doLogin")
    a.tap(x, y)
    waitFor(what = "账号 A 登录") { driverA.pageState().state == PageState.READY }
    assertTrue(a.hasSessionCookie())

    // 账号 B 打开同一个地址：看不到 A 的 cookie，仍然要登录
    val b = newSession(query, B)
    val driverB = ChatDriver(b)
    assertEquals(PageState.LOGIN, driverB.gotoChat(15_000).state)
    assertFalse(b.hasSessionCookie())
    assertEquals("", js(b, "document.cookie"))
    assertTrue("A 的登录不受影响", a.hasSessionCookie())

    // A 换一个新会话重新打开：登录数据还在，直接就绪
    a.destroy()
    val a2 = newSession(query, A)
    assertEquals(PageState.READY, ChatDriver(a2).gotoChat(15_000).state)

    // 删除账号 A（会顺带销毁还开着的会话），再打开又回到登录
    WebProfiles.delete(A)
    assertFalse(a2.alive)
    val a3 = newSession(query, A)
    assertFalse(a3.hasSessionCookie())
    assertEquals(PageState.LOGIN, ChatDriver(a3).gotoChat(15_000).state)
  }

  // ── WebView 行为 ──────────────────────────────────────────────────────

  @Test
  fun 点按会合成mousedown_mouseup_click_坐标是CSS像素() = main {
    val (session, _) = open("n=60")
    js(
      session,
      """
      window.__ev = [];
      ['touchstart','touchend','mousedown','mouseup','click'].forEach(function (t) {
        document.addEventListener(t, function (e) {
          var p = e.changedTouches ? e.changedTouches[0] : e;
          window.__ev.push({ t: t, x: Math.round(p.clientX), y: Math.round(p.clientY), trusted: e.isTrusted });
        }, true);
      });
      """.trimIndent(),
    )
    session.tap(700.0, 300.0)
    waitFor(what = "click 事件") { (js(session, "window.__ev.length") as Number).toInt() >= 5 }
    val events = js(session, "window.__ev") as JSONArray
    val list = (0 until events.length()).map { events.getJSONObject(it) }
    Log.i(TAG, "tap 产生的事件：$events")
    assertEquals(listOf("touchstart", "touchend", "mousedown", "mouseup", "click"), list.map { it.getString("t") })
    for (e in list) {
      assertTrue("isTrusted", e.getBoolean("trusted"))
      assertTrue("x=${e.getInt("x")}", abs(e.getInt("x") - 700) <= 1)
      assertTrue("y=${e.getInt("y")}", abs(e.getInt("y") - 300) <= 1)
    }
  }

  @Test
  fun 页面自己维护viewport时_不会互相改成死循环_仍按1366宽布局() = main {
    val (session, driver) = open("n=20&vpfight=1")
    delay(2500) // 页面在这段时间里不停插入新的 viewport
    val runs = (js(session, "window.__vpRuns") as Number).toInt()
    assertTrue("页面的检查回调跑了 $runs 次，说明在互相改", runs < 40)
    assertEquals(1366, (js(session, "window.innerWidth") as Number).toInt())
    // 页面读到的是它自己写的值，所以它不会再改
    assertEquals("width=device-width, initial-scale=1", js(session, "document.querySelector('meta[name=viewport]').getAttribute('content')"))
    assertEquals(PageState.READY, driver.pageState().state)
  }

  @Test
  fun 桌面UA和ClientHints_窗口宽度1366() = main {
    val (session, _) = open("n=10")
    val info = js(
      session,
      "({ua: navigator.userAgent, w: innerWidth, h: innerHeight, dpr: devicePixelRatio, platform: navigator.userAgentData ? navigator.userAgentData.platform : null, " +
        "mobile: navigator.userAgentData ? navigator.userAgentData.mobile : null, brands: navigator.userAgentData ? navigator.userAgentData.brands.map(function(b){return b.brand}).join('|') : null})",
    ) as JSONObject
    Log.i(TAG, "页面环境：$info")
    val ua = info.getString("ua")
    assertTrue(ua, Regex("^Mozilla/5\\.0 \\(Windows NT 10\\.0; Win64; x64\\) AppleWebKit/537\\.36 \\(KHTML, like Gecko\\) Chrome/\\d+\\.0\\.0\\.0 Safari/537\\.36$").matches(ua))
    assertEquals(1366, info.getInt("w"))
    if (androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.USER_AGENT_METADATA)) {
      assertEquals("Windows", info.getString("platform"))
      assertFalse(info.getBoolean("mobile"))
      assertTrue(info.getString("brands"), info.getString("brands").contains("Google Chrome"))
    }
  }

  @Test
  fun 弹窗自动取消_自定义协议跳转被拦下_页面不受影响() = main {
    val (session, driver) = open("n=10")
    assertEquals(false, js(session, "(function(){ alert('x'); return confirm('y'); })()"))
    assertNull(js(session, "prompt('z')"))
    js(session, "location.href = 'snssdk1128://chat/open'")
    js(session, "window.open('https://demo.sparkkeeper.invalid/other')") // 不支持多窗口，也不应弹出什么
    delay(1500)
    assertEquals(PageState.READY, driver.pageState().state)
    assertTrue(session.view.url!!.startsWith("https://demo.sparkkeeper.invalid/chat"))
    assertNull(session.mainFrameError.value)
  }

  @Test
  fun commitText兜底在禁用输入法时也能用_imeEnabled控制输入法连接() = main {
    val (session, driver) = open("n=10")
    // 先点开一个会话，再点输入框让它获得焦点
    val scan = session.call("scan({extId:'conv:0:1:100:2002',name:''}, 0)") as JSONObject
    val row = scan.getJSONObject("targetPoint")
    session.tap(row.getDouble("x"), row.getDouble("y"))
    waitFor(what = "会话打开") { (session.call("editor()") as JSONObject).optBoolean("found") }
    val editor = (session.call("editor()") as JSONObject).getJSONObject("point")
    session.tap(editor.getDouble("x"), editor.getDouble("y"))
    waitFor(what = "输入框获得焦点") { (session.call("editor()") as JSONObject).optBoolean("focused") }
    val state = session.call("editor()") as JSONObject
    Log.i(TAG, "点输入框之后：$state")
    // 禁用输入法时视图不拿 Android 焦点：页面认为窗口不在前台，但输入框仍是 activeElement，按键照样送得到
    assertFalse(session.view.isFocused)
    assertFalse(state.getBoolean("docFocused"))
    js(session, "window.__keys = []; document.querySelector('[contenteditable]').addEventListener('keydown', function(e){ window.__keys.push(e.key + (e.shiftKey ? '+shift' : '')) })")
    session.pressEnter(shift = true)
    delay(300)
    assertEquals("Shift+shift,Enter+shift", (js(session, "window.__keys.join(',')") as String))
    assertTrue(session.call("clearEditor()") as Boolean)
    assertNotNull("聚焦的输入框位置", driver.pageState().focusRect)

    assertFalse(session.view.imeEnabled)
    assertNull(session.view.onCreateInputConnection(EditorInfo()))
    delay(600)
    assertFalse("禁用输入法时点输入框不弹软键盘", imeVisible())

    assertTrue("commitText 应当成功", session.commitText("你好abc"))
    waitFor(what = "commitText 的文字进入输入框") { editorText(session) == "你好abc" }
    delay(600)
    assertFalse("commitText 借用焦点后要还回去", session.view.isFocused)
    assertFalse("commitText 兜底也不应弹软键盘", imeVisible())
    assertTrue(session.call("clearEditor()") as Boolean)
    assertEquals("", editorText(session))

    // 打开输入法（登录时）：点输入框，视图拿到焦点、有输入法连接、软键盘弹出
    session.view.imeEnabled = true
    session.tap(editor.getDouble("x"), editor.getDouble("y"))
    waitFor(what = "页面获得焦点") { (session.call("editor()") as JSONObject).optBoolean("docFocused") }
    assertTrue(session.view.isFocused)
    assertNotNull(session.view.onCreateInputConnection(EditorInfo()))
    assertTrue(session.view.onCheckIsTextEditor())
    waitFor(what = "软键盘弹出（对照：说明上面的没弹出不是因为这台设备根本不显示软键盘）") { imeVisible() }
    // 再关掉：键盘收起，焦点放掉
    session.view.imeEnabled = false
    waitFor(what = "软键盘收起") { !imeVisible() }
    assertFalse(session.view.isFocused)
  }

  // ── 舞台 ──────────────────────────────────────────────────────────────

  @Test
  fun StageHost_页面按1366宽布局_WebView和容器一样大_聚焦_跟随_触摸分发() = main {
    val (session, _) = open("n=60")
    val view = session.view
    val density = activity.resources.displayMetrics.density
    // 页面按桌面窗口宽度布局，但 WebView 只有容器那么大（不再用三千多像素宽的视图整体缩小）
    Log.i(TAG, "viewport: " + js(session, "JSON.stringify({cw: document.documentElement.clientWidth, iw: innerWidth, vw: visualViewport.width, vs: visualViewport.scale, meta: (document.querySelector('meta[name=viewport]')||{}).content, sw: document.documentElement.scrollWidth})") + " view=" + view.width + " density=" + density)
    assertEquals(1366, (js(session, "window.innerWidth") as Number).toInt())
    assertEquals(host.width, view.width)
    assertEquals(host.height, view.height)
    assertEquals(1f, view.scaleX, 0f)
    val fit = host.width.toFloat() / 1366
    waitFor(what = "首次排版后等宽显示") { abs(host.pxPerCss - fit) / fit < 0.03f && view.scrollX == 0 }
    Log.i(TAG, "等宽时 pxPerCss=${host.pxPerCss} innerWidth=${js(session, "window.innerWidth")} vv=${js(session, "visualViewport.scale")}")

    // 聚焦到页面右下角的一块区域：放大，并落在容器可视范围内
    val bounds = RectF(0f, 0f, host.width.toFloat(), host.height.toFloat())
    val corner = RectF(1000f, 500f, 1300f, 640f)
    host.focusOn(corner, animate = false)
    waitFor(what = "聚焦生效") { bounds.contains(host.mapToHost(corner)) && host.pxPerCss > fit * 1.5f }
    assertTrue(host.pxPerCss <= 1.6f * density * 1.03f)

    // 很窄的区域：缩放被上限夹住
    host.focusOn(RectF(10f, 10f, 60f, 40f), animate = false)
    waitFor(what = "缩放到上限并滚到左上") { abs(host.pxPerCss - 1.6f * density) / (1.6f * density) < 0.03f && view.scrollX < 60 && view.scrollY < 60 }

    // ensureVisible：保持缩放，只做滚动
    val before = host.pxPerCss
    val small = RectF(1100f, 560f, 1250f, 620f)
    Log.i(TAG, "ensureVisible 前：scale=${host.pxPerCss} scroll=${view.scrollX},${view.scrollY} small=${host.mapToHost(small)} bounds=$bounds corner=${host.mapToHost(corner)}")
    assertFalse(bounds.contains(host.mapToHost(small)))
    host.ensureVisible(small)
    waitFor(what = "ensureVisible 后区域在可视范围内") { bounds.contains(host.mapToHost(small)) }
    assertEquals(before, host.pxPerCss, before * 0.01f)

    // 自动化的点按在放大 + 滚动之后也点得准：点一下会话行，会话切换
    val row = (session.call("scan({extId:'conv:0:1:100:2003',name:''}, 0)") as JSONObject).getJSONObject("targetPoint")
    session.tap(row.getDouble("x"), row.getDouble("y"))
    waitFor(what = "自动点按打开会话") { js(session, "document.querySelector('.RightPanelHeader').textContent") == "好友03" }

    // INTERACTIVE：打在容器上的真实触摸交给 WebView，坐标按当前缩放换算
    host.fitWidth(animate = false)
    waitFor(what = "回到等宽") { abs(host.pxPerCss - fit) / fit < 0.03f && view.scrollX == 0 && view.scrollY == 0 }
    val row2 = (session.call("scan({extId:'conv:0:1:100:2004',name:''}, 0)") as JSONObject).getJSONObject("targetPoint")
    val p = host.mapToHost(RectF(row2.getDouble("x").toFloat(), row2.getDouble("y").toFloat(), row2.getDouble("x").toFloat(), row2.getDouble("y").toFloat()))
    hostTouch(MotionEvent.ACTION_DOWN, floatArrayOf(p.left, p.top))
    delay(60)
    hostTouch(MotionEvent.ACTION_UP, floatArrayOf(p.left, p.top))
    waitFor(what = "通过容器点开会话") { js(session, "document.querySelector('.RightPanelHeader').textContent") == "好友04" }

    // VIEW_ONLY：双指张开是放大、单指拖动是平移，网页收不到点击；会通知外层用户动过画面
    var userTransforms = 0
    host.onUserTransform = { userTransforms++ }
    js(session, "window.__clicks = 0; document.addEventListener('click', function(){ window.__clicks++ }, true)")
    host.mode = StageHost.Mode.VIEW_ONLY
    val cx = host.width / 2f
    val cy = host.height / 3f
    hostTouch(MotionEvent.ACTION_DOWN, floatArrayOf(cx - 50, cy))
    hostTouch(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), floatArrayOf(cx - 50, cy, cx + 50, cy))
    for (step in 1..8) {
      hostTouch(MotionEvent.ACTION_MOVE, floatArrayOf(cx - 50 - step * 20, cy, cx + 50 + step * 20, cy))
      delay(16)
    }
    hostTouch(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), floatArrayOf(cx - 210, cy, cx + 210, cy))
    hostTouch(MotionEvent.ACTION_UP, floatArrayOf(cx - 210, cy))
    waitFor(what = "双指张开后放大") { host.pxPerCss > fit * 1.5f }
    assertTrue(userTransforms > 0)
    val x0 = view.scrollX
    hostTouch(MotionEvent.ACTION_DOWN, floatArrayOf(cx, cy))
    for (step in 1..6) hostTouch(MotionEvent.ACTION_MOVE, floatArrayOf(cx - step * 40, cy))
    hostTouch(MotionEvent.ACTION_UP, floatArrayOf(cx - 240, cy))
    waitFor(what = "单指拖动平移") { view.scrollX > x0 + 100 }
    hostTouch(MotionEvent.ACTION_DOWN, floatArrayOf(cx, cy))
    hostTouch(MotionEvent.ACTION_UP, floatArrayOf(cx, cy))
    delay(500)
    assertEquals(0, (js(session, "window.__clicks") as Number).toInt())

    // COVERED：不接收触摸
    host.mode = StageHost.Mode.COVERED
    assertFalse(hostTouch(MotionEvent.ACTION_DOWN, floatArrayOf(cx, cy)))

    // 容器变矮（软键盘弹出）：页面仍按 1366 宽布局，不重排
    host.mode = StageHost.Mode.INTERACTIVE
    host.layoutParams = host.layoutParams.apply { height = host.height / 2 }
    waitFor(what = "容器重新布局") { host.height < bounds.height() * 0.6f }
    delay(300)
    assertEquals(1366, (js(session, "window.innerWidth") as Number).toInt())

    // detach 之后子视图被移除，可以再 attach 回来
    host.detach()
    assertNull(view.parent)
    host.attach(view)
    assertTrue(view.parent === host)
  }

  private var touchDownTime = 0L

  /** 往容器上打一个触摸事件，坐标是容器自己的像素；xy 里每两个数是一根手指 */
  private fun hostTouch(action: Int, xy: FloatArray): Boolean {
    val now = SystemClock.uptimeMillis()
    if (action == MotionEvent.ACTION_DOWN) touchDownTime = now
    val count = xy.size / 2
    val props = Array(count) { i -> MotionEvent.PointerProperties().apply { id = i; toolType = MotionEvent.TOOL_TYPE_FINGER } }
    val coords = Array(count) { i -> MotionEvent.PointerCoords().apply { x = xy[i * 2]; y = xy[i * 2 + 1]; pressure = 1f; size = 1f } }
    val event = MotionEvent.obtain(touchDownTime, now, action, count, props, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
    return try {
      host.dispatchTouchEvent(event)
    } finally {
      event.recycle()
    }
  }

  // ── 隐藏网页里的接口通道 ──────────────────────────────────────────────

  @Test
  fun 隐藏网页通道_在抖音源下用fetch发POST_拿回状态和字节() = main {
    val session = newSession("")
    val transport = WebTransport.open(session, 15_000)
    assertNotNull("锚点页应该能打开", transport)
    // 演示模式下所有请求被拦成空的 200 text/plain
    val raw = transport!!.request("https://www.douyin.com/sk-test", byteArrayOf(1, 2, 3, 0, -1))
    assertEquals(200, raw.code)
    assertEquals(0, raw.bytes.size)
    assertTrue(raw.contentType, raw.contentType.contains("text/plain"))
    // 经 ImApi：空响应 = 没受理，算没发出且像是登录问题
    val api = ImApi(transport, "UA", "https://www.douyin.com/")
    try {
      api.createConversation(11, 22)
      throw AssertionError("应该抛 NotSentException")
    } catch (e: ImApi.NotSentException) {
      assertTrue(e.loginLikely)
    }
  }

  @Test
  fun 隐藏网页通道_跨域读不到结果时_发送记为不确定() = main {
    val session = newSession("")
    val transport = WebTransport.open(session, 15_000)!!
    // 演示拦截的响应没有 CORS 头，浏览器不让读结果：分不清发没发出
    val api = ImApi(transport, "UA", "https://imapi.douyin.com/")
    try {
      api.sendText(ImApi.Conversation("0:1:11:22", 1, "T"), "hi")
      throw AssertionError("应该抛 UnknownResultException")
    } catch (e: ImApi.UnknownResultException) {
    }
  }
}

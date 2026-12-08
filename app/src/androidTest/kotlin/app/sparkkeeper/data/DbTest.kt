package app.sparkkeeper.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** 数据库规则：好友合并、今日统计、发送记录收尾。用内存数据库，不碰 App 的真实数据。 */
@RunWith(AndroidJUnit4::class)
class DbTest {
  private lateinit var db: Db
  private val day = "2026-12-08"

  @Before
  fun open() {
    db = Db(InstrumentationRegistry.getInstrumentation().targetContext, null)
  }

  @After
  fun close() = db.close()

  private fun row(name: String, extId: String?, dup: Boolean = false, spark: SparkState = SparkState.LIT, group: Boolean = false) =
    ScrapedFriend(extId = extId, isGroup = group, duplicateName = dup, name = name, streakDays = 5, sparkState = spark)

  @Test
  fun 首次建库带默认文案() {
    assertEquals(Db.DEFAULT_MESSAGES, db.messages().map { it.text })
  }

  @Test
  fun 同步_新增_按会话ID认人_没抓到的标记missing_有火花的自动勾选() {
    val a = db.createAccount("a")
    assertEquals(Db.MergeResult(3, 3), db.mergeFriends(a, listOf(row("小明", "conv:1"), row("小红", "conv:2", spark = SparkState.NONE), row("群", "conv:3", group = true)), true))
    val first = db.friends(a).associateBy { it.extId }
    assertTrue(first.getValue("conv:1").enabled)
    assertFalse("没有火花的不自动勾选", first.getValue("conv:2").enabled)
    assertFalse("群聊不自动勾选", first.getValue("conv:3").enabled)

    assertEquals(Db.MergeResult(0, 1), db.mergeFriends(a, listOf(row("小明改名了", "conv:1")), true))
    val list = db.friends(a)
    assertEquals(3, list.size)
    assertEquals("小明改名了", list.first { it.extId == "conv:1" }.name)
    assertTrue(list.first { it.extId == "conv:2" }.missing)
  }

  @Test
  fun 同步_只按昵称存的好友抓到ID后升级() {
    val a = db.createAccount("a")
    db.mergeFriends(a, listOf(row("小明", null)), true)
    assertEquals(Db.MergeResult(0, 1), db.mergeFriends(a, listOf(row("小明", "conv:1")), true))
    assertEquals(listOf("conv:1"), db.friends(a).map { it.extId })
  }

  @Test
  fun 同步_读不到ID时按昵称认回原记录_不产生重复() {
    val a = db.createAccount("a")
    db.mergeFriends(a, listOf(row("小明", "conv:1"), row("小红", "conv:2")), true)
    assertEquals(Db.MergeResult(1, 3), db.mergeFriends(a, listOf(row("小明", null), row("小红", null), row("新朋友", null)), true))
    val list = db.friends(a)
    assertEquals(3, list.size)
    assertEquals("conv:1", list.first { it.name == "小明" }.extId)
    assertTrue(list.none { it.missing })
  }

  @Test
  fun 同步_旧版把角标和时间读进昵称的记录_认回并改成干净昵称_保留勾选() {
    val a = db.createAccount("a")
    db.mergeFriends(a, listOf(row("小明 669 7分钟前", null), row("阿花 重燃中 2/3 00:12", null), row("Tom 2", null)), true)
    val old = db.friends(a).associateBy { it.name }
    db.setFriendEnabled(listOf(old.getValue("阿花 重燃中 2/3 00:12").id), false)
    // 修好之后同步：一个仍读不到 ID，一个读到了 ID；昵称本来就带数字的 "Tom 2" 不能被当成 "Tom" 的旧记录
    val r = db.mergeFriends(a, listOf(row("小明", null), row("阿花", "conv:9"), row("Tom", null)), true)
    assertEquals(Db.MergeResult(1, 3), r)
    val now = db.friends(a).associateBy { it.name }
    assertEquals(old.getValue("小明 669 7分钟前").id, now.getValue("小明").id)
    assertEquals(old.getValue("阿花 重燃中 2/3 00:12").id, now.getValue("阿花").id)
    assertEquals("conv:9", now.getValue("阿花").extId)
    assertFalse("原来取消的勾选要保留", now.getValue("阿花").enabled)
    assertTrue(now.getValue("Tom 2").missing)
    assertFalse(now.getValue("Tom").missing)
  }

  @Test
  fun 同步_库里两个同名而页面分不清时全部标重名_之后能读到ID时解除() {
    val a = db.createAccount("a")
    db.mergeFriends(a, listOf(row("重名", "conv:1"), row("重名", "conv:2")), true)
    db.mergeFriends(a, listOf(row("重名", null, dup = true)), true)
    assertTrue(db.friends(a).all { it.duplicateName && !it.missing })
    db.mergeFriends(a, listOf(row("重名", "conv:1"), row("重名", "conv:2")), true)
    assertTrue(db.friends(a).none { it.duplicateName })
  }

  @Test
  fun 今日统计_失败只算今天试过最后失败且还没发出去的() {
    val a = db.createAccount("a")
    db.mergeFriends(a, listOf(row("甲", "conv:1"), row("乙", "conv:2"), row("丙", "conv:3"), row("丁", "conv:4")), true)
    val (x, y, z, w) = db.friends(a).sortedBy { it.id }
    db.markFriendResult(x.id, ItemStatus.FAILED, "2026-12-07", "昨天的失败")
    db.markFriendResult(y.id, ItemStatus.FAILED, day, "今天失败")
    db.markFriendResult(z.id, ItemStatus.FAILED, day, "先失败")
    db.markFriendResult(z.id, ItemStatus.SENT, day, null)
    db.markFriendResult(w.id, ItemStatus.UNCERTAIN, day, "没确认")
    val view = db.accountViews(day).single()
    assertEquals(4, view.friendEnabled)
    assertEquals("已发送和未确认都算今天处理过", 2, view.sentToday)
    assertEquals(1, view.failedToday)
    assertEquals(2, view.pendingToday)
    assertEquals(listOf(x.id, y.id), db.pendingFriends(a, day).map { it.id })
    assertEquals(TodayState.FAILED, db.friend(y.id)!!.todayState(day))
    assertEquals("前几天的失败不算今天的", TodayState.PENDING, db.friend(x.id)!!.todayState(day))
    assertEquals(TodayState.UNCERTAIN, db.friend(w.id)!!.todayState(day))
  }

  @Test
  fun 发送记录计数_中断的记录在下次启动时收尾() {
    val a = db.createAccount("a")
    val run = db.createRun(a, day, 3)
    db.addRunItem(run, null, "甲", "hi", ItemStatus.SENT, null)
    db.addRunItem(run, null, "乙", "hi", ItemStatus.FAILED, "没找到")
    db.addRunItem(run, null, "丙", "hi", ItemStatus.UNCERTAIN, "没确认")
    val r = db.run(run)!!
    assertEquals(listOf(1, 1, 1), listOf(r.ok, r.fail, r.uncertain))
    assertEquals(RunStatus.RUNNING, r.status)
    db.housekeeping()
    assertEquals("有发出去的算部分成功", RunStatus.PARTIAL, db.run(run)!!.status)
    assertEquals(3, db.runItems(run).size)
  }

  @Test
  fun 删除账号连带删除好友和记录() {
    val a = db.createAccount("a")
    db.mergeFriends(a, listOf(row("甲", "conv:1")), true)
    db.createRun(a, day, 1)
    db.deleteAccount(a)
    assertTrue(db.friends(a).isEmpty())
    assertTrue(db.runs().isEmpty())
  }

  @Test
  fun 文案删除后可以按原编号恢复() {
    val id = db.createMessage("测试文案")
    val before = db.messages().first { it.id == id }
    db.deleteMessage(id)
    db.createMessage(before.text, before.enabled, id = before.id)
    assertEquals(before, db.messages().first { it.id == id })
  }

  @Test
  fun 群聊的shortId和ticket_同步时存下_下次读不到时保留旧值() {
    val a = db.createAccount("a")
    db.mergeFriends(a, listOf(ScrapedFriend("conv:73", true, "73", "TK1", false, "群", 300, SparkState.LIT)), true)
    var g = db.friends(a).single()
    assertEquals("73", g.groupShortId)
    assertEquals("TK1", g.groupTicket)
    db.mergeFriends(a, listOf(ScrapedFriend("conv:73", true, null, null, false, "群", 301, SparkState.LIT)), true)
    g = db.friends(a).single()
    assertEquals("TK1", g.groupTicket)
    assertEquals(301, g.streakDays)
    db.mergeFriends(a, listOf(ScrapedFriend("conv:73", true, "73", "TK2", false, "群", 302, SparkState.LIT)), true)
    assertEquals("TK2", db.friends(a).single().groupTicket)
  }

  @Test
  fun 旧版数据库升级_加上群聊列_原有数据不丢() {
    val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    val name = "upgrade-test.db"
    ctx.deleteDatabase(name)
    // 造一个 1.0.6 的库：没有群聊列，版本号 1
    Db(ctx, name).apply {
      val a = createAccount("老账号")
      mergeFriends(a, listOf(row("老朋友", "conv:0:1:1:2")), true)
      writableDatabase.execSQL("ALTER TABLE friends DROP COLUMN group_short_id")
      writableDatabase.execSQL("ALTER TABLE friends DROP COLUMN group_ticket")
      writableDatabase.execSQL("ALTER TABLE accounts DROP COLUMN douyin_uid")
      writableDatabase.execSQL("DROP TABLE sent_days")
      writableDatabase.execSQL("UPDATE friends SET last_sent_day = '2026-12-01'")
      // 1.0.6 的默认文案，外加一条用户自己写的
      writableDatabase.execSQL("DELETE FROM messages")
      for (t in listOf("🔥", "续火花~", "今日份火花 {date}", "早上好 ☀️", "打卡 🔥 第 {days} 天", "我自己写的")) {
        writableDatabase.execSQL("INSERT INTO messages (text, enabled, created_at) VALUES (?, 1, 0)", arrayOf<Any>(t))
      }
      writableDatabase.version = 1
      close()
    }
    val upgraded = Db(ctx, name)
    try {
      val a = upgraded.accounts().single()
      assertEquals("老账号", a.name)
      val f = upgraded.friends(a.id).single()
      assertEquals("老朋友", f.name)
      assertTrue(f.enabled)
      upgraded.mergeFriends(a.id, listOf(ScrapedFriend("conv:9", true, "9", "TK", false, "新群", 1, SparkState.LIT)), true)
      assertEquals("TK", upgraded.friends(a.id).first { it.extId == "conv:9" }.groupTicket)
      val texts = upgraded.messages().map { it.text }
      assertTrue("固定的早上好换成按时段问候", "{greeting} ☀️" in texts && "早上好 ☀️" !in texts)
      assertTrue("补上一言文案", texts.containsAll(Db.ADDED_IN_V3))
      assertTrue("用户自己的不动", "我自己写的" in texts)
      assertEquals("不重复插入", texts.size, texts.toSet().size)
      // 1.2.0：已有的发送日期搬进 sent_days，删掉再同步回来还认得
      upgraded.updateAccount(a.id, douyinUid = "42")
      upgraded.deleteFriend(f.id)
      upgraded.mergeFriends(a.id, listOf(row("老朋友", "conv:0:1:1:2")), true)
      assertEquals("2026-12-01", upgraded.friends(a.id).first { it.extId == "conv:0:1:1:2" }.lastSentDay)
    } finally {
      upgraded.close()
      ctx.deleteDatabase(name)
    }
  }

  @Test
  fun 最近发给某人的消息_只算发出去的_新的在前() {
    val a = db.createAccount("a")
    db.mergeFriends(a, listOf(row("小明", "conv:1")), true)
    val f = db.friends(a).single()
    val run = db.createRun(a, day, 3)
    db.addRunItem(run, f.id, f.name, "一", ItemStatus.SENT, null)
    db.addRunItem(run, f.id, f.name, "失败的", ItemStatus.FAILED, "x")
    db.addRunItem(run, f.id, f.name, "二", ItemStatus.SENT, null)
    db.addRunItem(run, f.id, f.name, "三", ItemStatus.SENT, null)
    db.addRunItem(run, f.id, f.name, "四", ItemStatus.SENT, null)
    assertEquals(listOf("四", "三", "二"), db.recentMessagesTo(f.id))
  }

  @Test
  fun 同步_同名的几个都带ID_旧的按昵称记录不被其中一个接管() {
    val a = db.createAccount("a")
    db.mergeFriends(a, listOf(row("小林", null)), true)
    val old = db.friends(a).single()
    db.setFriendMessage(old.id, "专属")
    db.mergeFriends(a, listOf(row("小林", "conv:1"), row("小林", "conv:2")), true)
    val list = db.friends(a)
    assertEquals(3, list.size)
    assertTrue("旧记录标成重名、暂停发送", list.first { it.id == old.id }.duplicateName)
    assertTrue("专属文案不会落到新会话上", list.filter { it.extId != null }.all { it.customMessage == null })
  }

  @Test
  fun 同步_读不到会话对象时不把群改成单聊() {
    val a = db.createAccount("a")
    db.mergeFriends(a, listOf(row("群", "conv:9", group = true)), true)
    db.mergeFriends(a, listOf(row("群", null)), true)
    assertTrue(db.friends(a).single().isGroup)
  }

  @Test
  fun 同步_没滚到底时不标missing() {
    val a = db.createAccount("a")
    db.mergeFriends(a, listOf(row("小明", "conv:1"), row("小红", "conv:2")), true)
    db.mergeFriends(a, listOf(row("小明", "conv:1")), true, complete = false)
    assertFalse(db.friends(a).first { it.extId == "conv:2" }.missing)
  }

  @Test
  fun 移除后重新同步_当天的发送记录还在() {
    val a = db.createAccount("a")
    db.mergeFriends(a, listOf(row("小明", "conv:1")), true)
    val f = db.friends(a).single()
    db.markFriendResult(f.id, ItemStatus.SENT, day, null)
    db.deleteFriend(f.id)
    db.mergeFriends(a, listOf(row("小明", "conv:1")), true)
    assertEquals(day, db.friends(a).single().lastSentDay)
    assertTrue(db.pendingFriends(a, day).isEmpty())
  }

  @Test
  fun 发送前先记未确认_失败后改回原来的日期() {
    val a = db.createAccount("a")
    db.mergeFriends(a, listOf(row("小明", "conv:1")), true)
    val before = db.friends(a).single()
    db.markFriendResult(before.id, ItemStatus.UNCERTAIN, day, "发送过程中被中断，结果未确认")
    assertTrue("发送途中被杀，重启后不会再自动发", db.pendingFriends(a, day).isEmpty())
    val run = db.createRun(a, day, 1)
    db.recordResult(run, before, "🔥", ItemStatus.FAILED, "没发出", day)
    val after = db.friends(a).single()
    assertEquals(null, after.lastSentDay)
    assertEquals(ItemStatus.FAILED, after.lastStatus)
    assertEquals(1, db.pendingFriends(a, day).size)
    assertEquals(1, db.run(run)!!.fail)
  }

  @Test
  fun 两个本地账号登录同一个抖音号_按uid认出已经发过() {
    val a = db.createAccount("a")
    val b = db.createAccount("b")
    db.updateAccount(a, douyinUid = "42")
    db.updateAccount(b, douyinUid = "42")
    db.mergeFriends(a, listOf(row("小明", "conv:1")), true)
    db.mergeFriends(b, listOf(row("小明", "conv:1")), true)
    db.markFriendResult(db.friends(a).single().id, ItemStatus.SENT, day, null)
    assertEquals("a", db.sentTodayByTwin(b, "42", "conv:1", day))
    assertEquals(null, db.sentTodayByTwin(b, "43", "conv:1", day))
  }
}

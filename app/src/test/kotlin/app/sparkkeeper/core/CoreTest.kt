package app.sparkkeeper.core

import app.sparkkeeper.data.Repo
import app.sparkkeeper.data.Settings
import java.time.ZonedDateTime
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TemplateTest {
  // 北京时间 2026-12-08 08:30，周二
  private val now = ZonedDateTime.of(2026, 12, 8, 8, 30, 0, 0, Days.zone).toInstant().toEpochMilli()

  @Test
  fun 替换变量_days是列表里显示的天数() {
    assertEquals("小明 第 128 天 12月8日 周二 08:30", Templates.render("{name} 第 {days} 天 {date} {weekday} {time}", TemplateContext("小明", 127, now)))
  }

  @Test
  fun 天数未知时避开含days的文案() {
    val pool = listOf("第 {days} 天", "早上好")
    repeat(30) { assertEquals("早上好", Templates.pick(pool, TemplateContext("a", null, now), Random(it))) }
  }

  @Test
  fun 全都含days时退而求其次_不会返回空() {
    assertEquals("第 天", Templates.pick(listOf("第 {days} 天"), TemplateContext("a", null, now)))
  }

  @Test
  fun 文案库为空或只有空白时返回null() {
    assertNull(Templates.pick(listOf(" ", ""), TemplateContext("a", 1, now)))
    assertNull(Templates.pick(emptyList(), TemplateContext("a", 1, now)))
  }

  @Test
  fun 日期按北京时间() {
    // UTC 2026-12-07 16:05 = 北京 12-08 00:05
    val ms = ZonedDateTime.of(2026, 12, 7, 16, 5, 0, 0, java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
    assertEquals("2026-12-08", Days.dayOf(ms))
    assertEquals("00:05", Days.clock(ms))
  }
}

class TemplateV2Test {
  private fun at(h: Int, m: Int = 0) = ZonedDateTime.of(2026, 12, 8, h, m, 0, 0, Days.zone).toInstant().toEpochMilli()

  @Test
  fun 问候按北京时间的时段变() {
    val cases = mapOf(6 to "早上好", 10 to "上午好", 12 to "中午好", 15 to "下午好", 20 to "晚上好", 23 to "晚安", 2 to "晚安")
    for ((h, want) in cases) assertEquals("$h 点", want, Templates.render("{greeting}", TemplateContext("a", 1, at(h))))
  }

  @Test
  fun 自定义时间格式() {
    val ctx = TemplateContext("a", 1, at(21, 5))
    assertEquals("2026-12-08", Templates.render("{now:yyyy-MM-dd}", ctx))
    assertEquals("12月8日 21:05", Templates.render("{now:M月d日 HH:mm}", ctx))
    assertEquals("星期二", Templates.render("{now:EEEE}", ctx))
    assertEquals("2026年", Templates.render("{date:yyyy年}", ctx))
    assertEquals("21点", Templates.render("{time:H点}", ctx))
  }

  @Test
  fun 写错的格式和不认识的变量原样保留() {
    val ctx = TemplateContext("a", 1, at(9))
    assertEquals("{now:yyyy-'MM}", Templates.render("{now:yyyy-'MM}", ctx))
    assertEquals("{nmae} 你好", Templates.render("{nmae} 你好", ctx))
    assertEquals("{name:xx}", Templates.render("{name:xx}", ctx))
  }

  @Test
  fun 一言_有就用_没有用内置句子且同一天同一人固定() {
    val ctx = TemplateContext("小明", 3, at(7))
    assertEquals("早上好，人间值得。", Templates.render("{greeting}，{hitokoto}", ctx.copy(hitokoto = " 人间值得。 ")))
    val a = Templates.render("{hitokoto}", ctx)
    assertTrue(a in Templates.FALLBACK_HITOKOTO)
    assertEquals(a, Templates.render("{hitokoto}", ctx.copy(now = at(22))))
    assertTrue(Templates.render("{hitokoto}", ctx.copy(hitokoto = "")) in Templates.FALLBACK_HITOKOTO)
  }

  @Test
  fun 挑文案_避开最近发给这个人的() {
    val ctx = TemplateContext("a", 5, at(9))
    val pool = listOf("🔥", "续火花~", "第 {days} 天")
    repeat(40) {
      val raw = Templates.choose(pool, ctx, recent = listOf("🔥", "第 6 天"), random = Random(it))
      assertEquals("续火花~", raw)
    }
    // 全都发过：照样挑，不返回空
    repeat(10) { assertTrue(Templates.choose(listOf("🔥"), ctx, recent = listOf("🔥"), random = Random(it)) == "🔥") }
    // 含一言的不算重复
    repeat(10) { assertTrue(Templates.choose(listOf("🔥", "{hitokoto}"), ctx, recent = listOf("🔥"), random = Random(it)) == "{hitokoto}") }
  }

  @Test
  fun 火花天数按今天续上后算_同步到的加一() {
    assertEquals("第 128 天", Templates.render("第 {days} 天", TemplateContext("a", 127, at(9))))
    assertEquals("第 1 天", Templates.render("第 {days} 天", TemplateContext("a", 0, at(9))))
  }

  @Test
  fun 多余空格合并() {
    assertEquals("第 天", Templates.render("第 {days} 天", TemplateContext("a", null, at(9))))
  }

  @Test
  fun 一言接口返回解析() {
    assertEquals("一本书上每多一个公式，就会减少一半读者。", Hitokoto.parse("""{"id":4850,"hitokoto":"一本书上每多一个公式，就会减少一半读者。","type":"k"}"""))
    assertNull(Hitokoto.parse("""{"hitokoto":"  "}"""))
    assertNull(Hitokoto.parse("<html>502</html>"))
    assertNull(Hitokoto.parse("""{"hitokoto":"${"长".repeat(80)}"}"""))
  }

  @Test
  fun 一言接口连不上返回null不抛异常() = kotlinx.coroutines.runBlocking {
    assertNull(Hitokoto.fetch("http://hitokoto.sparkkeeper.invalid/", 2_000))
  }

  @Test
  fun 默认文案都能正常替换_没有残留的大括号() {
    val ctx = TemplateContext("小明", 128, at(20))
    for (t in app.sparkkeeper.data.Db.DEFAULT_MESSAGES) {
      val out = Templates.render(t, ctx)
      assertTrue("$t -> $out", out.isNotBlank() && !out.contains('{') && !out.contains('}'))
    }
  }
}

class TextMatchTest {
  @Test
  fun 忽略空白和全角() {
    assertEquals(TextMatch.normalize("续 火花～\n"), TextMatch.normalize("续火花~"))
  }

  @Test
  fun 去掉表情和表情代码后比较() {
    assertEquals("续火花~", TextMatch.plain("续火花~ 🔥"))
    assertEquals("", TextMatch.plain("🔥❤️👍🏻"))
    assertEquals("早上好", TextMatch.plain("早上好 ☀️[微笑]"))
    assertEquals("打卡第3天", TextMatch.plain("打卡 🔥 第 3 天"))
  }

  @Test
  fun 首字() {
    assertEquals("小", TextMatch.initial(" 小明"))
    assertEquals("🔥", TextMatch.initial("🔥火"))
    assertEquals("A", TextMatch.initial("abc"))
    assertEquals("?", TextMatch.initial("  "))
  }
}

class SettingsTest {
  @Test
  fun 发送间隔夹在范围内且最小不大于最大() {
    val s = Repo.sanitize(Settings(sendDelayMinSec = 30, sendDelayMaxSec = 5, reminderMinute = 5000))
    assertEquals(30, s.sendDelayMinSec)
    assertEquals(30, s.sendDelayMaxSec)
    assertTrue(s.reminderMinute in 0 until 1440)
    assertEquals(1, Repo.sanitize(Settings(sendDelayMinSec = 0, sendDelayMaxSec = 0)).sendDelayMinSec)
  }
}

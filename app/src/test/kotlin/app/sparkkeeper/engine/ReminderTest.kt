package app.sparkkeeper.engine

import java.time.Duration
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

class ReminderTest {
  private val now = LocalDateTime.of(2026, 12, 8, 19, 0)

  @Test
  fun 今天还没到点就排到今天() {
    assertEquals(Duration.ofHours(1), Reminder.delayUntil(20 * 60, now))
  }

  @Test
  fun 已经过了或正好是现在就排到明天() {
    assertEquals(Duration.ofHours(23), Reminder.delayUntil(18 * 60, now))
    assertEquals(Duration.ofHours(24), Reminder.delayUntil(19 * 60, now))
  }

  @Test
  fun 启动时离提醒不到半分钟_仍排今天_刚响完才往后推() {
    val almost = LocalDateTime.of(2026, 12, 8, 19, 59, 45)
    assertEquals(Duration.ofSeconds(15), Reminder.delayUntil(20 * 60, almost))
    assertEquals(Duration.ofHours(24).plusSeconds(15), Reminder.delayUntil(20 * 60, almost, leadSec = 30))
  }
}

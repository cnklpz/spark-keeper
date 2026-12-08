package app.sparkkeeper.core

import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** 火花按北京时间的自然日计算，所有"今天"都以这个时区为准。 */
object Days {
  val zone: ZoneId = ZoneId.of("Asia/Shanghai")
  private val dayFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd")
  private val weekdays = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

  fun at(ms: Long): ZonedDateTime = Instant.ofEpochMilli(ms).atZone(zone)

  fun dayOf(ms: Long = System.currentTimeMillis()): String = at(ms).format(dayFormat)

  fun weekday(ms: Long): String = weekdays[at(ms).dayOfWeek.value - 1]

  /** 12月8日 */
  fun dateLabel(ms: Long): String = at(ms).let { "${it.monthValue}月${it.dayOfMonth}日" }

  /** 08:30 */
  fun clock(ms: Long): String = at(ms).let { "%02d:%02d".format(it.hour, it.minute) }

  /** 列表里用的相对日期：今天 / 昨天 / 12月6日 */
  fun relativeDay(day: String, today: String = dayOf()): String {
    if (day == today) return "今天"
    val yesterday = dayOf(System.currentTimeMillis() - 86_400_000L)
    if (day == yesterday) return "昨天"
    val parts = day.split("-")
    return if (parts.size == 3) "${parts[1].toInt()}月${parts[2].toInt()}日" else day
  }
}

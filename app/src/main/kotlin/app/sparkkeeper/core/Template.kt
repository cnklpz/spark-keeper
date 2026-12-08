package app.sparkkeeper.core

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.random.Random

data class TemplateContext(
  val friendName: String,
  /** 好友列表里显示的火花天数；未知时为 null */
  val streakDays: Int?,
  val now: Long = System.currentTimeMillis(),
  /** {hitokoto} 换成的一句话；为 null 时用内置句子（预览、断网时） */
  val hitokoto: String? = null,
)

object Templates {
  /** 文案编辑器里的变量按钮：插入的内容 to 按钮文字 */
  val VARIABLES =
    listOf(
      "{name}" to "昵称",
      "{days}" to "火花天数",
      "{greeting}" to "问候",
      "{hitokoto}" to "一言",
      "{date}" to "日期",
      "{weekday}" to "星期",
      "{time}" to "时间",
      "{now:yyyy-MM-dd}" to "自定义格式",
    )

  /** 自定义时间格式的说明，编辑器里显示 */
  const val FORMAT_HELP = "自定义格式写成 {now:格式}：yyyy 年、MM 月、dd 日、HH 时、mm 分、EEEE 星期，例如 {now:M月d日 HH:mm}"

  private val pattern = Regex("\\{(\\w+)(?::([^{}]+))?\\}")
  private val zone: ZoneId = ZoneId.of("Asia/Shanghai")

  /** 断网或一言接口不可用时的备用句子 */
  val FALLBACK_HITOKOTO =
    listOf(
      "今天也要好好吃饭。",
      "慢慢来，比较快。",
      "愿你被这个世界温柔以待。",
      "平凡的日子里也有光。",
      "保持热爱，奔赴山海。",
      "晚风很温柔，你也是。",
      "日子是自己的，开心最重要。",
      "把每一天都过成喜欢的样子。",
    )

  fun usesHitokoto(text: String): Boolean = text.contains("{hitokoto}")

  /** 按北京时间的时段问候 */
  fun greeting(now: Long): String =
    when (Instant.ofEpochMilli(now).atZone(zone).hour) {
      in 5..8 -> "早上好"
      in 9..10 -> "上午好"
      in 11..12 -> "中午好"
      in 13..17 -> "下午好"
      in 18..22 -> "晚上好"
      else -> "晚安"
    }

  /** 把文案里的变量换成实际内容。{days} 是今天续上后的天数（同步到的天数 +1），未知时换成空串；写错的变量和格式原样保留，方便在预览里发现。 */
  fun render(text: String, ctx: TemplateContext): String =
    pattern
      .replace(text) { m ->
        val key = m.groupValues[1]
        val arg = m.groupValues[2]
        when {
          arg.isNotEmpty() -> if (key == "now" || key == "date" || key == "time") format(ctx.now, arg) ?: m.value else m.value
          key == "name" -> ctx.friendName
          // 同步到的是昨天为止的天数，今天这条发出去火花就多一天
          key == "days" -> ctx.streakDays?.let { (it + 1).toString() } ?: ""
          key == "date" -> Days.dateLabel(ctx.now)
          key == "weekday" -> Days.weekday(ctx.now)
          key == "time" -> Days.clock(ctx.now)
          key == "greeting" -> greeting(ctx.now)
          key == "hitokoto" -> ctx.hitokoto?.trim()?.ifEmpty { null } ?: fallbackHitokoto(ctx)
          else -> m.value
        }
      }
      .replace(Regex("[ \\t]{2,}"), " ")
      .trim()

  /** 没拿到一言时按日期和昵称固定挑一句，同一天同一个人预览和发送一致 */
  private fun fallbackHitokoto(ctx: TemplateContext): String {
    val seed = (Days.dayOf(ctx.now) + ctx.friendName).hashCode()
    return FALLBACK_HITOKOTO[Math.floorMod(seed, FALLBACK_HITOKOTO.size)]
  }

  private fun format(now: Long, pattern: String): String? =
    try {
      DateTimeFormatter.ofPattern(pattern, Locale.CHINA).format(Instant.ofEpochMilli(now).atZone(zone))
    } catch (e: IllegalArgumentException) {
      null
    } catch (e: java.time.DateTimeException) {
      null
    }

  /**
   * 从文案库里随机挑一条原始文案（未替换变量）。
   * 火花天数未知时避开含 {days} 的；尽量不和最近发给这个人的几条重复（[recent] 是已经发出的成品）。
   */
  fun choose(pool: List<String>, ctx: TemplateContext, recent: List<String> = emptyList(), random: Random = Random.Default): String? {
    val usable = pool.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    if (usable.isEmpty()) return null
    val preferred = (if (ctx.streakDays == null) usable.filter { !it.contains("{days}") } else usable).ifEmpty { usable }
    // 含一言的每次内容都不同，不算重复；其它的按替换后的成品比较
    val fresh = preferred.filter { usesHitokoto(it) || render(it, ctx) !in recent }.ifEmpty { preferred }
    return fresh[random.nextInt(fresh.size)]
  }

  /** choose + render，不取一言（用内置句子） */
  fun pick(pool: List<String>, ctx: TemplateContext, random: Random = Random.Default): String? =
    choose(pool, ctx, random = random)?.let { render(it, ctx).ifEmpty { null } }
}

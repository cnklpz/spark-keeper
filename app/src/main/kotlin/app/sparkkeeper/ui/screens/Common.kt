package app.sparkkeeper.ui.screens

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import app.sparkkeeper.data.AccountStatus
import app.sparkkeeper.data.AccountView
import app.sparkkeeper.data.ItemStatus
import app.sparkkeeper.data.RunStatus
import app.sparkkeeper.ui.kit.Mark
import java.time.LocalDate

/** 一些页面之间共用的文案和小工具 */
internal object Labels {
  private val weekdays = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

  /** "2026-12-08" → "12月8日 周二" */
  fun dayWithWeekday(day: String): String =
    runCatching {
        val d = LocalDate.parse(day)
        "${d.monthValue}月${d.dayOfMonth}日 ${weekdays[d.dayOfWeek.value - 1]}"
      }
      .getOrDefault(day)

  /** 记录页的分组名：今天 / 昨天 / 12月6日（以 state.day 为准，不依赖手机时钟） */
  fun relativeDay(day: String, today: String): String =
    runCatching {
        val d = LocalDate.parse(day)
        val t = LocalDate.parse(today)
        when (d) {
          t -> "今天"
          t.minusDays(1) -> "昨天"
          else -> if (d.year == t.year) "${d.monthValue}月${d.dayOfMonth}日" else "${d.year}年${d.monthValue}月${d.dayOfMonth}日"
        }
      }
      .getOrDefault(day)

  fun accountStatus(s: AccountStatus): String =
    when (s) {
      AccountStatus.NEW -> "未登录"
      AccountStatus.ACTIVE -> "已登录"
      AccountStatus.EXPIRED -> "登录已失效"
      AccountStatus.CHALLENGE -> "需要安全验证"
    }

  fun runStatus(s: RunStatus): String =
    when (s) {
      RunStatus.RUNNING -> "进行中"
      RunStatus.SUCCESS -> "成功"
      RunStatus.PARTIAL -> "部分失败"
      RunStatus.FAILED -> "失败"
      RunStatus.CANCELLED -> "已停止"
    }

  fun runMark(s: RunStatus): Mark =
    when (s) {
      RunStatus.RUNNING -> Mark.RUNNING
      RunStatus.SUCCESS -> Mark.DONE
      RunStatus.PARTIAL -> Mark.UNCERTAIN
      RunStatus.FAILED -> Mark.FAILED
      RunStatus.CANCELLED -> Mark.STOPPED
    }

  fun itemStatus(s: ItemStatus): String =
    when (s) {
      ItemStatus.SENT -> "已发送"
      ItemStatus.UNCERTAIN -> "未确认"
      ItemStatus.FAILED -> "失败"
    }

  fun itemMark(s: ItemStatus): Mark =
    when (s) {
      ItemStatus.SENT -> Mark.DONE
      ItemStatus.UNCERTAIN -> Mark.UNCERTAIN
      ItemStatus.FAILED -> Mark.FAILED
    }

  fun clock(ms: Long): String = app.sparkkeeper.core.Days.clock(ms)

  /** 账号卡上一行说明：抖音昵称 */
  fun accountSubtitle(a: AccountView): String =
    when {
      a.account.nickname != null -> "抖音：${a.account.nickname}"
      a.account.status == AccountStatus.NEW -> "还没登录抖音"
      else -> "抖音昵称未读取"
    }
}

/** 列表是否已经滚动（用来给顶栏加分隔线） */
@Composable
internal fun LazyListState.isScrolled(): Boolean {
  val s by remember(this) { derivedStateOf { firstVisibleItemIndex > 0 || firstVisibleItemScrollOffset > 0 } }
  return s
}

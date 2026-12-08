package app.sparkkeeper.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import app.sparkkeeper.data.Friend
import app.sparkkeeper.data.ItemStatus
import app.sparkkeeper.data.TodayState
import app.sparkkeeper.data.todayState
import app.sparkkeeper.ui.kit.ButtonKind
import app.sparkkeeper.ui.kit.ButtonSize
import app.sparkkeeper.ui.kit.ConfirmDialog
import app.sparkkeeper.ui.kit.DisabledReason
import app.sparkkeeper.ui.kit.SparkButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sparkkeeper.data.RunItem
import app.sparkkeeper.data.RunRecord
import app.sparkkeeper.data.RunStatus
import app.sparkkeeper.ui.AppModel
import app.sparkkeeper.ui.AppState
import app.sparkkeeper.ui.kit.Divider
import app.sparkkeeper.ui.kit.EmptyState
import app.sparkkeeper.ui.kit.Icon
import app.sparkkeeper.ui.kit.Icons
import app.sparkkeeper.ui.kit.SheetFor
import app.sparkkeeper.ui.kit.SkeletonRows
import app.sparkkeeper.ui.kit.SparkColors
import app.sparkkeeper.ui.kit.SparkSpace
import app.sparkkeeper.ui.kit.SparkType
import app.sparkkeeper.ui.kit.StatusMark
import app.sparkkeeper.ui.kit.TopBar
import app.sparkkeeper.ui.kit.Txt
import app.sparkkeeper.ui.kit.pressable

/** [initialRunId]：预览用，直接打开某次记录的明细 */
@Composable
fun HistoryScreen(state: AppState, model: AppModel, modifier: Modifier = Modifier, initialRunId: Long? = null) {
  val list = rememberLazyListState()
  var openId by remember { mutableStateOf(initialRunId) }
  val groups = remember(state.runs) { state.runs.groupBy { it.day }.toList() }

  Column(modifier.fillMaxSize()) {
    TopBar("记录", scrolled = list.isScrolled(), large = true)
    when {
      state.loading -> SkeletonRows(6, Modifier.padding(top = SparkSpace.l))
      state.runs.isEmpty() -> EmptyState(Icons.History, "还没有发送记录", body = "每次一键续火花或单独发送后，结果会记在这里。")
      else ->
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = SparkSpace.xl)) {
          groups.forEach { (day, runs) ->
            item(key = "h$day", contentType = "header") {
              val ok = runs.sumOf { it.ok }
              val fail = runs.sumOf { it.fail }
              Row(Modifier.fillMaxWidth().padding(start = SparkSpace.page, end = SparkSpace.page, top = SparkSpace.l, bottom = 6.dp).animateItem(), verticalAlignment = Alignment.CenterVertically) {
                Txt(Labels.relativeDay(day, state.day), style = SparkType.bodyStrong, modifier = Modifier.weight(1f))
                Txt(if (fail > 0) "成功 $ok · 失败 $fail" else "成功 $ok", style = SparkType.caption)
              }
            }
            items(runs, key = { it.id }, contentType = { "run" }) { r ->
              RunRow(r, Modifier.animateItem()) { openId = r.id }
            }
          }
        }
    }
  }

  val open = state.runs.find { it.id == openId }
  SheetFor(open, onDismiss = { openId = null }, title = { "${it.accountName} · ${Labels.relativeDay(it.day, state.day)} ${Labels.clock(it.startedAt)}" }) { r ->
    RunDetail(r, state, model, onDone = { openId = null })
  }
}

@Composable
private fun RunRow(r: RunRecord, modifier: Modifier, onClick: () -> Unit) {
  Row(
    modifier
      .fillMaxWidth()
      .heightIn(min = 64.dp)
      .pressable(scaleDown = false, label = "查看明细", onClick = onClick)
      .padding(start = SparkSpace.page, end = 12.dp, top = 12.dp, bottom = 12.dp),
    verticalAlignment = Alignment.Top,
  ) {
    StatusMark(Labels.runMark(r.status), Modifier.padding(top = 2.dp), size = 18.dp)
    Spacer(Modifier.width(SparkSpace.m))
    Column(Modifier.weight(1f)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        // 名字 + 状态占满左边，时间固定在最右
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
          Txt(r.accountName, style = SparkType.bodyStrong, maxLines = 1, modifier = Modifier.weight(1f, fill = false))
          Spacer(Modifier.width(8.dp))
          Txt(Labels.runStatus(r.status), style = SparkType.caption, color = SparkColors.ink, maxLines = 1)
        }
        Spacer(Modifier.width(8.dp))
        Txt(Labels.clock(r.startedAt), style = SparkType.caption)
      }
      Spacer(Modifier.height(2.dp))
      Txt(countsText(r), style = SparkType.caption)
      if (r.error != null) {
        Spacer(Modifier.height(2.dp))
        Txt(r.error, style = SparkType.caption, color = SparkColors.ink, maxLines = 1)
      }
    }
    Icon(Icons.ChevronRight, null, tint = SparkColors.ink3, size = 18.dp, modifier = Modifier.padding(start = 8.dp, top = 2.dp))
  }
}

private fun countsText(r: RunRecord): String =
  buildList {
      add("成功 ${r.ok}")
      if (r.fail > 0) add("失败 ${r.fail}")
      if (r.uncertain > 0) add("未确认 ${r.uncertain}")
      if (r.status == RunStatus.RUNNING || r.status == RunStatus.CANCELLED) add("共 ${r.total}")
    }
    .joinToString(" · ")

/** 这条记录能不能重试：好友还在、不是重名、今天还没确认发出 */
internal fun retryTarget(item: RunItem, friends: Map<Long, Friend>, day: String): Friend? {
  if (item.status == ItemStatus.SENT) return null
  val f = friends[item.friendId ?: return null] ?: return null
  if (f.duplicateName) return null
  if (f.todayState(day) == TodayState.SENT) return null
  return f
}

@Composable
private fun RunDetail(r: RunRecord, state: AppState, model: AppModel, onDone: () -> Unit) {
  // 记录随发送实时更新：进行中的那次也能看到最新结果
  val items by produceState<List<RunItem>?>(null, r.id, r.ok, r.fail, r.uncertain, r.status) { value = model.runItems(r.id) }
  val friendList by remember(r.accountId) { model.friends(r.accountId) }.collectAsState(initial = null)
  val friends = remember(friendList) { friendList.orEmpty().associateBy { it.id } }
  val account = state.accounts.find { it.account.id == r.accountId }
  val blocked =
    when {
      account == null -> "这个账号已经删除"
      !account.usable -> "账号需要先登录"
      state.run != null -> "正在发送，结束后再重试"
      state.sync != null -> "正在同步好友，完成后再重试"
      state.browser != null -> "先关闭打开的网页"
      else -> null
    }
  var confirmUncertain by remember { mutableStateOf<Friend?>(null) }
  val retry = { ids: List<Long> ->
    model.sendToFriends(r.accountId, ids)
    onDone()
  }
  Column {
    Row(Modifier.padding(horizontal = SparkSpace.page, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
      StatusMark(Labels.runMark(r.status), size = 16.dp)
      Spacer(Modifier.width(8.dp))
      Txt("${Labels.runStatus(r.status)} · ${countsText(r)}", style = SparkType.caption, color = SparkColors.ink)
    }
    if (r.error != null) {
      Txt(r.error, style = SparkType.caption, modifier = Modifier.padding(horizontal = SparkSpace.page, vertical = 4.dp))
    }
    val list = items
    // 同一个好友只算最后一条（重试过的不重复列）
    // 批量重试只重发确定失败的：之后又发过一次、结果未确认的不算在内，免得一天收到两条
    val failedTargets =
      list.orEmpty()
        .filter { it.status == ItemStatus.FAILED }
        .mapNotNull { retryTarget(it, friends, state.day) }
        .filter { it.todayState(state.day) != TodayState.UNCERTAIN }
        .distinctBy { it.id }
    if (failedTargets.isNotEmpty()) {
      Column(Modifier.padding(horizontal = SparkSpace.page, vertical = SparkSpace.s)) {
        SparkButton(
          "重试失败的 ${failedTargets.size} 个",
          { retry(failedTargets.map { it.id }) },
          fill = true,
          icon = Icons.Refresh,
          enabled = blocked == null,
        )
        DisabledReason(blocked)
      }
    }
    Spacer(Modifier.height(SparkSpace.s))
    Divider()
    when {
      list == null -> SkeletonRows(4, Modifier.padding(top = SparkSpace.l), avatar = false)
      list.isEmpty() -> Txt("这次没有给任何好友发送。", style = SparkType.caption, modifier = Modifier.padding(SparkSpace.page))
      else ->
        list.forEach { item ->
          Row(Modifier.fillMaxWidth().padding(horizontal = SparkSpace.page, vertical = 12.dp), verticalAlignment = Alignment.Top) {
            StatusMark(Labels.itemMark(item.status), Modifier.padding(top = 2.dp), size = 16.dp)
            Spacer(Modifier.width(SparkSpace.m))
            Column(Modifier.weight(1f)) {
              Row(verticalAlignment = Alignment.CenterVertically) {
                // 名字 + 状态占满左边，时间固定在最右
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                  Txt(item.friendName, style = SparkType.bodyStrong, maxLines = 1, modifier = Modifier.weight(1f, fill = false))
                  Spacer(Modifier.width(8.dp))
                  Txt(Labels.itemStatus(item.status), style = SparkType.caption, color = SparkColors.ink, maxLines = 1)
                }
                Spacer(Modifier.width(8.dp))
                Txt(Labels.clock(item.at), style = SparkType.caption)
              }
              if (item.message.isNotEmpty()) {
                Txt(
                  item.message,
                  Modifier.padding(top = 6.dp).background(SparkColors.surface2, androidx.compose.foundation.shape.RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 6.dp),
                  SparkType.body.copy(fontSize = 14.sp, lineHeight = 20.sp),
                )
              }
              if (item.error != null) {
                Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.Top) {
                  Txt("原因：", style = SparkType.caption, color = SparkColors.ink)
                  Txt(item.error, style = SparkType.caption, color = SparkColors.ink)
                }
              }
              val target = retryTarget(item, friends, state.day)
              if (target != null) {
                // 按好友现在的状态决定要不要先确认：这条记录是失败，但之后那次可能结果未确认
                val askFirst = item.status == ItemStatus.UNCERTAIN || target.todayState(state.day) == TodayState.UNCERTAIN
                SparkButton(
                  if (askFirst) "再发一次" else "重试",
                  { if (askFirst) confirmUncertain = target else retry(listOf(target.id)) },
                  Modifier.padding(top = 8.dp),
                  kind = ButtonKind.Secondary,
                  size = ButtonSize.Small,
                  icon = Icons.Refresh,
                  enabled = blocked == null,
                )
              }
            }
          }
        }
    }
  }
  val pending = confirmUncertain
  ConfirmDialog(
    visible = pending != null,
    title = "再给「${pending?.name ?: ""}」发一次？",
    body = "上次没能确认有没有发出，可能已经发出去了。再发一次，对方可能会收到两条。",
    confirmText = "再发一次",
    onConfirm = {
      pending?.let { retry(listOf(it.id)) }
      confirmUncertain = null
    },
    onDismiss = { confirmUncertain = null },
    danger = false,
  )
}

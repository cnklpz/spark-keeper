package app.sparkkeeper.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sparkkeeper.core.TemplateContext
import app.sparkkeeper.core.TextMatch
import app.sparkkeeper.data.AccountStatus
import app.sparkkeeper.data.AccountView
import app.sparkkeeper.data.Friend
import app.sparkkeeper.data.SparkState
import app.sparkkeeper.data.TodayState
import app.sparkkeeper.data.todayState
import app.sparkkeeper.ui.AppModel
import app.sparkkeeper.ui.AppState
import app.sparkkeeper.ui.BrowserPurpose
import app.sparkkeeper.ui.kit.Avatar
import app.sparkkeeper.ui.kit.Badge
import app.sparkkeeper.ui.kit.ButtonKind
import app.sparkkeeper.ui.kit.ButtonSize
import app.sparkkeeper.ui.kit.Checkbox
import app.sparkkeeper.ui.kit.Chip
import app.sparkkeeper.ui.kit.ConfirmDialog
import app.sparkkeeper.ui.kit.DisabledReason
import app.sparkkeeper.ui.kit.Divider
import app.sparkkeeper.ui.kit.EmptyState
import app.sparkkeeper.ui.kit.ExtraIcons
import app.sparkkeeper.ui.kit.Icon
import app.sparkkeeper.ui.kit.IconButton
import app.sparkkeeper.ui.kit.Icons
import app.sparkkeeper.ui.kit.LocalToaster
import app.sparkkeeper.ui.kit.Mark
import app.sparkkeeper.ui.kit.Notice
import app.sparkkeeper.ui.kit.ProgressBar
import app.sparkkeeper.ui.kit.Segmented
import app.sparkkeeper.ui.kit.SheetFor
import app.sparkkeeper.ui.kit.SkeletonRows
import app.sparkkeeper.ui.kit.SparkButton
import app.sparkkeeper.ui.kit.SparkColors
import app.sparkkeeper.ui.kit.SparkMotion
import app.sparkkeeper.ui.kit.SparkSpace
import app.sparkkeeper.ui.kit.SparkType
import app.sparkkeeper.ui.kit.Spinner
import app.sparkkeeper.ui.kit.StatusMark
import app.sparkkeeper.ui.kit.Switch
import app.sparkkeeper.ui.kit.TextInput
import app.sparkkeeper.ui.kit.ToastKind
import app.sparkkeeper.ui.kit.TopBar
import app.sparkkeeper.ui.kit.Txt
import app.sparkkeeper.ui.kit.motionTween
import app.sparkkeeper.ui.kit.pressable

enum class FriendFilter(val label: String) { ALL("全部"), ON("已勾选"), PENDING("今天未发"), FAILED("失败") }

private fun Friend.matches(f: FriendFilter, day: String): Boolean =
  when (f) {
    FriendFilter.ALL -> true
    FriendFilter.ON -> enabled
    FriendFilter.PENDING -> enabled && lastSentDay != day
    FriendFilter.FAILED -> todayState(day) == TodayState.FAILED
  }

/**
 * 好友页。[accountId] 是当前选中的账号（null 时取第一个），切换时回调 [onSelectAccount]。
 * [initialFilter] 让测试 / 预览直接打开某个筛选；[initialSheetFriendId] 让预览直接打开某个好友的弹层。
 */
@Composable
fun FriendsScreen(
  state: AppState,
  model: AppModel,
  accountId: Long?,
  onSelectAccount: (Long) -> Unit,
  onAddAccount: () -> Unit,
  modifier: Modifier = Modifier,
  initialFilter: FriendFilter = FriendFilter.ALL,
  initialQuery: String = "",
  initialSheetFriendId: Long? = null,
) {
  val account = state.accounts.find { it.account.id == accountId } ?: state.accounts.firstOrNull()
  Column(modifier.fillMaxSize()) {
    if (state.loading) {
      TopBar("好友", large = true)
      SkeletonRows(8, Modifier.padding(top = SparkSpace.l))
      return@Column
    }
    if (account == null) {
      TopBar("好友", large = true)
      EmptyState(Icons.Users, "还没有账号", body = "先添加一个抖音账号并登录，才能读取好友列表。", action = { SparkButton("添加账号", onAddAccount, icon = Icons.Plus) })
      return@Column
    }
    FriendsContent(state, model, account, onSelectAccount, initialFilter, initialQuery, initialSheetFriendId)
  }
}

@Composable
private fun FriendsContent(
  state: AppState,
  model: AppModel,
  account: AccountView,
  onSelectAccount: (Long) -> Unit,
  initialFilter: FriendFilter,
  initialQuery: String,
  initialSheetFriendId: Long?,
) {
  val accId = account.account.id
  val friendsFlow = remember(accId) { model.friends(accId) }
  // 逻辑层返回 StateFlow 时直接拿当前值，避免切换账号时闪一下骨架
  @Suppress("UNCHECKED_CAST")
  val friends by friendsFlow.collectAsState(initial = (friendsFlow as? kotlinx.coroutines.flow.StateFlow<List<Friend>>)?.value)
  var query by rememberSaveable(accId, stateSaver = androidx.compose.ui.text.input.TextFieldValue.Saver) { mutableStateOf(TextFieldValue(initialQuery)) }
  var filter by rememberSaveable(accId) { mutableStateOf(initialFilter) }
  var sheetId by remember(accId) { mutableStateOf(initialSheetFriendId) }
  var expandedError by remember(accId) { mutableStateOf<Long?>(null) }
  val list = rememberLazyListState()
  val syncing = state.sync?.takeIf { it.accountId == accId }
  val day = state.day

  // 切换账号时新查询返回前，collectAsState 还拿着上一个账号的结果：只认当前账号的，免得"全不选"之类改到别的账号
  val all = remember(friends, accId) { friends.orEmpty().filter { it.accountId == accId } }
  val q = TextMatch.normalize(query.text).lowercase()
  val shown = remember(all, filter, q, day) { all.filter { it.matches(filter, day) && (q.isEmpty() || TextMatch.normalize(it.name).lowercase().contains(q)) } }
  val counts = remember(all, day) { FriendFilter.entries.associateWith { f -> all.count { it.matches(f, day) } } }

  TopBar(
    "好友",
    scrolled = list.isScrolled(),
    large = true,
    // 只有一个账号时没有切换条，在副标题里写出账号名
    subtitle =
      listOfNotNull(
          account.account.name.takeIf { state.accounts.size == 1 },
          if (friends != null && all.isNotEmpty()) "已勾选 ${counts[FriendFilter.ON]} · 共 ${all.size}" else null,
        )
        .joinToString(" · ")
        .ifEmpty { null },
  ) {
    if (account.usable && all.isNotEmpty()) {
      SparkButton(
        if (syncing != null) "同步中" else "同步好友",
        { model.syncFriends(accId) },
        kind = ButtonKind.Secondary,
        size = ButtonSize.Small,
        icon = Icons.Refresh,
        loading = syncing != null,
        enabled = state.run == null && (state.sync == null || syncing != null),
        modifier = Modifier.padding(end = 8.dp),
      )
    }
  }

  if (state.accounts.size > 1) {
    AccountSwitcher(state.accounts, accId, onSelectAccount)
  }

  // 同步进度条
  AnimatedVisibility(syncing != null, enter = expandVertically(motionTween(SparkMotion.normal)) + fadeIn(motionTween(SparkMotion.normal)), exit = shrinkVertically(motionTween(SparkMotion.normal)) + fadeOut(motionTween(SparkMotion.fast))) {
    Column(Modifier.padding(horizontal = SparkSpace.page, vertical = SparkSpace.s)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Spinner(size = 14.dp, stroke = 1.5.dp)
        Spacer(Modifier.width(8.dp))
        Txt(syncing?.text ?: "正在同步好友", style = SparkType.caption, color = SparkColors.ink, modifier = Modifier.weight(1f), maxLines = 1)
        Txt("已找到 ${syncing?.found ?: 0} 个会话", style = SparkType.caption)
      }
      Spacer(Modifier.height(8.dp))
      ProgressBar(null, height = 3.dp)
    }
  }

  if (!account.usable) {
    NotLoggedIn(account, state.run != null) { purpose -> model.openBrowser(accId, purpose) }
    return
  }
  if (friends == null) {
    SkeletonRows(8, Modifier.padding(top = SparkSpace.l))
    return
  }
  if (all.isEmpty()) {
    EmptyState(
      Icons.Users,
      if (syncing != null) "正在读取会话列表" else "还没有好友",
      body = "同步一次，从抖音私信的会话列表里读取好友和火花天数。",
      action = {
        SparkButton(
          if (syncing != null) "同步中" else "同步好友",
          { model.syncFriends(accId) },
          icon = Icons.Refresh,
          loading = syncing != null,
          enabled = state.run == null && (state.sync == null || syncing != null),
        )
      },
    )
    return
  }

  // 搜索 + 筛选
  Column(Modifier.padding(horizontal = SparkSpace.page)) {
    TextInput(
      query,
      { query = it },
      placeholder = "搜索昵称",
      leading = Icons.Search,
      trailing =
        if (query.text.isNotEmpty()) {
          { IconButton(Icons.Close, "清空搜索", { query = TextFieldValue("") }, iconSize = 18.dp) }
        } else null,
    )
  }
  Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = SparkSpace.page), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    FriendFilter.entries.forEach { f -> Chip("${f.label} ${counts[f] ?: 0}", filter == f, { filter = f }) }
  }

  LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = SparkSpace.xl)) {
    item(key = "bulk", contentType = "bulk") {
      Row(Modifier.fillMaxWidth().padding(start = SparkSpace.page, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Txt(if (shown.size == all.size) "${shown.size} 个好友" else "筛选出 ${shown.size} 个", style = SparkType.caption, modifier = Modifier.weight(1f))
        val canOn = shown.any { !it.enabled }
        val canOff = shown.any { it.enabled }
        SparkButton("全选", { model.setFriendsEnabled(shown.filter { !it.enabled }.map { it.id }, true) }, kind = ButtonKind.Text, size = ButtonSize.Small, enabled = canOn)
        SparkButton("全不选", { model.setFriendsEnabled(shown.filter { it.enabled }.map { it.id }, false) }, kind = ButtonKind.Text, size = ButtonSize.Small, enabled = canOff)
      }
    }
    if (shown.isEmpty()) {
      item(key = "none", contentType = "none") {
        EmptyState(Icons.Search, if (q.isNotEmpty()) "没有找到「${query.text.trim()}」" else "这里没有好友", body = if (filter != FriendFilter.ALL) "换个筛选条件看看。" else null)
      }
    }
    items(shown, key = { it.id }, contentType = { "friend" }) { f ->
      FriendRow(
        f = f,
        day = day,
        expanded = expandedError == f.id,
        onToggleError = { expandedError = if (expandedError == f.id) null else f.id },
        onCheck = { model.setFriendsEnabled(listOf(f.id), it) },
        onClick = { sheetId = f.id },
        modifier = Modifier.animateItem(),
      )
    }
  }

  FriendSheet(
    friend = all.find { it.id == sheetId },
    account = account,
    state = state,
    model = model,
    onDismiss = { sheetId = null },
  )
}

@Composable
private fun AccountSwitcher(accounts: List<AccountView>, selected: Long, onSelect: (Long) -> Unit) {
  if (accounts.size <= 3) {
    Segmented(accounts.map { it.account.id to it.account.name }, selected, onSelect, Modifier.padding(horizontal = SparkSpace.page).padding(bottom = SparkSpace.s))
  } else {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = SparkSpace.page), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      accounts.forEach { a -> Chip(a.account.name, a.account.id == selected, { onSelect(a.account.id) }) }
    }
  }
}

@Composable
private fun NotLoggedIn(account: AccountView, running: Boolean, onOpen: (BrowserPurpose) -> Unit) {
  val st = account.account.status
  EmptyState(
    icon = if (st == AccountStatus.CHALLENGE) Icons.Shield else Icons.LogIn,
    title =
      when (st) {
        AccountStatus.NEW -> "「${account.account.name}」还没登录"
        AccountStatus.EXPIRED -> "「${account.account.name}」登录已失效"
        else -> "「${account.account.name}」需要安全验证"
      },
    body = if (st == AccountStatus.CHALLENGE) "抖音要求验证身份，在网页里完成后就能读取好友。" else "登录抖音网页版后才能读取好友列表。",
    action = {
      Column(horizontalAlignment = Alignment.CenterHorizontally) {
        if (st == AccountStatus.CHALLENGE) {
          SparkButton("去验证", { onOpen(BrowserPurpose.VERIFY) }, icon = Icons.Shield, enabled = !running)
        } else {
          SparkButton(if (st == AccountStatus.NEW) "登录" else "重新登录", { onOpen(BrowserPurpose.LOGIN) }, icon = Icons.LogIn, enabled = !running)
        }
        DisabledReason(if (running) "正在发送，结束后再登录" else null)
      }
    },
  )
}

/** 火花天数：实心火焰 + 数字；快熄灭 = 描边火焰 + "快熄灭了" */
@Composable
internal fun SparkLabel(f: Friend, modifier: Modifier = Modifier) {
  val days = f.streakDays
  when {
    f.sparkState == SparkState.NONE -> Unit
    f.sparkState == SparkState.FADING ->
      Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Flame, "火花快熄灭了", size = 14.dp)
        Spacer(Modifier.width(3.dp))
        Txt(if (days != null) "$days · 快熄灭了" else "快熄灭了", style = SparkType.caption, color = SparkColors.ink)
      }
    days != null ->
      Row(modifier.semantics { contentDescription = "火花 $days 天" }, verticalAlignment = Alignment.CenterVertically) {
        Icon(ExtraIcons.FlameFilled, null, size = 13.dp)
        Spacer(Modifier.width(3.dp))
        Txt("$days", style = SparkType.caption.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium), color = SparkColors.ink)
      }
  }
}

/** 今天的状态：图标 + 文字 */
@Composable
internal fun TodayLabel(state: TodayState, modifier: Modifier = Modifier) {
  val (mark, text) =
    when (state) {
      TodayState.SENT -> Mark.DONE to "已发"
      TodayState.UNCERTAIN -> Mark.UNCERTAIN to "未确认"
      TodayState.FAILED -> Mark.FAILED to "失败"
      TodayState.PENDING -> Mark.PENDING to "待发"
      TodayState.OFF -> return
    }
  Row(modifier, verticalAlignment = Alignment.CenterVertically) {
    StatusMark(mark, size = 13.dp)
    Spacer(Modifier.width(4.dp))
    Txt(text, style = SparkType.caption, color = if (state == TodayState.PENDING) SparkColors.ink2 else SparkColors.ink)
  }
}

@Composable
private fun FriendRow(f: Friend, day: String, expanded: Boolean, onToggleError: () -> Unit, onCheck: (Boolean) -> Unit, onClick: () -> Unit, modifier: Modifier) {
  val today = f.todayState(day)
  Row(
    modifier
      .fillMaxWidth()
      .heightIn(min = 68.dp)
      .pressable(scaleDown = false, label = "打开${f.name}的设置", onClick = onClick)
      .padding(start = SparkSpace.page, end = 8.dp, top = 10.dp, bottom = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Avatar(TextMatch.initial(f.name), square = f.isGroup, dim = f.missing, modifier = Modifier.alpha(if (f.missing) 0.6f else 1f))
    Spacer(Modifier.width(SparkSpace.m))
    Column(Modifier.weight(1f).alpha(if (f.missing) 0.55f else 1f)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Txt(f.name, style = SparkType.body.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium), maxLines = 1, modifier = Modifier.weight(1f, fill = false))
        if (f.isGroup) {
          Spacer(Modifier.width(6.dp))
          Badge("群")
        }
        if (f.customMessage != null) {
          Spacer(Modifier.width(6.dp))
          Icon(Icons.Pencil, "有专属文案", tint = SparkColors.ink2, size = 13.dp)
        }
      }
      Spacer(Modifier.height(3.dp))
      Row(verticalAlignment = Alignment.CenterVertically) {
        SparkLabel(f)
        if (f.sparkState != SparkState.NONE && (f.streakDays != null || f.sparkState == SparkState.FADING) && today != TodayState.OFF) {
          Txt("  ·  ", style = SparkType.caption, color = SparkColors.ink3)
        }
        TodayLabel(today)
        if (today == TodayState.FAILED && f.lastError != null) {
          Txt(
            if (expanded) "收起" else "原因",
            Modifier.clip(RoundedCornerShape(6.dp)).pressable(scaleDown = false, label = if (expanded) "收起失败原因" else "查看失败原因", onClick = onToggleError).padding(horizontal = 6.dp, vertical = 2.dp),
            SparkType.caption.copy(fontSize = 13.sp),
            SparkColors.ink2,
          )
        }
      }
      if (f.duplicateName) {
        Row(Modifier.padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically) {
          Icon(Icons.Warning, null, size = 13.dp)
          Spacer(Modifier.width(4.dp))
          Txt("重名，无法发送", style = SparkType.caption, color = SparkColors.ink)
        }
      }
      if (f.missing) {
        Txt("最近没在会话列表里", style = SparkType.caption, modifier = Modifier.padding(top = 3.dp))
      }
      AnimatedVisibility(expanded && f.lastError != null, enter = expandVertically(motionTween(SparkMotion.normal)) + fadeIn(motionTween(SparkMotion.normal)), exit = shrinkVertically(motionTween(SparkMotion.normal)) + fadeOut(motionTween(SparkMotion.fast))) {
        Txt(f.lastError ?: "", Modifier.padding(top = 6.dp).clip(RoundedCornerShape(8.dp)).background2().padding(horizontal = 10.dp, vertical = 8.dp), SparkType.caption, SparkColors.ink)
      }
    }
    Checkbox(f.enabled, onCheck, contentDescription = "勾选${f.name}参与一键续火花")
  }
}

private fun Modifier.background2(): Modifier = this.background(SparkColors.surface2)

// ───────────────────────── 好友弹层 ─────────────────────────

@Composable
private fun FriendSheet(friend: Friend?, account: AccountView, state: AppState, model: AppModel, onDismiss: () -> Unit) {
  var confirmDelete by remember { mutableStateOf<Friend?>(null) }
  val toaster = LocalToaster.current
  SheetFor(friend, onDismiss = onDismiss, title = { it.name }) { f ->
    val today = f.todayState(state.day)
    Column(Modifier.padding(horizontal = SparkSpace.page)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        SparkLabel(f)
        if (f.sparkState != SparkState.NONE && f.streakDays != null) Spacer(Modifier.width(12.dp))
        TodayLabel(today)
        if (f.isGroup) {
          Spacer(Modifier.width(12.dp))
          Badge("群聊")
        }
      }
      if (today == TodayState.FAILED && f.lastError != null) {
        Spacer(Modifier.height(SparkSpace.m))
        Notice("失败原因：${f.lastError}", icon = Icons.Warning)
      }
      if (f.duplicateName) {
        Spacer(Modifier.height(SparkSpace.m))
        Notice("会话列表里有同名的人，App 分不清是哪一个，发送时会跳过。", icon = Icons.Warning)
      }
      if (f.missing) {
        Spacer(Modifier.height(SparkSpace.m))
        Notice("最近一次同步没在会话列表里看到 TA，可能是会话被删了或者太久没聊。", icon = Icons.Info)
      }
    }
    Spacer(Modifier.height(SparkSpace.s))
    Row(Modifier.fillMaxWidth().padding(horizontal = SparkSpace.page), verticalAlignment = Alignment.CenterVertically) {
      Column(Modifier.weight(1f)) {
        Txt("参与一键续火花", style = SparkType.body)
        Txt(if (f.enabled) "每天一键续火花时会发给 TA" else "一键续火花会跳过 TA", style = SparkType.caption)
      }
      Switch(f.enabled, { model.setFriendsEnabled(listOf(f.id), it) }, contentDescription = "参与一键续火花")
    }
    Divider(Modifier.padding(horizontal = SparkSpace.page, vertical = SparkSpace.s))

    var text by remember(f.id) { mutableStateOf(TextFieldValue(f.customMessage.orEmpty())) }
    Column(Modifier.padding(horizontal = SparkSpace.page)) {
      Spacer(Modifier.height(SparkSpace.s))
      TextInput(text, { text = it }, placeholder = "留空则从文案库里随机挑", singleLine = false, minLines = 2, maxLength = 200, label = "专属文案")
      Spacer(Modifier.height(SparkSpace.s))
      VariableBar({ text = text.insert(it) })
      if (text.text.isNotBlank()) {
        Spacer(Modifier.height(SparkSpace.s))
        TemplatePreview(text.text, ctx = TemplateContext(f.name, f.streakDays), caption = "预览")
      }
      val changed = text.text.trim() != f.customMessage.orEmpty().trim()
      AnimatedVisibility(changed, enter = expandVertically(motionTween(SparkMotion.normal)) + fadeIn(motionTween(SparkMotion.normal)), exit = shrinkVertically(motionTween(SparkMotion.normal)) + fadeOut(motionTween(SparkMotion.fast))) {
        SparkButton(
          if (text.text.isBlank()) "改回用文案库" else "保存专属文案",
          {
            model.setFriendMessage(f.id, text.text.trim().ifEmpty { null })
            toaster.show(if (text.text.isBlank()) "已改回用文案库" else "已保存", ToastKind.SUCCESS)
          },
          kind = ButtonKind.Secondary,
          fill = true,
          modifier = Modifier.padding(top = SparkSpace.m),
        )
      }

      Spacer(Modifier.height(SparkSpace.l))
      val reason =
        when {
          f.duplicateName -> "重名的好友无法发送"
          !account.usable -> "账号需要先登录"
          state.run != null -> "正在发送，结束后再试"
          state.sync != null -> "正在同步好友，完成后再试"
          else -> null
        }
      SparkButton(
        if (today == TodayState.SENT || today == TodayState.UNCERTAIN) "再给 TA 发一条" else "立即给 TA 发",
        {
          model.sendToFriends(f.accountId, listOf(f.id))
          onDismiss()
        },
        fill = true,
        size = ButtonSize.Large,
        icon = Icons.Send,
        enabled = reason == null,
      )
      DisabledReason(reason)
      Spacer(Modifier.height(SparkSpace.m))
      SparkButton("移除", { confirmDelete = f }, kind = ButtonKind.Danger, fill = true, icon = Icons.Trash, enabled = state.run == null)
    }
  }
  val del = confirmDelete
  ConfirmDialog(
    visible = del != null,
    title = "移除「${del?.name ?: ""}」？",
    body = "只从 App 的列表里移除，不影响抖音里的好友和聊天记录。",
    confirmText = "移除",
    onConfirm = {
      del?.let { model.deleteFriend(it.id) }
      confirmDelete = null
      onDismiss()
    },
    onDismiss = { confirmDelete = null },
  )
}

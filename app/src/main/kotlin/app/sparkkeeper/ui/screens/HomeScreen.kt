package app.sparkkeeper.ui.screens

import app.sparkkeeper.ui.kit.tw
import app.sparkkeeper.ui.kit.LocalReduceMotion
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sparkkeeper.core.TextMatch
import app.sparkkeeper.data.AccountStatus
import app.sparkkeeper.data.AccountView
import app.sparkkeeper.ui.AppModel
import app.sparkkeeper.ui.AppState
import app.sparkkeeper.ui.BrowserPurpose
import app.sparkkeeper.ui.RunPhase
import app.sparkkeeper.ui.RunProgress
import app.sparkkeeper.ui.StageMode
import app.sparkkeeper.ui.StageSlot
import app.sparkkeeper.ui.kit.AnimatedNumber
import app.sparkkeeper.ui.kit.AppearIn
import app.sparkkeeper.ui.kit.Avatar
import app.sparkkeeper.ui.kit.Badge
import app.sparkkeeper.ui.kit.ButtonKind
import app.sparkkeeper.ui.kit.ButtonSize
import app.sparkkeeper.ui.kit.Card
import app.sparkkeeper.ui.kit.ConfirmDialog
import app.sparkkeeper.ui.kit.DisabledReason
import app.sparkkeeper.ui.kit.Divider
import app.sparkkeeper.ui.kit.EmptyState
import app.sparkkeeper.ui.kit.Icon
import app.sparkkeeper.ui.kit.IconButton
import app.sparkkeeper.ui.kit.Icons
import app.sparkkeeper.ui.kit.Mark
import app.sparkkeeper.ui.kit.MenuItem
import app.sparkkeeper.ui.kit.Notice
import app.sparkkeeper.ui.kit.ProgressBar
import app.sparkkeeper.ui.kit.SectionTitle
import app.sparkkeeper.ui.kit.Sheet
import app.sparkkeeper.ui.kit.SheetFor
import app.sparkkeeper.ui.kit.Skeleton
import app.sparkkeeper.ui.kit.SparkButton
import app.sparkkeeper.ui.kit.SparkColors
import app.sparkkeeper.ui.kit.SparkMotion
import app.sparkkeeper.ui.kit.SparkSpace
import app.sparkkeeper.ui.kit.SparkType
import app.sparkkeeper.ui.kit.Spinner
import app.sparkkeeper.ui.kit.StatusMark
import app.sparkkeeper.ui.kit.TextInput
import app.sparkkeeper.ui.kit.TopBar
import app.sparkkeeper.ui.kit.Txt
import app.sparkkeeper.ui.kit.motionTween

/** 首页能不能开始一键续火花，不能的话为什么 */
internal data class StartGate(val reason: String?, val done: Boolean, val note: String? = null, val goFriends: Boolean = false)

internal fun startGate(state: AppState): StartGate {
  val accounts = state.accounts
  val enabled = accounts.filter { it.account.enabled }
  val skipped = enabled.filter { !it.usable && it.friendEnabled > 0 }
  val note = if (skipped.isNotEmpty() && state.runnableAccounts.isNotEmpty()) "「${skipped.joinToString("」「") { it.account.name }}」需要重新登录，这次会跳过" else null
  return when {
    accounts.isEmpty() -> StartGate("先添加账号", false)
    enabled.isEmpty() -> StartGate("所有账号都已暂停参与，在账号菜单里恢复", false)
    enabled.all { it.account.status == AccountStatus.NEW } -> StartGate("先登录账号", false)
    enabled.none { it.usable } -> StartGate("账号需要重新登录", false)
    state.totalEnabled == 0 -> StartGate("先在好友页勾选要续的好友", false, goFriends = true)
    state.runnableAccounts.isEmpty() ->
      if (skipped.any { it.pendingToday > 0 }) StartGate("账号需要重新登录", false) else StartGate("今天的火花都续上了", true)
    state.sync != null -> StartGate("正在同步「${state.sync.accountName}」的好友，完成后再开始", false, note)
    else -> StartGate(null, false, note)
  }
}

@Composable
fun HomeScreen(
  state: AppState,
  model: AppModel,
  onGoFriends: (Long?) -> Unit,
  modifier: Modifier = Modifier,
  // 以下三个只给预览 / 界面测试用：直接展开画面、打开某账号菜单、打开添加账号
  initialStageOpen: Boolean = false,
  initialMenuAccountId: Long? = null,
  initialShowAdd: Boolean = false,
) {
  val list = rememberLazyListState()
  val rm = LocalReduceMotion.current
  var showAdd by rememberSaveable { mutableStateOf(initialShowAdd) }
  var menuFor by remember { mutableStateOf(state.accounts.find { it.account.id == initialMenuAccountId }) }
  var renameFor by remember { mutableStateOf<AccountView?>(null) }
  var deleteFor by remember { mutableStateOf<AccountView?>(null) }
  val addBlocked = !state.multiAccount && state.accounts.isNotEmpty()

  Column(modifier.fillMaxSize()) {
    TopBar(title = if (state.day.isEmpty()) "今天" else Labels.dayWithWeekday(state.day), scrolled = list.isScrolled(), large = true) {
      if (state.settings.demoMode) app.sparkkeeper.ui.kit.Badge("演示模式", filled = true)
    }
    if (state.loading) {
      HomeSkeleton()
      return@Column
    }
    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = SparkSpace.xl)) {
      if (state.accounts.isEmpty()) {
        item(key = "empty") { HomeEmpty(onAdd = { showAdd = true }) }
        return@LazyColumn
      }
      item(key = "main") {
        Box(Modifier.padding(horizontal = SparkSpace.page).padding(top = SparkSpace.s)) {
          AnimatedContent(
            targetState = state.run != null,
            transitionSpec = { fadeIn(tw(SparkMotion.page, rm)).togetherWith(fadeOut(tw(SparkMotion.normal, rm))) },
            label = "mainPanel",
          ) { running ->
            if (running && state.run != null) {
              RunPanel(state.run, model, initialStageOpen)
            } else if (!running) {
              TodayPanel(state, model, onGoFriends)
            }
          }
        }
      }
      item(key = "accountsTitle") {
        SectionTitle("账号 ${state.accounts.size}", Modifier.animateItem()) {
          SparkButton(
            "添加账号",
            { showAdd = true },
            kind = ButtonKind.Text,
            size = ButtonSize.Small,
            icon = Icons.Plus,
            enabled = !addBlocked && state.run == null,
          )
        }
      }
      if (addBlocked) {
        item(key = "addBlocked") {
          Notice("当前系统 WebView 版本不支持多账号隔离，请在应用商店更新 Android System WebView", Modifier.padding(horizontal = SparkSpace.page).padding(bottom = SparkSpace.m).animateItem(), icon = Icons.Info)
        }
      }
      items(state.accounts, key = { it.account.id }) { a ->
        AccountCard(
          a = a,
          state = state,
          model = model,
          onMenu = { menuFor = a },
          modifier = Modifier.padding(horizontal = SparkSpace.page).padding(bottom = SparkSpace.m).animateItem(),
        )
      }
    }
  }

  AddAccountSheet(
    visible = showAdd,
    existing = state.accounts.map { it.account.name },
    onDismiss = { showAdd = false },
    onAdd = {
      showAdd = false
      model.addAccount(it)
    },
  )

  SheetFor(menuFor, onDismiss = { menuFor = null }, title = { it.account.name }) { a ->
    val busy = state.run != null
    MenuItem("重命名", Icons.Pencil, {
      menuFor = null
      renameFor = a
    })
    MenuItem(
      if (a.account.enabled) "暂停参与一键续火花" else "恢复参与一键续火花",
      if (a.account.enabled) Icons.Pause else Icons.Play,
      {
        model.setAccountEnabled(a.account.id, !a.account.enabled)
        menuFor = null
      },
      note = if (a.account.enabled) "暂停后一键续火花会跳过这个账号" else "当前一键续火花会跳过这个账号",
    )
    MenuItem(
      "在网页里查看",
      Icons.Monitor,
      {
        menuFor = null
        model.openBrowser(a.account.id, BrowserPurpose.VIEW)
      },
      enabled = a.usable && !busy,
      note = if (!a.usable) "登录后才能查看" else if (busy) "发送中，结束后再看" else "打开抖音私信页，确认消息有没有发出去",
    )
    Divider(Modifier.padding(vertical = 4.dp, horizontal = SparkSpace.page))
    MenuItem(
      "删除账号",
      Icons.Trash,
      {
        menuFor = null
        deleteFor = a
      },
      enabled = !busy,
      note = if (busy) "发送中不能删除" else null,
    )
  }

  RenameSheet(
    account = renameFor,
    existing = state.accounts.map { it.account.name },
    onDismiss = { renameFor = null },
    onSave = { id, name ->
      model.renameAccount(id, name)
      renameFor = null
    },
  )

  val del = deleteFor
  ConfirmDialog(
    visible = del != null,
    title = "删除「${del?.account?.name ?: ""}」？",
    body = "会删掉这个账号的好友列表、发送记录和手机上的抖音登录数据。抖音账号本身不受影响。",
    confirmText = "删除",
    onConfirm = {
      del?.let { model.deleteAccount(it.account.id) }
      deleteFor = null
    },
    onDismiss = { deleteFor = null },
  )
}

// ───────────────────────── 今日进度 + 主按钮 ─────────────────────────

@Composable
private fun TodayPanel(state: AppState, model: AppModel, onGoFriends: (Long?) -> Unit) {
  val gate = startGate(state)
  val total = state.totalEnabled
  val sent = state.totalSent
  val failed = state.totalFailed
  Card(padding = 20.dp) {
    Column {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Txt("今日已续", style = SparkType.caption, modifier = Modifier.weight(1f))
        if (failed > 0) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            StatusMark(Mark.FAILED, size = 14.dp)
            Spacer(Modifier.width(4.dp))
            Txt("失败 $failed", style = SparkType.caption, color = SparkColors.ink)
          }
        }
      }
      Spacer(Modifier.height(4.dp))
      Row(verticalAlignment = Alignment.Bottom) {
        AnimatedNumber(sent, SparkType.display)
        Txt(" / $total", style = SparkType.title.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Normal, fontFeatureSettings = "tnum"), color = SparkColors.ink3, modifier = Modifier.padding(bottom = 6.dp))
      }
      Spacer(Modifier.height(SparkSpace.m))
      ProgressBar(if (total == 0) 0f else sent.toFloat() / total, height = 6.dp)
      Spacer(Modifier.height(SparkSpace.s))
      val pending = state.accounts.filter { it.account.enabled }.sumOf { it.pendingToday }
      Txt(
        when {
          total == 0 -> "还没有勾选好友"
          pending == 0 -> "勾选的 $total 个好友今天都发过了"
          else -> "还有 $pending 个待续"
        },
        style = SparkType.caption,
      )
      Spacer(Modifier.height(20.dp))
      if (gate.done) {
        DoneButton()
      } else {
        SparkButton(
          "一键续火花",
          { model.startRun() },
          size = ButtonSize.Large,
          icon = Icons.Flame,
          fill = true,
          enabled = gate.reason == null,
        )
        if (gate.reason != null) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            DisabledReason(gate.reason, Modifier.weight(1f))
            if (gate.goFriends) {
              SparkButton("去勾选", { onGoFriends(null) }, kind = ButtonKind.Text, size = ButtonSize.Small, modifier = Modifier.padding(top = 4.dp))
            }
          }
        } else if (gate.note != null) {
          DisabledReason(gate.note, icon = Icons.Info)
        }
      }
    }
  }
}

/** 今天都发完了：主按钮变成完成态（描边 + 实心勾） */
@Composable
private fun DoneButton() {
  Row(
    Modifier.fillMaxWidth().height(56.dp).border(1.dp, SparkColors.line, RoundedCornerShape(12.dp)).padding(horizontal = 16.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.Center,
  ) {
    StatusMark(Mark.DONE, size = 20.dp)
    Spacer(Modifier.width(10.dp))
    Txt("今天的火花都续上了", style = SparkType.label.copy(fontSize = 16.sp))
  }
}

// ───────────────────────── 运行面板 ─────────────────────────

@Composable
private fun RunPanel(run: RunProgress, model: AppModel, initialStageOpen: Boolean) {
  var showStage by rememberSaveable { mutableStateOf(initialStageOpen) }
  val rm = LocalReduceMotion.current
  val stageHeight = (LocalConfiguration.current.screenHeightDp * 0.4f).dp
  Card(padding = 20.dp) {
    Column {
      Row(verticalAlignment = Alignment.CenterVertically) {
        when (run.phase) {
          RunPhase.PAUSED -> Icon(Icons.Pause, null, size = 18.dp)
          else -> Spinner(size = 18.dp)
        }
        Spacer(Modifier.width(10.dp))
        Txt(
          when (run.phase) {
            RunPhase.PAUSED -> "已暂停"
            RunPhase.STOPPING -> "正在停止"
            else -> "正在续火花"
          },
          style = SparkType.headline,
          modifier = Modifier.weight(1f),
        )
        if (run.accountCount > 1) Badge("第 ${run.accountIndex}/${run.accountCount} 个账号")
      }
      Spacer(Modifier.height(6.dp))
      AnimatedContent(run.text, transitionSpec = { fadeIn(tw(SparkMotion.normal, rm)).togetherWith(fadeOut(tw(SparkMotion.fast, rm))) }, label = "runText") {
        Txt(it, style = SparkType.caption, maxLines = 2)
      }

      Spacer(Modifier.height(SparkSpace.l))
      Row(verticalAlignment = Alignment.CenterVertically) {
        Avatar(TextMatch.initial(run.accountName), size = 32.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
          Txt(run.accountName, style = SparkType.bodyStrong, maxLines = 1)
          val who = run.friendName
          Txt(
            when {
              run.phase == RunPhase.SENDING && who != null -> "正在发给 $who"
              run.phase == RunPhase.WAITING && who != null && run.text.contains("重试") -> "$who 没发出去，等网络恢复后自动重试"
              run.phase == RunPhase.WAITING && who != null -> "刚发完 $who，稍等一下再发下一个"
              else -> "当前账号"
            },
            style = SparkType.caption,
            maxLines = 1,
          )
        }
        Row(verticalAlignment = Alignment.Bottom) {
          AnimatedNumber(run.done, SparkType.headline)
          Txt("/${run.total}", style = SparkType.caption, modifier = Modifier.padding(bottom = 2.dp))
        }
      }
      Spacer(Modifier.height(10.dp))
      ProgressBar(if (run.total == 0 || run.phase == RunPhase.OPENING || run.phase == RunPhase.PREPARING || run.phase == RunPhase.SYNCING) null else run.done.toFloat() / run.total, height = 6.dp)

      Spacer(Modifier.height(SparkSpace.l))
      Row(Modifier.fillMaxWidth()) {
        Counter("成功", run.ok, Mark.DONE, Modifier.weight(1f))
        Counter("失败", run.fail, Mark.FAILED, Modifier.weight(1f))
        Counter("未确认", run.uncertain, Mark.UNCERTAIN, Modifier.weight(1f))
      }

      if (run.recent.isNotEmpty()) {
        Spacer(Modifier.height(SparkSpace.l))
        Divider()
        Spacer(Modifier.height(SparkSpace.s))
        Txt("最近", style = SparkType.small, modifier = Modifier.padding(vertical = 4.dp))
        Column {
          run.recent.take(5).forEach { item ->
            key(item.id) {
              AppearIn {
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                  StatusMark(Labels.itemMark(item.status), size = 16.dp)
                  Spacer(Modifier.width(10.dp))
                  Txt(item.friendName, style = SparkType.body.copy(fontSize = 14.sp), maxLines = 1, modifier = Modifier.weight(1f))
                  Spacer(Modifier.width(8.dp))
                  // 状态 / 原因靠右，最多 160dp，长原因截断
                  Txt(item.error ?: Labels.itemStatus(item.status), style = SparkType.caption, maxLines = 1, modifier = Modifier.widthIn(max = 160.dp), align = TextAlign.End)
                }
              }
            }
          }
        }
      }

      if (run.phase == RunPhase.PAUSED) {
        Spacer(Modifier.height(SparkSpace.m))
        Notice("已暂停，回到前台后继续", icon = Icons.Pause)
      }

      if (run.viewable) {
        AnimatedVisibility(showStage, enter = expandVertically(motionTween(SparkMotion.page)) + fadeIn(motionTween(SparkMotion.page)), exit = shrinkVertically(motionTween(SparkMotion.normal)) + fadeOut(motionTween(SparkMotion.fast))) {
          Column {
            Spacer(Modifier.height(SparkSpace.l))
            // 网页画面：只看模式，可拖动缩放，不会点到网页
            StageSlot(Modifier.fillMaxWidth().height(stageHeight).clip(RoundedCornerShape(12.dp)).border(1.dp, SparkColors.line, RoundedCornerShape(12.dp)), StageMode.VIEW_ONLY)
          }
        }
      }

      Spacer(Modifier.height(SparkSpace.l))
      Row(horizontalArrangement = Arrangement.spacedBy(SparkSpace.m)) {
        if (run.viewable) {
          SparkButton(
            if (showStage) "收起画面" else "查看画面",
            { showStage = !showStage },
            Modifier.weight(1f),
            kind = ButtonKind.Secondary,
            icon = if (showStage) Icons.ChevronDown else Icons.Eye,
            fill = true,
          )
        }
        val stopping = run.phase == RunPhase.STOPPING
        SparkButton(
          if (stopping) "正在停止…" else "停止",
          { model.stopRun() },
          Modifier.weight(1f),
          kind = ButtonKind.Danger,
          icon = app.sparkkeeper.ui.kit.ExtraIcons.StopFilled,
          loading = stopping,
          fill = true,
        )
      }
      Spacer(Modifier.height(SparkSpace.s))
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Phone, null, tint = SparkColors.ink2, size = 14.dp)
        Spacer(Modifier.width(6.dp))
        Txt("发完之前不要划掉火花管家", style = SparkType.caption)
      }
    }
  }
}

@Composable
private fun Counter(label: String, value: Int, mark: Mark, modifier: Modifier) {
  Column(modifier) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      StatusMark(mark, size = 14.dp)
      Spacer(Modifier.width(6.dp))
      Txt(label, style = SparkType.caption)
    }
    Spacer(Modifier.height(2.dp))
    AnimatedNumber(value, SparkType.number)
  }
}

// ───────────────────────── 账号卡 ─────────────────────────

@Composable
private fun AccountCard(a: AccountView, state: AppState, model: AppModel, onMenu: () -> Unit, modifier: Modifier) {
  val acc = a.account
  val syncing = state.sync?.takeIf { it.accountId == acc.id }
  val running = state.run != null
  val dim = !acc.enabled
  Card(modifier, padding = 0.dp) {
    Column {
      Row(Modifier.padding(start = SparkSpace.l, top = SparkSpace.l, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Avatar(TextMatch.initial(acc.name), size = 44.dp, dim = dim)
        Spacer(Modifier.width(SparkSpace.m))
        Column(Modifier.weight(1f)) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Txt(acc.name, style = SparkType.headline, color = if (dim) SparkColors.ink2 else SparkColors.ink, maxLines = 1, modifier = Modifier.weight(1f, fill = false))
            Spacer(Modifier.width(8.dp))
            AccountStatusBadge(a)
          }
          Txt(Labels.accountSubtitle(a), style = SparkType.caption, maxLines = 1)
        }
        IconButton(Icons.More, "「${acc.name}」的更多操作", onMenu)
      }
      // 新账号还没好友时，"今日 0/0"没有信息量，不显示
      if (acc.status != AccountStatus.NEW || a.friendTotal > 0) Row(Modifier.padding(horizontal = SparkSpace.l).padding(top = SparkSpace.m), verticalAlignment = Alignment.CenterVertically) {
        Txt("今日", style = SparkType.caption)
        Spacer(Modifier.width(6.dp))
        Txt("${a.sentToday}/${a.friendEnabled}", style = SparkType.bodyStrong)
        if (a.failedToday > 0) {
          Spacer(Modifier.width(SparkSpace.l))
          StatusMark(Mark.FAILED, size = 14.dp)
          Spacer(Modifier.width(4.dp))
          Txt("失败 ${a.failedToday}", style = SparkType.caption, color = SparkColors.ink)
        }
        Spacer(Modifier.weight(1f))
        Txt("好友 ${a.friendTotal}", style = SparkType.caption)
      }
      AnimatedVisibility(syncing != null, enter = expandVertically(motionTween(SparkMotion.normal)) + fadeIn(motionTween(SparkMotion.normal)), exit = shrinkVertically(motionTween(SparkMotion.normal)) + fadeOut(motionTween(SparkMotion.fast))) {
        Column(Modifier.padding(horizontal = SparkSpace.l).padding(top = SparkSpace.m)) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Spinner(size = 14.dp, stroke = 1.5.dp)
            Spacer(Modifier.width(8.dp))
            Txt("正在同步好友 · 已找到 ${syncing?.found ?: 0} 个会话", style = SparkType.caption, color = SparkColors.ink, maxLines = 1)
          }
          Spacer(Modifier.height(8.dp))
          ProgressBar(null, height = 3.dp)
        }
      }
      Spacer(Modifier.height(SparkSpace.m))
      Divider()
      Row(Modifier.fillMaxWidth().padding(horizontal = SparkSpace.s, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        when (acc.status) {
          AccountStatus.NEW, AccountStatus.EXPIRED ->
            SparkButton(if (acc.status == AccountStatus.NEW) "登录" else "重新登录", { model.openBrowser(acc.id, BrowserPurpose.LOGIN) }, kind = ButtonKind.Text, size = ButtonSize.Small, icon = Icons.LogIn, enabled = !running)
          AccountStatus.CHALLENGE ->
            SparkButton("去验证", { model.openBrowser(acc.id, BrowserPurpose.VERIFY) }, kind = ButtonKind.Text, size = ButtonSize.Small, icon = Icons.Shield, enabled = !running)
          AccountStatus.ACTIVE -> {
            SparkButton(
              "只发这个账号",
              { model.startRun(listOf(acc.id)) },
              kind = ButtonKind.Text,
              size = ButtonSize.Small,
              icon = Icons.Send,
              enabled = !running && state.sync == null && a.pendingToday > 0,
            )
            SparkButton(
              if (syncing != null) "同步中" else "同步好友",
              { model.syncFriends(acc.id) },
              kind = ButtonKind.Text,
              size = ButtonSize.Small,
              icon = Icons.Refresh,
              loading = syncing != null,
              enabled = !running && (state.sync == null || syncing != null),
            )
          }
        }
      }
      val hint =
        when {
          running -> null
          acc.status == AccountStatus.EXPIRED -> "登录失效了，重新登录后才能发"
          acc.status == AccountStatus.CHALLENGE -> "抖音要求安全验证，需要你在网页里完成"
          acc.status == AccountStatus.NEW -> "在 App 里登录一次抖音网页版"
          acc.status == AccountStatus.ACTIVE && a.friendTotal == 0 && syncing == null -> "还没有好友，先同步好友"
          acc.status == AccountStatus.ACTIVE && a.friendEnabled == 0 && a.friendTotal > 0 -> "还没勾选好友，去好友页勾选"
          acc.status == AccountStatus.ACTIVE && a.pendingToday == 0 && a.friendEnabled > 0 -> "今天都发过了"
          state.sync != null && syncing == null -> "正在同步其他账号，稍后再操作"
          else -> null
        }
      if (hint != null) {
        Txt(hint, style = SparkType.small, color = SparkColors.ink3, modifier = Modifier.padding(start = SparkSpace.l, end = SparkSpace.l, bottom = SparkSpace.m))
      }
    }
  }
}

@Composable
private fun AccountStatusBadge(a: AccountView) {
  when {
    !a.account.enabled -> Badge("已暂停", dashed = true)
    a.account.status == AccountStatus.ACTIVE -> Badge("已登录")
    a.account.status == AccountStatus.NEW -> Badge("未登录", dashed = true)
    else -> Badge(Labels.accountStatus(a.account.status), filled = true)
  }
}

// ───────────────────────── 空状态 / 骨架 ─────────────────────────

@Composable
private fun HomeEmpty(onAdd: () -> Unit) {
  Column(Modifier.fillMaxWidth().padding(horizontal = SparkSpace.page)) {
    EmptyState(
      icon = Icons.Flame,
      title = "还没有抖音账号",
      body = "添加账号后，在 App 里登录一次抖音网页版就能开始。",
      action = { SparkButton("添加账号", onAdd, icon = Icons.Plus, size = ButtonSize.Large) },
    )
    Card(padding = 20.dp) {
      Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Step(1, "登录", "添加账号后在 App 里登录抖音网页版")
        Step(2, "勾好友", "同步好友列表，勾选要续火花的人")
        Step(3, "一键续火花", "每天回来点一下，App 依次给每个人发一条")
      }
    }
  }
}

@Composable
private fun Step(n: Int, title: String, body: String) {
  Row {
    Box(Modifier.size(28.dp).background(SparkColors.ink, CircleShape), contentAlignment = Alignment.Center) {
      Txt("$n", style = SparkType.label.copy(fontSize = 13.sp), color = SparkColors.white)
    }
    Spacer(Modifier.width(SparkSpace.m))
    Column {
      Txt(title, style = SparkType.bodyStrong)
      Txt(body, style = SparkType.caption)
    }
  }
}

@Composable
private fun HomeSkeleton() {
  Column(Modifier.fillMaxWidth().padding(horizontal = SparkSpace.page).padding(top = SparkSpace.s)) {
    Card(padding = 20.dp) {
      Column {
        Skeleton(Modifier.width(64.dp).height(14.dp))
        Spacer(Modifier.height(12.dp))
        Skeleton(Modifier.width(120.dp).height(40.dp))
        Spacer(Modifier.height(16.dp))
        Skeleton(Modifier.fillMaxWidth().height(6.dp))
        Spacer(Modifier.height(24.dp))
        Skeleton(Modifier.fillMaxWidth().height(56.dp), RoundedCornerShape(12.dp))
      }
    }
    Spacer(Modifier.height(SparkSpace.xl))
    Skeleton(Modifier.width(56.dp).height(12.dp))
    Spacer(Modifier.height(SparkSpace.m))
    repeat(2) {
      Card(padding = SparkSpace.l) {
        Column {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Skeleton(Modifier.size(44.dp), RoundedCornerShape(50))
            Spacer(Modifier.width(12.dp))
            Column {
              Skeleton(Modifier.width(96.dp).height(14.dp))
              Spacer(Modifier.height(8.dp))
              Skeleton(Modifier.width(140.dp).height(10.dp))
            }
          }
          Spacer(Modifier.height(16.dp))
          Skeleton(Modifier.fillMaxWidth(0.6f).height(12.dp))
        }
      }
      Spacer(Modifier.height(SparkSpace.m))
    }
  }
}

// ───────────────────────── 添加 / 重命名账号 ─────────────────────────

private const val NAME_MAX = 12

private fun nameError(name: String, existing: List<String>, self: String? = null): String? {
  val t = name.trim()
  return when {
    t.isEmpty() -> null
    t != self && existing.any { it == t } -> "已经有叫「$t」的账号了"
    else -> null
  }
}

@Composable
fun AddAccountSheet(visible: Boolean, existing: List<String>, onDismiss: () -> Unit, onAdd: (String) -> Unit) {
  var value by remember(visible) { mutableStateOf(TextFieldValue("")) }
  Sheet(visible = visible, onDismiss = onDismiss, title = "添加账号") {
    Column(Modifier.padding(horizontal = SparkSpace.page)) {
      Txt("备注名只在 App 里显示，用来区分多个抖音号。", style = SparkType.caption)
      Spacer(Modifier.height(SparkSpace.l))
      val error = nameError(value.text, existing)
      TextInput(value, { value = it }, placeholder = "例如：大号", maxLength = NAME_MAX, error = error, hint = "${value.text.length}/$NAME_MAX", label = "备注名", autoFocus = true)
      Spacer(Modifier.height(SparkSpace.xl))
      val blank = value.text.isBlank()
      SparkButton("添加并登录", { onAdd(value.text.trim()) }, fill = true, size = ButtonSize.Large, enabled = !blank && error == null)
      DisabledReason(if (blank) "先填一个备注名" else null)
      Spacer(Modifier.height(SparkSpace.s))
      Txt("添加后会打开抖音网页版的登录页。", style = SparkType.small, color = SparkColors.ink3)
    }
  }
}

@Composable
private fun RenameSheet(account: AccountView?, existing: List<String>, onDismiss: () -> Unit, onSave: (Long, String) -> Unit) {
  SheetFor(account, onDismiss = onDismiss, title = { "重命名" }) { a ->
    var value by remember(a.account.id) { mutableStateOf(TextFieldValue(a.account.name)) }
    Column(Modifier.padding(horizontal = SparkSpace.page)) {
      val error = nameError(value.text, existing, a.account.name)
      TextInput(value, { value = it }, placeholder = "备注名", maxLength = NAME_MAX, error = error, hint = "${value.text.length}/$NAME_MAX", label = "备注名", autoFocus = true)
      Spacer(Modifier.height(SparkSpace.xl))
      val blank = value.text.isBlank()
      SparkButton("保存", { onSave(a.account.id, value.text.trim()) }, fill = true, size = ButtonSize.Large, enabled = !blank && error == null)
      DisabledReason(if (blank) "备注名不能为空" else null)
    }
  }
}

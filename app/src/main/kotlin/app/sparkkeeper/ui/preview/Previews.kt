package app.sparkkeeper.ui.preview

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.sparkkeeper.data.Friend
import app.sparkkeeper.ui.AppState
import app.sparkkeeper.ui.BrowserPhase
import app.sparkkeeper.ui.BrowserPurpose
import app.sparkkeeper.ui.SparkShell
import app.sparkkeeper.ui.Tab
import app.sparkkeeper.ui.kit.SparkColors
import app.sparkkeeper.ui.kit.SparkTheme
import app.sparkkeeper.ui.kit.ToastCard
import app.sparkkeeper.ui.kit.ToastData
import app.sparkkeeper.ui.kit.ToastKind
import app.sparkkeeper.ui.kit.Toaster
import app.sparkkeeper.ui.screens.FriendFilter
import app.sparkkeeper.ui.screens.FriendsScreen
import app.sparkkeeper.ui.screens.HistoryScreen
import app.sparkkeeper.ui.screens.HomeScreen
import app.sparkkeeper.ui.screens.MessagesScreen

// 所有预览都按 411×891dp（常见 6.4 寸手机）渲染。

/** 整个 App 外壳 + 假数据。[screen] 用来替换初始页签的内容（打开弹层等）。 */
@Composable
private fun App(
  state: AppState,
  tab: Tab = Tab.HOME,
  friends: Map<Long, List<Friend>> = Samples.friends,
  toaster: Toaster = remember { Toaster() },
  screen: (@Composable (Modifier, FakeAppModel) -> Unit)? = null,
) {
  val model = remember { FakeAppModel(state, friends) }
  SparkTheme { SparkShell(state, model, tab, toaster, screen = screen?.let { s -> { m: Modifier -> s(m, model) } }) }
}

// ───────── 首页 ─────────

@Preview(name = "首页 · 骨架屏", widthDp = 411, heightDp = 891, showBackground = true)
@Composable
fun HomeLoadingPreview() = App(Samples.loading)

@Preview(name = "首页 · 没有账号", widthDp = 411, heightDp = 891, showBackground = true)
@Composable
fun HomeEmptyPreview() = App(Samples.empty)

@Preview(name = "首页 · 正常", widthDp = 411, heightDp = 891, showBackground = true)
@Composable
fun HomeNormalPreview() = App(Samples.normal)

@Preview(name = "首页 · 正常（滚到账号）", widthDp = 411, heightDp = 1500, showBackground = true)
@Composable
fun HomeNormalTallPreview() = App(Samples.normal)

@Preview(name = "首页 · 运行中", widthDp = 411, heightDp = 891, showBackground = true)
@Composable
fun HomeRunningPreview() = App(Samples.running)

@Preview(name = "首页 · 运行中 · 查看画面", widthDp = 411, heightDp = 1300, showBackground = true)
@Composable
fun HomeRunningStagePreview() = App(Samples.running) { m, model -> HomeScreen(Samples.running, model, {}, m, initialStageOpen = true) }

@Preview(name = "首页 · 已暂停", widthDp = 411, heightDp = 1100, showBackground = true)
@Composable
fun HomePausedPreview() = App(Samples.paused)

@Preview(name = "首页 · 正在停止", widthDp = 411, heightDp = 891, showBackground = true)
@Composable
fun HomeStoppingPreview() = App(Samples.stopping)

@Preview(name = "首页 · 全部完成", widthDp = 411, heightDp = 891, showBackground = true)
@Composable
fun HomeDonePreview() = App(Samples.allDone, friends = Samples.allDoneFriends)

@Preview(name = "首页 · 同步中", widthDp = 411, heightDp = 1100, showBackground = true)
@Composable
fun HomeSyncingPreview() = App(Samples.syncing)

@Preview(name = "首页 · 单账号不支持多账号", widthDp = 411, heightDp = 891, showBackground = true)
@Composable
fun HomeSingleNoMultiPreview() = App(Samples.singleNoMulti)

@Preview(name = "首页 · 需要登录", widthDp = 411, heightDp = 891, showBackground = true)
@Composable
fun HomeLoggedOutPreview() = App(Samples.loggedOut, friends = emptyMap())

@Preview(name = "首页 · 账号菜单", widthDp = 411, heightDp = 891, showBackground = true)
@Composable
fun HomeAccountMenuPreview() = App(Samples.normal) { m, model -> HomeScreen(Samples.normal, model, {}, m, initialMenuAccountId = 1) }

@Preview(name = "添加账号弹层", widthDp = 411, heightDp = 891, showBackground = true)
@Composable
fun AddAccountPreview() = App(Samples.normal) { m, model -> HomeScreen(Samples.normal, model, {}, m, initialShowAdd = true) }

// ───────── 好友 ─────────

@Preview(name = "好友 · 正常", widthDp = 411, heightDp = 891, showBackground = true)
@Composable
fun FriendsNormalPreview() = App(Samples.normal, Tab.FRIENDS)

@Preview(name = "好友 · 筛选失败", widthDp = 411, heightDp = 891, showBackground = true)
@Composable
fun FriendsFilterPreview() = App(Samples.normal, Tab.FRIENDS) { m, model -> FriendsScreen(Samples.normal, model, 1, {}, {}, m, initialFilter = FriendFilter.FAILED) }

@Preview(name = "好友 · 搜索无结果", widthDp = 411, heightDp = 891, showBackground = true)
@Composable
fun FriendsSearchEmptyPreview() = App(Samples.normal, Tab.FRIENDS) { m, model -> FriendsScreen(Samples.normal, model, 1, {}, {}, m, initialQuery = "不存在的人") }

@Preview(name = "好友 · 未登录", widthDp = 411, heightDp = 891, showBackground = true)
@Composable
fun FriendsNotLoggedInPreview() = App(Samples.normal, Tab.FRIENDS) { m, model -> FriendsScreen(Samples.normal, model, 3, {}, {}, m) }

@Preview(name = "好友 · 空", widthDp = 411, heightDp = 891, showBackground = true)
@Composable
fun FriendsEmptyPreview() {
  val s = Samples.normal.copy(accounts = Samples.views(Samples.accounts.take(1), emptyMap()))
  App(s, Tab.FRIENDS, friends = mapOf(1L to emptyList()))
}

@Preview(name = "好友 · 同步中", widthDp = 411, heightDp = 891, showBackground = true)
@Composable
fun FriendsSyncingPreview() = App(Samples.syncing, Tab.FRIENDS)

@Preview(name = "好友 · 弹层", widthDp = 411, heightDp = 891, showBackground = true)
@Composable
fun FriendsSheetPreview() = App(Samples.normal, Tab.FRIENDS) { m, model -> FriendsScreen(Samples.normal, model, 1, {}, {}, m, initialSheetFriendId = Samples.friendsMain[0].id) }

@Preview(name = "好友 · 失败好友弹层", widthDp = 411, heightDp = 891, showBackground = true)
@Composable
fun FriendsSheetFailedPreview() = App(Samples.normal, Tab.FRIENDS) { m, model -> FriendsScreen(Samples.normal, model, 1, {}, {}, m, initialSheetFriendId = Samples.friendsMain[4].id) }

@Preview(name = "好友 · 骨架屏", widthDp = 411, heightDp = 891, showBackground = true)
@Composable
fun FriendsLoadingPreview() = App(Samples.loading, Tab.FRIENDS)

@Preview(name = "好友 · 没有账号", widthDp = 411, heightDp = 891, showBackground = true)
@Composable
fun FriendsNoAccountPreview() = App(Samples.empty, Tab.FRIENDS)

// ───────── 文案 ─────────

@Preview(name = "文案 · 正常", widthDp = 411, heightDp = 891, showBackground = true)
@Composable
fun MessagesNormalPreview() = App(Samples.normal, Tab.MESSAGES)

@Preview(name = "文案 · 编辑弹层", widthDp = 411, heightDp = 891, showBackground = true)
@Composable
fun MessagesEditPreview() = App(Samples.normal, Tab.MESSAGES) { m, model -> MessagesScreen(Samples.normal, model, m, initialEditId = 2) }

@Preview(name = "文案 · 新增弹层", widthDp = 411, heightDp = 891, showBackground = true)
@Composable
fun MessagesAddPreview() = App(Samples.normal, Tab.MESSAGES) { m, model -> MessagesScreen(Samples.normal, model, m, initialEditId = -1) }

@Preview(name = "文案 · 全部关闭", widthDp = 411, heightDp = 891, showBackground = true)
@Composable
fun MessagesAllOffPreview() = App(Samples.normal.copy(messages = Samples.messages.map { it.copy(enabled = false) }), Tab.MESSAGES)

@Preview(name = "文案 · 空", widthDp = 411, heightDp = 891, showBackground = true)
@Composable
fun MessagesEmptyPreview() = App(Samples.normal.copy(messages = emptyList()), Tab.MESSAGES)

@Preview(name = "文案 · 删除后撤销", widthDp = 411, heightDp = 891, showBackground = true)
@Composable
fun MessagesUndoPreview() {
  val toaster = remember { Toaster().apply { show("已删除文案", ToastKind.INFO, "撤销") {} } }
  App(Samples.normal.copy(messages = Samples.messages.drop(1)), Tab.MESSAGES, toaster = toaster)
}

// ───────── 记录 ─────────

@Preview(name = "记录 · 正常", widthDp = 411, heightDp = 891, showBackground = true)
@Composable
fun HistoryNormalPreview() = App(Samples.normal, Tab.HISTORY)

@Preview(name = "记录 · 明细弹层", widthDp = 411, heightDp = 891, showBackground = true)
@Composable
fun HistoryDetailPreview() = App(Samples.normal, Tab.HISTORY) { m, model -> HistoryScreen(Samples.normal, model, m, initialRunId = 31) }

@Preview(name = "记录 · 空", widthDp = 411, heightDp = 891, showBackground = true)
@Composable
fun HistoryEmptyPreview() = App(Samples.empty, Tab.HISTORY)

// ───────── 设置 ─────────

@Preview(name = "设置", widthDp = 411, heightDp = 1100, showBackground = true)
@Composable
fun SettingsPreview() = App(Samples.normal, Tab.SETTINGS)

@Preview(name = "设置 · 不支持多账号 / 演示模式", widthDp = 411, heightDp = 1100, showBackground = true)
@Composable
fun SettingsDemoPreview() = App(Samples.singleNoMulti.copy(settings = Samples.settings.copy(demoMode = true, reminderEnabled = false)), Tab.SETTINGS)

// ───────── 网页页面 ─────────

@Preview(name = "网页 · 加载中", widthDp = 411, heightDp = 891, showBackground = true)
@Composable
fun BrowserLoadingPreview() = App(Samples.browser(BrowserPhase.LOADING, progress = 45))

@Preview(name = "网页 · 等待登录", widthDp = 411, heightDp = 891, showBackground = true)
@Composable
fun BrowserLoginPreview() = App(Samples.browser(BrowserPhase.NEED_LOGIN))

@Preview(name = "网页 · 安全验证", widthDp = 411, heightDp = 891, showBackground = true)
@Composable
fun BrowserVerifyPreview() = App(Samples.browser(BrowserPhase.NEED_VERIFY, BrowserPurpose.VERIFY))

@Preview(name = "网页 · 同步中", widthDp = 411, heightDp = 891, showBackground = true)
@Composable
fun BrowserSyncingPreview() = App(Samples.browser(BrowserPhase.SYNCING))

@Preview(name = "网页 · 查看", widthDp = 411, heightDp = 891, showBackground = true)
@Composable
fun BrowserReadyPreview() = App(Samples.browser(BrowserPhase.READY, BrowserPurpose.VIEW))

@Preview(name = "网页 · 出错", widthDp = 411, heightDp = 891, showBackground = true)
@Composable
fun BrowserErrorPreview() = App(Samples.browser(BrowserPhase.ERROR, progress = 100))

// ───────── 其他 ─────────

@Preview(name = "首次使用说明", widthDp = 411, heightDp = 891, showBackground = true)
@Composable
fun IntroPreview() = App(Samples.normal.copy(settings = Samples.settings.copy(introSeen = false)))

@Preview(name = "Toast", widthDp = 411, heightDp = 400, showBackground = true)
@Composable
fun ToastPreview() =
  SparkTheme {
    Column(Modifier.fillMaxSize().background(SparkColors.bg).padding(vertical = 16.dp)) {
      ToastCard(ToastData("同步完成，共 48 个会话", ToastKind.SUCCESS)) {}
      ToastCard(ToastData("「小号」登录已失效，需要重新登录", ToastKind.ERROR)) {}
      ToastCard(ToastData("已暂停，回到前台后继续", ToastKind.INFO)) {}
      ToastCard(ToastData("已删除文案", ToastKind.INFO, "撤销") {}) {}
      ToastCard(ToastData("发送完成：成功 18，失败 2。失败的好友可以在好友页查看原因后重试", ToastKind.ERROR)) {}
    }
  }

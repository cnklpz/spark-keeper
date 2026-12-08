package app.sparkkeeper.ui

import app.sparkkeeper.ui.kit.tw
import app.sparkkeeper.ui.kit.LocalReduceMotion
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import app.sparkkeeper.ui.kit.Divider
import app.sparkkeeper.ui.kit.Icon
import app.sparkkeeper.ui.kit.Icons
import app.sparkkeeper.ui.kit.LocalToaster
import app.sparkkeeper.ui.kit.OverlayHostBox
import app.sparkkeeper.ui.kit.SafeBackHandler
import app.sparkkeeper.ui.kit.SparkColors
import app.sparkkeeper.ui.kit.SparkMotion
import app.sparkkeeper.ui.kit.SparkTheme
import app.sparkkeeper.ui.kit.SparkType
import app.sparkkeeper.ui.kit.ToastHost
import app.sparkkeeper.ui.kit.ToastKind
import app.sparkkeeper.ui.kit.Toaster
import app.sparkkeeper.ui.kit.Txt
import app.sparkkeeper.ui.kit.motionTween
import app.sparkkeeper.ui.screens.BrowserScreen
import app.sparkkeeper.ui.screens.FriendsScreen
import app.sparkkeeper.ui.screens.HistoryScreen
import app.sparkkeeper.ui.screens.HomeScreen
import app.sparkkeeper.ui.screens.IntroScreen
import app.sparkkeeper.ui.screens.MessagesScreen
import app.sparkkeeper.ui.screens.SettingsScreen
import app.sparkkeeper.ui.screens.AddAccountSheet
import app.sparkkeeper.ui.screens.UpdateSheet

enum class Tab(val label: String, val icon: ImageVector) {
  HOME("首页", Icons.Home),
  FRIENDS("好友", Icons.Users),
  MESSAGES("文案", Icons.Message),
  HISTORY("记录", Icons.History),
  SETTINGS("设置", Icons.Settings),
}

/** App 入口：导航、Toast、首次说明、全屏网页页面。 */
@Composable
fun SparkApp(model: AppModel) {
  val state by model.state.collectAsState()
  SparkTheme { SparkShell(state, model) }
}

/**
 * 外壳。拆出来是为了预览 / 界面测试能直接传入某个状态和初始页签。
 * [screen] 不为 null 时用它替换当前页签的内容（预览里打开带弹层的页面用）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SparkShell(
  state: AppState,
  model: AppModel,
  initialTab: Tab = Tab.HOME,
  toaster: Toaster = remember { Toaster() },
  screen: (@Composable (Modifier) -> Unit)? = null,
) {
  var tab by rememberSaveable { mutableStateOf(initialTab) }
  val rm = LocalReduceMotion.current
  var friendsAccount by rememberSaveable { mutableStateOf<Long?>(null) }
  var manualIntro by rememberSaveable { mutableStateOf(false) }
  var addFromFriends by rememberSaveable { mutableStateOf(false) }
  val showIntro = (!state.loading && !state.settings.introSeen) || manualIntro

  LightSystemBars()

  // 逻辑层发来的一次性提示
  LaunchedEffect(model) {
    model.events.collect { e ->
      toaster.show(
        e.text,
        when (e.kind) {
          UiEvent.Kind.SUCCESS -> ToastKind.SUCCESS
          UiEvent.Kind.ERROR -> ToastKind.ERROR
          UiEvent.Kind.INFO -> ToastKind.INFO
        },
      )
    }
  }

  // 不在首页时，返回键先回首页
  SafeBackHandler(enabled = tab != Tab.HOME && state.browser == null && !showIntro) { tab = Tab.HOME }

  CompositionLocalProvider(LocalToaster provides toaster) {
    OverlayHostBox(Modifier.fillMaxSize().background(SparkColors.bg)) {
      CompositionLocalProvider(app.sparkkeeper.ui.kit.LocalBackSuspended provides (state.browser != null || showIntro)) {
      Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.ime)) {
        AnimatedContent(
          targetState = tab,
          modifier = Modifier.weight(1f).fillMaxWidth(),
          transitionSpec = {
            val dir = if (targetState.ordinal > initialState.ordinal) 1 else -1
            (fadeIn(tw(SparkMotion.page, rm)) + slideInHorizontally(tw(SparkMotion.page, rm)) { it / 12 * dir })
              .togetherWith(fadeOut(tw(SparkMotion.normal, rm)) + slideOutHorizontally(tw(SparkMotion.normal, rm)) { -it / 24 * dir })
          },
          label = "tab",
        ) { t ->
          val m = Modifier.fillMaxSize()
          if (screen != null && t == initialTab) {
            screen(m)
          } else {
            when (t) {
              Tab.HOME ->
                HomeScreen(state, model, onGoFriends = { id ->
                  friendsAccount = id ?: friendsAccount
                  tab = Tab.FRIENDS
                }, modifier = m)
              Tab.FRIENDS -> FriendsScreen(state, model, friendsAccount, { friendsAccount = it }, onAddAccount = { addFromFriends = true }, modifier = m)
              Tab.MESSAGES -> MessagesScreen(state, model, m)
              Tab.HISTORY -> HistoryScreen(state, model, m)
              Tab.SETTINGS -> SettingsScreen(state, model, onShowIntro = { manualIntro = true }, modifier = m)
            }
          }
        }
        if (!WindowInsets.isImeVisible) BottomNav(tab) { tab = it }
      }

      AddAccountSheet(
        visible = addFromFriends,
        existing = state.accounts.map { it.account.name },
        onDismiss = { addFromFriends = false },
        onAdd = {
          addFromFriends = false
          model.addAccount(it)
        },
      )

      // 有新版本时自动弹出；登录网页和使用说明打开时先不弹
      UpdateSheet(state.update.copy(sheet = state.update.sheet && state.browser == null && !showIntro), model)
      }

      // 全屏网页：盖在所有页面之上，退出动画期间保留最后一次的状态
      val lastBrowser = remember { arrayOfNulls<BrowserState>(1) }
      if (state.browser != null) lastBrowser[0] = state.browser
      AnimatedVisibility(
        visible = state.browser != null,
        enter = fadeIn(motionTween(SparkMotion.page)) + slideInVertically(motionTween(SparkMotion.page)) { it / 16 },
        exit = fadeOut(motionTween(SparkMotion.normal)) + slideOutVertically(motionTween(SparkMotion.normal)) { it / 16 },
      ) {
        val b = state.browser ?: lastBrowser[0]
        if (b != null) BrowserScreen(b, model)
      }

      AnimatedVisibility(showIntro && state.browser == null, enter = fadeIn(motionTween(SparkMotion.page)), exit = fadeOut(motionTween(SparkMotion.page))) {
        IntroScreen(
          firstTime = !state.settings.introSeen,
          onDone = {
            if (!state.settings.introSeen) model.updateSettings(state.settings.copy(introSeen = true))
            manualIntro = false
          },
        )
      }

      ToastHost(toaster, Modifier.align(Alignment.TopCenter))
    }
  }
}

@Composable
private fun BottomNav(current: Tab, onSelect: (Tab) -> Unit) {
  Column(Modifier.fillMaxWidth().background(SparkColors.bg).windowInsetsPadding(WindowInsets.navigationBars)) {
    Divider()
    Row(Modifier.fillMaxWidth().height(64.dp)) {
      Tab.entries.forEach { t ->
        val selected = t == current
        val pill by animateFloatAsState(if (selected) 1f else 0f, motionTween(SparkMotion.normal), label = "navPill")
        val fg by animateColorAsState(if (selected) SparkColors.white else SparkColors.ink2, motionTween(SparkMotion.normal), label = "navFg")
        Column(
          Modifier
            .weight(1f)
            .fillMaxSize()
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, role = Role.Tab) { onSelect(t) }
            .semantics { this.selected = selected },
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
        ) {
          Box(Modifier.size(width = 52.dp, height = 30.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.matchParentSize().graphicsLayer { alpha = pill; scaleX = 0.6f + 0.4f * pill }.clip(RoundedCornerShape(15.dp)).background(SparkColors.ink))
            Icon(t.icon, null, tint = fg, size = 20.dp)
          }
          Spacer(Modifier.height(3.dp))
          Txt(t.label, style = SparkType.small.copy(fontSize = 11.sp, lineHeight = 14.sp), color = if (selected) SparkColors.ink else SparkColors.ink2)
        }
      }
    }
  }
}

/** 浅色系统栏：状态栏、导航栏用深色图标（始终浅色主题） */
@Composable
private fun LightSystemBars() {
  val view = LocalView.current
  if (view.isInEditMode) return
  SideEffect {
    val window = view.context.findActivity()?.window ?: return@SideEffect
    val c = WindowCompat.getInsetsController(window, view)
    c.isAppearanceLightStatusBars = true
    c.isAppearanceLightNavigationBars = true
  }
}

private fun Context.findActivity(): Activity? {
  var c: Context? = this
  while (c is ContextWrapper) {
    if (c is Activity) return c
    c = c.baseContext
  }
  return null
}

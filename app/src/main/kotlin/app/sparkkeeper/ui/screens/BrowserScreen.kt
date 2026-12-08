package app.sparkkeeper.ui.screens

import app.sparkkeeper.ui.kit.tw
import app.sparkkeeper.ui.kit.LocalReduceMotion
import androidx.compose.animation.AnimatedContent
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sparkkeeper.ui.AppModel
import app.sparkkeeper.ui.BrowserPhase
import app.sparkkeeper.ui.BrowserPurpose
import app.sparkkeeper.ui.BrowserState
import app.sparkkeeper.ui.StageMode
import app.sparkkeeper.ui.StageSlot
import app.sparkkeeper.ui.kit.ButtonKind
import app.sparkkeeper.ui.kit.ButtonSize
import app.sparkkeeper.ui.kit.Divider
import app.sparkkeeper.ui.kit.Icon
import app.sparkkeeper.ui.kit.IconButton
import app.sparkkeeper.ui.kit.Icons
import app.sparkkeeper.ui.kit.ProgressBar
import app.sparkkeeper.ui.kit.SafeBackHandler
import app.sparkkeeper.ui.kit.SparkButton
import app.sparkkeeper.ui.kit.SparkColors
import app.sparkkeeper.ui.kit.SparkMotion
import app.sparkkeeper.ui.kit.SparkSpace
import app.sparkkeeper.ui.kit.SparkType
import app.sparkkeeper.ui.kit.Spinner
import app.sparkkeeper.ui.kit.TopBar
import app.sparkkeeper.ui.kit.Txt
import app.sparkkeeper.ui.kit.motionTween

internal fun purposeLabel(p: BrowserPurpose) =
  when (p) {
    BrowserPurpose.LOGIN -> "登录"
    BrowserPurpose.VERIFY -> "安全验证"
    BrowserPurpose.VIEW -> "查看"
  }

/**
 * 全屏网页页面。中间的 [StageSlot] 是真实 WebView 摆放的位置：
 * 这一块不加背景、不加点击、上面不盖任何东西。键盘弹出时整页 imePadding，网页区域跟着缩小。
 */
@Composable
fun BrowserScreen(browser: BrowserState, model: AppModel, modifier: Modifier = Modifier) {
  SafeBackHandler { model.closeBrowser() }
  Column(
    modifier
      .fillMaxSize()
      .background(SparkColors.bg)
      .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
  ) {
    TopBar(
      title = "${purposeLabel(browser.purpose)} · ${browser.accountName}",
      scrolled = true,
      navigation = { IconButton(Icons.Back, "返回", { model.closeBrowser() }) },
    )
    PhaseBar(browser, model)
    // 加载进度：固定占 2dp，避免出现 / 消失时网页上下跳
    val barAlpha by androidx.compose.animation.core.animateFloatAsState(if (browser.progress < 100) 1f else 0f, motionTween(SparkMotion.page), label = "loadBar")
    Box(Modifier.fillMaxWidth().height(2.dp).graphicsLayer { alpha = barAlpha }) {
      ProgressBar(browser.progress / 100f, height = 2.dp, track = SparkColors.bg)
    }
    StageSlot(Modifier.weight(1f).fillMaxWidth(), if (browser.interactive) StageMode.INTERACTIVE else StageMode.VIEW_ONLY)
    Divider()
    Row(Modifier.fillMaxWidth().padding(horizontal = SparkSpace.s), verticalAlignment = Alignment.CenterVertically) {
      SparkButton("刷新", { model.reloadBrowser() }, Modifier.weight(1f), kind = ButtonKind.Text, size = ButtonSize.Medium, icon = Icons.Reload, fill = true)
      SparkButton("适应宽度", { model.fitBrowser() }, Modifier.weight(1f), kind = ButtonKind.Text, size = ButtonSize.Medium, icon = Icons.Fit, fill = true, enabled = browser.phase != BrowserPhase.ERROR)
    }
  }
}

/** 提示条：按阶段换图标和文字。同步进度也在这里显示，不盖住网页。 */
@Composable
private fun PhaseBar(b: BrowserState, model: AppModel) {
  val rm = LocalReduceMotion.current
  AnimatedContent(
    targetState = b.phase,
    transitionSpec = { fadeIn(tw(SparkMotion.normal, rm)).togetherWith(fadeOut(tw(SparkMotion.fast, rm))) },
    label = "phase",
  ) { phase ->
    val strong = phase == BrowserPhase.ERROR || phase == BrowserPhase.NEED_VERIFY || phase == BrowserPhase.NEED_LOGIN
    Column(Modifier.fillMaxWidth().background(if (strong) SparkColors.surface2 else SparkColors.bg).padding(horizontal = SparkSpace.page, vertical = SparkSpace.m)) {
      Row(verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 1.dp)) {
          when (phase) {
            BrowserPhase.LOADING, BrowserPhase.SYNCING -> Spinner(size = 18.dp)
            BrowserPhase.NEED_LOGIN -> Icon(Icons.LogIn, null, size = 18.dp)
            BrowserPhase.NEED_VERIFY -> Icon(Icons.Shield, null, size = 18.dp)
            BrowserPhase.READY -> Icon(Icons.CheckCircle, null, size = 18.dp)
            BrowserPhase.ERROR -> Icon(Icons.WifiOff, null, size = 18.dp)
          }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
          Txt(b.text, style = SparkType.body.copy(fontSize = 14.sp, lineHeight = 20.sp), color = SparkColors.ink)
          if (phase == BrowserPhase.NEED_LOGIN) {
            Spacer(Modifier.height(4.dp))
            Txt("用手机号和验证码登录。手机上扫不了自己屏幕上的二维码，所以扫码登录已隐藏。", style = SparkType.caption)
          }
          if (phase == BrowserPhase.NEED_VERIFY) {
            Spacer(Modifier.height(4.dp))
            Txt("验证需要你自己完成，App 不会绕过。完成后会自动继续。", style = SparkType.caption)
          }
        }
        if (phase == BrowserPhase.ERROR) {
          SparkButton("重试", { model.reloadBrowser() }, kind = ButtonKind.Secondary, size = ButtonSize.Small, icon = Icons.Refresh, modifier = Modifier.padding(start = 8.dp))
        }
      }
      if (phase == BrowserPhase.SYNCING) {
        Spacer(Modifier.height(10.dp))
        ProgressBar(null, height = 3.dp)
      }
    }
  }
}

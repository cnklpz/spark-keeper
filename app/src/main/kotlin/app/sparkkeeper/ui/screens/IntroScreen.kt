package app.sparkkeeper.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import app.sparkkeeper.ui.kit.ButtonSize
import app.sparkkeeper.ui.kit.Icon
import app.sparkkeeper.ui.kit.Icons
import app.sparkkeeper.ui.kit.SafeBackHandler
import app.sparkkeeper.ui.kit.SparkButton
import app.sparkkeeper.ui.kit.SparkColors
import app.sparkkeeper.ui.kit.SparkSpace
import app.sparkkeeper.ui.kit.SparkType
import app.sparkkeeper.ui.kit.Txt

/** 首次使用说明（设置页"使用说明"也会再打开）。看完调用 [onDone]。 */
@Composable
fun IntroScreen(onDone: () -> Unit, modifier: Modifier = Modifier, firstTime: Boolean = true) {
  SafeBackHandler(enabled = !firstTime) { onDone() }
  Column(modifier.fillMaxSize().background(SparkColors.bg).windowInsetsPadding(WindowInsets.systemBars)) {
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 28.dp)) {
      Spacer(Modifier.height(56.dp))
      Box(Modifier.size(56.dp).background(SparkColors.ink, CircleShape), contentAlignment = Alignment.Center) {
        Icon(Icons.Flame, null, tint = SparkColors.white, size = 28.dp)
      }
      Spacer(Modifier.height(SparkSpace.xl))
      Txt("使用说明", style = SparkType.title)
      Spacer(Modifier.height(36.dp))
      Point(Icons.LogIn, "先登录一次抖音网页版", "每个账号在 App 里登录一次，登录状态只保存在这台手机上。")
      Point(Icons.Phone, "发送直接调私信接口", "一键续火花不打开网页，按登录状态直接发。网页只在登录和同步好友时用到。")
      Point(Icons.Shield, "验证码要自己完成", "登录或同步时抖音要求安全验证，App 会停下来等你在网页里完成，不会绕过。")
      Point(Icons.ListChecks, "第一次先少勾几个", "建议先只勾一两个好友试发，确认没问题再全勾上。")
    }
    Column(Modifier.padding(horizontal = 28.dp, vertical = SparkSpace.l)) {
      SparkButton(if (firstTime) "知道了，开始使用" else "知道了", onDone, fill = true, size = ButtonSize.Large)
    }
  }
}

@Composable
private fun Point(icon: ImageVector, title: String, body: String) {
  Row(Modifier.fillMaxWidth().padding(bottom = 28.dp)) {
    Box(Modifier.size(40.dp).border(1.dp, SparkColors.line, CircleShape), contentAlignment = Alignment.Center) { Icon(icon, null, size = 20.dp) }
    Spacer(Modifier.width(SparkSpace.l))
    Column(Modifier.weight(1f)) {
      Txt(title, style = SparkType.headline)
      Spacer(Modifier.height(4.dp))
      Txt(body, style = SparkType.body.copy(color = SparkColors.ink2))
    }
  }
}

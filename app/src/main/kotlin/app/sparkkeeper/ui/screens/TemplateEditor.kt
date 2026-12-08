package app.sparkkeeper.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sparkkeeper.core.TemplateContext
import app.sparkkeeper.core.Templates
import app.sparkkeeper.ui.kit.Icon
import app.sparkkeeper.ui.kit.Icons
import app.sparkkeeper.ui.kit.SparkColors
import app.sparkkeeper.ui.kit.SparkRadius
import app.sparkkeeper.ui.kit.SparkType
import app.sparkkeeper.ui.kit.Txt
import app.sparkkeeper.ui.kit.pressable

/** 在光标处插入变量（有选中文字时替换选中部分），光标移到插入内容之后 */
internal fun TextFieldValue.insert(token: String): TextFieldValue {
  val start = selection.min.coerceIn(0, text.length)
  val end = selection.max.coerceIn(0, text.length)
  val next = text.substring(0, start) + token + text.substring(end)
  return TextFieldValue(next, TextRange(start + token.length))
}

/** 变量快捷插入：一排小按钮，"+ 昵称" 这样显示，插入 {name} */
@Composable
internal fun VariableBar(onInsert: (String) -> Unit, modifier: Modifier = Modifier) {
  Column(modifier) {
    Txt("插入变量", style = SparkType.small, modifier = Modifier.padding(bottom = 4.dp))
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Templates.VARIABLES.forEach { (token, label) ->
        val shape = RoundedCornerShape(SparkRadius.small)
        Row(
          Modifier
            .heightIn(min = 48.dp)
            .padding(vertical = 6.dp)
            .clip(shape)
            .border(1.dp, SparkColors.lineStrong, shape)
            .pressable(shape = shape, label = "插入$label") { onInsert(token) }
            .padding(horizontal = 10.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(Icons.Plus, null, size = 14.dp)
          Spacer(Modifier.width(4.dp))
          Txt(label, style = SparkType.caption.copy(fontSize = 13.sp), color = SparkColors.ink)
        }
      }
    }
    Txt("火花天数按今天续上后算，比好友列表里显示的多 1；问候按发送时间变成早上好 / 中午好 / 晚上好；一言每次发送时联网取一句，取不到时用内置句子。", style = SparkType.small, modifier = Modifier.padding(top = 4.dp))
    Txt(Templates.FORMAT_HELP, style = SparkType.small, modifier = Modifier.padding(top = 2.dp))
  }
}

/** 示例好友：小明，火花 128 天 */
internal val previewContext: TemplateContext get() = TemplateContext(friendName = "小明", streakDays = 128)

/** 实时预览：灰底气泡，像聊天里看到的那样 */
@Composable
internal fun TemplatePreview(text: String, modifier: Modifier = Modifier, ctx: TemplateContext = previewContext, caption: String = "预览（发给小明，火花 128 天）") {
  val rendered = Templates.render(text, ctx)
  Column(modifier.fillMaxWidth()) {
    Txt(if (Templates.usesHitokoto(text)) "$caption · 一言为示例" else caption, style = SparkType.small, modifier = Modifier.padding(bottom = 6.dp))
    Txt(
      rendered.ifEmpty { "（空）" },
      Modifier.clip(RoundedCornerShape(14.dp, 14.dp, 14.dp, 4.dp)).background(SparkColors.surface2).padding(horizontal = 14.dp, vertical = 10.dp),
      SparkType.body,
      if (rendered.isEmpty()) SparkColors.ink3 else SparkColors.ink,
    )
    Spacer(Modifier.height(2.dp))
  }
}

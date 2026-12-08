package app.sparkkeeper.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import app.sparkkeeper.data.MessageTemplate
import app.sparkkeeper.ui.AppModel
import app.sparkkeeper.ui.AppState
import app.sparkkeeper.ui.kit.ButtonKind
import app.sparkkeeper.ui.kit.ButtonSize
import app.sparkkeeper.ui.kit.Card
import app.sparkkeeper.ui.kit.ConfirmDialog
import app.sparkkeeper.ui.kit.DisabledReason
import app.sparkkeeper.ui.kit.EmptyState
import app.sparkkeeper.ui.kit.IconButton
import app.sparkkeeper.ui.kit.Icons
import app.sparkkeeper.ui.kit.LocalToaster
import app.sparkkeeper.ui.kit.Notice
import app.sparkkeeper.ui.kit.Sheet
import app.sparkkeeper.ui.kit.SkeletonRows
import app.sparkkeeper.ui.kit.SparkButton
import app.sparkkeeper.ui.kit.SparkColors
import app.sparkkeeper.ui.kit.SparkMotion
import app.sparkkeeper.ui.kit.SparkSpace
import app.sparkkeeper.ui.kit.SparkType
import app.sparkkeeper.ui.kit.Switch
import app.sparkkeeper.ui.kit.TextInput
import app.sparkkeeper.ui.kit.ToastKind
import app.sparkkeeper.ui.kit.TopBar
import app.sparkkeeper.ui.kit.Txt
import app.sparkkeeper.ui.kit.motionTween
import app.sparkkeeper.ui.kit.pressable

/** 文案编辑弹层的目标：新增（id = null）或编辑某条 */
private data class EditTarget(val id: Long?, val text: String)

/** [initialEditId]：预览用，直接打开某条的编辑弹层；-1 表示打开新增弹层 */
@Composable
fun MessagesScreen(state: AppState, model: AppModel, modifier: Modifier = Modifier, initialEditId: Long? = null) {
  val list = rememberLazyListState()
  val toaster = LocalToaster.current
  var edit by remember {
    mutableStateOf(
      when (initialEditId) {
        null -> null
        -1L -> EditTarget(null, "")
        else -> state.messages.find { it.id == initialEditId }?.let { EditTarget(it.id, it.text) }
      }
    )
  }
  var confirmDelete by remember { mutableStateOf<MessageTemplate?>(null) }
  val enabledCount = state.messages.count { it.enabled }

  Column(modifier.fillMaxSize()) {
    TopBar("文案", scrolled = list.isScrolled(), large = true, subtitle = if (state.messages.isNotEmpty()) "启用 $enabledCount / 共 ${state.messages.size}" else null) {
      SparkButton("新增", { edit = EditTarget(null, "") }, kind = ButtonKind.Secondary, size = ButtonSize.Small, icon = Icons.Plus, modifier = Modifier.padding(end = 8.dp), enabled = !state.loading)
    }
    if (state.loading) {
      SkeletonRows(5, Modifier.padding(top = SparkSpace.l), avatar = false)
      return@Column
    }
    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(start = SparkSpace.page, end = SparkSpace.page, bottom = SparkSpace.xl)) {
      item(key = "intro") {
        Column(Modifier.animateItem()) {
          AnimatedVisibility(state.messages.isNotEmpty() && enabledCount == 0, enter = expandVertically(motionTween(SparkMotion.normal)) + fadeIn(motionTween(SparkMotion.normal)), exit = shrinkVertically(motionTween(SparkMotion.normal)) + fadeOut(motionTween(SparkMotion.fast))) {
            Notice("没有启用的文案，发送会失败", icon = Icons.Warning, strong = true, modifier = Modifier.padding(bottom = SparkSpace.m))
          }
          if (state.messages.isNotEmpty()) {
            Txt("每次从启用的文案里随机挑一条，尽量不和最近发给同一个人的重复；火花天数未知的好友会避开含 {days} 的文案。", style = SparkType.caption, modifier = Modifier.padding(top = 4.dp, bottom = SparkSpace.l))
          }
        }
      }
      if (state.messages.isEmpty()) {
        item(key = "empty") {
          EmptyState(Icons.Message, "文案库是空的", body = "至少加一条，发送时才有话可说。", action = { SparkButton("新增文案", { edit = EditTarget(null, "") }, icon = Icons.Plus) })
        }
      }
      items(state.messages, key = { it.id }) { m ->
        MessageCard(
          m,
          onToggle = { model.updateMessage(m.id, enabled = it) },
          onEdit = { edit = EditTarget(m.id, m.text) },
          onDelete = { confirmDelete = m },
          modifier = Modifier.padding(bottom = SparkSpace.m).animateItem(),
        )
      }
    }
  }

  val target = edit
  val last = remember { arrayOfNulls<EditTarget>(1) }
  if (target != null) last[0] = target
  val shown = target ?: last[0]
  Sheet(visible = target != null, onDismiss = { edit = null }, title = if (shown?.id == null) "新增文案" else "编辑文案") {
    if (shown != null) {
      MessageEditor(
        initial = shown,
        existing = state.messages,
        onSave = { text ->
          if (shown.id == null) model.addMessage(text) else model.updateMessage(shown.id, text = text)
          toaster.show(if (shown.id == null) "已添加" else "已保存", ToastKind.SUCCESS)
          edit = null
        },
      )
    }
  }

  val del = confirmDelete
  ConfirmDialog(
    visible = del != null,
    title = "删除这条文案？",
    body = del?.text,
    confirmText = "删除",
    onConfirm = {
      del?.let { m ->
        model.deleteMessage(m.id)
        toaster.show("已删除文案", ToastKind.INFO, actionLabel = "撤销") { model.restoreMessage(m) }
      }
      confirmDelete = null
    },
    onDismiss = { confirmDelete = null },
  )
}

@Composable
private fun MessageCard(m: MessageTemplate, onToggle: (Boolean) -> Unit, onEdit: () -> Unit, onDelete: () -> Unit, modifier: Modifier) {
  Card(modifier, padding = 0.dp, onClick = onEdit, clickLabel = "编辑文案") {
    Column {
      Row(Modifier.padding(start = SparkSpace.l, end = SparkSpace.l, top = 4.dp), verticalAlignment = Alignment.Top) {
        Txt(m.text, style = SparkType.body, color = if (m.enabled) SparkColors.ink else SparkColors.ink3, modifier = Modifier.weight(1f).padding(top = 12.dp), maxLines = 4)
        Switch(m.enabled, onToggle, contentDescription = if (m.enabled) "停用这条文案" else "启用这条文案")
      }
      Row(Modifier.fillMaxWidth().padding(start = SparkSpace.l, end = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Txt(if (m.enabled) "启用中" else "已停用", style = SparkType.small, color = SparkColors.ink3, modifier = Modifier.weight(1f))
        IconButton(Icons.Pencil, "编辑文案", onEdit, iconSize = 18.dp, tint = SparkColors.ink2)
        IconButton(Icons.Trash, "删除文案", onDelete, iconSize = 18.dp, tint = SparkColors.ink2)
      }
    }
  }
}

@Composable
private fun MessageEditor(initial: EditTarget, existing: List<MessageTemplate>, onSave: (String) -> Unit) {
  var value by remember(initial) { mutableStateOf(TextFieldValue(initial.text, androidx.compose.ui.text.TextRange(initial.text.length))) }
  val trimmed = value.text.trim()
  val duplicate = existing.any { it.id != initial.id && it.text.trim() == trimmed && trimmed.isNotEmpty() }
  Column(Modifier.padding(horizontal = SparkSpace.page)) {
    TextInput(
      value,
      { value = it },
      placeholder = "例如：{name}，第 {days} 天的火花续上啦",
      singleLine = false,
      minLines = 3,
      maxLength = 200,
      error = if (duplicate) "文案库里已经有一样的了" else null,
      hint = "${value.text.length}/200",
    )
    Spacer(Modifier.height(SparkSpace.s))
    VariableBar({ value = value.insert(it) })
    Spacer(Modifier.height(SparkSpace.m))
    TemplatePreview(value.text)
    Spacer(Modifier.height(SparkSpace.xl))
    val unchanged = initial.id != null && trimmed == initial.text.trim()
    SparkButton("保存", { onSave(trimmed) }, fill = true, size = ButtonSize.Large, enabled = trimmed.isNotEmpty() && !duplicate && !unchanged)
    DisabledReason(
      when {
        trimmed.isEmpty() -> "先写点内容"
        unchanged -> "还没有改动"
        else -> null
      }
    )
    Spacer(Modifier.width(1.dp))
  }
}

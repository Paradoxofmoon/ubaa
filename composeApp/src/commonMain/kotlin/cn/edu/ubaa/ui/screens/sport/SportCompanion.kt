package cn.edu.ubaa.ui.screens.sport

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.edu.ubaa.model.dto.CgyyBuddyDto
import cn.edu.ubaa.ui.common.util.BackHandlerCompat
import cn.edu.ubaa.ui.icons.LocalAppIcons

@Composable
/** 主屏紧凑同伴入口行：点击进入同伴二级页；＋ 快速添加；刷新按钮。 */
internal fun SportCompanionEntry(
    buddies: List<CgyyBuddyDto>,
    selectedBuddyIds: Set<Int>,
    isBuddiesLoading: Boolean,
    buddyError: String?,
    onOpen: () -> Unit,
    onRefresh: () -> Unit,
) {
  val selected = buddies.filter { it.id in selectedBuddyIds }
  Card(
      modifier =
          Modifier.fillMaxWidth()
              .padding(horizontal = 12.dp, vertical = 4.dp)
              .clickable(onClick = onOpen),
  ) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text("同伴", style = MaterialTheme.typography.titleSmall)
        Text(
            when {
              isBuddiesLoading && buddies.isEmpty() -> "加载中…"
              selected.isEmpty() -> if (buddies.isEmpty()) "暂无同伴" else "未选择同伴"
              else -> selected.joinToString("、") { it.name.orEmpty() }
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
      }
      buddyError?.let {
        Text(
            it,
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(0.5f).padding(end = 4.dp),
        )
      }
      IconButton(onClick = onRefresh) {
        Icon(LocalAppIcons.current.Refresh, contentDescription = "刷新")
      }
      IconButton(onClick = onOpen) { Icon(LocalAppIcons.current.Add, contentDescription = "添加同伴") }
      Icon(
          LocalAppIcons.current.ChevronRight,
          contentDescription = "进入",
          tint = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

/** 二级全屏同伴选择页：列表勾选 + 删除 + 底部添加。 */
@Composable
internal fun SportCompanionPickerScreen(
    buddies: List<CgyyBuddyDto>,
    selectedBuddyIds: Set<Int>,
    addBuddyUid: String,
    isAddingBuddy: Boolean,
    isBuddiesLoading: Boolean,
    buddyError: String?,
    buddyAddTick: Int,
    onToggle: (Int) -> Unit,
    onDelete: (Int) -> Unit,
    onUidChange: (String) -> Unit,
    onAdd: () -> Unit,
    onRefresh: () -> Unit,
    onDone: () -> Unit,
) {
  var showAddDialog by remember { mutableStateOf(false) }
  val lastAddTick = remember { mutableStateOf(buddyAddTick) }
  // 添加成功后自动关闭弹窗
  LaunchedEffect(buddyAddTick) {
    if (buddyAddTick > lastAddTick.value) {
      lastAddTick.value = buddyAddTick
      showAddDialog = false
    }
  }
  Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
    Column(modifier = Modifier.fillMaxSize()) {
      Row(
          modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
          verticalAlignment = Alignment.CenterVertically,
      ) {
        IconButton(onClick = onDone) {
          Icon(LocalAppIcons.current.ArrowBack, contentDescription = "返回")
        }
        Text(
            "同伴（含本人最多 3 人）",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onRefresh) { Text("刷新") }
        TextButton(onClick = onDone) { Text("完成") }
      }
      when {
        isBuddiesLoading && buddies.isEmpty() ->
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
              CircularProgressIndicator()
            }
        buddies.isEmpty() ->
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
              Text(
                  "暂无同伴，点击下方按钮添加",
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
        else ->
            LazyColumn(modifier = Modifier.weight(1f)) {
              items(buddies, key = { it.id }) { buddy ->
                val selected = buddy.id in selectedBuddyIds
                Row(
                    modifier =
                        Modifier.fillMaxWidth()
                            .clickable { onToggle(buddy.id) }
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                  Checkbox(checked = selected, onCheckedChange = { onToggle(buddy.id) })
                  Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "${buddy.name.orEmpty()}（${buddy.userUid.orEmpty()}）",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        buddy.buddyTypeLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                  }
                  IconButton(onClick = { onDelete(buddy.id) }) {
                    Icon(
                        LocalAppIcons.current.Delete,
                        contentDescription = "删除",
                        tint = MaterialTheme.colorScheme.error,
                    )
                  }
                }
              }
            }
      }
      buddyError?.let {
        Text(
            it,
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
      }
      Button(
          onClick = { showAddDialog = true },
          enabled = selectedBuddyIds.size < 2 && !isAddingBuddy,
          modifier = Modifier.fillMaxWidth().padding(16.dp),
      ) {
        Icon(LocalAppIcons.current.Add, contentDescription = null)
        Spacer(Modifier.width(4.dp))
        Text(if (selectedBuddyIds.size >= 2) "已达人数上限" else "添加同伴")
      }
    }
  }
  if (showAddDialog) {
    SportAddBuddyDialog(
        value = addBuddyUid,
        isAdding = isAddingBuddy,
        onValueChange = onUidChange,
        onConfirm = onAdd,
        onDismiss = { showAddDialog = false },
    )
  }
  BackHandlerCompat { onDone() }
}

/** 添加同伴弹窗：输入北航学号。 */
@Composable
internal fun SportAddBuddyDialog(
    value: String,
    isAdding: Boolean,
    onValueChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
  AlertDialog(
      onDismissRequest = onDismiss,
      title = { Text("添加同伴") },
      text = {
        Column {
          Text(
              "请输入同伴的北航学号（8 位数字）",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Spacer(Modifier.height(8.dp))
          OutlinedTextField(
              value = value,
              onValueChange = { v -> onValueChange(v.filter { it.isDigit() }.take(8)) },
              label = { Text("学号") },
              singleLine = true,
              enabled = !isAdding,
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
              modifier = Modifier.fillMaxWidth(),
          )
        }
      },
      confirmButton = {
        Button(onClick = onConfirm, enabled = value.isNotBlank() && !isAdding) {
          if (isAdding) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(6.dp))
          }
          Text("添加")
        }
      },
      dismissButton = { TextButton(onClick = onDismiss, enabled = !isAdding) { Text("取消") } },
  )
}

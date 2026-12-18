package cn.edu.ubaa.ui.screens.ygdk

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cn.edu.ubaa.model.dto.YgdkRecordDto
import cn.edu.ubaa.ui.icons.LocalAppIcons

@Composable
fun YgdkHomeScreen(
    uiState: YgdkUiState,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onAddClick: () -> Unit,
    onHomeReminderEnabledChange: (Boolean) -> Unit,
    onMessageConsumed: () -> Unit,
) {
  val snackbarHostState = remember { SnackbarHostState() }
  // 分页期间服务端数据前移可能导致同一 recordId 跨页重复；去重后再作为 LazyColumn key，避免重复 key 崩溃
  val visibleRecords = remember(uiState.records) { uiState.records.dedupeByRecordId() }

  LaunchedEffect(uiState.submitMessage) {
    val message = uiState.submitMessage ?: return@LaunchedEffect
    snackbarHostState.showSnackbar(message)
    onMessageConsumed()
  }

  Scaffold(
      contentWindowInsets =
          WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
      snackbarHost = { SnackbarHost(snackbarHostState) },
      floatingActionButton = {
        FloatingActionButton(onClick = onAddClick) {
          Icon(LocalAppIcons.current.Add, contentDescription = "新增打卡")
        }
      },
  ) { padding ->
    when {
      uiState.isLoading && uiState.overview == null ->
          Box(
              modifier = Modifier.fillMaxSize().padding(padding),
              contentAlignment = Alignment.Center,
          ) {
            CircularProgressIndicator()
          }
      uiState.loadError != null && uiState.records.isEmpty() ->
          YgdkFullPageMessage(
              message = uiState.loadError,
              actionLabel = "重试",
              onAction = onRefresh,
              modifier = Modifier.fillMaxSize().padding(padding),
          )
      else ->
          LazyColumn(
              modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
              contentPadding = PaddingValues(top = 16.dp, bottom = 96.dp),
              verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            item {
              YgdkSummaryCard(
                  summaryText = uiState.overview.summaryText(),
                  secondaryText = uiState.overview.weeklySummaryText(),
              )
            }
            item {
              YgdkHomeReminderCard(
                  enabled = uiState.homeReminderEnabled,
                  onEnabledChange = onHomeReminderEnabledChange,
              )
            }
            item {
              Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(
                    text = "打卡记录",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Button(onClick = onRefresh) { Text("刷新") }
              }
            }
            // 已有记录时刷新/加载更多失败：保留当前内容并在顶部提示错误，避免错误被静默吞掉
            if (uiState.loadError != null && visibleRecords.isNotEmpty()) {
              item {
                YgdkErrorNotice(
                    message = uiState.loadError,
                    onRetry = onRefresh,
                )
              }
            }
            if (visibleRecords.isEmpty()) {
              item { YgdkInlineMessage("暂时还没有打卡记录") }
            } else {
              items(visibleRecords, key = { it.recordId }) { record ->
                YgdkRecordCard(record = record)
              }
            }
            if (uiState.hasMore) {
              item {
                Button(
                    onClick = onLoadMore,
                    enabled = !uiState.isLoadingMore,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                  Text(if (uiState.isLoadingMore) "加载中..." else "加载更多")
                }
              }
            }
          }
    }
  }
}

@Composable
private fun YgdkHomeReminderCard(
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
) {
  Card(
      colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
      modifier = Modifier.fillMaxWidth(),
  ) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
          text = "首页提醒",
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.Medium,
          modifier = Modifier.weight(1f),
      )
      Switch(checked = enabled, onCheckedChange = onEnabledChange)
    }
  }
}

@Composable
private fun YgdkSummaryCard(
    summaryText: String,
    secondaryText: String?,
) {
  Card(
      colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
      modifier = Modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Text(
          text = summaryText,
          style = MaterialTheme.typography.headlineSmall,
          fontWeight = FontWeight.Bold,
      )
      secondaryText?.let {
        Text(
            text = it,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}

@Composable
private fun YgdkRecordCard(record: YgdkRecordDto) {
  Card(modifier = Modifier.fillMaxWidth()) {
    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(LocalAppIcons.current.DirectionsRun, contentDescription = null)
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = record.itemName?.takeIf { it.isNotBlank() } ?: "运动打卡",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )
      }
      record.place
          ?.takeIf { it.isNotBlank() }
          ?.let {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Icon(LocalAppIcons.current.Place, contentDescription = null)
              Spacer(modifier = Modifier.width(8.dp))
              Text(text = it, style = MaterialTheme.typography.bodyMedium)
            }
          }
      Text(
          text = record.displayTimeText(),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Text(
          text =
              buildString {
                append(record.createdAtLabel?.takeIf { it.isNotBlank() } ?: "提交时间未知")
                if (record.images.isNotEmpty()) append(" · ${record.images.size} 张图片")
                append(if (record.isOpen) " · 已分享" else " · 未分享")
              },
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

@Composable
private fun YgdkFullPageMessage(
    message: String?,
    actionLabel: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
) {
  Box(modifier = modifier, contentAlignment = Alignment.Center) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
      Text(text = message ?: "加载失败", color = MaterialTheme.colorScheme.error)
      Spacer(modifier = Modifier.height(12.dp))
      Button(onClick = onAction) { Text(actionLabel) }
    }
  }
}

@Composable
private fun YgdkInlineMessage(message: String) {
  Text(
      text = message,
      modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
      color = MaterialTheme.colorScheme.onSurfaceVariant,
  )
}

@Composable
private fun YgdkErrorNotice(message: String, onRetry: () -> Unit) {
  Surface(
      modifier = Modifier.fillMaxWidth(),
      color = MaterialTheme.colorScheme.errorContainer,
      contentColor = MaterialTheme.colorScheme.onErrorContainer,
      shape = RoundedCornerShape(12.dp),
  ) {
    Row(
        modifier =
            Modifier.fillMaxWidth().padding(start = 12.dp, top = 4.dp, end = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
          text = message,
          style = MaterialTheme.typography.bodySmall,
          modifier = Modifier.weight(1f),
      )
      TextButton(onClick = onRetry) { Text("重试") }
    }
  }
}

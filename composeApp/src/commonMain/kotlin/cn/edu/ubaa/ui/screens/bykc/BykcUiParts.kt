package cn.edu.ubaa.ui.screens.bykc

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * 只用于展示的标签/状态徽标。
 *
 * 原先这些标签用 `SuggestionChip(onClick = {})` / `AssistChip(onClick = {})` 实现：看起来可点、点击有涟漪， 实际什么也不做，
 * TalkBack 还会把它读成「按钮」。改为非交互 Surface 后语义与行为一致。
 */
@Composable
internal fun BykcTag(
    text: String,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    contentColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    leadingIcon: (@Composable () -> Unit)? = null,
) {
  Surface(
      modifier = modifier,
      shape = RoundedCornerShape(8.dp),
      color = containerColor,
      contentColor = contentColor,
      border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
  ) {
    Row(
        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      leadingIcon?.invoke()
      Text(text = text, style = MaterialTheme.typography.labelMedium, color = contentColor)
    }
  }
}

/** 行内错误提示：已有列表时刷新/加载更多失败，保留内容并在顶部提示错误 + 重试入口。 */
@Composable
internal fun BykcInlineErrorNotice(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
  Surface(
      modifier = modifier.fillMaxWidth(),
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

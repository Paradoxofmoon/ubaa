package cn.edu.ubaa.ui.screens.judge

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * 希冀作业/题目状态徽标。
 *
 * 只用于展示状态：不可点击、不进焦点，避免在可点击卡片里再嵌套一个「点了也只做同一件事」的按钮， 也让 TalkBack 不再把它读成可操作控件。
 */
@Composable
internal fun JudgeStatusBadge(text: String, modifier: Modifier = Modifier) {
  Surface(
      modifier = modifier,
      shape = RoundedCornerShape(8.dp),
      color = MaterialTheme.colorScheme.surfaceContainerLow,
      contentColor = MaterialTheme.colorScheme.onSurface,
      tonalElevation = 2.dp,
      shadowElevation = 1.dp,
  ) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
    )
  }
}

package cn.edu.ubaa.ui.common.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cn.edu.ubaa.ui.icons.LocalAppIcons

/** 页面内的统一「积木」。后加的功能（场馆预约、电费、校园网、校车、图书馆…）之前各自拼 Text/Button， 视觉上像把组件硬堆在一起；这里把最常见的几种块定死，新页面只允许用这些。 */

/** 分节：标题 + 说明 + 一张卡片内容。所有表单/列表都应落在某个 [PageSection] 里。 */
@Composable
fun PageSection(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    content: @Composable () -> Unit,
) {
  Column(modifier = modifier.fillMaxWidth()) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (!subtitle.isNullOrBlank()) {
      Spacer(Modifier.height(2.dp))
      Text(
          text = subtitle,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    Spacer(Modifier.height(8.dp))
    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
      Column(
          Modifier.fillMaxWidth().padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        content()
      }
    }
  }
}

/** 键值行：地址、表号、余额这类「标签 + 值」。 */
@Composable
fun InfoRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    emphasize: Boolean = false,
) {
  Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
    Text(
        text = label,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.width(84.dp),
    )
    Text(
        text = value,
        style =
            if (emphasize) MaterialTheme.typography.titleMedium
            else MaterialTheme.typography.bodyMedium,
        fontWeight = if (emphasize) FontWeight.SemiBold else null,
        color =
            if (emphasize) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.weight(1f),
    )
  }
}

/** 提示条的语气。 */
enum class NoticeKind {
  Info,
  Success,
  Warning,
  Error,
}

/**
 * 行内提示：替代「直接甩一行红字」。可带一个操作按钮（重试/取消/去登录）。
 *
 * @param detail 附加的补充说明，会直接显示在正文下方（不要放支付 scheme、URL 这类技术诊断信息，那些只进日志）。
 */
@Composable
fun InlineNotice(
    kind: NoticeKind,
    text: String,
    modifier: Modifier = Modifier,
    detail: String? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
  val colors = MaterialTheme.colorScheme
  val container =
      when (kind) {
        NoticeKind.Info -> colors.secondaryContainer
        NoticeKind.Success -> colors.tertiaryContainer
        NoticeKind.Warning -> colors.secondaryContainer
        NoticeKind.Error -> colors.errorContainer
      }
  val onContainer =
      when (kind) {
        NoticeKind.Info -> colors.onSecondaryContainer
        NoticeKind.Success -> colors.onTertiaryContainer
        NoticeKind.Warning -> colors.onSecondaryContainer
        NoticeKind.Error -> colors.onErrorContainer
      }
  val icon: ImageVector =
      when (kind) {
        NoticeKind.Info -> LocalAppIcons.current.Info
        NoticeKind.Success -> LocalAppIcons.current.CheckCircle
        NoticeKind.Warning -> LocalAppIcons.current.Warning
        NoticeKind.Error -> LocalAppIcons.current.Error
      }

  Surface(
      modifier = modifier.fillMaxWidth(),
      color = container,
      contentColor = onContainer,
      shape = RoundedCornerShape(12.dp),
  ) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
      Row(verticalAlignment = Alignment.Top) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
      }
      if (actionLabel != null && onAction != null) {
        Spacer(Modifier.height(4.dp))
        TextButton(onClick = onAction, modifier = Modifier.align(Alignment.End)) {
          Text(actionLabel)
        }
      }
      if (!detail.isNullOrBlank()) {
        Spacer(Modifier.height(2.dp))
        Text(
            text = detail,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(start = 26.dp),
        )
      }
    }
  }
}

/** 空态：没有数据时给一句人话 + 一个出口，而不是留一片空白。 */
@Composable
fun EmptyState(
    title: String,
    description: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
  Column(
      modifier = modifier.fillMaxWidth().padding(vertical = 32.dp, horizontal = 24.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Icon(
        LocalAppIcons.current.Info,
        contentDescription = null,
        modifier = Modifier.size(36.dp),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(10.dp))
    Text(title, style = MaterialTheme.typography.titleSmall)
    Spacer(Modifier.height(4.dp))
    Text(
        description,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (actionLabel != null && onAction != null) {
      Spacer(Modifier.height(12.dp))
      Button(onClick = onAction) { Text(actionLabel) }
    }
  }
}

/** 区块级 loading：替代各屏自己摆的裸 CircularProgressIndicator。 */
@Composable
fun LoadingBlock(modifier: Modifier = Modifier, text: String = "加载中…") {
  Row(
      modifier = modifier.fillMaxWidth().padding(vertical = 24.dp),
      horizontalArrangement = Arrangement.Center,
      verticalAlignment = Alignment.CenterVertically,
  ) {
    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
    Spacer(Modifier.width(10.dp))
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

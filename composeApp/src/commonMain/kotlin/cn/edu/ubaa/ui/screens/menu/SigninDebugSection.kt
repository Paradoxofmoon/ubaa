package cn.edu.ubaa.ui.screens.menu

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cn.edu.ubaa.model.dto.SigninClassDto
import cn.edu.ubaa.ui.screens.signin.SigninViewModel

/**
 * **临时**签到测试入口（2026-12-21 加，验证层3 企微签名链用）。
 *
 * 签名链已能用测试按钮绕开「课前 10 分钟」窗口：点这里可直接对今天**任意**课程发起一次真实签到
 * （包含已签过、已过上课时间的课）。验证完成后可整块删除：
 * - 删除本文件
 * - `SettingsScreen` 去掉 `signinViewModel` 参数与末尾的 `SigninDebugSection(...)` 调用
 * - `MainRouteContent` 里 `SettingsScreen(...)` 去掉传参
 */
@Composable
internal fun SigninDebugSection(
    signinViewModel: SigninViewModel,
    modifier: Modifier = Modifier,
) {
  val uiState by signinViewModel.uiState.collectAsState()
  val classes = uiState.classes.data.orEmpty()

  Column(modifier = modifier.fillMaxWidth()) {
    Text(
        text = "签到测试（临时）",
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold,
    )
    Spacer(modifier = Modifier.height(8.dp))
    Text(
        text =
            "绕过「课前 10 分钟」窗口，直接对今日课程发起真实签到（走企微签名链）。" +
                " 验证完可删。",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(modifier = Modifier.height(12.dp))

    Row(verticalAlignment = Alignment.CenterVertically) {
      TextButton(onClick = { signinViewModel.loadTodayClasses() }) {
        Text(if (classes.isEmpty()) "加载今日课程" else "刷新今日课程")
      }
      if (uiState.classes.isLoading) {
        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
      }
    }
    uiState.classes.error?.let { error ->
      Text(
          text = "加载失败：$error",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.error,
      )
    }

    uiState.signinResult?.let { result ->
      Text(
          text = result,
          style = MaterialTheme.typography.bodyMedium,
          color =
              if (result.startsWith("签到成功")) MaterialTheme.colorScheme.primary
              else MaterialTheme.colorScheme.error,
      )
      Spacer(modifier = Modifier.height(4.dp))
    }

    if (classes.isNotEmpty()) {
      Spacer(modifier = Modifier.height(8.dp))
      classes.forEach { course ->
        SigninDebugRow(
            course = course,
            isSigning = uiState.signingInCourseId == course.courseId,
            enabled = uiState.signingInCourseId == null,
            onTestClick = { signinViewModel.performSignin(course.courseId) },
        )
      }
    } else if (!uiState.classes.isLoading && uiState.classes.error == null) {
      Text(
          text = "点上面的按钮拉取今日课程",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

@Composable
private fun SigninDebugRow(
    course: SigninClassDto,
    isSigning: Boolean,
    enabled: Boolean,
    onTestClick: () -> Unit,
) {
  Card(
      modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
      colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
  ) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(text = course.courseName, style = MaterialTheme.typography.titleSmall)
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text =
                "${course.classBeginTime.take(16)} - ${course.classEndTime.take(16)}" +
                    " · ${if (course.signStatus == 1) "已签到" else "未签到"}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      Button(onClick = onTestClick, enabled = enabled && !isSigning) {
        if (isSigning) {
          CircularProgressIndicator(
              modifier = Modifier.size(16.dp),
              strokeWidth = 2.dp,
              color = MaterialTheme.colorScheme.onPrimary,
          )
        } else {
          Text("测试签到")
        }
      }
    }
  }
}

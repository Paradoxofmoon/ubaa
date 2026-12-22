package cn.edu.ubaa.ui.screens.attendance

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cn.edu.ubaa.model.dto.AttendanceCourseDto
import cn.edu.ubaa.model.dto.AttendanceRecordDto
import cn.edu.ubaa.ui.common.components.EmptyState
import cn.edu.ubaa.ui.common.components.InlineNotice
import cn.edu.ubaa.ui.common.components.LoadingBlock
import cn.edu.ubaa.ui.common.components.NoticeKind
import cn.edu.ubaa.ui.common.state.Loadable
import cn.edu.ubaa.ui.icons.LocalAppIcons
import kotlinx.datetime.LocalDateTime

/**
 * 考勤查询页面：选学期 → 看该学期课程 → 点开某门课看每次课的签到明细（已签到/未签到/待签到）。
 *
 * 数据来自 iClass 8347 App 接口（与「课程签到」共用同一业务会话）；只读查询，不涉及任何签到提交。
 */
@Composable
fun AttendanceScreen(viewModel: AttendanceViewModel, modifier: Modifier = Modifier) {
  val uiState by viewModel.uiState.collectAsState()
  var termMenuExpanded by remember { mutableStateOf(false) }
  val now = currentAttendanceNow()
  val terms = uiState.terms.data.orEmpty()

  Column(modifier = modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
    Box {
      OutlinedButton(
          onClick = { termMenuExpanded = true },
          enabled = terms.isNotEmpty(),
          contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
      ) {
        Text(
            text = uiState.selectedTerm?.name ?: if (uiState.terms.isLoading) "加载学期…" else "选择学期",
        )
        Spacer(Modifier.width(4.dp))
        Icon(LocalAppIcons.current.ArrowDropDown, contentDescription = "切换学期")
      }
      DropdownMenu(expanded = termMenuExpanded, onDismissRequest = { termMenuExpanded = false }) {
        terms.forEach { term ->
          DropdownMenuItem(
              text = { Text(term.name + if (term.current) "（当前学期）" else "") },
              onClick = {
                termMenuExpanded = false
                viewModel.selectTerm(term.code)
              },
          )
        }
      }
    }
    Spacer(Modifier.height(12.dp))

    Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
      when {
        uiState.terms.isLoading && !uiState.terms.hasData -> LoadingBlock(text = "正在加载学期…")
        uiState.terms.error != null && !uiState.terms.hasData ->
            EmptyState(
                title = "考勤查询加载失败",
                description = uiState.terms.error.orEmpty(),
                actionLabel = "重试",
                onAction = { viewModel.loadTerms() },
            )
        terms.isEmpty() ->
            EmptyState(
                title = "没有可查询的学期",
                description = "iClass 未返回学期列表，请稍后再试。",
                actionLabel = "重新加载",
                onAction = { viewModel.loadTerms() },
            )
        else ->
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
              uiState.terms.error?.let { message ->
                item {
                  InlineNotice(
                      kind = NoticeKind.Warning,
                      text = "学期列表刷新失败：$message",
                      actionLabel = "重试",
                      onAction = { viewModel.loadTerms() },
                  )
                }
              }
              val coursesState = uiState.courses
              when {
                coursesState.isLoading && !coursesState.hasData ->
                    item { LoadingBlock(text = "正在加载课程…") }
                coursesState.error != null && !coursesState.hasData ->
                    item {
                      InlineNotice(
                          kind = NoticeKind.Error,
                          text = "课程列表加载失败：${coursesState.error}",
                          actionLabel = "重试",
                          onAction = { viewModel.reloadCourses() },
                      )
                    }
                coursesState.data.isNullOrEmpty() ->
                    item {
                      EmptyState(
                          title = "本学期暂无课程",
                          description = "这个学期没有查到考勤课程。",
                      )
                    }
                else -> {
                  if (coursesState.error != null) {
                    item {
                      InlineNotice(
                          kind = NoticeKind.Error,
                          text = "课程列表刷新失败：${coursesState.error}",
                          actionLabel = "重试",
                          onAction = { viewModel.reloadCourses() },
                      )
                    }
                  }
                  items(coursesState.data.orEmpty(), key = { it.courseId }) { course ->
                    AttendanceCourseCard(
                        course = course,
                        expanded = uiState.expandedCourseId == course.courseId,
                        detail = uiState.details[course.courseId],
                        now = now,
                        onToggle = { viewModel.toggleCourse(course.courseId) },
                        onRetryDetail = { viewModel.loadDetail(course.courseId) },
                    )
                  }
                }
              }
            }
      }
    }
  }
}

@Composable
private fun AttendanceCourseCard(
    course: AttendanceCourseDto,
    expanded: Boolean,
    detail: Loadable<List<AttendanceRecordDto>>?,
    now: LocalDateTime,
    onToggle: () -> Unit,
    onRetryDetail: () -> Unit,
) {
  Card(
      modifier = Modifier.fillMaxWidth().clickable(onClick = onToggle),
      colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
      elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
  ) {
    Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
              text = course.courseName,
              style = MaterialTheme.typography.titleMedium,
              fontWeight = FontWeight.Bold,
          )
          if (course.teacherName.isNotBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = "教师：${course.teacherName}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
        Icon(
            imageVector =
                if (expanded) LocalAppIcons.current.ExpandLess
                else LocalAppIcons.current.ExpandMore,
            contentDescription = if (expanded) "收起" else "展开",
        )
      }

      if (expanded) {
        Spacer(Modifier.height(10.dp))
        HorizontalDivider()
        Spacer(Modifier.height(10.dp))
        when {
          detail == null || (detail.isLoading && !detail.hasData) ->
              LoadingBlock(text = "正在加载考勤明细…")
          detail.error != null && !detail.hasData ->
              InlineNotice(
                  kind = NoticeKind.Error,
                  text = "考勤明细加载失败：${detail.error}",
                  actionLabel = "重试",
                  onAction = onRetryDetail,
              )
          else -> {
            val records = sortAttendanceRecordsForDisplay(detail.data.orEmpty())
            if (detail.error != null) {
              InlineNotice(
                  kind = NoticeKind.Error,
                  text = "考勤明细刷新失败：${detail.error}",
                  actionLabel = "重试",
                  onAction = onRetryDetail,
              )
              Spacer(Modifier.height(8.dp))
            }
            // 说明：iClass 的考勤明细要「正式上课后」才生成/刷新（签到成功 ≠ 立刻出现在这里）。
            InlineNotice(
                kind = NoticeKind.Info,
                text = "签到记录要等正式上课后才会出现在这里（刚签完不会立刻显示）。",
            )
            Spacer(Modifier.height(8.dp))
            if (records.isEmpty()) {
              Text(
                  text = "暂无考勤记录",
                  style = MaterialTheme.typography.bodyMedium,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            } else {
              AttendanceSummaryRow(summarizeAttendance(records, now))
              Spacer(Modifier.height(4.dp))
              records.forEach { record -> AttendanceRecordRow(record = record, now = now) }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun AttendanceSummaryRow(summary: AttendanceSummary) {
  Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
  ) {
    AttendanceChip(
        text = "已签到 ${summary.signed}",
        container = MaterialTheme.colorScheme.primaryContainer,
        content = MaterialTheme.colorScheme.onPrimaryContainer,
    )
    AttendanceChip(
        text = "未签到 ${summary.missed}",
        container = MaterialTheme.colorScheme.errorContainer,
        content = MaterialTheme.colorScheme.onErrorContainer,
    )
    AttendanceChip(
        text = "待签到 ${summary.pending}",
        container = MaterialTheme.colorScheme.secondaryContainer,
        content = MaterialTheme.colorScheme.onSecondaryContainer,
    )
  }
}

@Composable
private fun AttendanceRecordRow(record: AttendanceRecordDto, now: LocalDateTime) {
  val status = attendanceRecordStatus(record, now)
  val (container, content) =
      when (status) {
        AttendanceRecordStatus.Signed ->
            MaterialTheme.colorScheme.primaryContainer to
                MaterialTheme.colorScheme.onPrimaryContainer
        AttendanceRecordStatus.Missed ->
            MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
        AttendanceRecordStatus.Pending ->
            MaterialTheme.colorScheme.secondaryContainer to
                MaterialTheme.colorScheme.onSecondaryContainer
        AttendanceRecordStatus.Unknown ->
            MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
      }
  Row(
      modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
      verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(modifier = Modifier.weight(1f)) {
      Text(
          text = record.date.ifBlank { "日期未知" },
          style = MaterialTheme.typography.bodyMedium,
          fontWeight = FontWeight.Medium,
      )
      Spacer(Modifier.height(2.dp))
      Text(
          text = formatAttendanceTimeRange(record),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    AttendanceChip(
        text = attendanceStatusLabel(status),
        container = container,
        content = content,
    )
  }
}

@Composable
private fun AttendanceChip(
    text: String,
    container: androidx.compose.ui.graphics.Color,
    content: androidx.compose.ui.graphics.Color,
) {
  Surface(color = container, contentColor = content, shape = RoundedCornerShape(8.dp)) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
    )
  }
}

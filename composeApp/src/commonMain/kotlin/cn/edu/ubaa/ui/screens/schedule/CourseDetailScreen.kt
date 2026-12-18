package cn.edu.ubaa.ui.screens.schedule

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cn.edu.ubaa.model.dto.CourseClass

@Composable
fun CourseDetailScreen(course: CourseClass, modifier: Modifier = Modifier) {
  val hasDetailInfo =
      course.weeksAndTeachers?.isNotBlank() == true || course.teachingTarget?.isNotBlank() == true

  LazyColumn(
      modifier = modifier.fillMaxSize().padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    item {
      Card(
          modifier = Modifier.fillMaxWidth(),
          colors =
              CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
      ) {
        Column(modifier = Modifier.padding(16.dp)) {
          Text(
              text = course.courseName,
              style = MaterialTheme.typography.headlineSmall,
              fontWeight = FontWeight.Bold,
              color = MaterialTheme.colorScheme.onPrimaryContainer,
          )

          Text(
              text = "课程代码：${course.courseCode}",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onPrimaryContainer,
          )
        }
      }
    }

    item {
      Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Text(
              text = "基本信息",
              style = MaterialTheme.typography.titleMedium,
              fontWeight = FontWeight.Bold,
          )

          course.courseSerialNo
              ?.takeIf { it.isNotBlank() }
              ?.let { serialNo -> CourseInfoRow("课程序号", serialNo) }

          course.credit?.takeIf { it.isNotBlank() }?.let { credit -> CourseInfoRow("学分", credit) }

          course.placeName
              ?.takeIf { it.isNotBlank() }
              ?.let { place -> CourseInfoRow("上课地点", place) }

          if (!course.beginTime.isNullOrBlank() && !course.endTime.isNullOrBlank()) {
            CourseInfoRow("上课时间", "${course.beginTime} - ${course.endTime}")
          }

          val beginSection = course.beginSection
          val endSection = course.endSection
          if (beginSection != null && endSection != null) {
            CourseInfoRow("节次", courseSectionRangeLabel(beginSection, endSection))
          }

          course.dayOfWeek?.let { dayOfWeek ->
            CourseInfoRow("星期", courseDayOfWeekLabel(dayOfWeek))
          }
        }
      }
    }

    // 详细信息只由周次/教师、教学对象决定，不能因为缺学分就把这两项一起隐藏
    if (hasDetailInfo) {
      item {
        Card(modifier = Modifier.fillMaxWidth()) {
          Column(
              modifier = Modifier.padding(16.dp),
              verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Text(
                text = "详细信息",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )

            course.weeksAndTeachers
                ?.takeIf { it.isNotBlank() }
                ?.let { weeksAndTeachers -> CourseInfoRow("周次/教师", weeksAndTeachers) }

            course.teachingTarget
                ?.takeIf { it.isNotBlank() }
                ?.let { teachingTarget -> CourseInfoRow("教学对象", teachingTarget) }
          }
        }
      }
    }
  }
}

@Composable
private fun CourseInfoRow(label: String, value: String, modifier: Modifier = Modifier) {
  Row(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
    Text(
        text = label,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.weight(0.3f),
    )
    Text(
        text = value,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.weight(0.7f),
    )
  }
}

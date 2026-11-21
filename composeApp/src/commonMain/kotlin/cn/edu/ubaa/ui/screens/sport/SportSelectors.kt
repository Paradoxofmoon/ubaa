package cn.edu.ubaa.ui.screens.sport

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.edu.ubaa.model.dto.CgyyPurposeTypeDto
import cn.edu.ubaa.model.dto.CgyyReservationSelectionDto
import cn.edu.ubaa.model.dto.CgyyVenueSiteDto
import cn.edu.ubaa.ui.icons.LocalAppIcons

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SportCategorySelector(
    purposeTypes: List<CgyyPurposeTypeDto>,
    selected: Int?,
    onSelect: (Int?) -> Unit,
) {
  if (purposeTypes.isEmpty()) return
  Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
    Text(
        "项目分类",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(
        modifier =
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      FilterChip(
          selected = selected == null,
          onClick = { onSelect(null) },
          label = { Text("全部") },
      )
      purposeTypes.forEach { type ->
        FilterChip(
            selected = selected == type.key,
            onClick = { onSelect(type.key) },
            label = { Text(type.name) },
        )
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SportSiteSelector(
    sites: List<CgyyVenueSiteDto>,
    selectedSiteId: Int?,
    onSelectSite: (Int) -> Unit,
) {
  val selectedSite = sites.firstOrNull { it.id == selectedSiteId }
  var expanded by remember { mutableStateOf(false) }

  Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
    OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
      Text(
          selectedSite?.let { "${it.campusName} · ${it.venueName} · ${it.siteName}" } ?: "选择运动场地",
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f),
      )
      Spacer(Modifier.width(4.dp))
      Icon(LocalAppIcons.current.ArrowDropDown, contentDescription = null)
    }
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
      sites.forEach { site ->
        DropdownMenuItem(
            text = { Text("${site.campusName} · ${site.venueName} · ${site.siteName}") },
            onClick = {
              onSelectSite(site.id)
              expanded = false
            },
        )
      }
    }
  }
}

@Composable
internal fun SportDateSelector(
    dates: List<String>,
    selectedDate: String,
    onSelectDate: (String) -> Unit,
) {
  if (dates.isEmpty()) return
  Row(
      modifier =
          Modifier.fillMaxWidth()
              .horizontalScroll(rememberScrollState())
              .padding(horizontal = 12.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    dates.forEach { date ->
      val selected = date == selectedDate
      FilterChip(
          selected = selected,
          onClick = { onSelectDate(date) },
          label = { Text(sportDateLabel(date)) },
      )
    }
  }
}

@Composable
internal fun SportTimeEntry(
    date: String,
    selections: List<CgyyReservationSelectionDto>,
    isLoading: Boolean,
    error: String?,
    onOpen: () -> Unit,
    onRetry: () -> Unit,
) {
  Card(
      modifier =
          Modifier.fillMaxWidth()
              .padding(horizontal = 12.dp, vertical = 4.dp)
              .clickable(enabled = error == null && !isLoading, onClick = onOpen),
  ) {
    when {
      error != null ->
          Row(
              modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
              verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
                error,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onRetry) { Text("重试") }
          }
      isLoading ->
          Row(
              modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp),
              verticalAlignment = Alignment.CenterVertically,
          ) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
            Text("时段加载中…", style = MaterialTheme.typography.bodySmall)
          }
      else ->
          Row(
              modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
              verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text("选择时段", style = MaterialTheme.typography.titleSmall)
              Text(
                  if (selections.isEmpty()) date else "$date · 已选 ${selections.size} 个时段",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            Icon(
                LocalAppIcons.current.ChevronRight,
                contentDescription = "进入选择",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
    }
  }
}

/** 二级全屏时段选择页：顶栏 + 日期切换 + 场地时间网格。 */

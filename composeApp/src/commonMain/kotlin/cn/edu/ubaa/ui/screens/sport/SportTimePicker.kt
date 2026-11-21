package cn.edu.ubaa.ui.screens.sport

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.edu.ubaa.model.dto.CgyyDayInfoResponse
import cn.edu.ubaa.model.dto.CgyyReservationSelectionDto
import cn.edu.ubaa.model.dto.CgyySlotStatusDto
import cn.edu.ubaa.model.dto.CgyySpaceAvailabilityDto
import cn.edu.ubaa.model.dto.CgyyTimeSlotDto
import cn.edu.ubaa.ui.common.util.BackHandlerCompat
import cn.edu.ubaa.ui.icons.LocalAppIcons

@Composable
internal fun SportTimePickerScreen(
    dayInfo: CgyyDayInfoResponse?,
    selections: List<CgyyReservationSelectionDto>,
    selectedDate: String,
    dates: List<String>,
    onSelectDate: (String) -> Unit,
    onToggleSlot: (Int, Int, Int?) -> Unit,
    onDone: () -> Unit,
) {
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
            "选择时段",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f),
        )
        Text(
            sportDateLabel(selectedDate),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = onDone) { Text("完成") }
      }
      SportDateSelector(
          dates = dates,
          selectedDate = selectedDate,
          onSelectDate = onSelectDate,
      )
      SportTimeGrid(
          dayInfo = dayInfo,
          selections = selections,
          onToggleSlot = onToggleSlot,
      )
    }
  }
  BackHandlerCompat { onDone() }
}

@Composable
internal fun SportTimeGrid(
    dayInfo: CgyyDayInfoResponse?,
    selections: List<CgyyReservationSelectionDto>,
    onToggleSlot: (Int, Int, Int?) -> Unit,
) {
  if (dayInfo == null) return
  val timeSlots = dayInfo.timeSlots
  val spaces = dayInfo.spaces
  // 表头 + 所有场地行共用一个横向滚动状态，整块联动滑动
  val sharedH = rememberScrollState()

  Column(modifier = Modifier.fillMaxSize()) {
    Row(modifier = Modifier.fillMaxWidth().horizontalScroll(sharedH)) {
      Box(
          modifier =
              Modifier.width(70.dp)
                  .height(36.dp)
                  .background(MaterialTheme.colorScheme.surfaceVariant),
          contentAlignment = Alignment.Center,
      ) {
        Text("场地", fontWeight = FontWeight.Bold, fontSize = 12.sp)
      }
      timeSlots.forEach { slot ->
        Box(
            modifier =
                Modifier.width(56.dp)
                    .height(36.dp)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
          Text(slot.beginTime, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        }
      }
    }

    LazyColumn(modifier = Modifier.fillMaxSize()) {
      items(spaces) { space ->
        SportSpaceRow(
            space = space,
            timeSlots = timeSlots,
            selections = selections,
            onToggleSlot = onToggleSlot,
            sharedScroll = sharedH,
        )
      }
    }
  }
}

@Composable
internal fun SportSpaceRow(
    space: CgyySpaceAvailabilityDto,
    timeSlots: List<CgyyTimeSlotDto>,
    selections: List<CgyyReservationSelectionDto>,
    onToggleSlot: (Int, Int, Int?) -> Unit,
    sharedScroll: ScrollState,
) {
  Row(modifier = Modifier.fillMaxWidth().horizontalScroll(sharedScroll)) {
    Box(
        modifier =
            Modifier.width(70.dp)
                .height(44.dp)
                .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
        contentAlignment = Alignment.Center,
    ) {
      Text(
          space.spaceName,
          fontSize = 12.sp,
          fontWeight = FontWeight.Medium,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
      )
    }
    timeSlots.forEach { slot ->
      val slotState = space.slots.firstOrNull { it.timeId == slot.id }
      val selected = selections.any { it.spaceId == space.spaceId && it.timeId == slot.id }
      SportSlotCell(
          slotState = slotState,
          selected = selected,
          onClick = { onToggleSlot(space.spaceId, slot.id, space.venueSpaceGroupId) },
      )
    }
  }
}

@Composable
internal fun SportSlotCell(
    slotState: CgyySlotStatusDto?,
    selected: Boolean,
    onClick: () -> Unit,
) {
  val state = slotState
  val fee = state?.orderFee
  val clickable = state?.isReservable == true || selected
  val bg =
      when {
        selected -> MaterialTheme.colorScheme.primary
        state?.isReservable == true -> Color(0xFFE8F5E9)
        else -> MaterialTheme.colorScheme.surfaceVariant
      }
  val text =
      when {
        selected -> "已选"
        state?.isReservable == true && fee != null -> "¥${formatFee(fee)}"
        state?.isReservable == true -> "可约"
        else -> "—"
      }
  val textColor =
      when {
        selected -> MaterialTheme.colorScheme.onPrimary
        state?.isReservable == true -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
      }
  Box(
      modifier =
          Modifier.width(56.dp)
              .height(44.dp)
              .background(bg)
              .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
              .then(if (clickable) Modifier.clickable(onClick = onClick) else Modifier),
      contentAlignment = Alignment.Center,
  ) {
    Text(text, fontSize = 10.sp, color = textColor, textAlign = TextAlign.Center)
  }
}

package cn.edu.ubaa.ui.screens.libbook

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.edu.ubaa.model.dto.LibBookBookingDto
import cn.edu.ubaa.model.dto.canCancelBooking
import cn.edu.ubaa.ui.icons.LocalAppIcons

@Composable
fun LibBookBookingsScreen(viewModel: LibBookViewModel) {
  val uiState by viewModel.uiState.collectAsState()
  val snackbarHostState = remember { SnackbarHostState() }

  LaunchedEffect(Unit) { viewModel.ensureBookingsLoaded() }
  LaunchedEffect(uiState.actionMessage) {
    uiState.actionMessage?.let { message ->
      snackbarHostState.showSnackbar(message)
      viewModel.clearActionMessage()
    }
  }

  Scaffold(
      contentWindowInsets =
          WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
      snackbarHost = { SnackbarHost(snackbarHostState) },
  ) { paddingValues ->
    Box(modifier = Modifier.fillMaxSize().padding(paddingValues)) {
      when {
        uiState.bookings.isLoading && uiState.bookings.data?.bookings.isNullOrEmpty() ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
              CircularProgressIndicator()
            }
        uiState.bookings.error != null && uiState.bookings.data?.bookings.isNullOrEmpty() ->
            LibBookErrorState(
                message = uiState.bookings.error.orEmpty(),
                onRetry = viewModel::loadBookings,
                modifier = Modifier.fillMaxSize(),
            )
        else ->
            Column(modifier = Modifier.fillMaxSize()) {
              // 已有预约记录时刷新失败：保留旧列表并在顶部提示，错误不能被静默吞掉
              uiState.bookings.error?.let { message ->
                LibBookErrorNotice(message = message, onRetry = viewModel::loadBookings)
              }
              LazyColumn(
                  modifier = Modifier.fillMaxWidth().weight(1f),
                  contentPadding = PaddingValues(16.dp),
                  verticalArrangement = Arrangement.spacedBy(12.dp),
              ) {
                item {
                  Row(
                      modifier = Modifier.fillMaxWidth(),
                      horizontalArrangement = Arrangement.SpaceBetween,
                      verticalAlignment = Alignment.CenterVertically,
                  ) {
                    Text(
                        "预约记录",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    IconButton(onClick = { viewModel.loadBookings() }) {
                      Icon(LocalAppIcons.current.Refresh, contentDescription = "刷新")
                    }
                  }
                }
                if (uiState.bookings.data?.bookings.isNullOrEmpty()) {
                  item {
                    Text(
                        "当前暂无图书馆座位预约",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                  }
                } else {
                  items(uiState.bookings.data?.bookings.orEmpty()) { booking ->
                    LibBookBookingCard(
                        booking = booking,
                        isCanceling = uiState.cancelingBookingId == booking.id,
                        onCancel = { viewModel.cancelBooking(booking.id) },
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
private fun LibBookErrorNotice(message: String, onRetry: () -> Unit) {
  Surface(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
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

@Composable
private fun LibBookBookingCard(
    booking: LibBookBookingDto,
    isCanceling: Boolean,
    onCancel: () -> Unit,
) {
  Card(
      modifier = Modifier.fillMaxWidth(),
      colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
      elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
  ) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(
            text =
                booking.nameMerge
                    .ifBlank {
                      listOf(booking.areaName, booking.seatNo)
                          .filter { it.isNotBlank() }
                          .joinToString(" / ")
                    }
                    .ifBlank { "图书馆座位" },
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = booking.statusName.ifBlank { booking.status.ifBlank { "已预约" } },
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Bold,
        )
      }
      Text(
          text =
              listOf(
                      booking.day,
                      listOf(booking.beginTime, booking.endTime)
                          .filter { it.isNotBlank() }
                          .joinToString("~"),
                  )
                  .filter { it.isNotBlank() }
                  .joinToString(" "),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      if (booking.seatNo.isNotBlank()) {
        Text("座位：${booking.seatNo}", color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      if (booking.canCancelBooking()) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          AssistChip(
              onClick = onCancel,
              enabled = !isCanceling,
              label = { Text(if (isCanceling) "取消中..." else "取消预约") },
          )
        }
      }
    }
  }
}

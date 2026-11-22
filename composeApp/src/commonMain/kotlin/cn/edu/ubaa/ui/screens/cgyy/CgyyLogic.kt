package cn.edu.ubaa.ui.screens.cgyy

import cn.edu.ubaa.model.dto.CgyyVenueSiteDto
import kotlin.math.abs
import kotlinx.datetime.minus

internal fun areAdjacent(
    firstTimeId: Int,
    secondTimeId: Int,
    orderedTimeIds: Map<Int, Int>?,
): Boolean {
  val firstIndex = orderedTimeIds?.get(firstTimeId) ?: return false
  val secondIndex = orderedTimeIds[secondTimeId] ?: return false
  return abs(firstIndex - secondIndex) == 1
}

internal fun buildReservationSummary(state: CgyyUiState): CgyyReservationSummary? {
  val selectedSiteId = state.selectedSiteId ?: return null
  if (state.selectedDate.isBlank() || state.selections.isEmpty()) return null
  val selectedSpaceId = state.selections.firstOrNull()?.spaceId ?: return null
  if (state.selections.any { it.spaceId != selectedSpaceId }) return null
  val site = state.sites.firstOrNull { it.id == selectedSiteId } ?: return null
  val dayInfo = state.dayInfo ?: return null
  val space = dayInfo.spaces.firstOrNull { it.spaceId == selectedSpaceId } ?: return null
  val orderedTimeIds = dayInfo.timeSlots.mapIndexed { index, slot -> slot.id to index }.toMap()
  val selectedTimeIds = state.selections.map { it.timeId }.toSet()
  val slotLabels =
      space.slots
          .filter { it.timeId in selectedTimeIds }
          .sortedBy { orderedTimeIds[it.timeId] ?: Int.MAX_VALUE }
          .mapNotNull { slot ->
            dayInfo.timeSlots.firstOrNull { it.id == slot.timeId }?.label
                ?: slot.startDate?.substringAfter(" ")?.let { start ->
                  slot.endDate?.substringAfter(" ")?.let { end -> "$start-$end" }
                }
          }
  if (slotLabels.isEmpty()) return null
  return CgyyReservationSummary(
      siteLabel =
          listOf(site.venueName, site.siteName).filter { it.isNotBlank() }.joinToString(" "),
      reservationDate = state.selectedDate,
      spaceName = space.spaceName,
      slotLabels = slotLabels,
  )
}

/** 仅保留支持预约的场馆（isSupportReservation 为 null 或 true；丢弃明确 false 的）。 */
internal fun List<CgyyVenueSiteDto>.filterReservable(): List<CgyyVenueSiteDto> = filter {
  it.isSupportReservation != false
}

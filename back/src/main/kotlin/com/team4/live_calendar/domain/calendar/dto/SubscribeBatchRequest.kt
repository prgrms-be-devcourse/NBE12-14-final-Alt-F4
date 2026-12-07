package com.team4.live_calendar.domain.calendar.dto

import com.team4.live_calendar.global.publicid.PublicId
import com.team4.live_calendar.global.publicid.PublicIdKind
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotEmpty
import jakarta.validation.constraints.Size

class SubscribeBatchRequest(
    groupName: String,
    @field:NotEmpty
    @PublicId(PublicIdKind.CALENDAR) val calendarIds: List<Long>,
) {
    @field:NotBlank
    @field:Size(max = 100)
    val groupName: String = groupName.trim()
}

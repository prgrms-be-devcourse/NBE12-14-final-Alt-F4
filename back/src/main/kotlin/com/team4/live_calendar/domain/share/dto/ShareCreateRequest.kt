package com.team4.live_calendar.domain.share.dto

import com.team4.live_calendar.global.publicid.PublicId
import com.team4.live_calendar.global.publicid.PublicIdKind
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotEmpty
import jakarta.validation.constraints.Size

data class ShareCreateRequest(
    @field:NotBlank
    @field:Size(max = 255)
    val title: String,

    val content: String? = null,

    @field:NotEmpty
    @PublicId(PublicIdKind.CALENDAR) val calendarIds: List<Long>,

    val isPublic: Boolean = false,
    val tags: List<String?> = emptyList(),
)

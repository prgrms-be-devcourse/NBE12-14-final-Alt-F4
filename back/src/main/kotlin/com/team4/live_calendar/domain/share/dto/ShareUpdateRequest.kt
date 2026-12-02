package com.team4.live_calendar.domain.share.dto

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

data class ShareUpdateRequest(
    @field:NotBlank
    @field:Size(max = 255)
    val title: String,
    val content: String? = null,
    val isPublic: Boolean? = null,
    @field:Size(min = 1)
    val calendarIds: List<Long>? = null,
    val tags: List<String>? = null,
)

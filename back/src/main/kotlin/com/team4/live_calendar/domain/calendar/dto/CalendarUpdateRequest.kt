package com.team4.live_calendar.domain.calendar.dto

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size

// 캘린더 수정 요청 (모든 칸 보내기)
// 안 보낸 description, color는 비워진다. timezone만 없거나 비어 있으면 기존 값을 유지한다 (일정 수정과 같음)
class CalendarUpdateRequest(
    @field:NotBlank
    @field:Size(max = 100)
    val name: String,
    @field:Size(max = 5000)
    val description: String? = null,
    // 색은 #RRGGBB만 받는다 (저장은 소문자)
    @field:Pattern(regexp = "^#[0-9a-fA-F]{6}$")
    val color: String? = null,
    val timezone: String? = null,
)

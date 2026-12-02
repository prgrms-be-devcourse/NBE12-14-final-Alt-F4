package com.team4.live_calendar.domain.calendar.dto

import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Pattern

// 캘린더 표시 설정 (모든 칸 보내기). color를 안 보내면 내 색이 지워진다
class CalendarDisplayRequest(
    @field:NotNull
    val isVisible: Boolean? = null,
    // 색은 #RRGGBB만 받는다 (저장은 소문자)
    @field:Pattern(regexp = "^#[0-9a-fA-F]{6}$")
    val color: String? = null,
)

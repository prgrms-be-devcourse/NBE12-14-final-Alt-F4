package com.team4.live_calendar.domain.calendar.dto

import com.team4.live_calendar.global.publicid.PublicId
import com.team4.live_calendar.global.publicid.PublicIdKind
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size

// 캘린더 생성 요청 (이름만 필수)
// timezone이 없으면 UTC, groupId가 없으면 내 첫 그룹(그룹이 없으면 "내 캘린더" 그룹을 만든다)
class CalendarCreateRequest(
    @field:NotBlank
    @field:Size(max = 100)
    val name: String,
    @field:Size(max = 5000)
    val description: String? = null,
    // 색은 #RRGGBB만 받는다 (저장은 소문자)
    @field:Pattern(regexp = "^#[0-9a-fA-F]{6}$")
    val color: String? = null,
    val timezone: String? = null,
    @PublicId(PublicIdKind.GROUP) val groupId: Long? = null,
)

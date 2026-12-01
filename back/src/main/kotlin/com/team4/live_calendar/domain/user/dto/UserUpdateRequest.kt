package com.team4.live_calendar.domain.user.dto

// 내 정보 수정. 지금은 닉네임만 바꿀 수 있다 (태그·이메일은 그대로)
data class UserUpdateRequest(
    @field:Nickname
    val nickname: String,
)

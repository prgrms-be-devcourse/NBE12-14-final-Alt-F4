package com.team4.live_calendar.domain.user.dto

import jakarta.validation.constraints.NotBlank

// 되돌릴 수 없는 작업이라 로그인한 상태에서도 비밀번호를 다시 받는다
data class UserWithdrawRequest(
    @field:NotBlank
    val password: String,
)

package com.team4.live_calendar.domain.auth.service

import com.team4.live_calendar.domain.user.entity.User

// 재발급에 쓴 토큰의 회원과 가족. 새 토큰을 같은 가족으로 이어서 준다
data class ConsumedRefreshToken(
    val user: User,
    val familyId: String,
)

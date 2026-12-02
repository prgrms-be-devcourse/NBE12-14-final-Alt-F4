package com.team4.live_calendar.global.security

import java.time.Instant

// 회원 탈퇴가 커밋되면 남은 Access Token을 거절하고, 그 사람의 열린 탭·기기에 로그아웃 신호를 보낸다
data class UserWithdrawnEvent(
    val userId: Long,
    val withdrawnAt: Instant,
)

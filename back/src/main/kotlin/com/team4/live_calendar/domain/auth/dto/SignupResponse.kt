package com.team4.live_calendar.domain.auth.dto

import com.team4.live_calendar.global.publicid.PublicId
import com.team4.live_calendar.global.publicid.PublicIdKind

data class SignupResponse(
    // 회원 태그와 같은 값 (숫자 PK는 내보내지 않는다)
    @PublicId(PublicIdKind.USER) val userId: Long,
)
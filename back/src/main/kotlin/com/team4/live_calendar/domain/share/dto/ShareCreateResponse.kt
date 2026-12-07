package com.team4.live_calendar.domain.share.dto

import com.team4.live_calendar.global.publicid.PublicId
import com.team4.live_calendar.global.publicid.PublicIdKind

data class ShareCreateResponse(
    @PublicId(PublicIdKind.SHARE) val shareId: Long,
)
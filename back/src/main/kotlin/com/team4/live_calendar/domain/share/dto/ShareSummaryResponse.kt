package com.team4.live_calendar.domain.share.dto

import com.team4.live_calendar.domain.share.entity.ShareInfo
import com.team4.live_calendar.global.publicid.PublicId
import com.team4.live_calendar.global.publicid.PublicIdKind

data class ShareSummaryResponse(
    @PublicId(PublicIdKind.SHARE) val shareId: Long,
    val title: String,
    val content: String?,
    val imageUrl: String?,
) {
    companion object {
        fun from(share: ShareInfo, imageUrl: String?): ShareSummaryResponse =
            ShareSummaryResponse(
                shareId = requireNotNull(share.id),
                title = share.title,
                content = share.content,
                imageUrl = imageUrl,
            )
    }
}

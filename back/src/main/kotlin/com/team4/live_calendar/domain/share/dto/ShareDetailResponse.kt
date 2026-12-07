package com.team4.live_calendar.domain.share.dto

import com.team4.live_calendar.domain.share.entity.ShareCalendarConnection
import com.team4.live_calendar.domain.share.entity.ShareInfo
import com.team4.live_calendar.global.publicid.PublicId
import com.team4.live_calendar.global.publicid.PublicIdKind

data class ShareDetailResponse(
    @PublicId(PublicIdKind.SHARE) val shareId: Long,
    val title: String,
    val content: String?,
    val imageUrl: String?,
    val calendars: List<SharedCalendarResponse>,
) {
    data class SharedCalendarResponse(
        @PublicId(PublicIdKind.CALENDAR) val calendarId: Long,
        val name: String,
    )

    companion object {
        fun from(
            share: ShareInfo,
            connections: List<ShareCalendarConnection>,
            imageUrl: String?,
        ): ShareDetailResponse =
            ShareDetailResponse(
                shareId = requireNotNull(share.id),
                title = share.title,
                content = share.content,
                imageUrl = imageUrl,
                calendars = connections.map { connection ->
                    val calendar = connection.calendar
                    SharedCalendarResponse(
                        calendarId = requireNotNull(calendar.id),
                        name = calendar.name,
                    )
                },
            )
    }
}

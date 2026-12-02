package com.team4.live_calendar.domain.share.dto

import com.team4.live_calendar.domain.share.entity.ShareCalendarConnection
import com.team4.live_calendar.domain.share.entity.ShareInfo
import com.team4.live_calendar.global.publicid.PublicIds

data class MyShareResponse(
    val shareId: String,
    val title: String,
    val content: String?,
    val imageUrl: String?,
    val isPublic: Boolean,
    val calendars: List<SharedCalendar>,
    val tags: List<String>,
) {
    data class SharedCalendar(val calendarId: Long, val name: String)

    companion object {
        fun from(
            share: ShareInfo,
            publicIds: PublicIds,
            imageUrl: String?,
            connections: List<ShareCalendarConnection>,
            tags: List<String>,
        ): MyShareResponse =
            MyShareResponse(
                shareId = publicIds.share.encode(requireNotNull(share.id)),
                title = share.title,
                content = share.content,
                imageUrl = imageUrl,
                isPublic = share.isPublic && connections.isNotEmpty(),
                calendars = connections.map { connection ->
                    SharedCalendar(
                        calendarId = requireNotNull(connection.calendar.id),
                        name = connection.calendar.name,
                    )
                },
                tags = tags,
            )
    }
}

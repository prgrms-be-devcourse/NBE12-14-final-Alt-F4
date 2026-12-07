package com.team4.live_calendar.domain.notification.dto

import com.team4.live_calendar.domain.notification.entity.Notification
import com.team4.live_calendar.domain.notification.entity.NotificationType
import com.team4.live_calendar.global.publicid.PublicId
import com.team4.live_calendar.global.publicid.PublicIdKind
import com.team4.live_calendar.global.publicid.PublicIds
import java.time.Instant

data class NotificationResponse(
    @PublicId(PublicIdKind.NOTIFICATION) val id: Long,
    val type: NotificationType,
    @PublicId(PublicIdKind.CALENDAR) val calendarId: Long?,
    val calendarName: String?,
    @PublicId(PublicIdKind.EVENT) val eventId: Long?,
    val eventTitle: String?,
    val params: Map<String, Any?>?,
    val isRead: Boolean,
    val createdAt: Instant,
) {
    companion object {
        fun from(notification: Notification, publicIds: PublicIds): NotificationResponse {
            val history = notification.eventHistory
            return NotificationResponse(
                requireNotNull(notification.id),
                notification.type,
                notification.calendar?.id,
                notification.calendar?.name,
                history?.eventId,
                history?.eventTitle,
                publicParams(notification.params, publicIds),
                notification.isRead,
                notification.createdAt,
            )
        }

        // params는 DB에 저장해 둔 변경 기록이라 숫자 PK가 들어 있다. 내보낼 때 일정·카테고리 id를 코드로 바꾼다
        private fun publicParams(params: Map<String, Any?>?, publicIds: PublicIds): Map<String, Any?>? =
            params?.mapValues { (key, value) ->
                when (key) {
                    "eventId" -> encode(value, PublicIdKind.EVENT, publicIds)
                    "beforeData", "afterData" -> (value as? Map<*, *>)?.entries?.associate { (field, fieldValue) ->
                        field.toString() to if (field == "categoryId") encode(fieldValue, PublicIdKind.CATEGORY, publicIds) else fieldValue
                    }
                    else -> value
                }
            }

        private fun encode(value: Any?, kind: PublicIdKind, publicIds: PublicIds): String? =
            (value as? Number)?.let { publicIds.encode(kind, it.toLong()) }
    }
}

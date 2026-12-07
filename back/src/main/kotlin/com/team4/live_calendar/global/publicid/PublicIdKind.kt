package com.team4.live_calendar.global.publicid

// 밖으로 내보내는 숫자 PK의 종류. 종류마다 알파벳이 달라서 같은 숫자라도 다른 코드가 나온다
enum class PublicIdKind {
    ROOM,
    USER,
    SHARE,
    CALENDAR,
    EVENT,
    GROUP,
    CATEGORY,
    CALENDAR_INVITATION,
    ROOM_INVITATION,
    NOTIFICATION,
    SHARED_EVENT,
    SUBSCRIPTION,
    ROOM_MESSAGE,
    EXPLORE_CATEGORY,
}

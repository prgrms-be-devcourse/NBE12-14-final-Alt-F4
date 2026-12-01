package com.team4.live_calendar.domain.room.realtime

// 방 주소(/topic/rooms/{방 코드})로 보내는 신호 종류
enum class RoomSignalType {
    // 채팅 메시지 하나. 신호에 메시지 내용이 같이 간다
    CHAT_MESSAGE,

    // 아래는 신호만 간다. 화면이 해당 API를 다시 부른다
    SHARED_EVENTS_CHANGED,
    ROOM_EVENTS_CHANGED,
    MEMBERS_CHANGED,
    ROOM_DELETED,
}

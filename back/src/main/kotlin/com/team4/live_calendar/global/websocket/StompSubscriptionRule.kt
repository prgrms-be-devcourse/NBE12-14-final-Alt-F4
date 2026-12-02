package com.team4.live_calendar.global.websocket

import org.springframework.messaging.MessageHeaders

// 캘린더·표시 주소 밖의 STOMP 구독 주소는 그 주소를 만든 도메인이 허용 여부를 정한다
// global이 다른 도메인(조율방 등)을 알지 않게 하려고 규칙만 받는다
interface StompSubscriptionRule {

    // 이 규칙이 맡는 주소인가 (와일드카드가 섞인 주소는 맡지 않아야 한다)
    fun supports(destination: String): Boolean

    // 이 회원이 지금 구독해도 되는가
    fun canSubscribe(userId: Long, destination: String): Boolean

    // 기존 구독에 보내는 순간에도 권한을 확인한다. 종료 신호 등 도메인별 예외가 있으면 재정의한다.
    fun canReceive(userId: Long, destination: String, headers: MessageHeaders): Boolean =
        canSubscribe(userId, destination)
}

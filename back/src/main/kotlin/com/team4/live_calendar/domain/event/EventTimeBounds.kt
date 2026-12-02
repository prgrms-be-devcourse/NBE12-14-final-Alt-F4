package com.team4.live_calendar.domain.event

import java.time.Instant
import java.time.LocalDate

// 일정·반복·기간 조회가 쓸 수 있는 연도 범위 (사용자에게는 1900~2200년)
// 범위가 없으면 9999년 근처 값이 DB DATETIME·날짜 계산을 넘어 500이 된다
object EventTimeBounds {

    // 종일 일정 날짜·종일 반복 UNTIL (날짜 그대로 비교)
    val MIN_DATE: LocalDate = LocalDate.of(1900, 1, 1)
    val MAX_DATE: LocalDate = LocalDate.of(2200, 12, 31)

    // 시간 일정 기간·시간 반복 UNTIL (UTC). 시간대 차이(최대 하루)만큼 앞뒤로 하루 여유를 둔다
    val MIN_INSTANT: Instant = Instant.parse("1899-12-31T00:00:00Z")
    val MAX_INSTANT: Instant = Instant.parse("2201-01-02T00:00:00Z")

    // 기간 조회 from·to. 월 보기 42칸(앞뒤 달 2주 정도)과 시간대 여유를 더 둔다
    val MIN_VIEW: Instant = Instant.parse("1899-12-01T00:00:00Z")
    val MAX_VIEW: Instant = Instant.parse("2201-02-01T00:00:00Z")

    const val EVENT_MESSAGE = "1900년부터 2200년까지의 일정만 만들 수 있습니다."
    const val UNTIL_MESSAGE = "반복 종료일은 1900년부터 2200년까지만 쓸 수 있습니다."
    const val VIEW_MESSAGE = "1900년부터 2200년까지만 조회할 수 있습니다."

    fun contains(date: LocalDate): Boolean = date in MIN_DATE..MAX_DATE

    fun contains(instant: Instant): Boolean = instant in MIN_INSTANT..MAX_INSTANT

    fun containsView(instant: Instant): Boolean = instant in MIN_VIEW..MAX_VIEW
}

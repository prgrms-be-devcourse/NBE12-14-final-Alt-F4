package com.team4.live_calendar.domain.room.entity

import com.team4.live_calendar.domain.calendar.entity.Calendar
import com.team4.live_calendar.domain.user.entity.User
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFalse

class SchedulingRoomWindowTest {
    private fun at(value: String) = OffsetDateTime.parse(value).toInstant()
    private fun room(start: String = "00:00", end: String = "00:00", last: String? = "2026-11-26") = SchedulingRoom.create(
        User.signUp("window@test.com", "hash", "회원"), Calendar.create("조율", null, null), "조율",
        LocalDate.parse("2026-11-24"), last?.let(LocalDate::parse), LocalTime.parse(start), LocalTime.parse(end), "Asia/Seoul",
    )

    @Test
    fun `24시간 방은 자정에 맞닿은 구간을 하나로 내려준다`() {
        val start = at("2026-11-24T23:00:00+09:00")
        val end = at("2026-11-25T01:00:00+09:00")
        assertEquals(listOf(start to end), room().windowsIn(start, end))
    }

    @Test
    fun `9시부터 다음 날 9시인 방도 날짜 경계에서 합친다`() {
        val start = at("2026-11-25T08:00:00+09:00")
        val end = at("2026-11-25T10:00:00+09:00")
        assertEquals(listOf(start to end), room("09:00", "09:00").windowsIn(start, end))
    }

    @Test
    fun `24시간 방도 실제 첫 시각과 마지막 시각 밖은 포함하지 않는다`() {
        val start = at("2026-11-24T09:00:00+09:00")
        val end = at("2026-11-27T09:00:00+09:00")
        assertEquals(listOf(start to end), room("09:00", "09:00").windowsIn(
            at("2026-11-24T00:00:00+09:00"), at("2026-11-28T00:00:00+09:00"),
        ))
    }

    @Test
    fun `끝 없는 24시간 방은 조회 끝까지만 연속 구간을 돌려준다`() {
        val start = at("2026-11-25T12:00:00+09:00")
        val end = at("2026-12-01T15:00:00+09:00")
        assertEquals(listOf(start to end), room(last = null).windowsIn(start, end))
    }

    @Test
    fun `09시부터 18시까지인 방은 밤 공백을 합치지 않는다`() {
        assertEquals(listOf(
            at("2026-11-24T09:00:00+09:00") to at("2026-11-24T18:00:00+09:00"),
            at("2026-11-25T09:00:00+09:00") to at("2026-11-25T18:00:00+09:00"),
        ), room("09:00", "18:00").windowsIn(at("2026-11-24T00:00:00+09:00"), at("2026-11-26T00:00:00+09:00")))
    }
    @Test
    fun `연속 범위 검사도 첫날 시작 전과 마지막 날 종료 후를 허용하지 않는다`() {
        val room = room("09:00", "09:00")
        assertTrue(room.containsInterval(at("2026-11-25T23:00:00+09:00"), at("2026-11-26T01:00:00+09:00")))
        assertFalse(room.containsInterval(at("2026-11-24T08:00:00+09:00"), at("2026-11-24T10:00:00+09:00")))
        assertFalse(room.containsInterval(at("2026-11-27T08:00:00+09:00"), at("2026-11-27T10:00:00+09:00")))
        assertFalse(room.containsInterval(at("2026-11-25T10:00:00+09:00"), at("2026-11-25T10:00:00+09:00")))
    }

    @Test
    fun `일반 방은 긴 기간이나 야간 공백을 한 일정으로 확정할 수 없다`() {
        val room = room("09:00", "18:00", last = null)
        assertFalse(room.containsInterval(at("2026-11-25T17:00:00+09:00"), at("2026-11-26T10:00:00+09:00")))
        assertFalse(room.containsInterval(at("2026-11-25T09:00:00+09:00"), at("2200-11-26T10:00:00+09:00")))
    }
}

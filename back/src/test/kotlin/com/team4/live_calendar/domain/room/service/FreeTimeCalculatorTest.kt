package com.team4.live_calendar.domain.room.service

import com.team4.live_calendar.domain.room.service.FreeTimeCalculator.Slot
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.OffsetDateTime
import kotlin.test.assertEquals

class FreeTimeCalculatorTest {

    // 서울 시각 문자열을 UTC 순간으로 (예: "11-24 10:00")
    private fun at(text: String): Instant =
        OffsetDateTime.parse("2026-${text.replace(" ", "T")}:00+09:00").toInstant()

    private fun slot(start: String, end: String) = Slot(at(start), at(end))

    // 날짜마다 09:00~18:00 범위 (예: "11-24", "11-25")
    private fun windows(vararg days: String): List<Slot> = days.map { slot("$it 09:00", "$it 18:00") }

    @Test
    fun `바쁜 시간이 없으면 날짜마다 시간 범위 전체가 빈 시간이다`() {
        // when
        val result = FreeTimeCalculator.calculate(windows("11-24", "11-25"), emptyList())

        // then
        assertEquals(listOf(slot("11-24 09:00", "11-24 18:00"), slot("11-25 09:00", "11-25 18:00")), result)
    }

    @Test
    fun `가운데 바쁜 시간이 있으면 앞뒤로 나뉜다`() {
        // when
        val result = FreeTimeCalculator.calculate(windows("11-24"), listOf(slot("11-24 10:00", "11-24 11:00")))

        // then
        assertEquals(listOf(slot("11-24 09:00", "11-24 10:00"), slot("11-24 11:00", "11-24 18:00")), result)
    }

    @Test
    fun `겹치거나 맞닿은 바쁜 시간은 순서와 상관없이 하나로 합쳐진다`() {
        // given: 10:00~11:00과 10:30~12:00은 겹치고, 12:00~13:00은 맞닿는다
        val busy = listOf(
            slot("11-24 12:00", "11-24 13:00"),
            slot("11-24 10:00", "11-24 11:00"),
            slot("11-24 10:30", "11-24 12:00"),
        )

        // when
        val result = FreeTimeCalculator.calculate(windows("11-24"), busy)

        // then
        assertEquals(listOf(slot("11-24 09:00", "11-24 10:00"), slot("11-24 13:00", "11-24 18:00")), result)
    }

    @Test
    fun `시간 범위 밖의 일정은 영향이 없고 걸친 일정은 걸친 만큼만 뺀다`() {
        // given: 07~08은 범위 밖, 08:00~09:30과 17:30~20:00은 범위에 걸친다
        val busy = listOf(
            slot("11-24 07:00", "11-24 08:00"),
            slot("11-24 08:00", "11-24 09:30"),
            slot("11-24 17:30", "11-24 20:00"),
        )

        // when
        val result = FreeTimeCalculator.calculate(windows("11-24"), busy)

        // then
        assertEquals(listOf(slot("11-24 09:30", "11-24 17:30")), result)
    }

    @Test
    fun `자정을 넘는 범위도 하나의 구간으로 뺀다`() {
        // given: 범위 11/24 22:00 ~ 11/25 02:00, 바쁜 시간 23:30 ~ 00:30
        val nightWindow = listOf(slot("11-24 22:00", "11-25 02:00"))
        val busy = listOf(slot("11-24 23:30", "11-25 00:30"))

        // when
        val result = FreeTimeCalculator.calculate(nightWindow, busy)

        // then
        assertEquals(listOf(slot("11-24 22:00", "11-24 23:30"), slot("11-25 00:30", "11-25 02:00")), result)
    }

    @Test
    fun `하루 종일 바쁘면 그날은 빈 시간이 없다`() {
        // when
        val result = FreeTimeCalculator.calculate(windows("11-24", "11-25"), listOf(slot("11-24 00:00", "11-25 00:00")))

        // then
        assertEquals(listOf(slot("11-25 09:00", "11-25 18:00")), result)
    }
    @Test
    fun `맞닿은 조율 범위는 바쁜 시간을 빼기 전에 합친다`() {
        val result = FreeTimeCalculator.calculate(listOf(
            slot("11-24 23:00", "11-25 00:00"), slot("11-25 00:00", "11-25 02:00"),
        ), listOf(slot("11-25 01:00", "11-25 02:00")))
        assertEquals(listOf(slot("11-24 23:00", "11-25 01:00")), result)
    }
}

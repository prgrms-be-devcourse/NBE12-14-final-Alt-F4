package com.team4.live_calendar.domain.event.recurrence

import net.fortuna.ical4j.model.Recur
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// UNTIL 규칙의 마지막 회차를 UNTIL에서 거꾸로 찾는 계산이 시작부터 모두 펼치던 옛 계산과 같은 결과인지 확인한다
class RecurrenceRuleLastStartTest {

    // 옛 계산: 시작부터 200년을 모두 펼쳐 마지막 회차 (200년 뒤에도 회차가 남으면 null)
    private fun oldTimedUntil(rule: String, start: Instant, end: Instant, timezone: String): Instant? {
        val seed = start.atZone(ZoneId.of(timezone))
        val recur = Recur<ZonedDateTime>(rule)
        val searchEnd = seed.plusYears(200)
        if (recur.getNextDate(seed, searchEnd) != null) return null
        return recur.getDates(seed, seed, searchEnd).lastOrNull()?.toInstant()?.plus(Duration.between(start, end))
    }

    private fun oldAllDayUntil(rule: String, startDate: LocalDate, days: Long): Instant? {
        val recur = Recur<LocalDate>(rule)
        val searchEnd = startDate.plusYears(200)
        if (recur.getNextDate(startDate, searchEnd) != null) return null
        return recur.getDates(startDate, startDate, searchEnd).lastOrNull()?.plusDays(days)?.atStartOfDay(ZoneOffset.UTC)?.toInstant()
    }

    private fun assertSameAsOldTimed(rule: String, start: String, minutes: Long = 60, timezone: String) {
        // given
        val startAt = OffsetDateTime.parse(start).toInstant()
        val endAt = startAt.plusSeconds(minutes * 60)

        // when
        val result = RecurrenceRule.resolve(rule, false, startAt, endAt, timezone)

        // then
        assertEquals(oldTimedUntil(rule, startAt, endAt, timezone), result.recurUntil, rule)
    }

    private fun assertSameAsOldAllDay(rule: String, startDate: String, days: Long = 1) {
        // given
        val seed = LocalDate.parse(startDate)
        val startAt = seed.atStartOfDay(ZoneOffset.UTC).toInstant()

        // when
        val result = RecurrenceRule.resolve(rule, true, startAt, startAt.plusSeconds(days * 86400), null)

        // then
        assertEquals(oldAllDayUntil(rule, seed, days), result.recurUntil, rule)
    }

    @Test
    fun `시간 반복 UNTIL 규칙의 마지막 회차가 옛 계산과 같다`() {
        // 2026-11-16 월요일 한국 08:00 시작
        listOf(
            "FREQ=DAILY;UNTIL=20261231T145959Z",
            "FREQ=DAILY;INTERVAL=3;UNTIL=20290615T000000Z",
            "FREQ=WEEKLY;BYDAY=MO,WE,FR;UNTIL=21500101T000000Z",
            "FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,SU;WKST=SU;UNTIL=20400101T000000Z",
            "FREQ=YEARLY;INTERVAL=5;UNTIL=22001231T000000Z",
            // UNTIL이 회차 시작과 같은 시각 / 1초 전 (2026-11-19 한국 08:00 = UTC 11-18 23:00)
            "FREQ=DAILY;UNTIL=20261118T230000Z",
            "FREQ=DAILY;UNTIL=20261118T225959Z",
            // UNTIL == 시작
            "FREQ=WEEKLY;BYDAY=MO;UNTIL=20261115T230000Z",
        ).forEach { assertSameAsOldTimed(it, "2026-11-16T08:00:00+09:00", timezone = "Asia/Seoul") }
        // 시작이 규칙의 첫 회차여야 한다: 12/31, 11월 마지막 평일 11/30, 12월 둘째 화요일 12/8
        assertSameAsOldTimed("FREQ=MONTHLY;BYMONTHDAY=31;UNTIL=21001231T235959Z", "2026-12-31T08:00:00+09:00", timezone = "Asia/Seoul")
        assertSameAsOldTimed("FREQ=MONTHLY;BYDAY=MO,TU,WE,TH,FR;BYSETPOS=-1;UNTIL=21861231T145959Z", "2026-11-30T08:00:00+09:00", timezone = "Asia/Seoul")
        assertSameAsOldTimed("FREQ=MONTHLY;BYDAY=2TU;UNTIL=20991231T000000Z", "2026-12-08T08:00:00+09:00", timezone = "Asia/Seoul")
    }

    @Test
    fun `서머타임이 있는 시간대의 UNTIL 규칙도 옛 계산과 같다`() {
        // 뉴욕 매일 02:30 (3월에 없는 시각), 시드니 매주
        listOf(
            "FREQ=DAILY;UNTIL=20270315T070000Z",
            "FREQ=DAILY;UNTIL=20270314T063000Z",
            "FREQ=WEEKLY;BYDAY=SU;UNTIL=20501231T000000Z",
        ).forEach { assertSameAsOldTimed(it, "2026-11-01T02:30:00-05:00", timezone = "America/New_York") }
        listOf(
            "FREQ=WEEKLY;BYDAY=SU;UNTIL=20300405T000000Z",
            "FREQ=MONTHLY;BYDAY=1SU;UNTIL=21000101T000000Z",
        ).forEach { assertSameAsOldTimed(it, "2026-10-04T02:30:00+11:00", timezone = "Australia/Sydney") }
    }

    @Test
    fun `종일 반복 UNTIL 규칙의 마지막 회차가 옛 계산과 같다`() {
        listOf(
            "FREQ=DAILY;UNTIL=20261231",
            "FREQ=WEEKLY;BYDAY=MO,TH;UNTIL=21500101",
            "FREQ=YEARLY;INTERVAL=5;UNTIL=22001231",
            "FREQ=DAILY;UNTIL=20261116",
        ).forEach { assertSameAsOldAllDay(it, "2026-11-16") }
        assertSameAsOldAllDay("FREQ=MONTHLY;BYMONTHDAY=31;UNTIL=22001231", "2026-12-31")
        assertSameAsOldAllDay("FREQ=MONTHLY;BYDAY=-1FR;UNTIL=21800101", "2026-11-27")
        // 2월 29일 매년, 여러 날 종일
        assertSameAsOldAllDay("FREQ=YEARLY;BYMONTH=2;BYMONTHDAY=29;UNTIL=22001231", "2028-02-29")
        assertSameAsOldAllDay("FREQ=WEEKLY;BYDAY=FR;UNTIL=21000101", "2026-11-20", days = 3)
    }

    @Test
    fun `이 일정과 이후로 자른 규칙도 옛 계산과 같다`() {
        // given: 매주 월·수 한국 08:00, 2100-01-04 회차부터 자른다
        val truncated = RecurrenceRule.truncate("FREQ=WEEKLY;BYDAY=MO,WE", false, Instant.parse("2100-01-03T23:00:00Z"))

        // then
        assertSameAsOldTimed(truncated, "2026-11-16T08:00:00+09:00", timezone = "Asia/Seoul")
        assertSameAsOldAllDay(RecurrenceRule.truncate("FREQ=DAILY", true, Instant.parse("2150-06-01T00:00:00Z")), "2026-11-16")
    }

    @Test
    fun `시작에서 200년 넘게 뒤의 UNTIL도 마지막 회차를 찾는다`() {
        // given: 1900-01-01 매년, UNTIL 2200-12-31 (옛 계산은 200년 뒤에도 회차가 남아 null)
        val startAt = LocalDate.parse("1900-01-01").atStartOfDay(ZoneOffset.UTC).toInstant()

        // when
        val result = RecurrenceRule.resolve("FREQ=YEARLY;UNTIL=22001231", true, startAt, startAt.plusSeconds(86400), null)

        // then: 2200-01-01 회차의 다음 날
        assertEquals(Instant.parse("2200-01-02T00:00:00Z"), result.recurUntil)
    }

    @Test
    fun `없는 날짜의 종일 UNTIL은 그달 마지막 날까지로 계산한다`() {
        // given: UNTIL 2026-02-30 (ical4j는 2026-02-28로 읽는다)
        val startAt = LocalDate.parse("2026-02-01").atStartOfDay(ZoneOffset.UTC).toInstant()

        // when
        val result = RecurrenceRule.resolve("FREQ=DAILY;UNTIL=20260230", true, startAt, startAt.plusSeconds(86400), null)

        // then: 마지막 회차 2026-02-28의 다음 날
        assertEquals(Instant.parse("2026-03-01T00:00:00Z"), result.recurUntil)
    }

    @Test
    fun `범위 검사를 건너뛴 옛 UNTIL 9999년 규칙은 예전처럼 끝 없는 반복으로 둔다`() {
        // given: 범위가 생기기 전에 저장된 규칙을 그대로 다시 보낸 수정 (skipUntilBounds)
        val allDayStart = LocalDate.parse("2026-11-16").atStartOfDay(ZoneOffset.UTC).toInstant()
        val timedStart = OffsetDateTime.parse("2026-11-16T08:00:00+09:00").toInstant()

        // when
        val allDay = RecurrenceRule.resolve("FREQ=DAILY;UNTIL=99991231", true, allDayStart, allDayStart.plusSeconds(86400), null, skipUntilBounds = true)
        val timed = RecurrenceRule.resolve(
            "FREQ=WEEKLY;BYDAY=MO;UNTIL=99991231T235959Z", false, timedStart, timedStart.plusSeconds(3600), "Asia/Seoul", skipUntilBounds = true,
        )

        // then: 거꾸로 찾으면 10000년이 되어 저장할 수 없다
        assertEquals(null, allDay.recurUntil)
        assertEquals(null, timed.recurUntil)
    }

    @Test
    fun `먼 UNTIL도 마지막 회차를 빠르게 계산한다`() {
        // given: 124년 매주 3번, 160년 매월 마지막 평일 (옛 계산은 각각 100ms 넘게 걸렸다)
        val rules = listOf(
            "FREQ=WEEKLY;BYDAY=MO,WE,FR;UNTIL=21501231T000000Z" to OffsetDateTime.parse("2026-11-16T08:00:00+09:00").toInstant(),
            "FREQ=MONTHLY;BYDAY=MO,TU,WE,TH,FR;BYSETPOS=-1;UNTIL=21861231T145959Z" to OffsetDateTime.parse("2026-11-30T08:00:00+09:00").toInstant(),
        )
        // JIT 예열
        repeat(3) { rules.forEach { (rule, start) -> RecurrenceRule.resolve(rule, false, start, start.plusSeconds(3600), "Asia/Seoul") } }

        // when
        val millis = rules.map { (rule, start) ->
            val began = System.nanoTime()
            RecurrenceRule.resolve(rule, false, start, start.plusSeconds(3600), "Asia/Seoul")
            rule to (System.nanoTime() - began) / 1_000_000
        }

        // then
        println("lastStart timing $millis")
        assertTrue(millis.all { it.second <= 50 }, "$millis")
    }
}

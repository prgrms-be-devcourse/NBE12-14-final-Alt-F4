package com.team4.live_calendar.domain.event.service

import com.team4.live_calendar.domain.calendar.entity.Calendar
import com.team4.live_calendar.domain.calendar.entity.CalendarGroup
import com.team4.live_calendar.domain.calendar.entity.CalendarRole
import com.team4.live_calendar.domain.calendar.entity.Subscribe
import com.team4.live_calendar.domain.category.entity.EventCategory
import com.team4.live_calendar.domain.event.dto.EventCreateRequest
import com.team4.live_calendar.domain.event.dto.EventResponse
import com.team4.live_calendar.domain.event.dto.EventUpdateRequest
import com.team4.live_calendar.domain.event.dto.RecurrenceScope
import com.team4.live_calendar.domain.event.entity.Event
import com.team4.live_calendar.domain.event.entity.EventExceptionType
import com.team4.live_calendar.domain.event.entity.EventOption
import com.team4.live_calendar.domain.event.repository.EventExceptionRepository
import com.team4.live_calendar.domain.event.repository.EventRepository
import com.team4.live_calendar.domain.notification.repository.EventHistoryRepository
import com.team4.live_calendar.domain.user.entity.User
import com.team4.live_calendar.global.exception.BusinessException
import com.team4.live_calendar.global.exception.ErrorCode
import jakarta.persistence.EntityManager
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@SpringBootTest
@Transactional
class EventRecurrenceScopeServiceTest(
    @Autowired private val eventService: EventService,
    @Autowired private val eventRepository: EventRepository,
    @Autowired private val eventExceptionRepository: EventExceptionRepository,
    @Autowired private val eventHistoryRepository: EventHistoryRepository,
    @Autowired private val em: EntityManager,
) {

    // 지금 저장된 일정의 version (삭제는 상세 창을 열 때 받은 version을 보낸다)
    private fun versionOf(eventId: Long): Long = eventRepository.findById(eventId).get().version

    private lateinit var owner: User
    private lateinit var viewer: User
    private lateinit var calendar: Calendar
    private lateinit var otherCalendar: Calendar
    private lateinit var category: EventCategory
    private lateinit var ownerSubscribe: Subscribe

    @BeforeEach
    fun setUp() {
        owner = persist(User.signUp("owner@mail.com", "{bcrypt}hash", "소유자"))
        viewer = persist(User.signUp("viewer@mail.com", "{bcrypt}hash", "조회자"))
        calendar = persist(Calendar.create("팀 캘린더", null, null))
        otherCalendar = persist(Calendar.create("다른 캘린더", null, null))
        category = persist(EventCategory.create(calendar, "회의", null))
        val ownerGroup = persist(CalendarGroup.create(owner, "내 캘린더", null))
        ownerSubscribe = persist(Subscribe.create(owner, ownerGroup, calendar, CalendarRole.OWNER, null))
        persist(Subscribe.create(owner, ownerGroup, otherCalendar, CalendarRole.OWNER, null))
        val viewerGroup = persist(CalendarGroup.create(viewer, "내 캘린더", null))
        persist(Subscribe.create(viewer, viewerGroup, calendar, CalendarRole.VIEWER, null))
    }

    private fun <T : Any> persist(entity: T): T = entity.also { em.persist(it) }

    // 한국 시각 (2026-11-16은 월요일, 한국 오전 8시 = UTC 일요일 23시)
    private fun kst(dateTime: String) = OffsetDateTime.parse("${dateTime}:00+09:00")

    // 매주 월요일 한국 08:00~09:00 반복
    private fun createWeekly(rrule: String = "FREQ=WEEKLY;BYDAY=MO", start: String = "2026-11-16T08:00", end: String = "2026-11-16T09:00") =
        eventService.create(
            owner.id!!,
            EventCreateRequest(
                calendarId = calendar.id!!,
                categoryId = null,
                title = "주간 회의",
                description = null,
                location = null,
                startAt = kst(start),
                endAt = kst(end),
                timezone = "Asia/Seoul",
                rrule = rrule,
            ),
        )

    private fun createAllDayDaily(timezone: String? = null) =
        eventService.create(
            owner.id!!,
            EventCreateRequest(
                calendarId = calendar.id!!,
                categoryId = null,
                title = "종일",
                description = null,
                location = null,
                isAllDay = true,
                startDate = LocalDate.parse("2026-11-16"),
                endDate = LocalDate.parse("2026-11-16"),
                timezone = timezone,
                rrule = "FREQ=DAILY;COUNT=5",
            ),
        )

    private fun timedUpdate(
        start: String,
        end: String,
        title: String = "주간 회의",
        rrule: String? = "FREQ=WEEKLY;BYDAY=MO",
        isAllDay: Boolean = false,
        categoryId: Long? = null,
        timezone: String? = null,
        version: Long = 0,
    ) = EventUpdateRequest(
        categoryId = categoryId,
        title = title,
        description = "설명",
        location = "회의실",
        isAllDay = isAllDay,
        startAt = kst(start),
        endAt = kst(end),
        startDate = if (isAllDay) LocalDate.parse(start.take(10)) else null,
        endDate = if (isAllDay) LocalDate.parse(end.take(10)) else null,
        timezone = timezone,
        rrule = rrule,
        version = version,
    )

    private fun allDayUpdate(date: String, title: String, timezone: String? = null, version: Long = 0) = EventUpdateRequest(
        categoryId = null,
        title = title,
        description = null,
        location = null,
        isAllDay = true,
        startDate = LocalDate.parse(date),
        endDate = LocalDate.parse(date),
        timezone = timezone,
        rrule = "FREQ=DAILY;COUNT=5",
        version = version,
    )

    private fun updateThis(event: EventResponse, occurrence: OffsetDateTime, request: EventUpdateRequest) =
        eventService.update(owner.id!!, event.id, request, RecurrenceScope.THIS, occurrence)

    private fun deleteThis(event: EventResponse, occurrence: OffsetDateTime) =
        eventService.delete(owner.id!!, event.id, versionOf(event.id), RecurrenceScope.THIS, occurrence)

    // 한국 날짜 [from, to) 조회
    private fun findKst(fromDate: String, toDate: String, calendarIds: Collection<Long>? = null) =
        eventService.findInRange(
            owner.id!!,
            OffsetDateTime.parse("${fromDate}T00:00:00+09:00"),
            OffsetDateTime.parse("${toDate}T00:00:00+09:00"),
            calendarIds,
            "Asia/Seoul",
        )

    private fun exceptionsOf(event: EventResponse) = eventExceptionRepository.findAll().filter { it.event.id == event.id }

    private fun assertErrorCode(expected: ErrorCode, block: () -> Unit) {
        val e = assertThrows<BusinessException> { block() }
        assertEquals(expected, e.errorCode)
    }

    // ===== 이 일정만 수정 =====

    @Test
    fun `이 일정만 수정하면 그 회차만 바뀌고 반복 일정은 그대로다`() {
        // given: 11/16, 11/23, 11/30
        val event = createWeekly()

        // when: 11/23 회차만 10시로 옮기고 제목을 바꾼다
        val response = updateThis(event, kst("2026-11-23T08:00"), timedUpdate("2026-11-23T10:00", "2026-11-23T11:00", title = "변경된 회의"))

        // then: 응답은 바뀐 회차, occurrenceStart는 원래 회차 (한국 월요일 8시 = UTC 일요일 23시)
        assertEquals("변경된 회의", response.title)
        assertEquals(Instant.parse("2026-11-23T01:00:00Z"), response.startAt)
        assertEquals(Instant.parse("2026-11-22T23:00:00Z"), response.occurrenceStart)

        val result = findKst("2026-11-16", "2026-12-01")
        assertEquals(listOf("주간 회의", "변경된 회의", "주간 회의"), result.map { it.title })
        assertEquals(listOf("2026-11-15T23:00:00Z", "2026-11-23T01:00:00Z", "2026-11-29T23:00:00Z"), result.map { it.startAt.toString() })
        assertEquals("주간 회의", eventService.get(owner.id!!, event.id).title)
    }

    @Test
    fun `같은 회차를 두 번 수정하면 예외는 한 줄이고 마지막 값이 남는다`() {
        // given
        val event = createWeekly()
        val first = updateThis(event, kst("2026-11-23T08:00"), timedUpdate("2026-11-23T10:00", "2026-11-23T11:00", title = "첫 수정"))

        // when
        updateThis(event, kst("2026-11-23T08:00"), timedUpdate("2026-11-23T12:00", "2026-11-23T13:00", title = "두 번째 수정", version = first.version))

        // then
        val exceptions = exceptionsOf(event)
        assertEquals(1, exceptions.size)
        assertEquals("두 번째 수정", exceptions.single().title)
        assertEquals(Instant.parse("2026-11-23T03:00:00Z"), exceptions.single().startAt)
    }

    @Test
    fun `이 일정만 수정한 응답의 updatedAt은 이번 수정 시각이다`() {
        // given
        val event = createWeekly()
        val first = updateThis(event, kst("2026-11-23T08:00"), timedUpdate("2026-11-23T10:00", "2026-11-23T11:00", title = "첫 수정"))

        // when: 같은 회차를 다시 고친다 (기존 예외를 고치는 경우)
        val response = updateThis(event, kst("2026-11-23T08:00"), timedUpdate("2026-11-23T12:00", "2026-11-23T13:00", version = first.version))

        // then
        assertEquals(exceptionsOf(event).single().updatedAt, response.updatedAt)
    }

    @Test
    fun `회차를 다른 날로 옮기면 원래 날짜에서 빠지고 옮긴 날짜에 나온다`() {
        // given
        val event = createWeekly()

        // when: 11/23(월) 회차를 11/25(수)로 옮긴다
        updateThis(event, kst("2026-11-23T08:00"), timedUpdate("2026-11-25T08:00", "2026-11-25T09:00"))

        // then
        assertTrue(findKst("2026-11-23", "2026-11-24").isEmpty())
        val moved = findKst("2026-11-25", "2026-11-26").single()
        assertEquals(Instant.parse("2026-11-24T23:00:00Z"), moved.startAt)
        assertEquals(Instant.parse("2026-11-22T23:00:00Z"), moved.occurrenceStart)
    }

    @Test
    fun `반복이 끝난 뒤 날짜로 옮긴 회차도 그 날짜 조회에 나온다`() {
        // given: 11/16, 11/23 두 번만
        val event = createWeekly(rrule = "FREQ=WEEKLY;BYDAY=MO;COUNT=2")

        // when: 마지막 회차를 12/10으로 옮긴다
        updateThis(event, kst("2026-11-23T08:00"), timedUpdate("2026-12-10T08:00", "2026-12-10T09:00"))

        // then
        assertEquals(Instant.parse("2026-12-09T23:00:00Z"), findKst("2026-12-10", "2026-12-11").single().startAt)
    }

    @Test
    fun `숨긴 반복 일정은 옮긴 회차도 나오지 않는다`() {
        // given
        val event = createWeekly()
        updateThis(event, kst("2026-11-23T08:00"), timedUpdate("2026-11-25T08:00", "2026-11-25T09:00"))

        // when
        persist(EventOption.create(ownerSubscribe, eventRepository.getReferenceById(event.id), calendar, isVisible = false))

        // then
        assertTrue(findKst("2026-11-25", "2026-11-26").isEmpty())
    }

    @Test
    fun `calendarIds로 다른 캘린더만 조회하면 옮긴 회차는 나오지 않는다`() {
        // given
        val event = createWeekly()
        updateThis(event, kst("2026-11-23T08:00"), timedUpdate("2026-11-25T08:00", "2026-11-25T09:00"))

        // then
        assertTrue(findKst("2026-11-25", "2026-11-26", calendarIds = listOf(otherCalendar.id!!)).isEmpty())
    }

    // ===== 이 일정만 삭제 =====

    @Test
    fun `이 일정만 삭제하면 그 회차만 조회에서 빠진다`() {
        // given
        val event = createWeekly()

        // when
        deleteThis(event, kst("2026-11-23T08:00"))

        // then
        assertEquals(listOf("2026-11-15T23:00:00Z", "2026-11-29T23:00:00Z"), findKst("2026-11-16", "2026-12-01").map { it.startAt.toString() })
    }

    @Test
    fun `조회 범위의 첫 회차와 마지막 회차를 지워도 조회에서 빠진다`() {
        // given
        val event = createWeekly()

        // when: 11/16, 11/30 회차를 지운다 (예외 조회 범위의 양 끝)
        deleteThis(event, kst("2026-11-16T08:00"))
        deleteThis(event, kst("2026-11-30T08:00"))

        // then
        assertEquals(listOf("2026-11-22T23:00:00Z"), findKst("2026-11-16", "2026-12-01").map { it.startAt.toString() })
    }

    @Test
    fun `수정한 회차를 삭제하면 DELETED로 바뀌고 조회에서 빠진다`() {
        // given
        val event = createWeekly()
        updateThis(event, kst("2026-11-23T08:00"), timedUpdate("2026-11-25T08:00", "2026-11-25T09:00"))

        // when
        deleteThis(event, kst("2026-11-23T08:00"))

        // then
        val exception = exceptionsOf(event).single()
        assertEquals(EventExceptionType.DELETED, exception.type)
        assertEquals("주간 회의", exception.title) // 휴지통 복원용으로 바꾼 내용이 남는다
        assertEquals(kst("2026-11-25T08:00").toInstant(), exception.startAt)
        assertTrue(findKst("2026-11-23", "2026-11-26").isEmpty())
    }

    // ===== 종일, 시간대, 서머타임, 길이 0 =====

    @Test
    fun `종일 반복 일정도 이 일정만 수정하고 삭제할 수 있다`() {
        // given: 11/16 ~ 11/20 매일
        val event = createAllDayDaily()

        // when
        updateThis(event, OffsetDateTime.parse("2026-11-17T00:00:00Z"), allDayUpdate("2026-11-17", "바뀐 종일"))
        deleteThis(event, OffsetDateTime.parse("2026-11-18T00:00:00Z"))

        // then
        val result = findKst("2026-11-16", "2026-11-21")
        assertEquals(listOf("2026-11-16", "2026-11-17", "2026-11-19", "2026-11-20"), result.map { it.startAt.toString().take(10) })
        assertEquals("바뀐 종일", result[1].title)
        assertEquals(Instant.parse("2026-11-17T00:00:00Z"), result[1].occurrenceStart)
    }

    @Test
    fun `뉴욕 시간대로 만든 종일 반복 일정도 이 일정만 삭제할 수 있다`() {
        // given: 회차 확인이 일정 시간대가 아니라 UTC 기준인지
        val event = createAllDayDaily(timezone = "America/New_York")

        // when
        deleteThis(event, OffsetDateTime.parse("2026-11-18T00:00:00Z"))

        // then
        assertEquals(EventExceptionType.DELETED, exceptionsOf(event).single().type)
    }

    @Test
    fun `서머타임 때문에 밀린 회차도 이 일정만 삭제할 수 있다`() {
        // given: 뉴욕 매일 02:30, 2026-03-08 02:30은 없는 시각이라 03:30으로 밀린다
        val event = eventService.create(
            owner.id!!,
            EventCreateRequest(
                calendarId = calendar.id!!,
                categoryId = null,
                title = "새벽 일정",
                description = null,
                location = null,
                startAt = OffsetDateTime.parse("2026-03-07T02:30:00-05:00"),
                endAt = OffsetDateTime.parse("2026-03-07T03:00:00-05:00"),
                timezone = "America/New_York",
                rrule = "FREQ=DAILY;COUNT=3",
            ),
        )

        // when: 펼치기에 나온 03:30(EDT) 회차를 지운다
        deleteThis(event, OffsetDateTime.parse("2026-03-08T03:30:00-04:00"))

        // then
        assertEquals(Instant.parse("2026-03-08T07:30:00Z"), exceptionsOf(event).single().recurrenceId)
    }

    @Test
    fun `시작과 끝이 같은 반복 일정의 회차도 이 일정만 삭제할 수 있다`() {
        // given: 끝 == 시작은 이제 서비스로 만들 수 없어, 예전에 저장된 일정처럼 엔티티를 직접 저장한다
        val saved = persist(
            Event.create(
                calendar = calendar,
                category = null,
                user = owner,
                title = "주간 회의",
                description = null,
                location = null,
                startAt = kst("2026-11-16T09:00").toInstant(),
                endAt = kst("2026-11-16T09:00").toInstant(),
                timezone = "Asia/Seoul",
                rrule = "FREQ=WEEKLY;BYDAY=MO",
            ),
        )
        val event = EventResponse.from(saved)

        // when
        deleteThis(event, kst("2026-11-23T09:00"))

        // then
        assertEquals(EventExceptionType.DELETED, exceptionsOf(event).single().type)
    }

    @Test
    fun `끝이 시작과 같으면 모든 일정·이 일정만·이후 수정 모두 400 INVALID_EVENT_TIME`() {
        // given: 11/16, 11/23, 11/30 ...
        val event = createWeekly()
        val zeroLength = timedUpdate("2026-11-23T10:00", "2026-11-23T10:00")

        // when & then
        assertErrorCode(ErrorCode.INVALID_EVENT_TIME) {
            eventService.update(owner.id!!, event.id, timedUpdate("2026-11-16T08:00", "2026-11-16T08:00"), RecurrenceScope.ALL)
        }
        assertErrorCode(ErrorCode.INVALID_EVENT_TIME) { updateThis(event, kst("2026-11-23T08:00"), zeroLength) }
        assertErrorCode(ErrorCode.INVALID_EVENT_TIME) {
            eventService.update(owner.id!!, event.id, zeroLength, RecurrenceScope.THIS_AND_FOLLOWING, kst("2026-11-23T08:00"))
        }
        // 아무것도 바뀌지 않았다
        assertTrue(exceptionsOf(event).isEmpty())
        assertEquals("FREQ=WEEKLY;BYDAY=MO", eventRepository.findById(event.id).get().rrule)
    }

    // ===== scope 규칙 =====

    @Test
    fun `일반 일정을 반복으로 바꿀 때는 scope 없이 수정된다`() {
        // given
        val event = createWeekly(rrule = "")

        // when: 일반 일정을 처음 시간 반복으로 바꿀 때는 timezone이 필요하다
        val response = eventService.update(
            owner.id!!, event.id,
            timedUpdate("2026-11-16T08:00", "2026-11-16T09:00", timezone = "Asia/Seoul"),
        )

        // then
        assertEquals("FREQ=WEEKLY;BYDAY=MO", response.rrule)
    }

    @Test
    fun `반복 일정의 반복을 해제할 때도 scope가 필요하다`() {
        // given
        val event = createWeekly()

        // then
        assertErrorCode(ErrorCode.RECURRENCE_SCOPE_REQUIRED) {
            eventService.update(owner.id!!, event.id, timedUpdate("2026-11-16T08:00", "2026-11-16T09:00", rrule = null))
        }
    }

    @Test
    fun `반복 일정을 scope 없이 수정하거나 삭제하면 400 RECURRENCE_SCOPE_REQUIRED`() {
        // given
        val event = createWeekly()

        // then
        assertErrorCode(ErrorCode.RECURRENCE_SCOPE_REQUIRED) {
            eventService.update(owner.id!!, event.id, timedUpdate("2026-11-16T08:00", "2026-11-16T09:00"))
        }
        assertErrorCode(ErrorCode.RECURRENCE_SCOPE_REQUIRED) { eventService.delete(owner.id!!, event.id, versionOf(event.id)) }
    }

    // ===== 오류 =====

    @Test
    fun `이 일정만인데 occurrenceStart가 없으면 400 INVALID_INPUT`() {
        // given
        val event = createWeekly()

        // then
        assertErrorCode(ErrorCode.INVALID_INPUT) {
            eventService.delete(owner.id!!, event.id, versionOf(event.id), RecurrenceScope.THIS, null)
        }
    }

    @Test
    fun `실제 회차가 아닌 시각이면 404 OCCURRENCE_NOT_FOUND`() {
        // given
        val event = createWeekly()

        // then: 화요일, 같은 월요일의 다른 시각
        assertErrorCode(ErrorCode.OCCURRENCE_NOT_FOUND) { deleteThis(event, kst("2026-11-24T08:00")) }
        assertErrorCode(ErrorCode.OCCURRENCE_NOT_FOUND) {
            updateThis(event, kst("2026-11-23T08:01"), timedUpdate("2026-11-23T10:00", "2026-11-23T11:00"))
        }
    }

    @Test
    fun `지운 회차를 다시 수정하거나 삭제하면 404 OCCURRENCE_NOT_FOUND`() {
        // given
        val event = createWeekly()
        deleteThis(event, kst("2026-11-23T08:00"))

        // then: 종일 여부를 바꾼 요청이어도 지운 회차 검사가 먼저다
        assertErrorCode(ErrorCode.OCCURRENCE_NOT_FOUND) {
            updateThis(event, kst("2026-11-23T08:00"), timedUpdate("2026-11-23T00:00", "2026-11-23T00:00", isAllDay = true, version = 1))
        }
        assertErrorCode(ErrorCode.OCCURRENCE_NOT_FOUND) { deleteThis(event, kst("2026-11-23T08:00")) }
    }

    @Test
    fun `이 일정만 수정에서 종일 여부나 카테고리를 바꾸면 400 INVALID_INPUT`() {
        // given
        val event = createWeekly()

        // then
        assertErrorCode(ErrorCode.INVALID_INPUT) {
            updateThis(event, kst("2026-11-23T08:00"), timedUpdate("2026-11-23T00:00", "2026-11-23T00:00", isAllDay = true))
        }
        assertErrorCode(ErrorCode.INVALID_INPUT) {
            updateThis(event, kst("2026-11-23T08:00"), timedUpdate("2026-11-23T10:00", "2026-11-23T11:00", categoryId = category.id))
        }
    }

    @Test
    fun `편집 권한이 없으면 없는 회차여도 403 FORBIDDEN`() {
        // given
        val event = createWeekly()

        // then: 회차가 있는지 알 수 없도록 회차 확인보다 권한 검사가 먼저다
        assertErrorCode(ErrorCode.FORBIDDEN) {
            eventService.delete(viewer.id!!, event.id, versionOf(event.id), RecurrenceScope.THIS, kst("2026-11-23T08:00"))
        }
        assertErrorCode(ErrorCode.FORBIDDEN) {
            eventService.delete(viewer.id!!, event.id, versionOf(event.id), RecurrenceScope.THIS, kst("2026-11-24T08:00"))
        }
        assertErrorCode(ErrorCode.FORBIDDEN) {
            eventService.update(
                viewer.id!!, event.id,
                timedUpdate("2026-11-23T10:00", "2026-11-23T11:00"),
                RecurrenceScope.THIS, kst("2026-11-23T08:00"),
            )
        }
    }

    // ===== 전체 수정과 예외 =====

    @Test
    fun `전체 수정으로 시간을 바꾸면 예외가 지워지고 지운 회차도 다시 나타난다`() {
        // given
        val event = createWeekly()
        deleteThis(event, kst("2026-11-23T08:00"))

        // when: 반복 전체를 한 시간 늦춘다
        eventService.update(owner.id!!, event.id, timedUpdate("2026-11-16T09:00", "2026-11-16T10:00", version = 1), RecurrenceScope.ALL)

        // then
        assertTrue(exceptionsOf(event).isEmpty())
        assertEquals(3, findKst("2026-11-16", "2026-12-01").size)
    }

    @Test
    fun `전체 수정으로 제목만 바꾸면 예외가 남는다`() {
        // given
        val event = createWeekly()
        val moved = updateThis(event, kst("2026-11-23T08:00"), timedUpdate("2026-11-25T08:00", "2026-11-25T09:00", title = "옮긴 회의"))

        // when
        eventService.update(
            owner.id!!, event.id,
            timedUpdate("2026-11-16T08:00", "2026-11-16T09:00", title = "새 이름", version = moved.version),
            RecurrenceScope.ALL,
        )

        // then
        assertEquals(1, exceptionsOf(event).size)
        assertEquals(listOf("새 이름", "옮긴 회의", "새 이름"), findKst("2026-11-16", "2026-12-01").map { it.title })
    }

    @Test
    fun `전체 수정에서 같은 규칙을 다른 모양으로 보내면 예외가 남는다`() {
        // given
        val event = createWeekly()
        deleteThis(event, kst("2026-11-23T08:00"))

        // when: 소문자, 순서가 다른 같은 규칙
        eventService.update(
            owner.id!!, event.id,
            timedUpdate("2026-11-16T08:00", "2026-11-16T09:00", rrule = "byday=MO;freq=weekly", version = 1),
            RecurrenceScope.ALL,
        )

        // then
        assertEquals(1, exceptionsOf(event).size)
        assertEquals(2, findKst("2026-11-16", "2026-12-01").size)
    }

    @Test
    fun `종일 반복 일정을 전체 수정으로 시간대만 바꾸면 예외가 남는다`() {
        // given: 11/16 ~ 11/20 매일, 11/17 회차만 이름을 바꿈
        val event = createAllDayDaily(timezone = "Asia/Seoul")
        val modified = updateThis(event, OffsetDateTime.parse("2026-11-17T00:00:00Z"), allDayUpdate("2026-11-17", "바뀐 종일"))

        // when: 종일 회차는 UTC 날짜로 펼치므로 시간대만 바꿔도 회차는 그대로다
        eventService.update(
            owner.id!!, event.id,
            allDayUpdate("2026-11-16", "종일", timezone = "America/New_York", version = modified.version),
            RecurrenceScope.ALL,
        )

        // then
        assertEquals(1, exceptionsOf(event).size)
        assertEquals("바뀐 종일", findKst("2026-11-16", "2026-11-21")[1].title)
    }

    @Test
    fun `시간 반복 일정을 전체 수정으로 시간대만 바꾸면 예외가 지워진다`() {
        // given: 11/23 회차만 이름을 바꿈
        val event = createWeekly()
        val modified = updateThis(event, kst("2026-11-23T08:00"), timedUpdate("2026-11-23T08:00", "2026-11-23T09:00", title = "바뀐 회의"))

        // when: 시각은 그대로 두고 시간대만 바꾼다 (도쿄는 한국과 같은 시각이라 월요일 그대로). 시간 일정은 시간대가 회차 계산 기준이라 예외를 지운다
        eventService.update(
            owner.id!!, event.id,
            timedUpdate("2026-11-16T08:00", "2026-11-16T09:00", timezone = "Asia/Tokyo", version = modified.version),
            RecurrenceScope.ALL,
        )

        // then
        assertTrue(exceptionsOf(event).isEmpty())
    }

    // ===== 전체 수정의 글자 변경과 예외 (바뀐 칸이 시리즈의 옛 값과 같은 예외만 따라간다) =====

    // 글자 칸을 직접 정하는 요청 (timedUpdate는 설명·장소가 고정이라 따로 둔다)
    private fun textUpdate(
        start: String,
        end: String,
        title: String = "주간 회의",
        description: String? = null,
        location: String? = null,
        version: Long = 0,
    ) = EventUpdateRequest(
        categoryId = null,
        title = title,
        description = description,
        location = location,
        isAllDay = false,
        startAt = kst(start),
        endAt = kst(end),
        timezone = null,
        rrule = "FREQ=WEEKLY;BYDAY=MO",
        version = version,
    )

    private fun updateAll(event: EventResponse, request: EventUpdateRequest) =
        eventService.update(owner.id!!, event.id, request, RecurrenceScope.ALL)

    // 일괄 UPDATE는 영속성 컨텍스트를 거치지 않는다. 테스트 트랜잭션에 남은 예외 객체 대신 DB 값을 다시 읽는다
    private fun reloadExceptions(event: EventResponse) = em.run {
        flush()
        clear()
        exceptionsOf(event).sortedBy { it.recurrenceId }
    }

    @Test
    fun `시간만 옮긴 회차는 모든 일정의 제목 변경을 따라가고 시간은 그대로다`() {
        // given: 11/23 회차를 11/25로 옮기기만 한다 (프론트는 바꾸지 않은 제목도 보낸다)
        val event = createWeekly()
        val moved = updateThis(event, kst("2026-11-23T08:00"), textUpdate("2026-11-25T08:00", "2026-11-25T09:00"))

        // when
        updateAll(event, textUpdate("2026-11-16T08:00", "2026-11-16T09:00", title = "새 이름", version = moved.version))

        // then
        val exception = reloadExceptions(event).single()
        assertEquals("새 이름", exception.title)
        assertEquals(kst("2026-11-25T08:00").toInstant(), exception.startAt)
        assertEquals(listOf("새 이름", "새 이름", "새 이름"), findKst("2026-11-16", "2026-12-01").map { it.title })
    }

    @Test
    fun `글자를 따라 바뀐 회차는 updated_at도 바뀐다`() {
        // given
        val event = createWeekly()
        val moved = updateThis(event, kst("2026-11-23T08:00"), textUpdate("2026-11-25T08:00", "2026-11-25T09:00"))
        val before = reloadExceptions(event).single().updatedAt

        // when
        updateAll(event, textUpdate("2026-11-16T08:00", "2026-11-16T09:00", title = "새 이름", version = moved.version))

        // then: 일괄 UPDATE는 Auditing을 거치지 않아 직접 넣는다
        assertTrue(reloadExceptions(event).single().updatedAt.isAfter(before))
    }

    @Test
    fun `첫 회차에서 고른 이 일정과 이후로 제목만 바꿔도 시간만 옮긴 회차가 따라간다`() {
        // given: 첫 회차의 "이후"는 서버가 모든 일정과 같게 처리한다
        val event = createWeekly()
        val moved = updateThis(event, kst("2026-11-23T08:00"), textUpdate("2026-11-25T08:00", "2026-11-25T09:00"))

        // when
        eventService.update(
            owner.id!!, event.id,
            textUpdate("2026-11-16T08:00", "2026-11-16T09:00", title = "새 이름", version = moved.version),
            RecurrenceScope.THIS_AND_FOLLOWING, kst("2026-11-16T08:00"),
        )

        // then
        val exception = reloadExceptions(event).single()
        assertEquals("새 이름", exception.title)
        assertEquals(kst("2026-11-25T08:00").toInstant(), exception.startAt)
    }

    @Test
    fun `첫 회차를 옮겨 둔 뒤 첫 회차에서 고른 이 일정과 이후로 제목을 바꾸면 그 회차도 따라간다`() {
        // given: 첫 회차(11/16)를 11/17로 옮겼다. 첫 회차 "이후"는 그 회차 예외 줄을 불러온 뒤 모든 일정과 같게 처리한다
        val event = createWeekly()
        val moved = updateThis(event, kst("2026-11-16T08:00"), textUpdate("2026-11-17T08:00", "2026-11-17T09:00"))

        // when
        eventService.update(
            owner.id!!, event.id,
            textUpdate("2026-11-16T08:00", "2026-11-16T09:00", title = "새 이름", version = moved.version),
            RecurrenceScope.THIS_AND_FOLLOWING, kst("2026-11-16T08:00"),
        )

        // then: 불러온 줄도 일괄 UPDATE로 바뀌고, 나중에 옛 값으로 덮어써지지 않는다
        val exception = reloadExceptions(event).single()
        assertEquals("새 이름", exception.title)
        assertEquals(kst("2026-11-17T08:00").toInstant(), exception.startAt)
    }

    @Test
    fun `제목 앞뒤 공백은 저장된 값끼리 비교해 따라간 회차에도 다듬은 제목이 들어간다`() {
        // given
        val event = createWeekly()
        val moved = updateThis(event, kst("2026-11-23T08:00"), textUpdate("2026-11-25T08:00", "2026-11-25T09:00"))

        // when: 요청 제목에 앞뒤 공백 (서버는 제목을 다듬어 저장한다)
        updateAll(event, textUpdate("2026-11-16T08:00", "2026-11-16T09:00", title = "  새 이름  ", version = moved.version))

        // then
        assertEquals("새 이름", reloadExceptions(event).single().title)
    }

    @Test
    fun `장소를 다른 값으로 바꾸면 같던 회차만 따라가고 따로 바꾼 장소는 그대로다`() {
        // given: 장소가 "회의실 A"인 시리즈. 11/23은 시간만 옮겼고, 11/30은 장소를 "회의실 B"로 따로 바꿨다
        val event = createWeekly()
        val located = updateAll(event, textUpdate("2026-11-16T08:00", "2026-11-16T09:00", location = "회의실 A"))
        val first = updateThis(
            event, kst("2026-11-23T08:00"),
            textUpdate("2026-11-23T10:00", "2026-11-23T11:00", location = "회의실 A", version = located.version),
        )
        val second = updateThis(
            event, kst("2026-11-30T08:00"),
            textUpdate("2026-11-30T08:00", "2026-11-30T09:00", location = "회의실 B", version = first.version),
        )

        // when
        updateAll(event, textUpdate("2026-11-16T08:00", "2026-11-16T09:00", location = "회의실 C", version = second.version))

        // then
        val (moved, relocated) = reloadExceptions(event)
        assertEquals("회의실 C", moved.location)
        assertEquals("회의실 B", relocated.location)
    }

    @Test
    fun `제목을 따로 바꾼 회차는 모든 일정의 제목 변경 뒤에도 그대로다`() {
        // given
        val event = createWeekly()
        val renamed = updateThis(event, kst("2026-11-23T08:00"), textUpdate("2026-11-23T08:00", "2026-11-23T09:00", title = "특별 회의"))

        // when
        updateAll(event, textUpdate("2026-11-16T08:00", "2026-11-16T09:00", title = "새 이름", version = renamed.version))

        // then
        assertEquals("특별 회의", reloadExceptions(event).single().title)
        assertEquals(listOf("새 이름", "특별 회의", "새 이름"), findKst("2026-11-16", "2026-12-01").map { it.title })
    }

    @Test
    fun `설명이 없던 시리즈에 설명을 넣으면 설명을 안 바꾼 회차에도 들어간다`() {
        // given: 11/23은 시간만, 11/30은 설명을 따로 넣었다
        val event = createWeekly()
        val first = updateThis(event, kst("2026-11-23T08:00"), textUpdate("2026-11-23T10:00", "2026-11-23T11:00"))
        val second = updateThis(
            event, kst("2026-11-30T08:00"),
            textUpdate("2026-11-30T08:00", "2026-11-30T09:00", description = "따로 쓴 설명", version = first.version),
        )

        // when: 설명·장소를 처음 넣는다
        updateAll(
            event,
            textUpdate("2026-11-16T08:00", "2026-11-16T09:00", description = "새 설명", location = "회의실", version = second.version),
        )

        // then
        val (moved, described) = reloadExceptions(event)
        assertEquals("새 설명", moved.description)
        assertEquals("회의실", moved.location)
        assertEquals("따로 쓴 설명", described.description)
        assertEquals("회의실", described.location)
    }

    @Test
    fun `설명을 지우면 시리즈 설명과 같던 회차의 설명도 지워진다`() {
        // given: 설명이 있는 시리즈, 11/23은 시간만 옮김
        val event = createWeekly()
        val described = updateAll(event, textUpdate("2026-11-16T08:00", "2026-11-16T09:00", description = "원래 설명"))
        val moved = updateThis(
            event, kst("2026-11-23T08:00"),
            textUpdate("2026-11-23T10:00", "2026-11-23T11:00", description = "원래 설명", version = described.version),
        )

        // when
        updateAll(event, textUpdate("2026-11-16T08:00", "2026-11-16T09:00", description = null, version = moved.version))

        // then
        assertNull(reloadExceptions(event).single().description)
    }

    @Test
    fun `내용 없이 지운 회차는 모든 일정의 제목 변경 뒤에도 비어 있고 복원하면 원래 회차로 돌아간다`() {
        // given: 바꾸지 않은 회차를 지운다 (내용 없는 DELETED)
        val event = createWeekly()
        deleteThis(event, kst("2026-11-23T08:00"))

        // when: 제목과 함께 null이던 설명·장소도 넣는다 (null 비교가 내용 없는 줄까지 잡지 않는지)
        updateAll(
            event,
            textUpdate("2026-11-16T08:00", "2026-11-16T09:00", title = "새 이름", description = "새 설명", location = "회의실", version = 1),
        )

        // then: 내용은 비어 있다
        val exception = reloadExceptions(event).single()
        assertEquals(EventExceptionType.DELETED, exception.type)
        assertNull(exception.startAt)
        assertNull(exception.title)
        assertNull(exception.description)
        assertNull(exception.location)

        // 복원하면 예외 줄이 지워지고 새 제목의 원래 회차로 돌아온다
        val restored = eventService.restore(owner.id!!, event.id, kst("2026-11-23T08:00"))
        assertEquals("새 이름", restored.title)
        assertTrue(reloadExceptions(event).isEmpty())
    }

    @Test
    fun `내용을 남긴 채 휴지통에 간 회차는 새 제목을 따라가고 복원하면 새 제목의 바뀐 회차다`() {
        // given: 11/23을 11/25로 옮긴 뒤 휴지통으로
        val event = createWeekly()
        val moved = updateThis(event, kst("2026-11-23T08:00"), textUpdate("2026-11-25T08:00", "2026-11-25T09:00"))
        deleteThis(event, kst("2026-11-23T08:00"))

        // when
        updateAll(event, textUpdate("2026-11-16T08:00", "2026-11-16T09:00", title = "새 이름", version = moved.version + 1))

        // then
        assertEquals("새 이름", reloadExceptions(event).single().title)
        val restored = eventService.restore(owner.id!!, event.id, kst("2026-11-23T08:00"))
        assertEquals("새 이름", restored.title)
        assertEquals(kst("2026-11-25T08:00").toInstant(), restored.startAt)
        assertEquals(EventExceptionType.MODIFIED, reloadExceptions(event).single().type)
    }

    @Test
    fun `모든 일정에서 시간과 제목을 같이 바꾸면 지금처럼 예외가 모두 지워진다`() {
        // given
        val event = createWeekly()
        val moved = updateThis(event, kst("2026-11-23T08:00"), textUpdate("2026-11-25T08:00", "2026-11-25T09:00"))

        // when
        updateAll(event, textUpdate("2026-11-16T09:00", "2026-11-16T10:00", title = "새 이름", version = moved.version))

        // then
        assertTrue(reloadExceptions(event).isEmpty())
        assertEquals(listOf("새 이름", "새 이름", "새 이름"), findKst("2026-11-16", "2026-12-01").map { it.title })
    }

    @Test
    fun `모든 일정 글자 수정은 예외가 바뀌어도 version이 1 오르고 이력은 하나다`() {
        // given
        val event = createWeekly()
        val moved = updateThis(event, kst("2026-11-23T08:00"), textUpdate("2026-11-25T08:00", "2026-11-25T09:00"))
        val historyBefore = eventHistoryRepository.findAllByEventIdOrderByIdAsc(event.id).size

        // when
        val response = updateAll(event, textUpdate("2026-11-16T08:00", "2026-11-16T09:00", title = "새 이름", version = moved.version))

        // then
        assertEquals(moved.version + 1, response.version)
        assertEquals(historyBefore + 1, eventHistoryRepository.findAllByEventIdOrderByIdAsc(event.id).size)
    }

    @Test
    fun `1900~2200년 밖 회차는 이 일정만·이후 수정과 삭제 모두 404 OCCURRENCE_NOT_FOUND`() {
        // given: 끝없는 매주 월요일. 2201-01-05는 규칙상 회차지만 범위 밖이다
        val event = createWeekly()

        listOf(kst("2201-01-05T08:00"), kst("9999-12-06T08:00")).forEach { occurrence ->
            val request = timedUpdate(occurrence.toString().take(16), occurrence.plusHours(1).toString().take(16), title = "바꾼 회의")

            // when & then
            assertErrorCode(ErrorCode.OCCURRENCE_NOT_FOUND) { updateThis(event, occurrence, request) }
            assertErrorCode(ErrorCode.OCCURRENCE_NOT_FOUND) {
                eventService.update(owner.id!!, event.id, request, RecurrenceScope.THIS_AND_FOLLOWING, occurrence)
            }
            assertErrorCode(ErrorCode.OCCURRENCE_NOT_FOUND) { deleteThis(event, occurrence) }
            assertErrorCode(ErrorCode.OCCURRENCE_NOT_FOUND) {
                eventService.delete(owner.id!!, event.id, versionOf(event.id), RecurrenceScope.THIS_AND_FOLLOWING, occurrence)
            }
        }
        // 아무것도 바뀌지 않았다
        assertTrue(exceptionsOf(event).isEmpty())
        assertEquals("FREQ=WEEKLY;BYDAY=MO", eventRepository.findById(event.id).get().rrule)
    }

    @Test
    fun `종일 반복은 날짜로 범위를 봐서 2201년 1월 1일 회차도 404 OCCURRENCE_NOT_FOUND`() {
        // given: 끝없는 매일 종일. 2201-01-01은 UTC 범위(하루 여유) 안이지만 날짜로는 범위 밖이다
        val event = eventService.create(
            owner.id!!,
            EventCreateRequest(
                calendarId = calendar.id!!,
                categoryId = null,
                title = "매일",
                description = null,
                location = null,
                isAllDay = true,
                startDate = LocalDate.parse("2026-11-16"),
                endDate = LocalDate.parse("2026-11-16"),
                rrule = "FREQ=DAILY",
            ),
        )
        val occurrence = OffsetDateTime.parse("2201-01-01T00:00:00Z")

        // when & then
        assertErrorCode(ErrorCode.OCCURRENCE_NOT_FOUND) { deleteThis(event, occurrence) }
        assertErrorCode(ErrorCode.OCCURRENCE_NOT_FOUND) {
            eventService.delete(owner.id!!, event.id, versionOf(event.id), RecurrenceScope.THIS_AND_FOLLOWING, occurrence)
        }
        assertTrue(exceptionsOf(event).isEmpty())
        // 2200-12-31 회차는 지울 수 있다
        deleteThis(event, OffsetDateTime.parse("2200-12-31T00:00:00Z"))
        assertEquals(EventExceptionType.DELETED, exceptionsOf(event).single().type)
    }

    @Test
    fun `범위가 생기기 전 저장된 UNTIL 9999년 규칙은 그대로 보내면 모든 일정·이후 수정이 되고 바꾸면 400 INVALID_RECURRENCE`() {
        // given: 예전에 저장된 일정처럼 엔티티를 직접 저장한다 (지금은 UNTIL 9999년을 만들 수 없다)
        val legacyRule = "FREQ=WEEKLY;BYDAY=MO;UNTIL=99991231T235959Z"
        fun persistLegacy() = EventResponse.from(
            persist(
                Event.create(
                    calendar = calendar,
                    category = null,
                    user = owner,
                    title = "주간 회의",
                    description = null,
                    location = null,
                    startAt = kst("2026-11-16T08:00").toInstant(),
                    endAt = kst("2026-11-16T09:00").toInstant(),
                    timezone = "Asia/Seoul",
                    rrule = legacyRule,
                ),
            ),
        )
        val all = persistLegacy()
        val following = persistLegacy()

        // when
        val allResult = eventService.update(
            owner.id!!, all.id,
            timedUpdate("2026-11-16T08:00", "2026-11-16T09:00", title = "제목만 바꿈", rrule = legacyRule, version = versionOf(all.id)),
            RecurrenceScope.ALL,
        )
        val followingResult = eventService.update(
            owner.id!!, following.id,
            timedUpdate("2026-11-23T08:00", "2026-11-23T09:00", title = "이후 바꿈", rrule = legacyRule, version = versionOf(following.id)),
            RecurrenceScope.THIS_AND_FOLLOWING, kst("2026-11-23T08:00"),
        )

        // then
        assertEquals("제목만 바꿈", allResult.title)
        assertEquals("이후 바꿈", followingResult.title)
        // 규칙을 바꾸면 UNTIL 범위를 검사한다
        assertErrorCode(ErrorCode.INVALID_RECURRENCE) {
            eventService.update(
                owner.id!!, all.id,
                timedUpdate(
                    "2026-11-16T08:00", "2026-11-16T09:00",
                    rrule = "FREQ=WEEKLY;BYDAY=MO;UNTIL=99991230T235959Z", version = versionOf(all.id),
                ),
                RecurrenceScope.ALL,
            )
        }
    }
}

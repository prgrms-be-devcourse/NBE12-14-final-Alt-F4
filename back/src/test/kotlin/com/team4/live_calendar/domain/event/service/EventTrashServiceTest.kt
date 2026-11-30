package com.team4.live_calendar.domain.event.service

import com.team4.live_calendar.domain.calendar.entity.Calendar
import com.team4.live_calendar.domain.calendar.entity.CalendarGroup
import com.team4.live_calendar.domain.calendar.entity.CalendarRole
import com.team4.live_calendar.domain.calendar.entity.Subscribe
import com.team4.live_calendar.domain.event.dto.EventCreateRequest
import com.team4.live_calendar.domain.event.dto.EventResponse
import com.team4.live_calendar.domain.event.dto.EventUpdateRequest
import com.team4.live_calendar.domain.event.dto.RecurrenceScope
import com.team4.live_calendar.domain.event.entity.Event
import com.team4.live_calendar.domain.event.entity.EventExceptionType.DELETED
import com.team4.live_calendar.domain.event.entity.EventOption
import com.team4.live_calendar.domain.event.repository.EventExceptionRepository
import com.team4.live_calendar.domain.event.repository.EventOptionRepository
import com.team4.live_calendar.domain.event.repository.EventRepository
import com.team4.live_calendar.domain.notification.entity.EventHistoryActionType
import com.team4.live_calendar.domain.notification.entity.EventHistoryTargetType
import com.team4.live_calendar.domain.notification.repository.EventHistoryRepository
import com.team4.live_calendar.domain.room.dto.SharedEventCreateRequest
import com.team4.live_calendar.domain.room.entity.RoomMember
import com.team4.live_calendar.domain.room.entity.RoomSharedEvent
import com.team4.live_calendar.domain.room.entity.SchedulingRoom
import com.team4.live_calendar.domain.room.repository.RoomSharedEventRepository
import com.team4.live_calendar.domain.room.service.RoomSharedEventService
import com.team4.live_calendar.domain.user.entity.User
import com.team4.live_calendar.global.exception.BusinessException
import com.team4.live_calendar.global.exception.ErrorCode
import com.team4.live_calendar.global.publicid.PublicIds
import jakarta.persistence.EntityManager
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@SpringBootTest
@Transactional
class EventTrashServiceTest(
    @Autowired private val eventService: EventService,
    @Autowired private val eventRepository: EventRepository,
    @Autowired private val eventExceptionRepository: EventExceptionRepository,
    @Autowired private val eventOptionRepository: EventOptionRepository,
    @Autowired private val roomSharedEventRepository: RoomSharedEventRepository,
    @Autowired private val roomSharedEventService: RoomSharedEventService,
    @Autowired private val eventHistoryRepository: EventHistoryRepository,
    @Autowired private val publicIds: PublicIds,
    @Autowired private val em: EntityManager,
) {

    private lateinit var owner: User
    private lateinit var editor: User
    private lateinit var calendar: Calendar
    private lateinit var ownerSubscribe: Subscribe
    private lateinit var room: SchedulingRoom
    private lateinit var member: RoomMember

    @BeforeEach
    fun setUp() {
        owner = persist(User.signUp("trash-owner@mail.com", "{bcrypt}hash", "소유자"))
        editor = persist(User.signUp("trash-editor@mail.com", "{bcrypt}hash", "편집자"))
        calendar = persist(Calendar.create("팀 캘린더", null, null))
        ownerSubscribe = subscribe(owner, calendar, CalendarRole.OWNER)
        subscribe(editor, calendar, CalendarRole.EDITOR)
        val roomCalendar = persist(Calendar.create("조율방 공통", null, null, "Asia/Seoul"))
        room = persist(
            SchedulingRoom.create(
                owner, roomCalendar, "회식", LocalDate.of(2026, 11, 16), LocalDate.of(2026, 11, 30),
                LocalTime.of(0, 0), LocalTime.of(23, 59), "Asia/Seoul",
            ),
        )
        member = persist(RoomMember.create(room, owner))
    }

    private fun <T : Any> persist(entity: T): T = entity.also { em.persist(it) }

    private fun subscribe(user: User, calendar: Calendar, role: CalendarRole): Subscribe {
        val group = persist(CalendarGroup.create(user, "내 캘린더", null))
        return persist(Subscribe.create(user, group, calendar, role, null))
    }

    private fun kst(dateTime: String) = OffsetDateTime.parse("${dateTime}:00+09:00")

    private fun createSingle(title: String = "팀 회의") = eventService.create(
        owner.id!!,
        EventCreateRequest(
            calendarId = calendar.id!!, categoryId = null, title = title, description = null, location = null,
            startAt = kst("2026-11-18T14:00"), endAt = kst("2026-11-18T15:00"),
        ),
    )

    // 매주 월요일 한국 08:00~09:00 반복 (11/16, 11/23, 11/30 …)
    private fun createWeekly() = eventService.create(
        owner.id!!,
        EventCreateRequest(
            calendarId = calendar.id!!, categoryId = null, title = "주간 회의", description = null, location = null,
            startAt = kst("2026-11-16T08:00"), endAt = kst("2026-11-16T09:00"),
            timezone = "Asia/Seoul", rrule = "FREQ=WEEKLY;BYDAY=MO",
        ),
    )

    private fun updateRequest(version: Long, start: String = "2026-11-18T14:00", end: String = "2026-11-18T15:00", rrule: String? = null) =
        EventUpdateRequest(
            categoryId = null, title = "바꾼 제목", description = null, location = null,
            startAt = kst(start), endAt = kst(end), rrule = rrule, version = version,
        )

    private fun assertErrorCode(expected: ErrorCode, block: () -> Unit) {
        val e = assertThrows<BusinessException> { block() }
        assertEquals(expected, e.errorCode)
    }

    private fun reload(id: Long): Event {
        em.flush()
        em.clear()
        return eventRepository.findById(id).get()
    }

    private fun rangeIds(): List<Long> =
        eventService.findInRange(owner.id!!, kst("2026-11-16T00:00"), kst("2026-12-01T00:00")).map { it.id }

    private fun rangeStarts(): List<String> =
        eventService.findInRange(owner.id!!, kst("2026-11-16T00:00"), kst("2026-12-01T00:00")).map { it.startAt.toString() }

    private fun roomCode() = publicIds.room.encode(requireNotNull(room.id))

    private fun roomIds(): List<Long?> =
        roomSharedEventService.findInRoom(owner.id!!, roomCode(), kst("2026-11-16T00:00"), kst("2026-12-01T00:00"))
            .map { it.eventId }

    // 삭제 이력의 대상 종류 (회차 삭제도 DELETE라 대상 종류로 구분한다)
    private fun deleteTargets(id: Long) =
        eventHistoryRepository.findAllByEventIdOrderByIdAsc(id)
            .filter { it.actionType == EventHistoryActionType.DELETE }
            .map { it.targetType }

    private fun exceptionOf(eventId: Long, occurrence: OffsetDateTime) =
        eventExceptionRepository.findByEventIdAndRecurrenceId(eventId, occurrence.toInstant())

    private fun reloadException(eventId: Long, occurrence: OffsetDateTime) = em.run {
        flush()
        clear()
        exceptionOf(eventId, occurrence)
    }

    private fun moveOccurrence(event: EventResponse, occurrence: String, start: String, end: String, version: Long) =
        eventService.update(
            owner.id!!, event.id,
            EventUpdateRequest(
                categoryId = null, title = "바꾼 회차", description = "설명", location = "장소",
                startAt = kst(start), endAt = kst(end), version = version,
            ),
            RecurrenceScope.THIS, kst(occurrence),
        )

    // 숨김·조율방 공유를 하나씩 달고, occurrence가 있으면 그 회차를 지워 예외도 하나 만든다
    private fun attachChildren(event: EventResponse, occurrence: OffsetDateTime? = null) {
        val ref = eventRepository.getReferenceById(event.id)
        persist(EventOption.create(ownerSubscribe, ref, calendar, isVisible = false))
        persist(RoomSharedEvent.create(member, ref))
        if (occurrence != null) {
            eventService.delete(owner.id!!, event.id, RecurrenceScope.THIS, occurrence)
        }
    }

    // ===== 일정 휴지통 이동 =====

    @Test
    fun `반복 없는 일정을 삭제하면 줄은 남고 휴지통으로 옮겨진다`() {
        // given
        val event = createSingle()
        attachChildren(event)

        // when
        eventService.delete(owner.id!!, event.id)

        // then
        val saved = reload(event.id)
        assertNotNull(saved.deletedAt)
        assertEquals(owner.id, saved.deletedBy)
        assertEquals(1, saved.version)
        assertEquals(1, eventOptionRepository.findHiddenByEventId(event.id).size)
        assertEquals(1, roomSharedEventRepository.findAllByEventId(event.id).size)
        assertEquals(listOf(EventHistoryTargetType.EVENT), deleteTargets(event.id))
    }

    @Test
    fun `반복 일정 ALL 삭제와 첫 회차 이후 삭제는 휴지통으로 옮겨지고 예외도 남는다`() {
        // given
        val all = createWeekly()
        attachChildren(all, kst("2026-11-23T08:00"))
        val following = createWeekly()

        // when
        eventService.delete(editor.id!!, all.id, RecurrenceScope.ALL)
        eventService.delete(owner.id!!, following.id, RecurrenceScope.THIS_AND_FOLLOWING, kst("2026-11-16T08:00"))

        // then
        val savedAll = reload(all.id)
        assertNotNull(savedAll.deletedAt)
        assertEquals(editor.id, savedAll.deletedBy)
        assertEquals(2, savedAll.version) // 회차 삭제 +1, 휴지통 이동 +1
        assertEquals(1, eventExceptionRepository.findAll().count { it.event.id == all.id })
        assertEquals(1, eventOptionRepository.findHiddenByEventId(all.id).size)
        assertEquals(1, roomSharedEventRepository.findAllByEventId(all.id).size)
        assertEquals(listOf(EventHistoryTargetType.EVENT_EXCEPTION, EventHistoryTargetType.EVENT), deleteTargets(all.id))
        assertNotNull(reload(following.id).deletedAt)
        assertEquals(listOf(EventHistoryTargetType.EVENT), deleteTargets(following.id))
    }

    @Test
    fun `이 회차만 삭제와 둘째 회차부터 이후 삭제는 일정을 휴지통에 넣지 않는다`() {
        // given
        val event = createWeekly()

        // when
        eventService.delete(owner.id!!, event.id, RecurrenceScope.THIS, kst("2026-11-23T08:00"))
        eventService.delete(owner.id!!, event.id, RecurrenceScope.THIS_AND_FOLLOWING, kst("2026-11-30T08:00"))

        // then
        assertNull(reload(event.id).deletedAt)
        assertEquals(listOf(event.id), rangeIds().distinct())
    }

    // ===== 회차 휴지통 이동 =====

    @Test
    fun `이 회차만 삭제하면 DELETED 예외에 지운 시각과 사람이 남고 같은 회차는 수정·삭제가 404다`() {
        // given
        val event = createWeekly()

        // when
        eventService.delete(editor.id!!, event.id, RecurrenceScope.THIS, kst("2026-11-23T08:00"))

        // then
        val exception = assertNotNull(reloadException(event.id, kst("2026-11-23T08:00")))
        assertEquals(DELETED, exception.type)
        assertNotNull(exception.deletedAt)
        assertEquals(editor.id, exception.deletedBy)
        assertNull(exception.startAt)
        assertEquals(listOf("2026-11-15T23:00:00Z", "2026-11-29T23:00:00Z"), rangeStarts())
        assertErrorCode(ErrorCode.OCCURRENCE_NOT_FOUND) {
            eventService.delete(owner.id!!, event.id, RecurrenceScope.THIS, kst("2026-11-23T08:00"))
        }
        assertErrorCode(ErrorCode.OCCURRENCE_NOT_FOUND) {
            eventService.update(
                owner.id!!, event.id, updateRequest(1, "2026-11-23T08:00", "2026-11-23T09:00"),
                RecurrenceScope.THIS, kst("2026-11-23T08:00"),
            )
        }
    }

    @Test
    fun `바꿔 둔 회차를 이 회차만 삭제하면 DELETED지만 바꾼 내용이 남고 조회에서 빠진다`() {
        // given: 11/23 회차를 11/25로 옮겨 둔다
        val event = createWeekly()
        moveOccurrence(event, "2026-11-23T08:00", "2026-11-25T10:00", "2026-11-25T11:00", 0)

        // when
        eventService.delete(owner.id!!, event.id, RecurrenceScope.THIS, kst("2026-11-23T08:00"))

        // then
        val exception = assertNotNull(reloadException(event.id, kst("2026-11-23T08:00")))
        assertEquals(DELETED, exception.type)
        assertEquals("바꾼 회차", exception.title)
        assertEquals("설명", exception.description)
        assertEquals("장소", exception.location)
        assertEquals(kst("2026-11-25T10:00").toInstant(), exception.startAt)
        assertNotNull(exception.deletedAt)
        assertEquals(listOf("2026-11-15T23:00:00Z", "2026-11-29T23:00:00Z"), rangeStarts())
    }

    // ===== 거르기 =====

    @Test
    fun `휴지통 일정은 기간 조회에서 빠진다 (반복 없음, 반복 회차, 바뀐 회차)`() {
        // given: 반복 일정의 11/23 회차를 11/25로 옮겨 둔다
        val single = createSingle()
        val weekly = createWeekly()
        eventService.update(
            owner.id!!, weekly.id, updateRequest(0, "2026-11-25T10:00", "2026-11-25T11:00", "FREQ=WEEKLY;BYDAY=MO"),
            RecurrenceScope.THIS, kst("2026-11-23T08:00"),
        )
        val kept = createSingle("남는 일정")

        // when
        eventService.delete(owner.id!!, single.id)
        eventService.delete(owner.id!!, weekly.id, RecurrenceScope.ALL)

        // then
        assertEquals(listOf(kept.id), rangeIds())
    }

    @Test
    fun `휴지통 일정은 상세·수정·다시 삭제·숨김·숨김 해제가 404다`() {
        // given
        val event = createSingle()
        eventService.delete(owner.id!!, event.id)
        em.flush()
        em.clear()

        // when, then
        assertErrorCode(ErrorCode.EVENT_NOT_FOUND) { eventService.get(owner.id!!, event.id) }
        assertErrorCode(ErrorCode.EVENT_NOT_FOUND) { eventService.update(owner.id!!, event.id, updateRequest(1)) }
        assertErrorCode(ErrorCode.EVENT_NOT_FOUND) { eventService.delete(owner.id!!, event.id) }
        assertErrorCode(ErrorCode.EVENT_NOT_FOUND) { eventService.hide(owner.id!!, event.id) }
        assertErrorCode(ErrorCode.EVENT_NOT_FOUND) { eventService.show(owner.id!!, event.id) }
    }

    @Test
    fun `숨긴 일정을 휴지통에 넣으면 숨긴 목록에서 빠진다`() {
        // given
        val event = createSingle()
        eventService.hide(owner.id!!, event.id)

        // when
        eventService.delete(owner.id!!, event.id)
        em.flush()
        em.clear()

        // then
        assertTrue(eventService.findHidden(owner.id!!).isEmpty())
    }

    @Test
    fun `휴지통 일정은 공유 미리보기에서 빠진다`() {
        // given
        val event = createSingle()
        val kept = createSingle("남는 일정")

        // when
        eventService.delete(owner.id!!, event.id)

        // then
        val ids = eventService.findForSharePreview(calendar.id!!, kst("2026-11-16T00:00"), kst("2026-12-01T00:00"), null).map { it.id }
        assertEquals(listOf(kept.id), ids)
    }

    @Test
    fun `휴지통 일정은 조율방 공유 목록에서 빠지고 새로 공유하면 404다`() {
        // given
        val shared = createSingle()
        val weekly = createWeekly()
        val other = createSingle("새로 공유할 일정")
        roomSharedEventService.share(owner.id!!, roomCode(), SharedEventCreateRequest(listOf(shared.id, weekly.id)))
        assertEquals(setOf(shared.id, weekly.id), roomIds().toSet())

        // when
        eventService.delete(owner.id!!, shared.id)
        eventService.delete(owner.id!!, weekly.id, RecurrenceScope.ALL)
        eventService.delete(owner.id!!, other.id)
        em.flush()
        em.clear()

        // then
        assertTrue(roomIds().isEmpty())
        assertErrorCode(ErrorCode.EVENT_NOT_FOUND) {
            roomSharedEventService.share(owner.id!!, roomCode(), SharedEventCreateRequest(listOf(other.id)))
        }
    }
}

package com.team4.live_calendar.domain.event.service

import com.team4.live_calendar.domain.calendar.entity.Calendar
import com.team4.live_calendar.domain.calendar.entity.CalendarGroup
import com.team4.live_calendar.domain.calendar.entity.CalendarRole
import com.team4.live_calendar.domain.calendar.entity.Subscribe
import com.team4.live_calendar.domain.event.dto.EventCreateRequest
import com.team4.live_calendar.domain.event.dto.EventResponse
import com.team4.live_calendar.domain.event.dto.EventUpdateRequest
import com.team4.live_calendar.domain.event.dto.RecurrenceScope
import com.team4.live_calendar.domain.calendar.service.CalendarService
import com.team4.live_calendar.domain.category.entity.EventCategory
import com.team4.live_calendar.domain.category.service.CategoryService
import com.team4.live_calendar.domain.event.entity.Event
import com.team4.live_calendar.domain.event.entity.EventException
import com.team4.live_calendar.domain.event.entity.EventExceptionType.DELETED
import com.team4.live_calendar.domain.event.entity.EventExceptionType.MODIFIED
import com.team4.live_calendar.domain.event.entity.EventOption
import com.team4.live_calendar.domain.event.repository.EventExceptionRepository
import com.team4.live_calendar.domain.event.repository.EventOptionRepository
import com.team4.live_calendar.domain.event.repository.EventRepository
import com.team4.live_calendar.domain.notification.entity.EventHistoryActionType
import com.team4.live_calendar.domain.notification.entity.EventHistoryTargetType
import com.team4.live_calendar.domain.notification.repository.EventHistoryRepository
import com.team4.live_calendar.domain.room.dto.SharedEventCreateRequest
import com.team4.live_calendar.domain.room.entity.RoomMember
import com.team4.live_calendar.domain.room.realtime.RoomSignal
import com.team4.live_calendar.domain.room.entity.RoomSharedEvent
import com.team4.live_calendar.domain.room.entity.SchedulingRoom
import com.team4.live_calendar.domain.room.repository.RoomSharedEventRepository
import com.team4.live_calendar.domain.room.service.RoomSharedEventService
import com.team4.live_calendar.domain.user.entity.User
import com.team4.live_calendar.global.exception.BusinessException
import com.team4.live_calendar.global.exception.ErrorCode
import com.team4.live_calendar.global.publicid.PublicIds
import com.team4.live_calendar.global.websocket.CalendarChangedEvent
import com.team4.live_calendar.global.websocket.SyncType
import jakarta.persistence.EntityManager
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@SpringBootTest
@Transactional
@RecordApplicationEvents
class EventTrashServiceTest(
    @Autowired private val eventService: EventService,
    @Autowired private val eventRepository: EventRepository,
    @Autowired private val eventExceptionRepository: EventExceptionRepository,
    @Autowired private val eventOptionRepository: EventOptionRepository,
    @Autowired private val roomSharedEventRepository: RoomSharedEventRepository,
    @Autowired private val roomSharedEventService: RoomSharedEventService,
    @Autowired private val eventHistoryRepository: EventHistoryRepository,
    @Autowired private val publicIds: PublicIds,
    @Autowired private val calendarService: CalendarService,
    @Autowired private val categoryService: CategoryService,
    @Autowired private val jdbcTemplate: JdbcTemplate,
    @Autowired private val em: EntityManager,
) {

    // 지금 저장된 일정의 version (삭제는 상세 창을 열 때 받은 version을 보낸다)
    private fun versionOf(eventId: Long): Long = eventRepository.findById(eventId).get().version

    @Autowired
    lateinit var events: ApplicationEvents

    private lateinit var owner: User
    private lateinit var editor: User
    private lateinit var viewer: User
    private lateinit var stranger: User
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
        viewer = persist(User.signUp("trash-viewer@mail.com", "{bcrypt}hash", "조회자"))
        subscribe(viewer, calendar, CalendarRole.VIEWER)
        stranger = persist(User.signUp("trash-stranger@mail.com", "{bcrypt}hash", "남"))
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

    // 휴지통에 넣은 시각을 31일 전으로 바꿔 만료시킨다 (테스트 트랜잭션 안이라 JdbcTemplate도 같은 트랜잭션)
    private fun expire(id: Long) {
        em.flush()
        assertEquals(1, jdbcTemplate.update("update events set deleted_at = deleted_at - interval 31 day where id = ?", id))
        em.clear()
    }

    // 회차는 예외 줄의 id로 바꾼다 (event_id·recurrence_id로 찾으면 시간대 차이로 0줄이 바뀌고 오류도 나지 않는다)
    private fun expireOccurrence(eventId: Long, occurrence: OffsetDateTime) {
        em.flush()
        val id = requireNotNull(exceptionOf(eventId, occurrence)?.id)
        assertEquals(1, jdbcTemplate.update("update event_exceptions set deleted_at = deleted_at - interval 31 day where id = ?", id))
        em.clear()
    }

    private fun trashIds(userId: Long = owner.id!!) = eventService.findTrash(userId, calendar.id!!).map { it.id }

    // 숨김·예외·조율방 공유 줄 수
    private fun childCounts(id: Long) = listOf(
        eventOptionRepository.findAll().count { it.event.id == id },
        eventExceptionRepository.findAll().count { it.event.id == id },
        roomSharedEventRepository.findAllByEventId(id).size,
    )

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
            eventService.delete(owner.id!!, event.id, versionOf(event.id), RecurrenceScope.THIS, occurrence)
        }
    }

    // ===== 일정 휴지통 이동 =====

    @Test
    fun `반복 없는 일정을 삭제하면 줄은 남고 휴지통으로 옮겨진다`() {
        // given
        val event = createSingle()
        attachChildren(event)

        // when
        eventService.delete(owner.id!!, event.id, versionOf(event.id))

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
        eventService.delete(editor.id!!, all.id, versionOf(all.id), RecurrenceScope.ALL)
        eventService.delete(owner.id!!, following.id, versionOf(following.id), RecurrenceScope.THIS_AND_FOLLOWING, kst("2026-11-16T08:00"))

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
        eventService.delete(owner.id!!, event.id, versionOf(event.id), RecurrenceScope.THIS, kst("2026-11-23T08:00"))
        eventService.delete(owner.id!!, event.id, versionOf(event.id), RecurrenceScope.THIS_AND_FOLLOWING, kst("2026-11-30T08:00"))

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
        eventService.delete(editor.id!!, event.id, versionOf(event.id), RecurrenceScope.THIS, kst("2026-11-23T08:00"))

        // then
        val exception = assertNotNull(reloadException(event.id, kst("2026-11-23T08:00")))
        assertEquals(DELETED, exception.type)
        assertNotNull(exception.deletedAt)
        assertEquals(editor.id, exception.deletedBy)
        assertNull(exception.startAt)
        assertEquals(listOf("2026-11-15T23:00:00Z", "2026-11-29T23:00:00Z"), rangeStarts())
        assertErrorCode(ErrorCode.OCCURRENCE_NOT_FOUND) {
            eventService.delete(owner.id!!, event.id, versionOf(event.id), RecurrenceScope.THIS, kst("2026-11-23T08:00"))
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
        eventService.delete(owner.id!!, event.id, versionOf(event.id), RecurrenceScope.THIS, kst("2026-11-23T08:00"))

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
        eventService.delete(owner.id!!, single.id, versionOf(single.id))
        eventService.delete(owner.id!!, weekly.id, versionOf(weekly.id), RecurrenceScope.ALL)

        // then
        assertEquals(listOf(kept.id), rangeIds())
    }

    @Test
    fun `휴지통 일정은 상세·수정·다시 삭제·숨김·숨김 해제가 404다`() {
        // given
        val event = createSingle()
        eventService.delete(owner.id!!, event.id, versionOf(event.id))
        em.flush()
        em.clear()

        // when, then
        assertErrorCode(ErrorCode.EVENT_NOT_FOUND) { eventService.get(owner.id!!, event.id) }
        assertErrorCode(ErrorCode.EVENT_NOT_FOUND) { eventService.update(owner.id!!, event.id, updateRequest(1)) }
        assertErrorCode(ErrorCode.EVENT_NOT_FOUND) { eventService.delete(owner.id!!, event.id, versionOf(event.id)) }
        assertErrorCode(ErrorCode.EVENT_NOT_FOUND) { eventService.hide(owner.id!!, event.id) }
        assertErrorCode(ErrorCode.EVENT_NOT_FOUND) { eventService.show(owner.id!!, event.id) }
    }

    @Test
    fun `숨긴 일정을 휴지통에 넣으면 숨긴 목록에서 빠진다`() {
        // given
        val event = createSingle()
        eventService.hide(owner.id!!, event.id)

        // when
        eventService.delete(owner.id!!, event.id, versionOf(event.id))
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
        eventService.delete(owner.id!!, event.id, versionOf(event.id))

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
        eventService.delete(owner.id!!, shared.id, versionOf(shared.id))
        eventService.delete(owner.id!!, weekly.id, versionOf(weekly.id), RecurrenceScope.ALL)
        eventService.delete(owner.id!!, other.id, versionOf(other.id))
        em.flush()
        em.clear()

        // then
        assertTrue(roomIds().isEmpty())
        assertErrorCode(ErrorCode.EVENT_NOT_FOUND) {
            roomSharedEventService.share(owner.id!!, roomCode(), SharedEventCreateRequest(listOf(other.id)))
        }
    }

    // ===== 목록 =====

    @Test
    fun `휴지통 목록은 최근 삭제순이고 만료·다른 캘린더 일정은 빠지며 지운 사람 닉네임이 나온다`() {
        // given
        val first = createSingle("먼저 지움")
        val second = createSingle("나중에 지움")
        val expired = createSingle("만료")
        val otherCalendar = persist(Calendar.create("다른 캘린더", null, null))
        subscribe(owner, otherCalendar, CalendarRole.OWNER)
        val other = eventService.create(
            owner.id!!,
            EventCreateRequest(otherCalendar.id!!, null, "다른 캘린더 일정", null, null, startAt = kst("2026-11-18T14:00"), endAt = kst("2026-11-18T15:00")),
        )
        eventService.delete(owner.id!!, expired.id, versionOf(expired.id))
        expire(expired.id)
        eventService.delete(owner.id!!, first.id, versionOf(first.id))
        Thread.sleep(5)
        eventService.delete(editor.id!!, second.id, versionOf(second.id))
        eventService.delete(owner.id!!, other.id, versionOf(other.id))
        em.flush()
        em.clear()

        // when
        val result = eventService.findTrash(owner.id!!, calendar.id!!)

        // then
        assertEquals(listOf(second.id, first.id), result.map { it.id })
        assertEquals("편집자", result.first().deletedBy?.nickname)
        assertEquals(editor.id, result.first().deletedBy?.id)
        assertEquals(calendar.id, result.first().calendarId)
        assertNotNull(result.first().deletedAt)
    }

    @Test
    fun `휴지통 목록은 지운 시각이 같으면 일정이 먼저이고 그다음 id 내림차순이다`() {
        // given: 일정 둘과 회차 하나를 지운 뒤 지운 시각을 똑같이 맞춘다 (DB 값끼리 복사해 시간대 차이를 피한다)
        val first = createSingle("먼저 만듦")
        val second = createSingle("나중에 만듦")
        val weekly = createWeekly()
        eventService.delete(owner.id!!, weekly.id, versionOf(weekly.id), RecurrenceScope.THIS, kst("2026-11-23T08:00"))
        eventService.delete(owner.id!!, first.id, versionOf(first.id))
        eventService.delete(owner.id!!, second.id, versionOf(second.id))
        em.flush()
        val exceptionId = requireNotNull(exceptionOf(weekly.id, kst("2026-11-23T08:00"))?.id)
        assertEquals(
            1,
            jdbcTemplate.update(
                "update events set deleted_at = (select d from (select deleted_at d from events where id = ?) t) where id = ?",
                first.id, second.id,
            ),
        )
        assertEquals(
            1,
            jdbcTemplate.update(
                "update event_exceptions set deleted_at = (select deleted_at from events where id = ?) where id = ?",
                first.id, exceptionId,
            ),
        )
        em.clear()

        // when
        val result = eventService.findTrash(owner.id!!, calendar.id!!)

        // then
        assertEquals(1, result.map { it.deletedAt }.distinct().size)
        assertEquals(
            listOf("EVENT" to second.id, "EVENT" to first.id, "OCCURRENCE" to weekly.id),
            result.map { it.kind.name to it.id },
        )
    }

    @Test
    fun `VIEWER·이용 관계 없음·없는 캘린더의 휴지통 목록은 404다`() {
        assertErrorCode(ErrorCode.CALENDAR_NOT_FOUND) { eventService.findTrash(viewer.id!!, calendar.id!!) }
        assertErrorCode(ErrorCode.CALENDAR_NOT_FOUND) { eventService.findTrash(stranger.id!!, calendar.id!!) }
        assertErrorCode(ErrorCode.CALENDAR_NOT_FOUND) { eventService.findTrash(owner.id!!, Long.MAX_VALUE) }
    }

    // ===== 복원 =====

    @Test
    fun `복원하면 일정·예외·숨김·조율방 공유가 그대로 돌아오고 version이 오르며 신호를 보낸다`() {
        // given
        val event = createWeekly()
        attachChildren(event, kst("2026-11-23T08:00"))
        eventService.delete(owner.id!!, event.id, versionOf(event.id), RecurrenceScope.ALL)
        em.flush()
        em.clear()
        val signalsBefore = events.stream(CalendarChangedEvent::class.java).count()

        // when
        val response = eventService.restore(owner.id!!, event.id)

        // then
        assertEquals(3, response.version)
        val saved = reload(event.id)
        assertNull(saved.deletedAt)
        assertNull(saved.deletedBy)
        assertEquals(listOf(1, 1, 1), childCounts(event.id))
        assertTrue(eventService.findHidden(owner.id!!).any { it.id == event.id })
        assertEquals(setOf(event.id), roomIds().toSet())
        // 시리즈가 휴지통에 있는 동안 빠졌던 휴지통 회차가 목록에 다시 나온다
        assertEquals(listOf("OCCURRENCE"), eventService.findTrash(owner.id!!, calendar.id!!).map { it.kind.name })
        val signals = events.stream(CalendarChangedEvent::class.java).toList()
        assertEquals(signalsBefore + 1, signals.size.toLong())
        assertEquals(SyncType.EVENTS_CHANGED, signals.last().type)
        assertNull(signals.last().from) // 반복 일정은 전체 기간
        assertEquals(3, eventHistoryRepository.findAllByEventIdOrderByIdAsc(event.id).size) // 생성·회차 삭제·휴지통 이동뿐
    }

    @Test
    fun `휴지통에 없거나 만료됐거나 편집 권한이 없으면 복원은 404다`() {
        // given
        val live = createSingle()
        val expired = createSingle("만료")
        val trashed = createSingle("휴지통")
        eventService.delete(owner.id!!, expired.id, versionOf(expired.id))
        expire(expired.id)
        eventService.delete(owner.id!!, trashed.id, versionOf(trashed.id))

        // when, then
        assertErrorCode(ErrorCode.EVENT_NOT_FOUND) { eventService.restore(owner.id!!, live.id) }
        assertErrorCode(ErrorCode.EVENT_NOT_FOUND) { eventService.restore(owner.id!!, expired.id) }
        assertErrorCode(ErrorCode.EVENT_NOT_FOUND) { eventService.restore(viewer.id!!, trashed.id) }
        assertErrorCode(ErrorCode.EVENT_NOT_FOUND) { eventService.restore(stranger.id!!, trashed.id) }
        assertErrorCode(ErrorCode.EVENT_NOT_FOUND) { eventService.restore(owner.id!!, Long.MAX_VALUE) }
        assertNotNull(reload(trashed.id).deletedAt)
    }

    // ===== 회차 목록·복원·영구 삭제 =====

    @Test
    fun `휴지통 목록에 일정과 회차가 최근 삭제순으로 함께 나오고 회차는 바꾼 내용 또는 원래 회차로 보인다`() {
        // given
        val single = createSingle()
        val weekly = createWeekly()
        moveOccurrence(weekly, "2026-11-30T08:00", "2026-12-01T10:00", "2026-12-01T11:00", 0)
        eventService.delete(owner.id!!, weekly.id, versionOf(weekly.id), RecurrenceScope.THIS, kst("2026-11-23T08:00"))
        Thread.sleep(5)
        eventService.delete(owner.id!!, single.id, versionOf(single.id))
        Thread.sleep(5)
        eventService.delete(editor.id!!, weekly.id, versionOf(weekly.id), RecurrenceScope.THIS, kst("2026-11-30T08:00"))
        em.flush()
        em.clear()

        // when
        val result = eventService.findTrash(owner.id!!, calendar.id!!)

        // then
        assertEquals(
            listOf("OCCURRENCE", "EVENT", "OCCURRENCE"),
            result.map { it.kind.name },
        )
        val (modified, event, plain) = result
        assertEquals(kst("2026-11-30T08:00").toInstant(), modified.occurrenceStart)
        assertEquals("바꾼 회차", modified.title)
        assertEquals(kst("2026-12-01T10:00").toInstant(), modified.startAt)
        assertEquals("편집자", modified.deletedBy?.nickname)
        assertEquals(single.id, event.id)
        assertNull(event.occurrenceStart)
        assertEquals("주간 회의", plain.title)
        assertEquals(kst("2026-11-23T08:00").toInstant(), plain.startAt)
        assertEquals(kst("2026-11-23T09:00").toInstant(), plain.endAt)
        assertEquals("FREQ=WEEKLY;BYDAY=MO", plain.rrule)
        assertEquals(plain.deletedAt.plus(EventService.TRASH_RETENTION), plain.expiresAt)
    }

    @Test
    fun `기존 DELETED 줄·만료된 회차·휴지통 시리즈의 회차는 목록에 안 나온다`() {
        // given
        val old = createWeekly()
        persist(
            EventException.create(
                eventRepository.getReferenceById(old.id), kst("2026-11-23T08:00").toInstant(), DELETED,
            ),
        )
        val expired = createWeekly()
        eventService.delete(owner.id!!, expired.id, versionOf(expired.id), RecurrenceScope.THIS, kst("2026-11-23T08:00"))
        expireOccurrence(expired.id, kst("2026-11-23T08:00"))
        val series = createWeekly()
        eventService.delete(owner.id!!, series.id, versionOf(series.id), RecurrenceScope.THIS, kst("2026-11-23T08:00"))
        eventService.delete(owner.id!!, series.id, versionOf(series.id), RecurrenceScope.ALL)

        // when
        val result = eventService.findTrash(owner.id!!, calendar.id!!)

        // then: 시리즈 일정 한 줄만
        assertEquals(listOf("EVENT" to series.id), result.map { it.kind.name to it.id })
    }

    @Test
    fun `그냥 회차를 복원하면 예외 줄이 사라지고 원래 회차가 다시 보이며 version이 오르고 신호를 보낸다`() {
        // given
        val event = createWeekly()
        eventService.delete(owner.id!!, event.id, versionOf(event.id), RecurrenceScope.THIS, kst("2026-11-23T08:00"))
        em.flush()
        em.clear()
        val signalsBefore = events.stream(CalendarChangedEvent::class.java).count()

        // when
        val response = eventService.restore(owner.id!!, event.id, kst("2026-11-23T08:00"))

        // then
        assertEquals(2, response.version)
        assertEquals(kst("2026-11-23T08:00").toInstant(), response.startAt)
        assertEquals(kst("2026-11-23T08:00").toInstant(), response.occurrenceStart)
        assertNull(reloadException(event.id, kst("2026-11-23T08:00")))
        assertEquals(listOf("2026-11-15T23:00:00Z", "2026-11-22T23:00:00Z", "2026-11-29T23:00:00Z"), rangeStarts())
        assertTrue(trashIds().isEmpty())
        val signals = events.stream(CalendarChangedEvent::class.java).toList()
        assertEquals(signalsBefore + 1, signals.size.toLong())
        assertNull(signals.last().from)
        assertEquals(2, eventHistoryRepository.findAllByEventIdOrderByIdAsc(event.id).size) // 생성·회차 삭제뿐
    }

    @Test
    fun `바꿔 둔 회차를 복원하면 MODIFIED로 돌아가 바꾼 내용으로 보인다`() {
        // given
        val event = createWeekly()
        moveOccurrence(event, "2026-11-23T08:00", "2026-11-25T10:00", "2026-11-25T11:00", 0)
        eventService.delete(owner.id!!, event.id, versionOf(event.id), RecurrenceScope.THIS, kst("2026-11-23T08:00"))
        em.flush()
        em.clear()

        // when
        val response = eventService.restore(owner.id!!, event.id, kst("2026-11-23T08:00"))

        // then
        assertEquals("바꾼 회차", response.title)
        assertEquals(kst("2026-11-25T10:00").toInstant(), response.startAt)
        assertEquals(kst("2026-11-23T08:00").toInstant(), response.occurrenceStart)
        assertEquals(3, response.version)
        val exception = assertNotNull(reloadException(event.id, kst("2026-11-23T08:00")))
        assertEquals(MODIFIED, exception.type)
        assertNull(exception.deletedAt)
        assertNull(exception.deletedBy)
        assertEquals(listOf("2026-11-15T23:00:00Z", "2026-11-25T01:00:00Z", "2026-11-29T23:00:00Z"), rangeStarts())
    }

    @Test
    fun `복원한 회차는 다시 수정하고 다시 휴지통에 넣을 수 있다`() {
        // given: 그냥 회차와 바꿔 둔 회차를 지웠다가 복원
        val event = createWeekly()
        moveOccurrence(event, "2026-11-30T08:00", "2026-12-01T10:00", "2026-12-01T11:00", 0)
        eventService.delete(owner.id!!, event.id, versionOf(event.id), RecurrenceScope.THIS, kst("2026-11-23T08:00"))
        eventService.delete(owner.id!!, event.id, versionOf(event.id), RecurrenceScope.THIS, kst("2026-11-30T08:00"))
        eventService.restore(owner.id!!, event.id, kst("2026-11-23T08:00"))
        val restored = eventService.restore(owner.id!!, event.id, kst("2026-11-30T08:00"))

        // when
        moveOccurrence(event, "2026-11-30T08:00", "2026-12-02T10:00", "2026-12-02T11:00", restored.version)
        eventService.delete(owner.id!!, event.id, versionOf(event.id), RecurrenceScope.THIS, kst("2026-11-23T08:00"))
        eventService.delete(owner.id!!, event.id, versionOf(event.id), RecurrenceScope.THIS, kst("2026-11-30T08:00"))

        // then
        em.flush()
        em.clear()
        val trash = eventService.findTrash(owner.id!!, calendar.id!!)
        assertEquals(setOf(kst("2026-11-23T08:00").toInstant(), kst("2026-11-30T08:00").toInstant()), trash.mapNotNull { it.occurrenceStart }.toSet())
        assertEquals(kst("2026-12-02T10:00").toInstant(), trash.single { it.occurrenceStart == kst("2026-11-30T08:00").toInstant() }.startAt)
        assertEquals(listOf("2026-11-15T23:00:00Z"), rangeStarts())
    }

    @Test
    fun `휴지통 회차가 아니거나 만료됐거나 시리즈가 휴지통이거나 편집 권한이 없으면 회차 복원은 404다`() {
        // given
        val event = createWeekly()
        eventService.delete(owner.id!!, event.id, versionOf(event.id), RecurrenceScope.THIS, kst("2026-11-23T08:00"))
        eventService.delete(owner.id!!, event.id, versionOf(event.id), RecurrenceScope.THIS, kst("2026-11-30T08:00"))
        expireOccurrence(event.id, kst("2026-11-30T08:00"))
        val series = createWeekly()
        eventService.delete(owner.id!!, series.id, versionOf(series.id), RecurrenceScope.THIS, kst("2026-11-23T08:00"))
        eventService.delete(owner.id!!, series.id, versionOf(series.id), RecurrenceScope.ALL)

        // when, then
        assertErrorCode(ErrorCode.OCCURRENCE_NOT_FOUND) { eventService.restore(owner.id!!, event.id, kst("2026-11-16T08:00")) }
        assertErrorCode(ErrorCode.OCCURRENCE_NOT_FOUND) { eventService.restore(owner.id!!, event.id, kst("2026-11-30T08:00")) }
        assertErrorCode(ErrorCode.EVENT_NOT_FOUND) { eventService.restore(owner.id!!, series.id, kst("2026-11-23T08:00")) }
        assertErrorCode(ErrorCode.EVENT_NOT_FOUND) { eventService.restore(viewer.id!!, event.id, kst("2026-11-23T08:00")) }
        assertErrorCode(ErrorCode.EVENT_NOT_FOUND) { eventService.restore(stranger.id!!, event.id, kst("2026-11-23T08:00")) }
        assertErrorCode(ErrorCode.EVENT_NOT_FOUND) { eventService.deletePermanently(owner.id!!, series.id, kst("2026-11-23T08:00")) }
        assertNotNull(reloadException(event.id, kst("2026-11-23T08:00"))?.deletedAt)
    }

    @Test
    fun `회차를 영구 삭제하면 DELETED 줄은 남고 휴지통 칸과 내용이 비워지며 회차는 계속 안 보인다`() {
        // given
        val event = createWeekly()
        moveOccurrence(event, "2026-11-23T08:00", "2026-11-25T10:00", "2026-11-25T11:00", 0)
        eventService.delete(owner.id!!, event.id, versionOf(event.id), RecurrenceScope.THIS, kst("2026-11-23T08:00"))
        em.flush()
        em.clear()
        val signalsBefore = events.stream(CalendarChangedEvent::class.java).count()

        // when
        eventService.deletePermanently(owner.id!!, event.id, kst("2026-11-23T08:00"))

        // then
        val exception = assertNotNull(reloadException(event.id, kst("2026-11-23T08:00")))
        assertEquals(DELETED, exception.type)
        assertNull(exception.deletedAt)
        assertNull(exception.deletedBy)
        assertNull(exception.title)
        assertNull(exception.startAt)
        assertNull(exception.endAt)
        assertEquals(2, reload(event.id).version) // 회차 수정·회차 삭제만
        assertTrue(trashIds().isEmpty())
        assertEquals(listOf("2026-11-15T23:00:00Z", "2026-11-29T23:00:00Z"), rangeStarts())
        assertEquals(signalsBefore + 1, events.stream(CalendarChangedEvent::class.java).count())
        assertErrorCode(ErrorCode.OCCURRENCE_NOT_FOUND) { eventService.deletePermanently(owner.id!!, event.id, kst("2026-11-23T08:00")) }
        assertErrorCode(ErrorCode.OCCURRENCE_NOT_FOUND) { eventService.deletePermanently(owner.id!!, event.id, kst("2026-11-30T08:00")) }
        assertErrorCode(ErrorCode.OCCURRENCE_NOT_FOUND) { eventService.restore(owner.id!!, event.id, kst("2026-11-23T08:00")) }
        assertErrorCode(ErrorCode.OCCURRENCE_NOT_FOUND) {
            eventService.delete(owner.id!!, event.id, versionOf(event.id), RecurrenceScope.THIS, kst("2026-11-23T08:00"))
        }
    }

    @Test
    fun `회차를 휴지통에 넣은 뒤 모든 일정으로 시간을 바꾸면 그 휴지통 회차도 사라진다 (알려진 한계)`() {
        // given
        val event = createWeekly()
        eventService.delete(owner.id!!, event.id, versionOf(event.id), RecurrenceScope.THIS, kst("2026-11-23T08:00"))

        // when: 시작 시각을 1시간 늦춘다
        eventService.update(
            owner.id!!, event.id, updateRequest(1, "2026-11-16T09:00", "2026-11-16T10:00", "FREQ=WEEKLY;BYDAY=MO"),
            RecurrenceScope.ALL,
        )

        // then
        assertNull(reloadException(event.id, kst("2026-11-23T08:00")))
        assertTrue(trashIds().isEmpty())
        assertErrorCode(ErrorCode.OCCURRENCE_NOT_FOUND) { eventService.restore(owner.id!!, event.id, kst("2026-11-23T08:00")) }
    }

    // ===== 영구 삭제 =====

    @Test
    fun `영구 삭제하면 딸린 줄까지 지우고 이력은 남기지 않는다`() {
        // given
        val event = createWeekly()
        attachChildren(event, kst("2026-11-23T08:00"))
        eventService.delete(owner.id!!, event.id, versionOf(event.id), RecurrenceScope.ALL)
        em.flush()
        val historiesBefore = eventHistoryRepository.findAllByEventIdOrderByIdAsc(event.id).size

        // when
        eventService.deletePermanently(editor.id!!, event.id)
        em.flush()
        em.clear()

        // then
        assertTrue(eventRepository.findById(event.id).isEmpty)
        assertEquals(listOf(0, 0, 0), childCounts(event.id))
        assertEquals(historiesBefore, eventHistoryRepository.findAllByEventIdOrderByIdAsc(event.id).size)
    }

    @Test
    fun `휴지통에 없는 일정은 영구 삭제가 404다 (휴지통 건너뛰기 막힘)`() {
        // given
        val event = createSingle()

        // when, then
        assertErrorCode(ErrorCode.EVENT_NOT_FOUND) { eventService.deletePermanently(owner.id!!, event.id) }
        assertNull(reload(event.id).deletedAt)
    }

    @Test
    fun `만료됐거나 편집 권한이 없으면 영구 삭제는 404다`() {
        // given
        val expired = createSingle("만료")
        val trashed = createSingle("휴지통")
        eventService.delete(owner.id!!, expired.id, versionOf(expired.id))
        expire(expired.id)
        eventService.delete(owner.id!!, trashed.id, versionOf(trashed.id))

        // when, then
        assertErrorCode(ErrorCode.EVENT_NOT_FOUND) { eventService.deletePermanently(owner.id!!, expired.id) }
        assertErrorCode(ErrorCode.EVENT_NOT_FOUND) { eventService.deletePermanently(viewer.id!!, trashed.id) }
        assertErrorCode(ErrorCode.EVENT_NOT_FOUND) { eventService.deletePermanently(stranger.id!!, trashed.id) }
        assertTrue(eventRepository.existsById(expired.id))
        assertTrue(eventRepository.existsById(trashed.id))
    }

    // ===== 캘린더·카테고리 삭제 =====

    @Test
    fun `캘린더를 지우면 휴지통 일정과 딸린 줄도 지워진다`() {
        // given: 조율방이 쓰지 않는 캘린더
        val event = createSingle()
        val ref = eventRepository.getReferenceById(event.id)
        persist(EventOption.create(ownerSubscribe, ref, calendar, isVisible = false))
        eventService.delete(owner.id!!, event.id, versionOf(event.id))
        em.flush()

        // when
        calendarService.delete(owner.id!!, calendar.id!!)
        em.flush()
        em.clear()

        // then
        assertTrue(eventRepository.findById(event.id).isEmpty)
        assertEquals(0, eventOptionRepository.findAll().count { it.event.id == event.id })
    }

    @Test
    fun `휴지통에 있는 동안 카테고리를 지우면 카테고리 없이 복원된다`() {
        // given
        val category = persist(EventCategory.create(calendar, "회의", null))
        val event = eventService.create(
            owner.id!!,
            EventCreateRequest(calendar.id!!, category.id, "회의", null, null, startAt = kst("2026-11-18T14:00"), endAt = kst("2026-11-18T15:00")),
        )
        eventService.delete(owner.id!!, event.id, versionOf(event.id))
        em.flush()

        // when
        categoryService.delete(owner.id!!, category.id!!)
        em.flush()
        em.clear()
        val restored = eventService.restore(owner.id!!, event.id)

        // then
        assertNull(restored.categoryId)
        assertEquals(3, restored.version) // 휴지통 이동 +1, 카테고리 삭제 +1, 복원 +1
    }

    // ===== 자동 삭제 =====

    @Test
    fun `자동 삭제는 만료된 휴지통 일정만 딸린 줄까지 지우고 만료 전 일정은 그대로 둔다`() {
        // given
        val expired = createSingle("만료")
        attachChildren(expired)
        val fresh = createSingle("만료 전")
        val live = createSingle("휴지통 아님")
        eventService.delete(owner.id!!, expired.id, versionOf(expired.id))
        eventService.delete(owner.id!!, fresh.id, versionOf(fresh.id))
        expire(expired.id)
        val cutoff = Instant.now().minus(EventService.TRASH_RETENTION)

        // when
        val ids = eventService.findExpiredTrashIds(cutoff)
        val results = listOf(expired.id, fresh.id, live.id).map { eventService.purgeExpired(it, cutoff) }
        em.flush()
        em.clear()

        // then
        assertTrue(expired.id in ids)
        assertTrue(fresh.id !in ids && live.id !in ids)
        assertEquals(listOf(true, false, false), results)
        assertTrue(eventRepository.findById(expired.id).isEmpty)
        assertEquals(listOf(0, 0, 0), childCounts(expired.id))
        assertNotNull(eventRepository.findById(fresh.id).get().deletedAt)
        assertTrue(eventRepository.existsById(live.id))
    }

    @Test
    fun `id를 고른 뒤 복원된 일정은 자동 삭제가 건너뛴다`() {
        // given: 고를 때 기준을 조금 뒤로 잡아 방금 지운 일정도 대상에 들게 한다
        val event = createSingle()
        eventService.delete(owner.id!!, event.id, versionOf(event.id))
        val cutoff = Instant.now().plusSeconds(60)
        val ids = eventService.findExpiredTrashIds(cutoff)
        eventService.restore(owner.id!!, event.id)

        // when
        val purged = eventService.purgeExpired(event.id, cutoff)

        // then
        assertTrue(event.id in ids)
        assertEquals(false, purged)
        assertNull(reload(event.id).deletedAt)
    }

    @Test
    fun `만료된 휴지통 회차는 자동 정리가 DELETED 줄을 남기고 내용과 휴지통 칸을 비운다`() {
        // given: 바꿔 둔 회차(만료), 그냥 회차(만료 전), 휴지통 시리즈의 회차(만료)
        val event = createWeekly()
        moveOccurrence(event, "2026-11-23T08:00", "2026-11-25T10:00", "2026-11-25T11:00", 0)
        eventService.delete(owner.id!!, event.id, versionOf(event.id), RecurrenceScope.THIS, kst("2026-11-23T08:00"))
        eventService.delete(owner.id!!, event.id, versionOf(event.id), RecurrenceScope.THIS, kst("2026-11-30T08:00"))
        expireOccurrence(event.id, kst("2026-11-23T08:00"))
        val series = createWeekly()
        eventService.delete(owner.id!!, series.id, versionOf(series.id), RecurrenceScope.THIS, kst("2026-11-23T08:00"))
        eventService.delete(owner.id!!, series.id, versionOf(series.id), RecurrenceScope.ALL)
        expireOccurrence(series.id, kst("2026-11-23T08:00"))
        val cutoff = Instant.now().minus(EventService.TRASH_RETENTION)
        val expiredId = requireNotNull(exceptionOf(event.id, kst("2026-11-23T08:00"))?.id)
        val freshId = requireNotNull(exceptionOf(event.id, kst("2026-11-30T08:00"))?.id)
        val seriesId = requireNotNull(exceptionOf(series.id, kst("2026-11-23T08:00"))?.id)

        // when
        val targets = eventService.findExpiredTrashedOccurrences(cutoff)
        val results = listOf(expiredId to event.id, freshId to event.id, seriesId to series.id)
            .map { (exceptionId, eventId) -> eventService.purgeExpiredOccurrence(exceptionId, eventId, cutoff) }

        // then
        assertEquals(setOf(expiredId, seriesId), targets.map { it.exceptionId }.toSet())
        assertEquals(listOf(true, false, true), results)
        for (cleared in listOf(reloadException(event.id, kst("2026-11-23T08:00")), reloadException(series.id, kst("2026-11-23T08:00")))) {
            val exception = assertNotNull(cleared)
            assertEquals(DELETED, exception.type)
            assertNull(exception.deletedAt)
            assertNull(exception.deletedBy)
            assertNull(exception.title)
            assertNull(exception.description)
            assertNull(exception.location)
            assertNull(exception.startAt)
            assertNull(exception.endAt)
        }
        assertNotNull(reloadException(event.id, kst("2026-11-30T08:00"))?.deletedAt)
        // 비운 회차는 계속 안 보이고 만료 전 회차만 휴지통에 남는다
        assertEquals(listOf("2026-11-15T23:00:00Z"), rangeStarts())
        assertEquals(listOf(kst("2026-11-30T08:00").toInstant()), eventService.findTrash(owner.id!!, calendar.id!!).mapNotNull { it.occurrenceStart })
    }

    @Test
    fun `대상을 고른 뒤 복원된 회차는 자동 정리가 건너뛴다`() {
        // given: 고를 때 기준을 조금 뒤로 잡아 방금 지운 회차도 대상에 들게 한다
        val event = createWeekly()
        moveOccurrence(event, "2026-11-23T08:00", "2026-11-25T10:00", "2026-11-25T11:00", 0)
        eventService.delete(owner.id!!, event.id, versionOf(event.id), RecurrenceScope.THIS, kst("2026-11-23T08:00"))
        val cutoff = Instant.now().plusSeconds(60)
        val target = eventService.findExpiredTrashedOccurrences(cutoff).single()
        eventService.restore(owner.id!!, event.id, kst("2026-11-23T08:00"))

        // when
        val cleared = eventService.purgeExpiredOccurrence(target.exceptionId, target.eventId, cutoff)

        // then
        assertEquals(false, cleared)
        val exception = assertNotNull(reloadException(event.id, kst("2026-11-23T08:00")))
        assertEquals(MODIFIED, exception.type)
        assertEquals("바꾼 회차", exception.title)
    }

    @Test
    fun `스케줄러는 만료된 일정을 지우고 만료된 회차를 비운다`() {
        // given
        val single = createSingle()
        eventService.delete(owner.id!!, single.id, versionOf(single.id))
        expire(single.id)
        val weekly = createWeekly()
        eventService.delete(owner.id!!, weekly.id, versionOf(weekly.id), RecurrenceScope.THIS, kst("2026-11-23T08:00"))
        expireOccurrence(weekly.id, kst("2026-11-23T08:00"))

        // when: 스케줄러를 직접 만들어 돌린다 (테스트 설정에서는 빈이 없다)
        EventTrashPurgeScheduler(eventService).purge()

        // then
        em.flush()
        em.clear()
        assertTrue(eventRepository.findById(single.id).isEmpty)
        val exception = assertNotNull(exceptionOf(weekly.id, kst("2026-11-23T08:00")))
        assertEquals(DELETED, exception.type)
        assertNull(exception.deletedAt)
        assertEquals(listOf("2026-11-15T23:00:00Z", "2026-11-29T23:00:00Z"), rangeStarts())
    }

    // ===== 삭제 version =====

    // 삭제가 409로 막혔을 때: 일정·딸린 줄·이력·신호(캘린더·조율방)가 모두 그대로인지
    private fun assertUntouched(eventId: Long, version: Long, children: List<Int>, histories: Int) {
        val saved = reload(eventId)
        assertNull(saved.deletedAt)
        assertEquals(version, saved.version)
        assertEquals(children, childCounts(eventId))
        assertEquals(histories, eventHistoryRepository.findAllByEventIdOrderByIdAsc(eventId).size)
        assertEquals(0, events.stream(CalendarChangedEvent::class.java).count())
        assertEquals(0, events.stream(RoomSignal::class.java).count())
    }

    @Test
    fun `다른 곳에서 먼저 고친 뒤 옛 version으로 지우면 409이고 일정·숨김·공유·이력·신호가 그대로다`() {
        // given: 숨김·공유를 달고, 다른 곳에서 고쳐 version이 1이 된다
        val event = createSingle()
        attachChildren(event)
        eventService.update(editor.id!!, event.id, updateRequest(version = event.version))
        val histories = eventHistoryRepository.findAllByEventIdOrderByIdAsc(event.id).size
        events.clear()

        // when, then
        assertErrorCode(ErrorCode.EVENT_VERSION_CONFLICT) { eventService.delete(owner.id!!, event.id, event.version) }
        assertUntouched(event.id, version = 1, children = listOf(1, 0, 1), histories = histories)
    }

    @Test
    fun `지금 version으로 지우면 고친 뒤에도 휴지통으로 옮겨진다`() {
        // given
        val event = createSingle()
        val updated = eventService.update(editor.id!!, event.id, updateRequest(version = event.version))

        // when
        eventService.delete(owner.id!!, event.id, updated.version)

        // then
        assertNotNull(reload(event.id).deletedAt)
    }

    @Test
    fun `다른 사람이 반복을 푼 뒤 옛 version으로 이 일정만 삭제하면 409이고 일정은 휴지통에 가지 않는다`() {
        // given: 상세 창을 연 사이 편집자가 반복을 푼다 (rrule 없이 모든 일정 수정)
        val event = createWeekly()
        eventService.update(
            editor.id!!, event.id, updateRequest(version = event.version, start = "2026-11-16T08:00", end = "2026-11-16T09:00"),
            RecurrenceScope.ALL,
        )
        val histories = eventHistoryRepository.findAllByEventIdOrderByIdAsc(event.id).size
        events.clear()

        // when, then: 옛 창의 "이 일정만 삭제"가 일정 전체를 휴지통으로 보내지 않는다
        assertErrorCode(ErrorCode.EVENT_VERSION_CONFLICT) {
            eventService.delete(owner.id!!, event.id, event.version, RecurrenceScope.THIS, kst("2026-11-23T08:00"))
        }
        assertUntouched(event.id, version = 1, children = listOf(0, 0, 0), histories = histories)
        assertNull(reload(event.id).rrule)
    }

    @Test
    fun `다른 회차를 이 일정만 수정해 시리즈 version이 오른 뒤 옛 version으로 지우면 범위와 상관없이 409다`() {
        // 범위 이름 to (범위, 회차)
        val cases = listOf(
            "이 일정만" to (RecurrenceScope.THIS to kst("2026-11-23T08:00")),
            "두 번째 회차부터" to (RecurrenceScope.THIS_AND_FOLLOWING to kst("2026-11-23T08:00")),
            "첫 회차부터" to (RecurrenceScope.THIS_AND_FOLLOWING to kst("2026-11-16T08:00")),
            "모든 일정" to (RecurrenceScope.ALL to null),
        )

        cases.forEach { (name, scopeAndOccurrence) ->
            // given: 11/30 회차만 옮겨 시리즈 version이 1이 된다
            val event = createWeekly()
            moveOccurrence(event, "2026-11-30T08:00", "2026-11-30T10:00", "2026-11-30T11:00", version = event.version)
            val histories = eventHistoryRepository.findAllByEventIdOrderByIdAsc(event.id).size
            events.clear()

            // when
            val e = assertThrows<BusinessException> {
                eventService.delete(owner.id!!, event.id, event.version, scopeAndOccurrence.first, scopeAndOccurrence.second)
            }

            // then: 옮긴 회차 예외 하나만 남고 반복 규칙도 그대로
            assertEquals(ErrorCode.EVENT_VERSION_CONFLICT, e.errorCode, name)
            assertUntouched(event.id, version = 1, children = listOf(0, 1, 0), histories = histories)
            assertEquals("FREQ=WEEKLY;BYDAY=MO", reload(event.id).rrule, name)
        }
    }
}

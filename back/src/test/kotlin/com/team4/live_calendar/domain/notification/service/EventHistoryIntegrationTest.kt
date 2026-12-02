package com.team4.live_calendar.domain.notification.service

import com.team4.live_calendar.domain.calendar.entity.Calendar
import com.team4.live_calendar.domain.calendar.entity.CalendarGroup
import com.team4.live_calendar.domain.calendar.entity.CalendarRole
import com.team4.live_calendar.domain.calendar.entity.Subscribe
import com.team4.live_calendar.domain.event.dto.EventCreateRequest
import com.team4.live_calendar.domain.event.dto.EventUpdateRequest
import com.team4.live_calendar.domain.event.dto.RecurrenceScope
import com.team4.live_calendar.domain.event.repository.EventRepository
import com.team4.live_calendar.domain.event.service.EventService
import com.team4.live_calendar.domain.notification.entity.EventHistoryActionType
import com.team4.live_calendar.domain.notification.entity.EventHistoryTargetType
import com.team4.live_calendar.domain.notification.entity.NotificationOutboxStatus
import com.team4.live_calendar.domain.notification.repository.EventHistoryRepository
import com.team4.live_calendar.domain.notification.entity.NotificationType
import com.team4.live_calendar.domain.notification.repository.NotificationOutboxRepository
import com.team4.live_calendar.domain.notification.repository.NotificationRepository
import com.team4.live_calendar.domain.user.entity.User
import jakarta.persistence.EntityManager
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.OffsetDateTime
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@SpringBootTest
@Transactional
class EventHistoryIntegrationTest(
    @Autowired private val eventService: EventService,
    @Autowired private val eventRepository: EventRepository,
    @Autowired private val eventHistoryRepository: EventHistoryRepository,
    @Autowired private val outboxRepository: NotificationOutboxRepository,
    @Autowired private val entityManager: EntityManager,
    @Autowired private val outboxProcessor: NotificationOutboxProcessor,
    @Autowired private val notificationRepository: NotificationRepository,
) {

    // 지금 저장된 일정의 version (삭제는 상세 창을 열 때 받은 version을 보낸다)
    private fun versionOf(eventId: Long): Long = eventRepository.findById(eventId).get().version
    private lateinit var actor: User
    private lateinit var calendar: Calendar

    @BeforeEach
    fun setUp() {
        actor = persist(User.signUp("history-actor@mail.com", "{bcrypt}hash", "작성자"))
        calendar = persist(Calendar.create("이력 테스트", null, null))
        val group = persist(CalendarGroup.create(actor, "내 캘린더", null))
        persist(Subscribe.create(actor, group, calendar, CalendarRole.OWNER, null))
    }

    @Test
    fun `일정 생성 수정 삭제마다 스냅샷과 Outbox가 함께 쌓인다`() {
        val created = eventService.create(checkNotNull(actor.id), createRequest())
        val updated = eventService.update(checkNotNull(actor.id), created.id, updateRequest(version = created.version))
        eventService.delete(checkNotNull(actor.id), updated.id, versionOf(updated.id))

        entityManager.flush()
        val histories = eventHistoryRepository.findAllByEventIdOrderByIdAsc(created.id)
        val outboxes = outboxRepository.findAllByEventId(created.id)

        assertEquals(
            listOf(EventHistoryActionType.CREATE, EventHistoryActionType.UPDATE, EventHistoryActionType.DELETE),
            histories.map { it.actionType },
        )
        assertEquals(listOf("회의", "변경된 회의", "변경된 회의"), histories.map { it.eventTitle })
        assertEquals("회의", histories.first().afterData?.get("title"))
        assertEquals("회의", histories[1].beforeData?.get("title"))
        assertEquals("변경된 회의", histories[1].afterData?.get("title"))
        assertEquals("변경된 회의", histories.last().beforeData?.get("title"))
        assertEquals(histories.map { it.id }, outboxes.map { it.history.id })
        assertTrue(outboxes.all { it.status == NotificationOutboxStatus.PENDING })
    }

    @Test
    fun `반복 일정의 특정 회차 변경 이력은 예외 대상으로 기록된다`() {
        val created = eventService.create(checkNotNull(actor.id), createRequest("FREQ=WEEKLY;BYDAY=MO"))
        val occurrence = OffsetDateTime.parse("2026-11-23T08:00:00+09:00")

        eventService.update(
            checkNotNull(actor.id),
            created.id,
            updateRequest("FREQ=WEEKLY;BYDAY=MO", created.version),
            RecurrenceScope.THIS,
            occurrence,
        )

        entityManager.flush()
        val histories = eventHistoryRepository.findAllByEventIdOrderByIdAsc(created.id)
        val history = histories.lastOrNull()

        assertNotNull(history)
        assertEquals(EventHistoryTargetType.EVENT_EXCEPTION, history.targetType)
        assertEquals(EventHistoryActionType.UPDATE, history.actionType)
        assertEquals(occurrence.toInstant(), history.recurrenceId)
        assertEquals("회의", history.beforeData?.get("title"))
        assertEquals("변경된 회의", history.afterData?.get("title"))
        assertEquals(2, outboxRepository.findAllByEventId(created.id).size)
    }

    // ===== 반복 일정 범위별 이력·알림 =====

    private val weekly = "FREQ=WEEKLY;BYDAY=MO"
    private val secondOccurrence = OffsetDateTime.parse("2026-11-23T08:00:00+09:00")

    private fun historiesOf(eventId: Long) = eventHistoryRepository.findAllByEventIdOrderByIdAsc(eventId)

    // 받는 사람을 붙이고 outbox를 처리해 그 사람이 받은 알림 종류
    private fun notifiedTypes(historyId: Long): List<NotificationType> {
        val recipient = persist(User.signUp("history-recipient@mail.com", "{bcrypt}hash", "수신자"))
        persist(Subscribe.create(recipient, persist(CalendarGroup.create(recipient, "받는 그룹", null)), calendar, CalendarRole.SUBSCRIBER, null))
        val outbox = outboxRepository.findAll().single { it.history.id == historyId }
        outbox.markProcessing(Instant.now())
        entityManager.flush()
        entityManager.clear()
        outboxProcessor.process(checkNotNull(outbox.id))
        entityManager.flush()
        return notificationRepository.findAllByUserIdOrderByCreatedAtDesc(checkNotNull(recipient.id), org.springframework.data.domain.PageRequest.of(0, 10))
            .content.map { it.type }
    }

    @Test
    fun `이후 삭제는 그 회차의 삭제 이력 하나로 남고 일정 삭제 알림이 된다`() {
        // given
        val created = eventService.create(checkNotNull(actor.id), createRequest(weekly))

        // when: 11/23 회차부터 지운다
        eventService.delete(checkNotNull(actor.id), created.id, versionOf(created.id), RecurrenceScope.THIS_AND_FOLLOWING, secondOccurrence)
        entityManager.flush()

        // then
        val history = historiesOf(created.id).drop(1).single()
        assertEquals(EventHistoryActionType.DELETE, history.actionType)
        assertEquals(EventHistoryTargetType.EVENT, history.targetType)
        assertEquals(secondOccurrence.toInstant(), history.recurrenceId)
        assertEquals("회의", history.eventTitle)
        assertEquals(2, outboxRepository.findAllByEventId(created.id).size)
        assertEquals(listOf(NotificationType.EVENT_DELETED), notifiedTypes(checkNotNull(history.id)))
    }

    @Test
    fun `이후 수정은 원래 일정의 수정 이력 하나만 남고 제목은 새 제목이다`() {
        // given
        val created = eventService.create(checkNotNull(actor.id), createRequest(weekly))

        // when: 11/23 회차부터 10시로 옮기고 제목을 바꾼다
        val newEvent = eventService.update(
            checkNotNull(actor.id), created.id,
            followingRequest(versionOf(created.id)), RecurrenceScope.THIS_AND_FOLLOWING, secondOccurrence,
        )
        entityManager.flush()

        // then: 원래 일정은 생성·수정 이력 2개, 새 일정은 이력·알림이 없다
        val history = historiesOf(created.id).drop(1).single()
        assertEquals(EventHistoryActionType.UPDATE, history.actionType)
        assertEquals(secondOccurrence.toInstant(), history.recurrenceId)
        assertEquals("새 회의", history.eventTitle)
        assertTrue(historiesOf(newEvent.id).isEmpty())
        assertTrue(outboxRepository.findAllByEventId(newEvent.id).isEmpty())
        assertEquals(2, outboxRepository.findAllByEventId(created.id).size)
    }

    @Test
    fun `이 일정만 수정·삭제 알림 제목은 그 회차의 제목이다`() {
        // given
        val created = eventService.create(checkNotNull(actor.id), createRequest(weekly))
        val thirdOccurrence = OffsetDateTime.parse("2026-11-30T08:00:00+09:00")

        // when: 11/23 회차만 제목을 바꾸고 지운다, 11/30 회차는 그대로 지운다
        eventService.update(checkNotNull(actor.id), created.id, updateRequest(weekly, versionOf(created.id)), RecurrenceScope.THIS, secondOccurrence)
        eventService.delete(checkNotNull(actor.id), created.id, versionOf(created.id), RecurrenceScope.THIS, secondOccurrence)
        eventService.delete(checkNotNull(actor.id), created.id, versionOf(created.id), RecurrenceScope.THIS, thirdOccurrence)
        entityManager.flush()

        // then
        val histories = historiesOf(created.id).drop(1)
        assertEquals(
            listOf(EventHistoryActionType.UPDATE, EventHistoryActionType.DELETE, EventHistoryActionType.DELETE),
            histories.map { it.actionType },
        )
        assertEquals(listOf("변경된 회의", "변경된 회의", "회의"), histories.map { it.eventTitle })
        assertTrue(histories.all { it.targetType == EventHistoryTargetType.EVENT_EXCEPTION })
    }

    @Test
    fun `반복 일정 전체 수정·삭제 이력은 지금처럼 시리즈 제목으로 남는다`() {
        // given
        val created = eventService.create(checkNotNull(actor.id), createRequest(weekly))

        // when
        eventService.update(checkNotNull(actor.id), created.id, updateRequest(weekly, versionOf(created.id)), RecurrenceScope.ALL)
        eventService.delete(checkNotNull(actor.id), created.id, versionOf(created.id), RecurrenceScope.ALL)
        entityManager.flush()

        // then
        val histories = historiesOf(created.id)
        assertEquals(
            listOf(EventHistoryActionType.CREATE, EventHistoryActionType.UPDATE, EventHistoryActionType.DELETE),
            histories.map { it.actionType },
        )
        assertEquals(listOf("회의", "변경된 회의", "변경된 회의"), histories.map { it.eventTitle })
        assertEquals(3, outboxRepository.findAllByEventId(created.id).size)
    }

    private fun followingRequest(version: Long) = EventUpdateRequest(
        null,
        "새 회의",
        null,
        null,
        false,
        OffsetDateTime.parse("2026-11-23T10:00:00+09:00"),
        OffsetDateTime.parse("2026-11-23T11:00:00+09:00"),
        null,
        null,
        "Asia/Seoul",
        weekly,
        version,
    )

    private fun createRequest(rrule: String? = null) = EventCreateRequest(
        checkNotNull(calendar.id),
        null,
        "회의",
        "설명",
        "회의실",
        false,
        OffsetDateTime.parse("2026-11-16T08:00:00+09:00"),
        OffsetDateTime.parse("2026-11-16T09:00:00+09:00"),
        null,
        null,
        rrule?.let { "Asia/Seoul" },
        rrule,
    )

    private fun updateRequest(rrule: String? = null, version: Long) = EventUpdateRequest(
        null,
        "변경된 회의",
        "변경된 설명",
        "회의실 2",
        false,
        OffsetDateTime.parse("2026-11-16T10:00:00+09:00"),
        OffsetDateTime.parse("2026-11-16T11:00:00+09:00"),
        null,
        null,
        rrule?.let { "Asia/Seoul" },
        rrule,
        version,
    )

    private fun <T : Any> persist(entity: T): T = entity.also { entityManager.persist(it) }
}

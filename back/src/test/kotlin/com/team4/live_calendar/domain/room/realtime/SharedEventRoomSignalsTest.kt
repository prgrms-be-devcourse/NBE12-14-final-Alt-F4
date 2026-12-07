package com.team4.live_calendar.domain.room.realtime

import com.team4.live_calendar.domain.calendar.dto.CalendarDisplayRequest
import com.team4.live_calendar.domain.calendar.dto.CalendarInviteLinkAcceptRequest
import com.team4.live_calendar.domain.calendar.dto.CalendarInviteLinkCreateRequest
import com.team4.live_calendar.domain.calendar.dto.CalendarMemberInvitationAcceptRequest
import com.team4.live_calendar.domain.calendar.dto.CalendarMemberInvitationCreateRequest
import com.team4.live_calendar.domain.calendar.dto.CalendarUpdateRequest
import com.team4.live_calendar.domain.calendar.dto.SubscribeBatchRequest
import com.team4.live_calendar.domain.calendar.entity.Calendar
import com.team4.live_calendar.domain.calendar.entity.CalendarGroup
import com.team4.live_calendar.domain.calendar.entity.CalendarRole
import com.team4.live_calendar.domain.calendar.entity.Subscribe
import com.team4.live_calendar.domain.calendar.service.CalendarInviteLinkService
import com.team4.live_calendar.domain.calendar.service.CalendarMemberInvitationService
import com.team4.live_calendar.domain.calendar.service.CalendarService
import com.team4.live_calendar.domain.calendar.service.SubscribeService
import com.team4.live_calendar.domain.category.dto.CategoryCreateRequest
import com.team4.live_calendar.domain.category.dto.CategoryUpdateRequest
import com.team4.live_calendar.domain.category.service.CategoryService
import com.team4.live_calendar.domain.event.dto.EventCreateRequest
import com.team4.live_calendar.domain.event.dto.EventUpdateRequest
import com.team4.live_calendar.domain.event.dto.RecurrenceScope
import com.team4.live_calendar.domain.event.entity.Event
import com.team4.live_calendar.domain.event.service.EventService
import com.team4.live_calendar.domain.room.dto.RoomCreateRequest
import com.team4.live_calendar.domain.room.dto.RoomDetailResponse
import com.team4.live_calendar.domain.room.dto.RoomEventRequest
import com.team4.live_calendar.domain.room.dto.RoomEventUpdateRequest
import com.team4.live_calendar.domain.room.dto.SharedEventCreateRequest
import com.team4.live_calendar.domain.room.entity.RoomMember
import com.team4.live_calendar.domain.room.entity.SchedulingRoom
import com.team4.live_calendar.domain.room.repository.RoomMemberRepository
import com.team4.live_calendar.domain.room.service.RoomEventService
import com.team4.live_calendar.domain.room.service.RoomMembership
import com.team4.live_calendar.domain.room.service.RoomService
import com.team4.live_calendar.domain.room.service.RoomSharedEventService
import com.team4.live_calendar.domain.share.entity.ShareCalendarConnection
import com.team4.live_calendar.domain.share.entity.ShareInfo
import com.team4.live_calendar.domain.user.entity.User
import com.team4.live_calendar.global.exception.BusinessException
import com.team4.live_calendar.global.exception.ErrorCode
import com.team4.live_calendar.global.idempotency.IdempotencyService
import com.team4.live_calendar.global.publicid.PublicIdKind
import com.team4.live_calendar.global.publicid.PublicIds
import com.team4.live_calendar.global.publicid.code
import jakarta.persistence.EntityManager
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import kotlin.test.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.patch
import org.springframework.transaction.annotation.Transactional

// 원본 일정·캘린더·이용 관계가 바뀌면 그 일정을 공유한 조율방에 SHARED_EVENTS_CHANGED를 발행하는지 본다
// 방 코드별로 센다 (실제 전송은 RoomSyncStompTest)
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@RecordApplicationEvents
class SharedEventRoomSignalsTest(
    @Autowired private val roomService: RoomService,
    @Autowired private val roomMembership: RoomMembership,
    @Autowired private val roomSharedEventService: RoomSharedEventService,
    @Autowired private val roomEventService: RoomEventService,
    @Autowired private val roomMemberRepository: RoomMemberRepository,
    @Autowired private val eventService: EventService,
    @Autowired private val calendarService: CalendarService,
    @Autowired private val categoryService: CategoryService,
    @Autowired private val subscribeService: SubscribeService,
    @Autowired private val calendarInviteLinkService: CalendarInviteLinkService,
    @Autowired private val calendarMemberInvitationService: CalendarMemberInvitationService,
    @Autowired private val publicIds: PublicIds,
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val em: EntityManager,
) {

    // 생성자 주입은 안 된다 (테스트 인스턴스를 만든 뒤에 등록된다)
    @Autowired
    lateinit var events: ApplicationEvents

    private lateinit var owner: User
    private lateinit var guest: User
    private lateinit var ownerGroup: CalendarGroup
    private lateinit var guestGroup: CalendarGroup
    private lateinit var guestCalendar: Calendar

    // 셋 다 방장 owner, 참여자 guest
    private lateinit var roomA: RoomDetailResponse
    private lateinit var roomB: RoomDetailResponse
    private lateinit var roomC: RoomDetailResponse

    @BeforeEach
    fun setUp() {
        owner = persist(User.signUp("owner@mail.com", "{bcrypt}hash", "방장"))
        guest = persist(User.signUp("guest@mail.com", "{bcrypt}hash", "손님"))
        ownerGroup = persist(CalendarGroup.create(owner, "모임", null))
        guestGroup = persist(CalendarGroup.create(guest, "내 캘린더", null))
        guestCalendar = persist(Calendar.create("회사", null, null))
        persist(Subscribe.create(guest, guestGroup, guestCalendar, CalendarRole.OWNER, null))
        roomA = createRoom("방 A")
        roomB = createRoom("방 B")
        roomC = createRoom("방 C")
        events.clear()
    }

    private fun <T : Any> persist(entity: T): T = entity.also { em.persist(it) }

    private fun createRoom(name: String): RoomDetailResponse =
        roomService.create(
            requireNotNull(owner.id),
            RoomCreateRequest(
                name = name,
                startDate = LocalDate.parse("2026-11-23"),
                endDate = LocalDate.parse("2026-11-30"),
                dailyStartTime = LocalTime.parse("09:00"),
                dailyEndTime = LocalTime.parse("18:00"),
                timezone = "Asia/Seoul",
                groupId = requireNotNull(ownerGroup.id),
            ),
        ).also { roomMembership.join(roomEntity(it), guest, guestGroup) }

    private fun roomEntity(room: RoomDetailResponse): SchedulingRoom =
        em.find(SchedulingRoom::class.java, room.id)

    // 그 방에 발행된 공유 일정 신호 수
    private fun sharedSignals(room: RoomDetailResponse): Long =
        events.stream(RoomSignal::class.java)
            .filter { it.roomId == code(PublicIdKind.ROOM, room.id) && it.type == RoomSignalType.SHARED_EVENTS_CHANGED }
            .count()

    private fun assertSignals(expected: Map<RoomDetailResponse, Long>) {
        assertEquals(expected.mapKeys { it.key.id }, expected.keys.associate { it.id to sharedSignals(it) })
    }

    private fun kst(dateTime: String) = OffsetDateTime.parse("${dateTime}:00+09:00")

    // 삭제에 보낼 지금 version (삭제는 version이 필수)
    private fun versionOf(eventId: Long): Long = em.find(Event::class.java, eventId).version

    private fun guestEvent(rrule: String? = null): Long =
        eventService.create(
            requireNotNull(guest.id),
            EventCreateRequest(
                calendarId = requireNotNull(guestCalendar.id), categoryId = null, title = "회의", description = null, location = null,
                startAt = kst("2026-11-24T10:00"), endAt = kst("2026-11-24T11:00"),
                timezone = rrule?.let { "Asia/Seoul" }, rrule = rrule,
            ),
        ).id

    private fun share(room: RoomDetailResponse, eventId: Long, user: User = guest) {
        roomSharedEventService.share(requireNotNull(user.id), room.id, SharedEventCreateRequest(listOf(eventId)))
    }

    private fun version(eventId: Long): Long {
        em.flush()
        return em.find(Event::class.java, eventId).version
    }

    private fun update(eventId: Long, start: String, end: String, rrule: String? = null, scope: RecurrenceScope? = null, occurrence: String? = null) =
        eventService.update(
            requireNotNull(guest.id), eventId,
            EventUpdateRequest(
                categoryId = null, title = "회의", description = null, location = null,
                startAt = kst(start), endAt = kst(end), timezone = rrule?.let { "Asia/Seoul" }, rrule = rrule, version = version(eventId),
            ),
            scope, occurrence?.let(::kst),
        )

    // 방 A 확정 일정 (방 A 공통 캘린더, 참여자는 VIEWER)
    private fun confirmInA(): Long =
        roomEventService.confirm(
            requireNotNull(guest.id), roomA.id,
            RoomEventRequest("저녁 약속", kst("2026-11-25T14:00"), kst("2026-11-25T15:00")),
        ).id

    // ===== 일정 =====

    @Test
    fun `공유한 일정을 고치면 공유한 방에만 한 번 보낸다`() {
        // given
        val eventId = guestEvent()
        share(roomA, eventId)
        events.clear()

        // when
        update(eventId, "2026-11-24T13:00", "2026-11-24T14:00")

        // then
        assertSignals(mapOf(roomA to 1L, roomB to 0L, roomC to 0L))
    }

    @Test
    fun `반복 일정은 이 일정만·이후·모든 일정 수정마다 공유한 방에 한 번씩 보낸다`() {
        // given: 11/24부터 매일 10~11시
        val rrule = "FREQ=DAILY;COUNT=5"
        val eventId = guestEvent(rrule)
        share(roomA, eventId)

        // when·then: 이 일정만 (11/25 회차)
        events.clear()
        update(eventId, "2026-11-25T12:00", "2026-11-25T13:00", scope = RecurrenceScope.THIS, occurrence = "2026-11-25T10:00")
        assertSignals(mapOf(roomA to 1L, roomB to 0L))

        // when·then: 모든 일정
        events.clear()
        update(eventId, "2026-11-24T09:00", "2026-11-24T10:00", rrule = rrule, scope = RecurrenceScope.ALL)
        assertSignals(mapOf(roomA to 1L, roomB to 0L))

        // when·then: 이 일정과 이후 (11/26 회차부터, 공유는 새 일정으로 복사된다)
        events.clear()
        update(eventId, "2026-11-26T15:00", "2026-11-26T16:00", rrule = "FREQ=DAILY;COUNT=2", scope = RecurrenceScope.THIS_AND_FOLLOWING, occurrence = "2026-11-26T09:00")
        assertSignals(mapOf(roomA to 1L, roomB to 0L))
    }

    @Test
    fun `공유한 일정을 휴지통으로 옮기고 복원하면 공유한 방에 한 번씩 보낸다`() {
        // given
        val eventId = guestEvent()
        share(roomA, eventId)

        // when·then: 휴지통 (공유 줄은 남고 조회에서만 빠진다)
        events.clear()
        eventService.delete(requireNotNull(guest.id), eventId, versionOf(eventId))
        assertSignals(mapOf(roomA to 1L, roomB to 0L))

        // when·then: 복원
        events.clear()
        eventService.restore(requireNotNull(guest.id), eventId)
        assertSignals(mapOf(roomA to 1L, roomB to 0L))
    }

    @Test
    fun `같은 일정을 두 방에 공유하면 두 방 모두에 보낸다`() {
        // given
        val eventId = guestEvent()
        share(roomA, eventId)
        share(roomB, eventId)
        events.clear()

        // when
        update(eventId, "2026-11-24T13:00", "2026-11-24T14:00")

        // then
        assertSignals(mapOf(roomA to 1L, roomB to 1L, roomC to 0L))
    }

    @Test
    fun `방 A 확정 일정을 방 B에 공유하면 방 A에서 고치고 취소할 때 방 B에도 보낸다`() {
        // given
        val eventId = confirmInA()
        share(roomB, eventId)

        // when·then: 수정
        events.clear()
        val updated = roomEventService.update(
            requireNotNull(owner.id), roomA.id, eventId,
            RoomEventUpdateRequest("저녁 약속", kst("2026-11-26T14:00"), kst("2026-11-26T15:00"), version(eventId)),
        )
        assertSignals(mapOf(roomB to 1L, roomC to 0L))

        // when·then: 취소
        events.clear()
        eventService.hide(requireNotNull(guest.id), eventId)
        events.clear()
        roomEventService.cancel(requireNotNull(owner.id), roomA.id, updated.id)
        assertSignals(mapOf(roomB to 1L, roomC to 0L))
        em.flush()
        em.clear()
        assertEquals(null, em.find(Event::class.java, eventId))
        assertEquals(0L, em.createQuery("select count(s) from RoomSharedEvent s where s.event.id = :id", Long::class.javaObjectType).setParameter("id", eventId).singleResult.toLong())
        assertEquals(0L, em.createQuery("select count(o) from EventOption o where o.event.id = :id", Long::class.javaObjectType).setParameter("id", eventId).singleResult.toLong())
        assertEquals(1L, em.createQuery("select count(h) from EventHistory h where h.eventId = :id and h.actionType = :action", Long::class.javaObjectType)
            .setParameter("id", eventId).setParameter("action", com.team4.live_calendar.domain.notification.entity.EventHistoryActionType.DELETE).singleResult.toLong())
    }

    @Test
    fun `나간 참여자의 공유와 삭제된 방에는 보내지 않는다`() {
        // given: 세 방에 공유. 방 B는 참여 행만 나간 상태(공유 줄이 남은 경우), 방 C는 삭제
        val eventId = guestEvent()
        share(roomA, eventId)
        share(roomB, eventId)
        share(roomC, eventId)
        val memberInB: RoomMember = requireNotNull(
            roomMemberRepository.findByRoomIdAndUserId(roomB.id, requireNotNull(guest.id)),
        )
        memberInB.leave(Instant.now())
        roomService.delete(requireNotNull(owner.id), roomC.id)
        events.clear()

        // when
        update(eventId, "2026-11-24T13:00", "2026-11-24T14:00")

        // then
        assertSignals(mapOf(roomA to 1L, roomB to 0L, roomC to 0L))
    }

    @Test
    fun `같은 Idempotency-Key로 다시 보낸 수정은 신호를 더 보내지 않는다`() {
        // given
        val eventId = guestEvent()
        share(roomA, eventId)
        val json = """
            {"title": "회의", "startAt": "2026-11-24T13:00:00+09:00", "endAt": "2026-11-24T14:00:00+09:00", "version": ${version(eventId)}}
        """
        events.clear()

        // when
        repeat(2) {
            mockMvc.patch("/api/v1/events/${code(PublicIdKind.EVENT, eventId)}") {
                with(authentication(UsernamePasswordAuthenticationToken(guest.id.toString(), null, emptyList())))
                header(IdempotencyService.HEADER, "same-key")
                contentType = MediaType.APPLICATION_JSON
                content = json
            }.andExpect { status { isOk() } }
        }

        // then
        assertSignals(mapOf(roomA to 1L))
    }

    // ===== 캘린더 =====

    @Test
    fun `캘린더를 지우면 그 캘린더 일정을 공유한 방에 보낸다`() {
        // given
        share(roomA, guestEvent())
        events.clear()

        // when
        calendarService.delete(requireNotNull(guest.id), requireNotNull(guestCalendar.id))

        // then
        assertSignals(mapOf(roomA to 1L, roomB to 0L))
    }

    @Test
    fun `조율방이 쓰는 캘린더 삭제는 409로 막히고 보내지 않는다`() {
        // given: 방 A 확정 일정을 방 B에 공유. 방 A 공통 캘린더에 OWNER가 있다고 둔다 (평소에는 모두 VIEWER라 403)
        share(roomB, confirmInA())
        val stranger = persist(User.signUp("stranger@mail.com", "{bcrypt}hash", "남"))
        val strangerGroup = persist(CalendarGroup.create(stranger, "그룹", null))
        persist(Subscribe.create(stranger, strangerGroup, roomEntity(roomA).requireCalendar(), CalendarRole.OWNER, null))
        events.clear()

        // when
        val e = assertThrows<BusinessException> { calendarService.delete(requireNotNull(stranger.id), roomA.calendarId) }

        // then
        assertEquals(ErrorCode.CALENDAR_IN_USE_BY_ROOM, e.errorCode)
        assertSignals(mapOf(roomB to 0L))
    }

    @Test
    fun `캘린더 이름을 바꾸면 보내고 설명·색만 바꾸거나 앞뒤 공백만 다르면 보내지 않는다`() {
        // given
        share(roomA, guestEvent())

        // when·then: 설명·색만
        events.clear()
        calendarService.update(requireNotNull(guest.id), requireNotNull(guestCalendar.id), CalendarUpdateRequest("회사", "설명", "#ff0000"))
        assertSignals(mapOf(roomA to 0L))

        // when·then: 앞뒤 공백만 (저장할 때 다듬어 같은 이름)
        events.clear()
        calendarService.update(requireNotNull(guest.id), requireNotNull(guestCalendar.id), CalendarUpdateRequest("  회사  ", "설명", "#ff0000"))
        assertSignals(mapOf(roomA to 0L))

        // when·then: 이름
        events.clear()
        calendarService.update(requireNotNull(guest.id), requireNotNull(guestCalendar.id), CalendarUpdateRequest("직장", "설명", "#ff0000"))
        assertSignals(mapOf(roomA to 1L))
    }

    @Test
    fun `숨기기·보이기·캘린더 표시·카테고리 변경·자동 정리는 보내지 않는다`() {
        // given
        val eventId = guestEvent()
        share(roomA, eventId)
        val trashedId = guestEvent()
        share(roomA, trashedId)
        eventService.delete(requireNotNull(guest.id), trashedId, versionOf(trashedId))
        events.clear()

        // when
        eventService.hide(requireNotNull(guest.id), eventId)
        eventService.show(requireNotNull(guest.id), eventId)
        calendarService.changeDisplay(requireNotNull(guest.id), requireNotNull(guestCalendar.id), CalendarDisplayRequest(isVisible = false))
        val category = categoryService.create(requireNotNull(guest.id), CategoryCreateRequest(guestCalendar.id, "업무", null))
        categoryService.update(requireNotNull(guest.id), category.id, CategoryUpdateRequest("일", "#00ff00"))
        categoryService.hide(requireNotNull(guest.id), category.id)
        eventService.purgeExpired(trashedId, Instant.now().plusSeconds(60))

        // then
        assertSignals(mapOf(roomA to 0L))
    }

    // ===== 이용 관계 =====

    // publisher의 캘린더 X를 guest가 구독하고 X 일정을 방 A에 공유했다. owner도 X를 구독해 방 B에 공유했다
    private fun subscribedShare(): Calendar {
        val publisher = persist(User.signUp("publisher@mail.com", "{bcrypt}hash", "발행자"))
        val publisherGroup = persist(CalendarGroup.create(publisher, "내 캘린더", null))
        val calendar = persist(Calendar.create("공개 일정", null, null))
        persist(Subscribe.create(publisher, publisherGroup, calendar, CalendarRole.OWNER, null))
        val eventId = eventService.create(
            requireNotNull(publisher.id),
            EventCreateRequest(
                calendarId = requireNotNull(calendar.id), categoryId = null, title = "행사", description = null, location = null,
                startAt = kst("2026-11-24T10:00"), endAt = kst("2026-11-24T11:00"),
            ),
        ).id
        subscribeService.subscribe(requireNotNull(guest.id), requireNotNull(guestGroup.id), requireNotNull(calendar.id))
        subscribeService.subscribe(requireNotNull(owner.id), requireNotNull(ownerGroup.id), requireNotNull(calendar.id))
        share(roomA, eventId)
        share(roomB, eventId, owner)
        this.publisher = publisher
        return calendar
    }

    private lateinit var publisher: User

    @Test
    fun `구독을 해지하면 그 사람이 그 캘린더 일정을 공유한 방에만 보내고 다시 구독하면 또 보낸다`() {
        // given
        val calendarId = requireNotNull(subscribedShare().id)

        // when·then: 해지
        events.clear()
        subscribeService.cancel(requireNotNull(guest.id), calendarId)
        assertSignals(mapOf(roomA to 1L, roomB to 0L))

        // when·then: 다시 구독
        events.clear()
        subscribeService.subscribe(requireNotNull(guest.id), requireNotNull(guestGroup.id), calendarId)
        assertSignals(mapOf(roomA to 1L, roomB to 0L))
    }

    @Test
    fun `공유 페이지에서 다시 구독하면 공유한 방에 한 번 보낸다`() {
        // given
        val calendar = subscribedShare()
        subscribeService.cancel(requireNotNull(guest.id), requireNotNull(calendar.id))
        val sharePage = persist(ShareInfo.create(publisher, "공유", null, null, isPublic = true))
        persist(ShareCalendarConnection.create(sharePage, calendar, 0))
        events.clear()

        // when
        subscribeService.subscribeBatchFromShare(requireNotNull(guest.id), requireNotNull(sharePage.id), SubscribeBatchRequest("공유", listOf(requireNotNull(calendar.id))))

        // then
        assertSignals(mapOf(roomA to 1L, roomB to 0L))
    }

    @Test
    fun `초대 링크를 수락하면 공유한 방에 보낸다`() {
        // given
        val calendarId = requireNotNull(subscribedShare().id)
        subscribeService.cancel(requireNotNull(guest.id), calendarId)
        val link = calendarInviteLinkService.issue(requireNotNull(publisher.id), calendarId, CalendarInviteLinkCreateRequest(CalendarRole.EDITOR))
        events.clear()

        // when
        calendarInviteLinkService.accept(requireNotNull(guest.id), link.token, CalendarInviteLinkAcceptRequest(guestGroup.id))

        // then
        assertSignals(mapOf(roomA to 1L, roomB to 0L))
    }

    @Test
    fun `지정 초대를 수락하면 공유한 방에 보낸다`() {
        // given
        val calendarId = requireNotNull(subscribedShare().id)
        subscribeService.cancel(requireNotNull(guest.id), calendarId)
        val invitationId = calendarMemberInvitationService.invite(
            requireNotNull(publisher.id), calendarId,
            CalendarMemberInvitationCreateRequest(requireNotNull(guest.id), CalendarRole.VIEWER),
        )
        events.clear()

        // when
        calendarMemberInvitationService.accept(requireNotNull(guest.id), invitationId, CalendarMemberInvitationAcceptRequest(guestGroup.id))

        // then
        assertSignals(mapOf(roomA to 1L, roomB to 0L))
    }

    @Test
    fun `방 A를 나가고 다시 참여하고 방 A를 지우면 방 A 확정 일정을 공유한 방 B에 보낸다`() {
        // given
        share(roomB, confirmInA())

        // when·then: 나가기
        events.clear()
        roomService.leave(requireNotNull(guest.id), roomA.id)
        assertSignals(mapOf(roomB to 1L, roomC to 0L))

        // when·then: 다시 참여
        events.clear()
        roomMembership.join(roomEntity(roomA), guest, guestGroup)
        assertSignals(mapOf(roomB to 1L, roomC to 0L))

        // when·then: 방 A 삭제
        events.clear()
        roomService.delete(requireNotNull(owner.id), roomA.id)
        assertSignals(mapOf(roomB to 1L, roomC to 0L))
    }
}

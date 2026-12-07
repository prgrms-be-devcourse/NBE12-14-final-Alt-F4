package com.team4.live_calendar.domain.room.service

import com.team4.live_calendar.domain.calendar.entity.CalendarGroup
import com.team4.live_calendar.domain.room.dto.RoomCreateRequest
import com.team4.live_calendar.domain.room.dto.RoomDetailResponse
import com.team4.live_calendar.domain.room.dto.RoomInvitationCreateRequest
import com.team4.live_calendar.domain.room.dto.RoomJoinRequest
import com.team4.live_calendar.domain.user.entity.User
import com.team4.live_calendar.global.publicid.PublicIdKind
import com.team4.live_calendar.global.publicid.PublicIds
import com.team4.live_calendar.global.websocket.DisplayChangedEvent
import jakarta.persistence.EntityManager
import java.time.LocalDate
import java.time.LocalTime
import kotlin.test.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.transaction.annotation.Transactional

// 방 만들기·초대 수락·링크 참여로 공통 캘린더가 내 사이드바에 생기면, 내 다른 탭·기기에도 표시 신호를 보낸다
@SpringBootTest
@Transactional
@RecordApplicationEvents
class RoomJoinDisplaySignalTest(
    @Autowired private val roomService: RoomService,
    @Autowired private val roomInvitationService: RoomInvitationService,
    @Autowired private val roomInviteLinkService: RoomInviteLinkService,
    @Autowired private val publicIds: PublicIds,
    @Autowired private val em: EntityManager,
) {

    // 생성자 주입은 안 된다 (테스트 인스턴스를 만든 뒤에 등록된다)
    @Autowired
    lateinit var events: ApplicationEvents

    private lateinit var owner: User
    private lateinit var guest: User
    private lateinit var ownerGroup: CalendarGroup
    private lateinit var guestGroup: CalendarGroup

    @BeforeEach
    fun setUp() {
        owner = persist(User.signUp("owner@mail.com", "{bcrypt}hash", "방장"))
        guest = persist(User.signUp("guest@mail.com", "{bcrypt}hash", "손님"))
        ownerGroup = persist(CalendarGroup.create(owner, "모임", null))
        guestGroup = persist(CalendarGroup.create(guest, "모임", null))
    }

    private fun <T : Any> persist(entity: T): T = entity.also { em.persist(it) }

    private fun createRoom(): RoomDetailResponse =
        roomService.create(
            requireNotNull(owner.id),
            RoomCreateRequest(
                name = "친구 모임",
                startDate = LocalDate.parse("2026-11-24"),
                endDate = LocalDate.parse("2026-11-28"),
                dailyStartTime = LocalTime.parse("09:00"),
                dailyEndTime = LocalTime.parse("18:00"),
                timezone = "Asia/Seoul",
                groupId = requireNotNull(ownerGroup.id),
            ),
        )

    private fun joinByLink(room: RoomDetailResponse) {
        val token = roomInviteLinkService.issue(requireNotNull(owner.id), room.id).token
        roomInviteLinkService.accept(requireNotNull(guest.id), token, RoomJoinRequest(requireNotNull(guestGroup.id)))
    }

    private fun displaySignalUsers(): List<Long> =
        events.stream(DisplayChangedEvent::class.java).map { it.userId }.toList()

    @Test
    fun `방을 만들면 방장에게 표시 신호를 한 번 보낸다`() {
        // when
        createRoom()

        // then
        assertEquals(listOf(owner.id), displaySignalUsers())
    }

    @Test
    fun `초대를 수락하면 수락한 사람에게 표시 신호를 한 번 보낸다`() {
        // given
        val room = createRoom()
        val invitationId = roomInvitationService.invite(
            requireNotNull(owner.id),
            room.id,
            RoomInvitationCreateRequest(requireNotNull(guest.id)),
        ).id
        events.clear()

        // when
        roomInvitationService.accept(requireNotNull(guest.id), invitationId, RoomJoinRequest(requireNotNull(guestGroup.id)))

        // then
        assertEquals(listOf(guest.id), displaySignalUsers())
    }

    @Test
    fun `링크로 참여하면 참여한 사람에게 표시 신호를 한 번 보낸다`() {
        // given
        val room = createRoom()
        events.clear()

        // when
        joinByLink(room)

        // then
        assertEquals(listOf(guest.id), displaySignalUsers())
    }

    @Test
    fun `이미 참여 중인데 링크로 다시 참여하면 표시 신호를 보내지 않는다`() {
        // given
        val room = createRoom()
        joinByLink(room)
        events.clear()

        // when
        joinByLink(room)

        // then
        assertEquals(emptyList(), displaySignalUsers())
    }

    @Test
    fun `나갔다가 링크로 다시 참여하면 표시 신호를 한 번 보낸다`() {
        // given
        val room = createRoom()
        joinByLink(room)
        roomService.leave(requireNotNull(guest.id), room.id)
        events.clear()

        // when
        joinByLink(room)

        // then
        assertEquals(listOf(guest.id), displaySignalUsers())
    }
}

package com.team4.live_calendar.domain.room.service

import com.team4.live_calendar.domain.calendar.entity.CalendarGroup
import com.team4.live_calendar.domain.room.dto.RoomCreateRequest
import com.team4.live_calendar.domain.room.dto.RoomDetailResponse
import com.team4.live_calendar.domain.room.dto.RoomInvitationCreateRequest
import com.team4.live_calendar.domain.room.dto.RoomJoinRequest
import com.team4.live_calendar.domain.room.entity.RoomInvitation
import com.team4.live_calendar.domain.room.entity.RoomInvitationStatus
import com.team4.live_calendar.domain.room.repository.RoomMemberRepository
import com.team4.live_calendar.domain.room.repository.SchedulingRoomRepository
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
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

// 탈퇴한 회원이 남은 Access Token으로 방을 만들거나 참여하지 못한다 (토큰 검사가 뚫려도 막는 마지막 방어선)
// 탈퇴하면 그룹이 지워지므로, 각 테스트는 그룹을 새로 만든 상태(우회 경로)에서 시작한다
@SpringBootTest
@Transactional
class RoomWithdrawnUserTest(
    @Autowired private val roomService: RoomService,
    @Autowired private val roomInvitationService: RoomInvitationService,
    @Autowired private val roomInviteLinkService: RoomInviteLinkService,
    @Autowired private val schedulingRoomRepository: SchedulingRoomRepository,
    @Autowired private val roomMemberRepository: RoomMemberRepository,
    @Autowired private val publicIds: PublicIds,
    @Autowired private val em: EntityManager,
) {

    private lateinit var owner: User
    private lateinit var guest: User
    private lateinit var ownerGroup: CalendarGroup

    @BeforeEach
    fun setUp() {
        owner = persist(User.signUp("owner@mail.com", "{bcrypt}hash", "방장"))
        guest = persist(User.signUp("guest@mail.com", "{bcrypt}hash", "손님"))
        ownerGroup = persist(CalendarGroup.create(owner, "모임", null))
    }

    private fun <T : Any> persist(entity: T): T = entity.also { em.persist(it) }

    private fun createRoom(userId: Long, groupId: Long): RoomDetailResponse =
        roomService.create(
            userId,
            RoomCreateRequest(
                name = "친구 모임",
                startDate = LocalDate.parse("2026-11-24"),
                endDate = LocalDate.parse("2026-11-28"),
                dailyStartTime = LocalTime.parse("09:00"),
                dailyEndTime = LocalTime.parse("18:00"),
                timezone = "Asia/Seoul",
                groupId = groupId,
            ),
        )

    // 탈퇴 처리 뒤 남은 토큰으로 그룹을 새로 만든 상태
    private fun withdrawGuestAndCreateGroup(): CalendarGroup {
        guest.withdraw(Instant.now())
        val group = persist(CalendarGroup.create(guest, "새 그룹", null))
        em.flush()
        return group
    }

    private fun roomPk(room: RoomDetailResponse): Long = requireNotNull(publicIds.room.decode(room.id))

    @Test
    fun `탈퇴한 회원은 방을 만들 수 없다`() {
        // given
        val group = withdrawGuestAndCreateGroup()

        // when
        val e = assertThrows<BusinessException> { createRoom(requireNotNull(guest.id), requireNotNull(group.id)) }

        // then
        assertEquals(ErrorCode.USER_NOT_FOUND, e.errorCode)
        assertTrue(schedulingRoomRepository.findActiveRoomsOf(requireNotNull(guest.id)).isEmpty())
    }

    @Test
    fun `탈퇴한 회원은 초대 링크로 참여할 수 없다`() {
        // given
        val room = createRoom(requireNotNull(owner.id), requireNotNull(ownerGroup.id))
        val token = roomInviteLinkService.issue(requireNotNull(owner.id), room.id).token
        val group = withdrawGuestAndCreateGroup()

        // when
        val e = assertThrows<BusinessException> {
            roomInviteLinkService.accept(requireNotNull(guest.id), token, RoomJoinRequest(requireNotNull(group.id)))
        }

        // then
        assertEquals(ErrorCode.USER_NOT_FOUND, e.errorCode)
        assertNull(roomMemberRepository.findCurrentMember(roomPk(room), requireNotNull(guest.id)))
    }

    @Test
    fun `탈퇴한 회원은 탈퇴 전에 받은 초대를 수락할 수 없다`() {
        // given
        val room = createRoom(requireNotNull(owner.id), requireNotNull(ownerGroup.id))
        val invitationId = roomInvitationService.invite(
            requireNotNull(owner.id),
            room.id,
            RoomInvitationCreateRequest(publicIds.user.encode(requireNotNull(guest.id))),
        ).id
        val group = withdrawGuestAndCreateGroup()

        // when
        val e = assertThrows<BusinessException> {
            roomInvitationService.accept(requireNotNull(guest.id), invitationId, RoomJoinRequest(requireNotNull(group.id)))
        }

        // then
        assertEquals(ErrorCode.USER_NOT_FOUND, e.errorCode)
        assertNull(roomMemberRepository.findCurrentMember(roomPk(room), requireNotNull(guest.id)))
        assertEquals(RoomInvitationStatus.PENDING, em.find(RoomInvitation::class.java, invitationId).status)
    }
}

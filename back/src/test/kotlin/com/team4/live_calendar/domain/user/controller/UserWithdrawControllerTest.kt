package com.team4.live_calendar.domain.user.controller

import com.team4.live_calendar.global.publicid.code
import com.team4.live_calendar.domain.calendar.dto.CalendarCreateRequest
import com.team4.live_calendar.domain.calendar.dto.CalendarInviteLinkCreateRequest
import com.team4.live_calendar.domain.calendar.entity.CalendarGroup
import com.team4.live_calendar.domain.calendar.entity.CalendarRole
import com.team4.live_calendar.domain.calendar.entity.InvitationStatus
import com.team4.live_calendar.domain.calendar.entity.Subscribe
import com.team4.live_calendar.domain.calendar.repository.CalendarGroupRepository
import com.team4.live_calendar.domain.calendar.repository.CalendarInvitationRepository
import com.team4.live_calendar.domain.calendar.repository.CalendarRepository
import com.team4.live_calendar.domain.calendar.repository.SubscribeRepository
import com.team4.live_calendar.domain.calendar.service.CalendarInviteLinkService
import com.team4.live_calendar.domain.calendar.service.CalendarService
import com.team4.live_calendar.domain.event.dto.EventCreateRequest
import com.team4.live_calendar.domain.event.repository.EventRepository
import com.team4.live_calendar.domain.event.service.EventService
import com.team4.live_calendar.domain.room.dto.RoomCreateRequest
import com.team4.live_calendar.domain.room.dto.RoomDetailResponse
import com.team4.live_calendar.domain.room.dto.RoomMessageRequest
import com.team4.live_calendar.domain.room.repository.RoomMemberRepository
import com.team4.live_calendar.domain.room.repository.RoomMessageRepository
import com.team4.live_calendar.domain.room.repository.SchedulingRoomRepository
import com.team4.live_calendar.domain.room.service.RoomMembership
import com.team4.live_calendar.domain.room.service.RoomMessageService
import com.team4.live_calendar.domain.room.service.RoomService
import com.team4.live_calendar.domain.share.dto.ShareCreateRequest
import com.team4.live_calendar.domain.share.repository.ShareInfoRepository
import com.team4.live_calendar.domain.share.service.ShareService
import com.team4.live_calendar.domain.user.entity.User
import com.team4.live_calendar.domain.user.repository.UserRepository
import com.team4.live_calendar.global.publicid.PublicIdKind
import com.team4.live_calendar.global.publicid.PublicIds
import com.team4.live_calendar.global.security.RefreshTokenCookieFactory
import jakarta.persistence.EntityManager
import jakarta.servlet.http.Cookie
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.data.repository.findByIdOrNull
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.transaction.annotation.Transactional

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class UserWithdrawControllerTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val userRepository: UserRepository,
    @Autowired private val calendarService: CalendarService,
    @Autowired private val calendarInviteLinkService: CalendarInviteLinkService,
    @Autowired private val calendarRepository: CalendarRepository,
    @Autowired private val calendarGroupRepository: CalendarGroupRepository,
    @Autowired private val calendarInvitationRepository: CalendarInvitationRepository,
    @Autowired private val subscribeRepository: SubscribeRepository,
    @Autowired private val eventService: EventService,
    @Autowired private val eventRepository: EventRepository,
    @Autowired private val roomService: RoomService,
    @Autowired private val roomMembership: RoomMembership,
    @Autowired private val roomMessageService: RoomMessageService,
    @Autowired private val roomMemberRepository: RoomMemberRepository,
    @Autowired private val roomMessageRepository: RoomMessageRepository,
    @Autowired private val schedulingRoomRepository: SchedulingRoomRepository,
    @Autowired private val shareService: ShareService,
    @Autowired private val shareInfoRepository: ShareInfoRepository,
    @Autowired private val publicIds: PublicIds,
    @Autowired private val em: EntityManager,
) {

    private lateinit var member: User
    private lateinit var other: User
    private lateinit var otherGroup: CalendarGroup

    // 탈퇴할 회원은 가입 API로 만들어 진짜 비밀번호 해시를 갖게 한다
    @BeforeEach
    fun setUp() {
        mockMvc.post("/api/v1/auth/signup") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"email":"$EMAIL","password":"$PASSWORD","nickname":"회원"}"""
        }.andExpect { status { isCreated() } }
        member = requireNotNull(userRepository.findByEmail(EMAIL))
        other = User.signUp("other@mail.com", "{bcrypt}hash", "다른회원").also { em.persist(it) }
        otherGroup = CalendarGroup.create(other, "모임", 0).also { em.persist(it) }
    }

    private fun loginAs(user: User) =
        authentication(UsernamePasswordAuthenticationToken(user.id.toString(), null, emptyList()))

    private fun withdraw(password: String = PASSWORD) =
        mockMvc.delete("/api/v1/users/me") {
            with(loginAs(member))
            contentType = MediaType.APPLICATION_JSON
            content = """{"password":"$password"}"""
        }

    private fun createCalendar(owner: User, name: String): Long =
        calendarService.create(requireNotNull(owner.id), CalendarCreateRequest(name)).id

    // 다른 회원을 그 캘린더에 들인다 (초대 수락과 같은 이용 관계)
    private fun share(calendarId: Long, user: User, group: CalendarGroup, role: CalendarRole) {
        em.persist(Subscribe.create(user, group, requireNotNull(calendarRepository.findByIdOrNull(calendarId)), role, color = null))
    }

    private fun createEvent(user: User, calendarId: Long): Long =
        eventService.create(
            requireNotNull(user.id),
            EventCreateRequest(
                calendarId = calendarId,
                categoryId = null,
                title = "회의",
                description = null,
                location = null,
                startAt = OffsetDateTime.parse("2026-12-10T10:00:00+09:00"),
                endAt = OffsetDateTime.parse("2026-12-10T11:00:00+09:00"),
            ),
        ).id

    private fun createRoom(owner: User, groupId: Long): RoomDetailResponse =
        roomService.create(
            requireNotNull(owner.id),
            RoomCreateRequest(
                name = "모임",
                startDate = LocalDate.parse("2026-12-07"),
                endDate = LocalDate.parse("2026-12-11"),
                dailyStartTime = LocalTime.parse("09:00"),
                dailyEndTime = LocalTime.parse("18:00"),
                timezone = "Asia/Seoul",
                groupId = groupId,
            ),
        )

    private fun roomPk(room: RoomDetailResponse): Long = room.id

    private fun flushAndClear() {
        em.flush()
        em.clear()
    }

    @Test
    fun `비밀번호가 틀리면 400 INVALID_PASSWORD이고 아무것도 지우지 않는다`() {
        // given
        val calendarId = createCalendar(member, "개인")

        // when
        val result = withdraw("wrongPassword1!")

        // then
        result.andExpect {
            status { isBadRequest() }
            jsonPath("$.code") { value("INVALID_PASSWORD") }
        }
        flushAndClear()
        assertNull(requireNotNull(userRepository.findByIdOrNull(requireNotNull(member.id))).deletedAt)
        assertTrue(calendarRepository.existsById(calendarId))
    }

    @Test
    fun `탈퇴하면 204와 쿠키 삭제를 주고 회원 줄은 남기되 개인정보를 지운다`() {
        // when
        val result = withdraw()

        // then
        result.andExpect {
            status { isNoContent() }
            header { string(HttpHeaders.SET_COOKIE, org.hamcrest.Matchers.containsString("Max-Age=0")) }
        }
        flushAndClear()
        val saved = requireNotNull(userRepository.findByIdOrNull(requireNotNull(member.id)))
        assertNull(saved.email)
        assertNull(saved.passwordHash)
        assertEquals(User.WITHDRAWN_NICKNAME, saved.nickname)
        assertNotNull(saved.deletedAt)
    }

    @Test
    fun `탈퇴하면 같은 이메일로 로그인할 수 없고 다시 가입할 수 있다`() {
        // given
        withdraw().andExpect { status { isNoContent() } }

        // when
        val login = mockMvc.post("/api/v1/auth/login") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"email":"$EMAIL","password":"$PASSWORD"}"""
        }
        val signup = mockMvc.post("/api/v1/auth/signup") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"email":"$EMAIL","password":"$PASSWORD","nickname":"새회원"}"""
        }

        // then
        login.andExpect { status { isUnauthorized() } }
        signup.andExpect { status { isCreated() } }
    }

    @Test
    fun `탈퇴하면 Refresh Token으로 재발급할 수 없다`() {
        // given: 로그인해서 받은 Refresh Token
        val refreshToken = mockMvc.post("/api/v1/auth/login") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"email":"$EMAIL","password":"$PASSWORD"}"""
        }.andReturn().response.getCookie(RefreshTokenCookieFactory.COOKIE_NAME)!!.value
        withdraw().andExpect { status { isNoContent() } }

        // when
        val result = mockMvc.post("/api/v1/auth/refresh") {
            cookie(Cookie(RefreshTokenCookieFactory.COOKIE_NAME, refreshToken))
        }

        // then
        result.andExpect { status { isUnauthorized() } }
    }

    @Test
    fun `탈퇴한 회원은 내 정보·태그 검색에서 404 USER_NOT_FOUND`() {
        // given
        val tag = publicIds.encode(PublicIdKind.USER, requireNotNull(member.id))
        withdraw().andExpect { status { isNoContent() } }

        // when
        val me = mockMvc.get("/api/v1/users/me") { with(loginAs(member)) }
        val byTag = mockMvc.get("/api/v1/users/tags/${tag}") { with(loginAs(other)) }

        // then
        me.andExpect { jsonPath("$.code") { value("USER_NOT_FOUND") } }
        byTag.andExpect {
            status { isNotFound() }
            jsonPath("$.code") { value("USER_NOT_FOUND") }
        }
    }

    @Test
    fun `혼자 쓰던 내 캘린더는 일정과 함께 지우고 남이 쓰는 내 캘린더는 내 관계만 지운 채 남긴다`() {
        // given
        val alone = createCalendar(member, "개인")
        val aloneEvent = createEvent(member, alone)
        val sharedCalendar = createCalendar(member, "가족")
        share(sharedCalendar, other, otherGroup, CalendarRole.EDITOR)
        val sharedEvent = createEvent(member, sharedCalendar)
        calendarInviteLinkService.issue(requireNotNull(member.id), sharedCalendar, CalendarInviteLinkCreateRequest(CalendarRole.VIEWER))

        // when
        withdraw().andExpect { status { isNoContent() } }

        // then
        flushAndClear()
        assertFalse(calendarRepository.existsById(alone))
        assertFalse(eventRepository.existsById(aloneEvent))
        assertTrue(calendarRepository.existsById(sharedCalendar))
        assertTrue(eventRepository.existsById(sharedEvent))
        assertNull(subscribeRepository.findByUserIdAndCalendarId(requireNotNull(member.id), sharedCalendar))
        assertTrue(calendarInvitationRepository.findAllByCalendarIdAndStatus(sharedCalendar, InvitationStatus.ACTIVE).isEmpty())
        // 남은 이용자는 계속 보고 편집한다 (캘린더가 사라지지 않는다)
        assertNotNull(subscribeRepository.findByUserIdAndCalendarId(requireNotNull(other.id), sharedCalendar))
        mockMvc.get("/api/v1/calendars/${code(PublicIdKind.CALENDAR, sharedCalendar)}") { with(loginAs(other)) }
            .andExpect { status { isOk() } }
        assertNotNull(createEvent(other, sharedCalendar))
    }

    @Test
    fun `남의 캘린더 이용 관계는 지우고 그곳에 만든 일정은 남긴다`() {
        // given
        val othersCalendar = createCalendar(other, "팀")
        val memberGroup = requireNotNull(calendarGroupRepository.findAllByUserIdOrdered(requireNotNull(member.id)).firstOrNull()
            ?: CalendarGroup.create(member, "내 캘린더", 0).also { em.persist(it) })
        share(othersCalendar, member, memberGroup, CalendarRole.EDITOR)
        val eventId = createEvent(member, othersCalendar)

        // when
        withdraw().andExpect { status { isNoContent() } }

        // then
        flushAndClear()
        assertNull(subscribeRepository.findByUserIdAndCalendarId(requireNotNull(member.id), othersCalendar))
        val event = requireNotNull(eventRepository.findByIdOrNull(eventId))
        assertEquals(User.WITHDRAWN_NICKNAME, event.user.nickname)
    }

    @Test
    fun `주인이 없는 캘린더에서 마지막 이용자가 탈퇴하면 캘린더와 일정을 지운다`() {
        // given: 다른 회원이 만든 캘린더에 내가 EDITOR로 있고, 만든 회원은 이미 탈퇴해 OWNER 관계가 없다
        val calendarId = createCalendar(other, "가족")
        val memberGroup = CalendarGroup.create(member, "모임", 0).also { em.persist(it) }
        share(calendarId, member, memberGroup, CalendarRole.EDITOR)
        em.remove(requireNotNull(subscribeRepository.findByUserIdAndCalendarId(requireNotNull(other.id), calendarId)))
        val eventId = createEvent(member, calendarId)

        // when
        withdraw().andExpect { status { isNoContent() } }

        // then
        flushAndClear()
        assertFalse(calendarRepository.existsById(calendarId))
        assertFalse(eventRepository.existsById(eventId))
    }

    @Test
    fun `내 그룹은 남이 쓰는 캘린더가 들어 있어도 모두 지우고 다른 사람의 그룹은 그대로다`() {
        // given
        val sharedCalendar = createCalendar(member, "가족")
        share(sharedCalendar, other, otherGroup, CalendarRole.VIEWER)
        em.persist(CalendarGroup.create(member, "빈 그룹", 1))

        // when
        withdraw().andExpect { status { isNoContent() } }

        // then
        flushAndClear()
        assertTrue(calendarGroupRepository.findAllByUserIdOrdered(requireNotNull(member.id)).isEmpty())
        assertTrue(calendarGroupRepository.existsById(requireNotNull(otherGroup.id)))
        assertTrue(calendarRepository.existsById(sharedCalendar))
    }

    @Test
    fun `방장인 방은 삭제하고 참여 중인 방은 나가며 보낸 채팅은 남는다`() {
        // given
        val memberGroup = CalendarGroup.create(member, "모임", 0).also { em.persist(it) }
        val ownedRoom = createRoom(member, requireNotNull(memberGroup.id))
        val joinedRoom = createRoom(other, requireNotNull(otherGroup.id))
        roomMembership.join(requireNotNull(schedulingRoomRepository.findByIdOrNull(roomPk(joinedRoom))), member, memberGroup)
        roomMessageService.send(requireNotNull(member.id), joinedRoom.id, RoomMessageRequest("안녕하세요", "client-1"))

        // when
        withdraw().andExpect { status { isNoContent() } }

        // then
        flushAndClear()
        assertNotNull(requireNotNull(schedulingRoomRepository.findByIdOrNull(roomPk(ownedRoom))).deletedAt)
        assertNull(roomMemberRepository.findCurrentMember(roomPk(joinedRoom), requireNotNull(member.id)))
        assertNull(subscribeRepository.findByUserIdAndCalendarId(requireNotNull(member.id), joinedRoom.calendarId))
        val messages = roomMessageRepository.findRecent(roomPk(joinedRoom), null, org.springframework.data.domain.PageRequest.of(0, 10))
        assertEquals(User.WITHDRAWN_NICKNAME, messages.single().member.user.nickname)
        mockMvc.get("/api/v1/rooms/${code(PublicIdKind.ROOM, joinedRoom.id)}/messages") { with(loginAs(other)) }
            .andExpect { jsonPath("$[0].nickname") { value(User.WITHDRAWN_NICKNAME) } }
    }

    @Test
    fun `내 공유 페이지를 지운다`() {
        // given
        val calendarId = createCalendar(member, "개인")
        val shareId = shareService.create(requireNotNull(member.id), ShareCreateRequest(title = "내 일정", calendarIds = listOf(calendarId)))

        // when
        withdraw().andExpect { status { isNoContent() } }

        // then
        flushAndClear()
        assertFalse(shareInfoRepository.existsById(shareId))
    }

    @Test
    fun `탈퇴한 회원은 조율방에 지정 초대할 수 없다`() {
        // given
        val ownerRoom = createRoom(other, requireNotNull(otherGroup.id))
        val tag = publicIds.encode(PublicIdKind.USER, requireNotNull(member.id))
        withdraw().andExpect { status { isNoContent() } }

        // when
        val result = mockMvc.post("/api/v1/rooms/${code(PublicIdKind.ROOM, ownerRoom.id)}/invitations") {
            with(loginAs(other))
            contentType = MediaType.APPLICATION_JSON
            content = """{"inviteeTag":"$tag"}"""
        }

        // then
        result.andExpect {
            status { isNotFound() }
            jsonPath("$.code") { value("USER_NOT_FOUND") }
        }
    }

    companion object {
        private const val EMAIL = "leaver@mail.com"
        private const val PASSWORD = "password1!"
    }

}

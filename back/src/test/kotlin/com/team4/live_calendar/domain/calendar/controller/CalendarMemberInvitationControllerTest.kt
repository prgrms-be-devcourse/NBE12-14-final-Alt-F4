package com.team4.live_calendar.domain.calendar.controller

import com.jayway.jsonpath.JsonPath
import com.team4.live_calendar.domain.calendar.entity.Calendar
import com.team4.live_calendar.domain.calendar.entity.CalendarGroup
import com.team4.live_calendar.domain.calendar.entity.CalendarMemberInvitation
import com.team4.live_calendar.domain.calendar.entity.CalendarMemberInvitationStatus
import com.team4.live_calendar.domain.calendar.entity.CalendarRole
import com.team4.live_calendar.domain.calendar.entity.Subscribe
import com.team4.live_calendar.domain.calendar.repository.CalendarMemberInvitationRepository
import com.team4.live_calendar.domain.calendar.repository.SubscribeRepository
import com.team4.live_calendar.domain.user.entity.User
import com.team4.live_calendar.global.publicid.PublicIds
import jakarta.persistence.EntityManager
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doReturn
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.transaction.annotation.Transactional
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class CalendarMemberInvitationControllerTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val em: EntityManager,
    @Autowired private val publicIds: PublicIds,
    @Autowired private val subscribeRepository: SubscribeRepository,
) {

    @MockitoSpyBean
    private lateinit var invitationRepository: CalendarMemberInvitationRepository

    private lateinit var owner: User
    private lateinit var invitee: User
    private lateinit var calendar: Calendar

    @BeforeEach
    fun setUp() {
        owner = persist(User.signUp("owner@mail.com", "{bcrypt}hash", "소유자"))
        invitee = persist(User.signUp("invitee@mail.com", "{bcrypt}hash", "수신자"))
        calendar = persist(Calendar.create("팀 일정", null, null))
        join(owner, CalendarRole.OWNER)
    }

    @Test
    fun `소유자가 초대하면 201과 초대 ID를 반환하고 대기 상태로 저장한다`() {
        val response = inviteRequest().andExpect {
            status { isCreated() }
            jsonPath("$.id") { isNumber() }
        }.andReturn().response

        val invitationId = JsonPath.read<Number>(response.contentAsString, "$.id").toLong()
        em.clear()
        val invitation = assertNotNull(em.find(CalendarMemberInvitation::class.java, invitationId))
        assertEquals(calendar.id, invitation.calendar.id)
        assertEquals(owner.id, invitation.inviter.id)
        assertEquals(invitee.id, invitation.invitee.id)
        assertEquals(CalendarRole.EDITOR, invitation.role)
        assertEquals(CalendarMemberInvitationStatus.PENDING, invitation.status)
        assertFalse(subscribeRepository.existsByUserIdAndCalendarId(checkNotNull(invitee.id), checkNotNull(calendar.id)))
    }

    @Test
    fun `회원 태그가 공백이면 400 INVALID_INPUT을 반환한다`() {
        inviteRequest(tag = "   ").andExpect {
            status { isBadRequest() }
            jsonPath("$.code") { value("INVALID_INPUT") }
            jsonPath("$.errors[0].field") { value("inviteeTag") }
        }
    }

    @Test
    fun `OWNER 또는 SUBSCRIBER 역할을 요청하면 400 INVALID_INPUT을 반환한다`() {
        listOf(CalendarRole.OWNER, CalendarRole.SUBSCRIBER).forEach { role ->
            inviteRequest(role = role).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("INVALID_INPUT") }
            }
        }
    }

    @Test
    fun `편집자가 초대하면 403 FORBIDDEN을 반환한다`() {
        val editor = persist(User.signUp("editor@mail.com", "{bcrypt}hash", "편집자"))
        join(editor, CalendarRole.EDITOR)

        inviteRequest(requester = editor).andExpect {
            status { isForbidden() }
            jsonPath("$.code") { value("FORBIDDEN") }
        }
    }

    @Test
    fun `잘못된 회원 태그로 초대하면 404 USER_NOT_FOUND를 반환한다`() {
        inviteRequest(tag = "UUUUUU").andExpect {
            status { isNotFound() }
            jsonPath("$.code") { value("USER_NOT_FOUND") }
        }
    }

    @Test
    fun `없는 캘린더에서 초대하면 404 CALENDAR_NOT_FOUND를 반환한다`() {
        inviteRequest(calendarId = Long.MAX_VALUE).andExpect {
            status { isNotFound() }
            jsonPath("$.code") { value("CALENDAR_NOT_FOUND") }
        }
    }

    @Test
    fun `이미 캘린더를 이용 중인 회원을 초대하면 409를 반환한다`() {
        join(invitee, CalendarRole.VIEWER)

        inviteRequest().andExpect {
            status { isConflict() }
            jsonPath("$.code") { value("CALENDAR_RELATION_ALREADY_EXISTS") }
        }
    }

    @Test
    fun `대기 중인 초대가 있으면 409 DUPLICATE_INVITATION을 반환한다`() {
        persist(CalendarMemberInvitation.create(calendar, owner, invitee, CalendarRole.VIEWER))

        inviteRequest().andExpect {
            status { isConflict() }
            jsonPath("$.code") { value("DUPLICATE_INVITATION") }
        }
    }

    @Test
    fun `중복 확인 후 다른 초대가 먼저 저장되면 409 DUPLICATE_INVITATION을 반환한다`() {
        persist(CalendarMemberInvitation.create(calendar, owner, invitee, CalendarRole.VIEWER))
        // 두 번째 요청의 사전 조회만 통과시켜 MySQL 유일 제약 위반 응답을 확인한다.
        doReturn(false).`when`(invitationRepository).existsByCalendarIdAndInviteeIdAndStatus(
            checkNotNull(calendar.id),
            checkNotNull(invitee.id),
            CalendarMemberInvitationStatus.PENDING,
        )

        inviteRequest().andExpect {
            status { isConflict() }
            jsonPath("$.code") { value("DUPLICATE_INVITATION") }
        }
    }

    @Test
    fun `수신자는 받은 대기 초대를 최신순으로 조회한다`() {
        val first = persist(CalendarMemberInvitation.create(calendar, owner, invitee, CalendarRole.VIEWER))
        val anotherCalendar = persist(Calendar.create("공동 작업", null, null))
        join(owner, CalendarRole.OWNER, anotherCalendar)
        val latest = persist(CalendarMemberInvitation.create(anotherCalendar, owner, invitee, CalendarRole.EDITOR))
        em.flush()
        em.clear()

        getReceivedInvitations(invitee).andExpect {
            status { isOk() }
            jsonPath("$.length()") { value(2) }
            jsonPath("$[0].id") { value(checkNotNull(latest.id)) }
            jsonPath("$[0].calendarId") { value(checkNotNull(anotherCalendar.id)) }
            jsonPath("$[0].calendarName") { value("공동 작업") }
            jsonPath("$[0].inviterNickname") { value("소유자") }
            jsonPath("$[0].role") { value("EDITOR") }
            jsonPath("$[0].status") { value("PENDING") }
            jsonPath("$[0].createdAt") { exists() }
            jsonPath("$[1].id") { value(checkNotNull(first.id)) }
        }
    }

    @Test
    fun `초대자와 제3자가 받은 초대를 조회하면 빈 목록을 반환한다`() {
        val other = persist(User.signUp("other@mail.com", "{bcrypt}hash", "다른 회원"))
        persist(CalendarMemberInvitation.create(calendar, owner, invitee, CalendarRole.VIEWER))

        listOf(owner, other).forEach { user ->
            getReceivedInvitations(user).andExpect {
                status { isOk() }
                jsonPath("$.length()") { value(0) }
            }
        }
    }

    @Test
    fun `초대 후 캘린더를 구독하면 받은 초대 목록에서 제외된다`() {
        persist(CalendarMemberInvitation.create(calendar, owner, invitee, CalendarRole.VIEWER))
        join(invitee, CalendarRole.SUBSCRIBER)

        getReceivedInvitations(invitee).andExpect {
            status { isOk() }
            jsonPath("$.length()") { value(0) }
        }
    }

    @Test
    fun `거절한 초대는 받은 대기 초대 목록에서 제외된다`() {
        val invitation = persist(CalendarMemberInvitation.create(calendar, owner, invitee, CalendarRole.VIEWER))
        em.createQuery(
            "update CalendarMemberInvitation i set i.status = :status, i.respondedAt = :respondedAt where i.id = :id",
        )
            .setParameter("status", CalendarMemberInvitationStatus.DECLINED)
            .setParameter("respondedAt", invitation.createdAt)
            .setParameter("id", checkNotNull(invitation.id))
            .executeUpdate()
        em.clear()

        getReceivedInvitations(invitee).andExpect {
            status { isOk() }
            jsonPath("$.length()") { value(0) }
        }
    }

    private fun inviteRequest(
        requester: User = owner,
        calendarId: Long = checkNotNull(calendar.id),
        tag: String = publicIds.user.encode(checkNotNull(invitee.id)),
        role: CalendarRole = CalendarRole.EDITOR,
    ) = mockMvc.post("/api/v1/calendars/{calendarId}/invitations", calendarId) {
        with(loginAs(requester))
        contentType = MediaType.APPLICATION_JSON
        content = """{"inviteeTag": "$tag", "role": "$role"}"""
    }

    private fun getReceivedInvitations(user: User) = mockMvc.get("/api/v1/calendar-invitations") {
        with(loginAs(user))
    }

    private fun loginAs(user: User) =
        authentication(UsernamePasswordAuthenticationToken(checkNotNull(user.id).toString(), null, emptyList()))

    private fun join(user: User, role: CalendarRole, target: Calendar = calendar) {
        val group = persist(CalendarGroup.create(user, target.name, 0))
        persist(Subscribe.create(user, group, target, role, null))
    }

    private fun <T : Any> persist(entity: T): T = entity.also { em.persist(it) }
}

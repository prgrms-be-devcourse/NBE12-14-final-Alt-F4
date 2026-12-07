package com.team4.live_calendar.domain.calendar.controller

import com.team4.live_calendar.global.publicid.code
import com.team4.live_calendar.global.publicid.pk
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
import com.team4.live_calendar.global.publicid.PublicIdKind
import com.team4.live_calendar.global.publicid.PublicIds
import com.team4.live_calendar.global.websocket.DisplayChangedEvent
import jakarta.persistence.EntityManager
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.mockito.Mockito.doReturn
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.transaction.annotation.Transactional

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@RecordApplicationEvents
class CalendarMemberInvitationControllerTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val em: EntityManager,
    @Autowired private val publicIds: PublicIds,
) {

    @MockitoSpyBean
    private lateinit var invitationRepository: CalendarMemberInvitationRepository

    @MockitoSpyBean
    private lateinit var subscribeRepository: SubscribeRepository

    @Autowired
    private lateinit var events: ApplicationEvents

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
            jsonPath("$.id") { isString() }
        }.andReturn().response

        val invitationId = pk(PublicIdKind.CALENDAR_INVITATION, JsonPath.read<String>(response.contentAsString, "$.id"))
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
    fun `회원 태그가 공백이면 404 USER_NOT_FOUND를 반환한다`() {
        inviteRequest(tag = "   ").andExpect {
            status { isNotFound() }
            jsonPath("$.code") { value("USER_NOT_FOUND") }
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
            jsonPath("$[0].id") { value(code(PublicIdKind.CALENDAR_INVITATION, latest.id)) }
            jsonPath("$[0].calendarId") { value(code(PublicIdKind.CALENDAR, checkNotNull(anotherCalendar.id))) }
            jsonPath("$[0].calendarName") { value("공동 작업") }
            jsonPath("$[0].inviterNickname") { value("소유자") }
            jsonPath("$[0].role") { value("EDITOR") }
            jsonPath("$[0].status") { value("PENDING") }
            jsonPath("$[0].createdAt") { exists() }
            jsonPath("$[1].id") { value(code(PublicIdKind.CALENDAR_INVITATION, first.id)) }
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
    fun `수신자가 초대를 거절하면 목록에서 제외되고 다시 거절해도 응답 시각이 유지된다`() {
        val invitation = persist(CalendarMemberInvitation.create(calendar, owner, invitee, CalendarRole.VIEWER))
        val invitationId = checkNotNull(invitation.id)

        declineRequest(invitationId).andExpect { status { isNoContent() } }
        em.flush()
        em.clear()

        val declined = assertNotNull(em.find(CalendarMemberInvitation::class.java, invitationId))
        assertEquals(CalendarMemberInvitationStatus.DECLINED, declined.status)
        val respondedAt = assertNotNull(declined.respondedAt)

        getReceivedInvitations(invitee).andExpect {
            status { isOk() }
            jsonPath("$.length()") { value(0) }
        }

        declineRequest(invitationId).andExpect { status { isNoContent() } }
        em.flush()
        em.clear()

        val repeated = assertNotNull(em.find(CalendarMemberInvitation::class.java, invitationId))
        assertEquals(CalendarMemberInvitationStatus.DECLINED, repeated.status)
        assertEquals(respondedAt, repeated.respondedAt)
        assertNull(subscribeRepository.findByUserIdAndCalendarId(checkNotNull(invitee.id), checkNotNull(calendar.id)))
        assertEquals(0L, events.stream(DisplayChangedEvent::class.java).count())

        val response = inviteRequest(role = CalendarRole.VIEWER).andExpect {
            status { isCreated() }
        }.andReturn().response
        val newInvitationId = pk(PublicIdKind.CALENDAR_INVITATION, JsonPath.read<String>(response.contentAsString, "$.id"))
        assertNotEquals(invitationId, newInvitationId)
        getReceivedInvitations(invitee).andExpect {
            status { isOk() }
            jsonPath("$.length()") { value(1) }
            jsonPath("$[0].id") { value(code(PublicIdKind.CALENDAR_INVITATION, newInvitationId)) }
            jsonPath("$[0].status") { value("PENDING") }
        }
    }

    @Test
    fun `다른 회원의 초대를 거절하거나 없는 초대를 거절하면 404 INVITATION_NOT_FOUND를 반환한다`() {
        val invitation = persist(CalendarMemberInvitation.create(calendar, owner, invitee, CalendarRole.VIEWER))

        declineRequest(checkNotNull(invitation.id), requester = owner).andExpect {
            status { isNotFound() }
            jsonPath("$.code") { value("INVITATION_NOT_FOUND") }
        }
        declineRequest(Long.MAX_VALUE).andExpect {
            status { isNotFound() }
            jsonPath("$.code") { value("INVITATION_NOT_FOUND") }
        }
    }

    @Test
    fun `이미 수락한 초대를 거절하면 409를 반환하고 수락 상태와 이용 관계를 유지한다`() {
        val invitation = persist(CalendarMemberInvitation.create(calendar, owner, invitee, CalendarRole.EDITOR))
        val invitationId = checkNotNull(invitation.id)
        val group = persist(CalendarGroup.create(invitee, "받은 일정", 0))
        val userId = checkNotNull(invitee.id)
        val calendarId = checkNotNull(calendar.id)

        acceptRequest(invitationId, group.id).andExpect { status { isNoContent() } }
        em.flush()
        em.clear()

        val accepted = assertNotNull(em.find(CalendarMemberInvitation::class.java, invitationId))
        val respondedAt = assertNotNull(accepted.respondedAt)
        val relation = assertNotNull(subscribeRepository.findByUserIdAndCalendarId(userId, calendarId))

        declineRequest(invitationId).andExpect {
            status { isConflict() }
            jsonPath("$.code") { value("INVITATION_ALREADY_RESPONDED") }
        }
        em.flush()
        em.clear()

        val unchanged = assertNotNull(em.find(CalendarMemberInvitation::class.java, invitationId))
        assertEquals(CalendarMemberInvitationStatus.ACCEPTED, unchanged.status)
        assertEquals(respondedAt, unchanged.respondedAt)
        val retained = assertNotNull(subscribeRepository.findByUserIdAndCalendarId(userId, calendarId))
        assertEquals(relation.id, retained.id)
        assertEquals(group.id, retained.group.id)
        assertEquals(CalendarRole.EDITOR, retained.role)
    }

    @ParameterizedTest
    @EnumSource(value = CalendarRole::class, names = ["VIEWER", "EDITOR"])
    fun `수신자가 초대를 수락하면 지정된 권한으로 추가되고 다시 수락해도 그대로 유지된다`(role: CalendarRole) {
        val invitation = persist(CalendarMemberInvitation.create(calendar, owner, invitee, role))
        val invitationId = checkNotNull(invitation.id)
        val group = persist(CalendarGroup.create(invitee, "받은 일정", 0))
        val anotherGroup = persist(CalendarGroup.create(invitee, "다른 그룹", 1))
        val userId = checkNotNull(invitee.id)
        val calendarId = checkNotNull(calendar.id)

        acceptRequest(invitationId, group.id).andExpect { status { isNoContent() } }
        em.flush()
        em.clear()

        val relation = assertNotNull(subscribeRepository.findByUserIdAndCalendarId(userId, calendarId))
        assertEquals(group.id, relation.group.id)
        assertEquals(role, relation.role)
        val accepted = assertNotNull(em.find(CalendarMemberInvitation::class.java, invitationId))
        assertEquals(CalendarMemberInvitationStatus.ACCEPTED, accepted.status)
        val respondedAt = assertNotNull(accepted.respondedAt)
        getReceivedInvitations(invitee).andExpect {
            status { isOk() }
            jsonPath("$.length()") { value(0) }
        }

        acceptRequest(invitationId, anotherGroup.id).andExpect { status { isNoContent() } }
        em.flush()
        em.clear()

        val repeated = assertNotNull(subscribeRepository.findByUserIdAndCalendarId(userId, calendarId))
        assertEquals(relation.id, repeated.id)
        assertEquals(group.id, repeated.group.id)
        assertEquals(role, repeated.role)
        assertEquals(respondedAt, em.find(CalendarMemberInvitation::class.java, invitationId).respondedAt)
        assertEquals(listOf(userId), events.stream(DisplayChangedEvent::class.java).map { it.userId }.toList())
    }

    @Test
    fun `다른 회원의 초대와 없는 초대는 404 INVITATION_NOT_FOUND를 반환한다`() {
        val invitation = persist(CalendarMemberInvitation.create(calendar, owner, invitee, CalendarRole.VIEWER))
        val ownerGroup = persist(CalendarGroup.create(owner, "내 일정", 1))
        val inviteeGroup = persist(CalendarGroup.create(invitee, "받은 일정", 0))

        acceptRequest(checkNotNull(invitation.id), ownerGroup.id, requester = owner).andExpect {
            status { isNotFound() }
            jsonPath("$.code") { value("INVITATION_NOT_FOUND") }
        }
        acceptRequest(Long.MAX_VALUE, inviteeGroup.id).andExpect {
            status { isNotFound() }
            jsonPath("$.code") { value("INVITATION_NOT_FOUND") }
        }
    }

    @Test
    fun `그룹 ID가 누락되거나 읽을 수 없는 코드면 400 INVALID_INPUT을 반환한다`() {
        val invitation = persist(CalendarMemberInvitation.create(calendar, owner, invitee, CalendarRole.VIEWER))

        listOf(null, "!!", "0").forEach { groupId ->
            acceptRequest(checkNotNull(invitation.id), groupId).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("INVALID_INPUT") }
                jsonPath("$.errors[0].field") { value("groupId") }
            }
        }
    }

    @Test
    fun `다른 회원의 그룹과 없는 그룹은 404 GROUP_NOT_FOUND를 반환한다`() {
        val invitation = persist(CalendarMemberInvitation.create(calendar, owner, invitee, CalendarRole.VIEWER))
        val ownerGroup = persist(CalendarGroup.create(owner, "내 일정", 1))

        listOf(checkNotNull(ownerGroup.id), Long.MAX_VALUE).forEach { groupId ->
            acceptRequest(checkNotNull(invitation.id), groupId).andExpect {
                status { isNotFound() }
                jsonPath("$.code") { value("GROUP_NOT_FOUND") }
            }
        }
    }

    @ParameterizedTest
    @EnumSource(value = CalendarMemberInvitationStatus::class, names = ["DECLINED", "ACCEPTED"])
    fun `이용 관계가 없고 이미 처리된 초대는 409 INVITATION_ALREADY_RESPONDED를 반환한다`(
        invitationStatus: CalendarMemberInvitationStatus,
    ) {
        val invitation = persist(CalendarMemberInvitation.create(calendar, owner, invitee, CalendarRole.VIEWER))
        val group = persist(CalendarGroup.create(invitee, "받은 일정", 0))
        markInvitationResponded(invitation, invitationStatus)

        acceptRequest(checkNotNull(invitation.id), group.id).andExpect {
            status { isConflict() }
            jsonPath("$.code") { value("INVITATION_ALREADY_RESPONDED") }
        }
        assertNull(subscribeRepository.findByUserIdAndCalendarId(checkNotNull(invitee.id), checkNotNull(calendar.id)))
    }

    @Test
    fun `초대 후 이미 캘린더를 구독했다면 409를 반환하고 기존 관계와 초대를 유지한다`() {
        val invitation = persist(CalendarMemberInvitation.create(calendar, owner, invitee, CalendarRole.EDITOR))
        val existingGroup = persist(CalendarGroup.create(invitee, "구독 일정", 0))
        val existingRelation = persist(Subscribe.create(invitee, existingGroup, calendar, CalendarRole.SUBSCRIBER, null))
        val requestedGroup = persist(CalendarGroup.create(invitee, "받은 일정", 1))
        val invitationId = checkNotNull(invitation.id)

        acceptRequest(invitationId, requestedGroup.id).andExpect {
            status { isConflict() }
            jsonPath("$.code") { value("CALENDAR_RELATION_ALREADY_EXISTS") }
        }
        em.flush()
        em.clear()

        val relation = assertNotNull(
            subscribeRepository.findByUserIdAndCalendarId(checkNotNull(invitee.id), checkNotNull(calendar.id)),
        )
        assertEquals(existingRelation.id, relation.id)
        assertEquals(existingGroup.id, relation.group.id)
        assertEquals(CalendarRole.SUBSCRIBER, relation.role)
        val pending = assertNotNull(em.find(CalendarMemberInvitation::class.java, invitationId))
        assertEquals(CalendarMemberInvitationStatus.PENDING, pending.status)
        assertNull(pending.respondedAt)
    }

    @Test
    fun `수락 전 관계 조회 이후 구독이 먼저 저장되어도 409를 반환한다`() {
        val invitation = persist(CalendarMemberInvitation.create(calendar, owner, invitee, CalendarRole.EDITOR))
        val group = persist(CalendarGroup.create(invitee, "받은 일정", 0))
        persist(Subscribe.create(invitee, group, calendar, CalendarRole.SUBSCRIBER, null))
        // 사전 조회만 통과시켜 저장 단계의 MySQL 유일 제약 위반 응답을 확인한다.
        doReturn(false).`when`(subscribeRepository).existsByUserIdAndCalendarId(
            checkNotNull(invitee.id),
            checkNotNull(calendar.id),
        )

        acceptRequest(checkNotNull(invitation.id), group.id).andExpect {
            status { isConflict() }
            jsonPath("$.code") { value("CALENDAR_RELATION_ALREADY_EXISTS") }
        }
    }

    private fun inviteRequest(
        requester: User = owner,
        calendarId: Long = checkNotNull(calendar.id),
        tag: String = publicIds.encode(PublicIdKind.USER, checkNotNull(invitee.id)),
        role: CalendarRole = CalendarRole.EDITOR,
    ) = mockMvc.post("/api/v1/calendars/{calendarId}/invitations", code(PublicIdKind.CALENDAR, calendarId)) {
        with(loginAs(requester))
        contentType = MediaType.APPLICATION_JSON
        content = """{"inviteeTag": "$tag", "role": "$role"}"""
    }

    private fun getReceivedInvitations(user: User) = mockMvc.get("/api/v1/calendar-invitations") {
        with(loginAs(user))
    }

    private fun acceptRequest(invitationId: Long, groupId: Any?, requester: User = invitee) =
        mockMvc.post("/api/v1/calendar-invitations/{invitationId}/accept", code(PublicIdKind.CALENDAR_INVITATION, invitationId)) {
            with(loginAs(requester))
            contentType = MediaType.APPLICATION_JSON
            content = when (groupId) {
                null -> "{}"
                is String -> """{"groupId": "$groupId"}""" // 읽을 수 없는 코드를 그대로 보낸다
                else -> """{"groupId": "${code(PublicIdKind.GROUP, groupId as Long)}"}"""
            }
        }

    private fun declineRequest(invitationId: Long, requester: User = invitee) =
        mockMvc.post("/api/v1/calendar-invitations/{invitationId}/decline", code(PublicIdKind.CALENDAR_INVITATION, invitationId)) {
            with(loginAs(requester))
        }

    private fun markInvitationResponded(
        invitation: CalendarMemberInvitation,
        status: CalendarMemberInvitationStatus,
    ) {
        em.createQuery(
            "update CalendarMemberInvitation i set i.status = :status, i.respondedAt = :respondedAt where i.id = :id",
        )
            .setParameter("status", status)
            .setParameter("respondedAt", invitation.createdAt)
            .setParameter("id", checkNotNull(invitation.id))
            .executeUpdate()
        em.clear()
    }

    private fun loginAs(user: User) =
        authentication(UsernamePasswordAuthenticationToken(checkNotNull(user.id).toString(), null, emptyList()))

    private fun join(user: User, role: CalendarRole, target: Calendar = calendar) {
        val group = persist(CalendarGroup.create(user, target.name, 0))
        persist(Subscribe.create(user, group, target, role, null))
    }

    private fun <T : Any> persist(entity: T): T = entity.also { em.persist(it) }
}

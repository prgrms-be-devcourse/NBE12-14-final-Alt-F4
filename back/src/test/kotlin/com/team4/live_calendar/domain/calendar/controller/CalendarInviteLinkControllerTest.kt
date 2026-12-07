package com.team4.live_calendar.domain.calendar.controller

import com.team4.live_calendar.global.publicid.PublicIdKind
import com.team4.live_calendar.global.publicid.code
import com.jayway.jsonpath.JsonPath
import com.team4.live_calendar.domain.calendar.entity.Calendar
import com.team4.live_calendar.domain.calendar.entity.CalendarGroup
import com.team4.live_calendar.domain.calendar.entity.CalendarInvitation
import com.team4.live_calendar.domain.calendar.entity.CalendarRole
import com.team4.live_calendar.domain.calendar.entity.InvitationStatus
import com.team4.live_calendar.domain.calendar.entity.Subscribe
import com.team4.live_calendar.domain.calendar.repository.CalendarGroupRepository
import com.team4.live_calendar.domain.calendar.repository.SubscribeRepository
import com.team4.live_calendar.domain.user.entity.User
import com.team4.live_calendar.global.security.OpaqueToken
import jakarta.persistence.EntityManager
import org.hamcrest.Matchers.hasLength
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
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.transaction.annotation.Transactional
import java.time.Duration
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class CalendarInviteLinkControllerTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val em: EntityManager,
) {

    @MockitoSpyBean
    private lateinit var calendarGroupRepository: CalendarGroupRepository

    @MockitoSpyBean
    private lateinit var subscribeRepository: SubscribeRepository

    private lateinit var owner: User
    private lateinit var calendar: Calendar

    @BeforeEach
    fun setUp() {
        owner = persist(User.signUp("owner@mail.com", "{bcrypt}hash", "소유자"))
        calendar = persist(Calendar.create("팀 일정", null, null))
        join(owner, CalendarRole.OWNER)
    }

    @ParameterizedTest
    @EnumSource(value = CalendarRole::class, names = ["VIEWER", "EDITOR"])
    fun `소유자가 링크를 발급하면 201과 7일간 유효한 토큰을 반환하고 해시를 저장한다`(role: CalendarRole) {
        val requestStartedAt = Instant.now()
        val response = issueRequest(role = role).andExpect {
            status { isCreated() }
            jsonPath("$.token") { value(hasLength(43)) }
            jsonPath("$.role") { value(role.name) }
            jsonPath("$.expiresAt") { isString() }
            jsonPath("$.createdAt") { isString() }
        }.andReturn().response.contentAsString
        val requestFinishedAt = Instant.now()

        val token = JsonPath.read<String>(response, "$.token")
        val createdAt = Instant.parse(JsonPath.read<String>(response, "$.createdAt"))
        val expiresAt = Instant.parse(JsonPath.read<String>(response, "$.expiresAt"))
        val lifetime = Duration.ofDays(7)
        val timestampTolerance = Duration.ofMillis(1)
        assertTrue(expiresAt >= requestStartedAt.plus(lifetime).minus(timestampTolerance))
        assertTrue(expiresAt <= requestFinishedAt.plus(lifetime).plus(timestampTolerance))

        em.flush()
        em.clear()
        val link = findLinks(calendar).single()
        assertEquals(OpaqueToken.hash(token), link.tokenHash)
        assertNotEquals(token, link.tokenHash)
        assertEquals(role, link.role)
        assertEquals(InvitationStatus.ACTIVE, link.status)
        assertEquals(owner.id, link.user.id)
        assertTrue(Duration.between(createdAt, link.createdAt).abs() <= timestampTolerance)
        assertTrue(Duration.between(expiresAt, link.expiresAt).abs() <= timestampTolerance)
    }

    @Test
    fun `링크를 재발급하면 같은 캘린더의 기존 링크만 폐기한다`() {
        val oldToken = issueToken(CalendarRole.VIEWER)
        val secondLink = persistLink(calendar)
        val anotherCalendar = persist(Calendar.create("다른 일정", null, null))
        val unrelated = persistLink(anotherCalendar)

        val newToken = issueToken(CalendarRole.EDITOR)

        em.flush()
        em.clear()
        assertNotEquals(oldToken, newToken)
        val links = findLinks(calendar).associateBy { it.tokenHash }
        assertEquals(3, links.size)
        assertEquals(InvitationStatus.REVOKED, links.getValue(OpaqueToken.hash(oldToken)).status)
        assertEquals(InvitationStatus.REVOKED, links.getValue(secondLink.tokenHash).status)
        val active = links.getValue(OpaqueToken.hash(newToken))
        assertEquals(InvitationStatus.ACTIVE, active.status)
        assertEquals(CalendarRole.EDITOR, active.role)
        assertEquals(InvitationStatus.ACTIVE, em.find(CalendarInvitation::class.java, unrelated.id).status)
    }

    @Test
    fun `소유자가 링크를 폐기하면 다시 폐기해도 204이고 기존 이용 관계는 남는다`() {
        val guest = createGuest()
        val group = createGuestGroup(guest)
        val token = issueToken(CalendarRole.EDITOR)
        previewRequest(token, guest).andExpect { status { isOk() } }
        acceptRequest(token, guest, group.id).andExpect { status { isOk() } }
        val relationId = assertNotNull(findRelation(guest)).id

        revokeRequest().andExpect { status { isNoContent() } }
        revokeRequest().andExpect { status { isNoContent() } }
        em.flush()
        em.clear()

        previewRequest(token, guest).andExpect {
            status { isNotFound() }
            jsonPath("$.code") { value("INVITE_LINK_NOT_FOUND") }
        }
        acceptRequest(token, guest, group.id).andExpect {
            status { isNotFound() }
            jsonPath("$.code") { value("INVITE_LINK_NOT_FOUND") }
        }
        assertEquals(InvitationStatus.REVOKED, findLinks(calendar).single().status)
        val retained = assertNotNull(findRelation(guest))
        assertEquals(relationId, retained.id)
        assertEquals(CalendarRole.EDITOR, retained.role)
        assertEquals(group.id, retained.group.id)
    }

    @Test
    fun `편집자가 링크를 폐기하면 403 FORBIDDEN이고 기존 링크는 유효하다`() {
        val editor = createGuest()
        join(editor, CalendarRole.EDITOR)
        val token = issueToken(CalendarRole.VIEWER)

        revokeRequest(requester = editor).andExpect {
            status { isForbidden() }
            jsonPath("$.code") { value("FORBIDDEN") }
        }
        previewRequest(token, editor).andExpect { status { isOk() } }
    }

    @Test
    fun `없는 캘린더의 링크를 폐기하면 404 CALENDAR_NOT_FOUND를 반환한다`() {
        revokeRequest(calendarId = Long.MAX_VALUE).andExpect {
            status { isNotFound() }
            jsonPath("$.code") { value("CALENDAR_NOT_FOUND") }
        }
    }

    @Test
    fun `편집자가 링크를 발급하면 403 FORBIDDEN을 반환한다`() {
        val editor = persist(User.signUp("editor@mail.com", "{bcrypt}hash", "편집자"))
        join(editor, CalendarRole.EDITOR)

        issueRequest(requester = editor).andExpect {
            status { isForbidden() }
            jsonPath("$.code") { value("FORBIDDEN") }
        }
    }

    @Test
    fun `로그인하지 않으면 링크를 발급할 수 없다`() {
        issueRequest(requester = null).andExpect {
            status { isUnauthorized() }
            jsonPath("$.code") { value("UNAUTHORIZED") }
        }
    }

    @Test
    fun `없는 캘린더에 링크를 발급하면 404 CALENDAR_NOT_FOUND를 반환한다`() {
        issueRequest(calendarId = Long.MAX_VALUE).andExpect {
            status { isNotFound() }
            jsonPath("$.code") { value("CALENDAR_NOT_FOUND") }
        }
    }

    @Test
    fun `역할이 누락되거나 소유자·구독자이면 400 INVALID_INPUT을 반환한다`() {
        listOf(null, CalendarRole.OWNER, CalendarRole.SUBSCRIBER).forEach { role ->
            issueRequest(role = role).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("INVALID_INPUT") }
            }
        }
    }

    @Test
    fun `링크를 조회하면 캘린더와 권한이 표시되고 이용 관계는 생기지 않는다`() {
        val guest = createGuest()
        val token = issueToken(CalendarRole.EDITOR)
        em.flush()
        em.clear()
        val expiresAt = findLinks(calendar).single().expiresAt

        val response = previewRequest(token, guest).andExpect {
            status { isOk() }
            jsonPath("$.calendarId") { value(code(PublicIdKind.CALENDAR, checkNotNull(calendar.id))) }
            jsonPath("$.calendarName") { value(calendar.name) }
            jsonPath("$.role") { value("EDITOR") }
            jsonPath("$.alreadyMember") { value(false) }
        }.andReturn().response.contentAsString

        assertEquals(expiresAt, Instant.parse(JsonPath.read<String>(response, "$.expiresAt")))
        assertNull(findRelation(guest))
    }

    @ParameterizedTest
    @EnumSource(value = CalendarRole::class, names = ["VIEWER", "EDITOR"])
    fun `링크를 수락하면 지정된 권한으로 추가되고 다시 수락해도 이용 관계가 유지된다`(role: CalendarRole) {
        val guest = createGuest()
        val group = createGuestGroup(guest)
        val anotherGroup = persist(CalendarGroup.create(guest, "다른 그룹", 1))
        val token = issueToken(role)

        acceptRequest(token, guest, group.id).andExpect {
            status { isOk() }
            jsonPath("$.calendarId") { value(code(PublicIdKind.CALENDAR, checkNotNull(calendar.id))) }
        }
        em.flush()
        em.clear()

        val relation = assertNotNull(findRelation(guest))
        assertEquals(role, relation.role)
        assertEquals(group.id, relation.group.id)
        previewRequest(token, guest).andExpect {
            status { isOk() }
            jsonPath("$.alreadyMember") { value(true) }
        }

        acceptRequest(token, guest, anotherGroup.id).andExpect {
            status { isOk() }
            jsonPath("$.calendarId") { value(code(PublicIdKind.CALENDAR, checkNotNull(calendar.id))) }
        }
        em.flush()
        em.clear()

        val repeated = assertNotNull(findRelation(guest))
        assertEquals(relation.id, repeated.id)
        assertEquals(role, repeated.role)
        assertEquals(group.id, repeated.group.id)
    }

    @Test
    fun `이미 구독 중이면 링크를 수락해도 기존 권한과 그룹을 유지한다`() {
        val guest = createGuest()
        join(guest, CalendarRole.SUBSCRIBER)
        val original = assertNotNull(findRelation(guest))
        val originalGroupId = original.group.id
        val newGroup = persist(CalendarGroup.create(guest, "옮길 그룹", 1))
        val token = issueToken(CalendarRole.EDITOR)

        acceptRequest(token, guest, assertNotNull(findRelation(owner)).group.id).andExpect {
            status { isNotFound() }
            jsonPath("$.code") { value("GROUP_NOT_FOUND") }
        }
        acceptRequest(token, guest, newGroup.id).andExpect {
            status { isOk() }
            jsonPath("$.calendarId") { value(code(PublicIdKind.CALENDAR, checkNotNull(calendar.id))) }
        }
        em.flush()
        em.clear()

        val retained = assertNotNull(findRelation(guest))
        assertEquals(original.id, retained.id)
        assertEquals(CalendarRole.SUBSCRIBER, retained.role)
        assertEquals(originalGroupId, retained.group.id)
    }

    @Test
    fun `잘못되거나 만료되거나 폐기된 링크와 허용되지 않는 권한의 링크는 404를 반환한다`() {
        val guest = createGuest()
        val group = createGuestGroup(guest)
        val revoked = issueToken(CalendarRole.VIEWER)
        issueToken(CalendarRole.EDITOR)
        val expired = saveToken(CalendarRole.VIEWER, Instant.now().minus(Duration.ofDays(1)))
        val ownerRole = saveToken(CalendarRole.OWNER)
        val subscriberRole = saveToken(CalendarRole.SUBSCRIBER)

        listOf("invalid-token", OpaqueToken.generate(), expired, revoked, ownerRole, subscriberRole).forEach { token ->
            previewRequest(token, guest).andExpect {
                status { isNotFound() }
                jsonPath("$.code") { value("INVITE_LINK_NOT_FOUND") }
            }
            acceptRequest(token, guest, group.id).andExpect {
                status { isNotFound() }
                jsonPath("$.code") { value("INVITE_LINK_NOT_FOUND") }
            }
        }
        assertNull(findRelation(guest))
    }

    @Test
    fun `그룹이 없거나 다른 회원 소유이면 404 GROUP_NOT_FOUND를 반환한다`() {
        val guest = createGuest()
        val ownerGroupId = checkNotNull(assertNotNull(findRelation(owner)).group.id)
        val token = issueToken(CalendarRole.VIEWER)

        listOf(ownerGroupId, Long.MAX_VALUE).forEach { groupId ->
            acceptRequest(token, guest, groupId).andExpect {
                status { isNotFound() }
                jsonPath("$.code") { value("GROUP_NOT_FOUND") }
            }
        }
        assertNull(findRelation(guest))
    }

    @Test
    fun `수락 중 선택한 그룹이 먼저 삭제되면 404 GROUP_NOT_FOUND를 반환한다`() {
        val guest = createGuest()
        val group = createGuestGroup(guest)
        val groupId = checkNotNull(group.id)
        val token = issueToken(CalendarRole.VIEWER)
        em.flush()
        em.detach(group)
        val deleted = em.createQuery("delete from CalendarGroup g where g.id = :groupId")
            .setParameter("groupId", groupId)
            .executeUpdate()
        assertEquals(1, deleted)
        // 이전 조회 결과만 반환하고 실제 저장은 MySQL 외래 키 검사를 거친다.
        doReturn(group).`when`(calendarGroupRepository).findByIdAndUserId(groupId, checkNotNull(guest.id))

        acceptRequest(token, guest, groupId).andExpect {
            status { isNotFound() }
            jsonPath("$.code") { value("GROUP_NOT_FOUND") }
        }
    }

    @Test
    fun `수락 전 관계 조회 이후 구독이 먼저 저장되면 409를 반환한다`() {
        val guest = createGuest()
        val group = createGuestGroup(guest)
        persist(Subscribe.create(guest, group, calendar, CalendarRole.SUBSCRIBER, null))
        val token = issueToken(CalendarRole.EDITOR)
        doReturn(false).`when`(subscribeRepository).existsByUserIdAndCalendarId(
            checkNotNull(guest.id),
            checkNotNull(calendar.id),
        )

        acceptRequest(token, guest, group.id).andExpect {
            status { isConflict() }
            jsonPath("$.code") { value("CALENDAR_RELATION_ALREADY_EXISTS") }
        }
    }

    @Test
    fun `그룹 ID가 누락되거나 읽을 수 없는 코드면 400 INVALID_INPUT을 반환한다`() {
        val guest = createGuest()
        val token = issueToken(CalendarRole.VIEWER)

        listOf(null, "!!", "0").forEach { groupId ->
            acceptRequest(token, guest, groupId).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("INVALID_INPUT") }
                jsonPath("$.errors[0].field") { value("groupId") }
            }
        }
        assertNull(findRelation(guest))
    }

    @Test
    fun `로그인하지 않으면 링크를 조회하거나 수락할 수 없다`() {
        val guest = createGuest()
        val group = createGuestGroup(guest)
        val token = issueToken(CalendarRole.VIEWER)

        previewRequest(token, requester = null).andExpect {
            status { isUnauthorized() }
            jsonPath("$.code") { value("UNAUTHORIZED") }
        }
        acceptRequest(token, requester = null, groupId = group.id).andExpect {
            status { isUnauthorized() }
            jsonPath("$.code") { value("UNAUTHORIZED") }
        }
        assertNull(findRelation(guest))
    }

    private fun issueRequest(
        calendarId: Long = checkNotNull(calendar.id),
        requester: User? = owner,
        role: CalendarRole? = CalendarRole.VIEWER,
    ) = mockMvc.post("/api/v1/calendars/{calendarId}/invite-links", code(PublicIdKind.CALENDAR, calendarId)) {
        requester?.let { with(loginAs(it)) }
        contentType = MediaType.APPLICATION_JSON
        content = if (role == null) "{}" else """{"role": "$role"}"""
    }

    private fun revokeRequest(calendarId: Long = checkNotNull(calendar.id), requester: User = owner) =
        mockMvc.delete("/api/v1/calendars/{calendarId}/invite-links", code(PublicIdKind.CALENDAR, calendarId)) {
            with(loginAs(requester))
        }

    private fun previewRequest(token: String, requester: User?) =
        mockMvc.get("/api/v1/calendar-invite-links/{token}", token) {
            requester?.let { with(loginAs(it)) }
        }

    private fun acceptRequest(token: String, requester: User?, groupId: Any?) =
        mockMvc.post("/api/v1/calendar-invite-links/{token}/accept", token) {
            requester?.let { with(loginAs(it)) }
            contentType = MediaType.APPLICATION_JSON
            content = when (groupId) {
                null -> "{}"
                is String -> """{"groupId": "$groupId"}""" // 읽을 수 없는 코드를 그대로 보낸다
                else -> """{"groupId": "${code(PublicIdKind.GROUP, groupId as Long)}"}"""
            }
        }

    private fun issueToken(role: CalendarRole): String {
        val response = issueRequest(role = role).andExpect {
            status { isCreated() }
        }.andReturn().response.contentAsString
        return JsonPath.read(response, "$.token")
    }

    private fun saveToken(role: CalendarRole, expiresAt: Instant = Instant.now().plus(Duration.ofDays(1))): String {
        val token = OpaqueToken.generate()
        persist(CalendarInvitation.create(calendar, owner, OpaqueToken.hash(token), expiresAt, role))
        return token
    }

    private fun persistLink(target: Calendar): CalendarInvitation =
        persist(
            CalendarInvitation.create(target, owner, OpaqueToken.hash(OpaqueToken.generate()), Instant.now().plus(Duration.ofDays(1))),
        )

    private fun findLinks(target: Calendar): List<CalendarInvitation> = em.createQuery(
        "select i from CalendarInvitation i where i.calendar.id = :calendarId",
        CalendarInvitation::class.java,
    ).setParameter("calendarId", checkNotNull(target.id)).resultList

    private fun findRelation(user: User): Subscribe? =
        subscribeRepository.findByUserIdAndCalendarId(checkNotNull(user.id), checkNotNull(calendar.id))

    private fun createGuest(): User = persist(User.signUp("guest@mail.com", "{bcrypt}hash", "수신자"))

    private fun createGuestGroup(guest: User): CalendarGroup = persist(CalendarGroup.create(guest, "받은 일정", 0))

    private fun loginAs(user: User) =
        authentication(UsernamePasswordAuthenticationToken(checkNotNull(user.id).toString(), null, emptyList()))

    private fun join(user: User, role: CalendarRole) {
        val group = persist(CalendarGroup.create(user, calendar.name, 0))
        persist(Subscribe.create(user, group, calendar, role, null))
    }

    private fun <T : Any> persist(entity: T): T = entity.also { em.persist(it) }
}

package com.team4.live_calendar.domain.calendar.controller

import com.jayway.jsonpath.JsonPath
import com.team4.live_calendar.domain.calendar.entity.Calendar
import com.team4.live_calendar.domain.calendar.entity.CalendarGroup
import com.team4.live_calendar.domain.calendar.entity.CalendarInvitation
import com.team4.live_calendar.domain.calendar.entity.CalendarRole
import com.team4.live_calendar.domain.calendar.entity.InvitationStatus
import com.team4.live_calendar.domain.calendar.entity.Subscribe
import com.team4.live_calendar.domain.calendar.repository.SubscribeRepository
import com.team4.live_calendar.domain.user.entity.User
import com.team4.live_calendar.global.security.OpaqueToken
import jakarta.persistence.EntityManager
import org.hamcrest.Matchers.hasLength
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.transaction.annotation.Transactional
import java.time.Duration
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class CalendarInviteLinkControllerTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val em: EntityManager,
) {

    @Autowired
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
            jsonPath("$.calendarId") { value(checkNotNull(calendar.id)) }
            jsonPath("$.calendarName") { value(calendar.name) }
            jsonPath("$.role") { value("EDITOR") }
            jsonPath("$.alreadyMember") { value(false) }
        }.andReturn().response.contentAsString

        assertEquals(expiresAt, Instant.parse(JsonPath.read<String>(response, "$.expiresAt")))
        assertNull(findRelation(guest))
    }

    @Test
    fun `잘못되거나 만료되거나 폐기된 링크와 허용되지 않는 권한의 링크는 404를 반환한다`() {
        val guest = createGuest()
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
        }
        assertNull(findRelation(guest))
    }

    @Test
    fun `로그인하지 않으면 링크를 조회할 수 없다`() {
        val token = issueToken(CalendarRole.VIEWER)

        previewRequest(token, requester = null).andExpect {
            status { isUnauthorized() }
            jsonPath("$.code") { value("UNAUTHORIZED") }
        }
    }

    private fun issueRequest(
        calendarId: Long = checkNotNull(calendar.id),
        requester: User? = owner,
        role: CalendarRole? = CalendarRole.VIEWER,
    ) = mockMvc.post("/api/v1/calendars/{calendarId}/invite-links", calendarId) {
        requester?.let { with(loginAs(it)) }
        contentType = MediaType.APPLICATION_JSON
        content = if (role == null) "{}" else """{"role": "$role"}"""
    }

    private fun previewRequest(token: String, requester: User?) =
        mockMvc.get("/api/v1/calendar-invite-links/{token}", token) {
            requester?.let { with(loginAs(it)) }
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

    private fun loginAs(user: User) =
        authentication(UsernamePasswordAuthenticationToken(checkNotNull(user.id).toString(), null, emptyList()))

    private fun join(user: User, role: CalendarRole) {
        val group = persist(CalendarGroup.create(user, calendar.name, 0))
        persist(Subscribe.create(user, group, calendar, role, null))
    }

    private fun <T : Any> persist(entity: T): T = entity.also { em.persist(it) }
}

package com.team4.live_calendar.domain.room.controller

import com.team4.live_calendar.global.publicid.code
import com.team4.live_calendar.global.publicid.pk
import com.jayway.jsonpath.JsonPath
import com.team4.live_calendar.domain.calendar.entity.CalendarGroup
import com.team4.live_calendar.domain.room.dto.RoomCreateRequest
import com.team4.live_calendar.domain.room.dto.RoomDetailResponse
import com.team4.live_calendar.domain.room.dto.RoomInvitationCreateRequest
import com.team4.live_calendar.domain.room.dto.RoomJoinRequest
import com.team4.live_calendar.domain.room.entity.RoomInvitation
import com.team4.live_calendar.domain.room.entity.SchedulingRoom
import com.team4.live_calendar.domain.room.realtime.RoomSignal
import com.team4.live_calendar.domain.room.realtime.RoomSignalType
import com.team4.live_calendar.domain.room.repository.RoomInvitationRepository
import com.team4.live_calendar.domain.room.repository.RoomMessageRepository
import com.team4.live_calendar.domain.room.service.RoomInvitationService
import com.team4.live_calendar.domain.room.service.RoomInviteLinkService
import com.team4.live_calendar.domain.room.service.RoomService
import com.team4.live_calendar.domain.user.entity.User
import com.team4.live_calendar.global.idempotency.IdempotencyService
import com.team4.live_calendar.global.publicid.PublicIdKind
import com.team4.live_calendar.global.publicid.PublicIds
import jakarta.persistence.EntityManager
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID
import kotlin.test.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.data.domain.PageRequest
import org.springframework.http.MediaType
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.patch
import org.springframework.test.web.servlet.post
import org.springframework.transaction.annotation.Transactional

// 같은 요청이 다시 와도 한 번만 처리되는지 (멱등성 키, 채팅 클라이언트 id)와 대기 초대가 남지 않는지
// 동시에 겹치는 경우는 RoomConcurrencyTest (실제 커밋)
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@RecordApplicationEvents
class RoomDuplicateRequestControllerTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val roomService: RoomService,
    @Autowired private val roomInvitationService: RoomInvitationService,
    @Autowired private val roomInviteLinkService: RoomInviteLinkService,
    @Autowired private val roomInvitationRepository: RoomInvitationRepository,
    @Autowired private val roomMessageRepository: RoomMessageRepository,
    @Autowired private val publicIds: PublicIds,
    @Autowired private val em: EntityManager,
) {

    @Autowired
    lateinit var events: ApplicationEvents

    private lateinit var owner: User
    private lateinit var guest: User
    private lateinit var ownerGroup: CalendarGroup
    private lateinit var guestGroup: CalendarGroup
    private lateinit var room: RoomDetailResponse

    @BeforeEach
    fun setUp() {
        owner = persist(User.signUp("owner@mail.com", "{bcrypt}hash", "방장"))
        guest = persist(User.signUp("guest@mail.com", "{bcrypt}hash", "손님"))
        ownerGroup = persist(CalendarGroup.create(owner, "모임", null))
        guestGroup = persist(CalendarGroup.create(guest, "모임", null))
        room = roomService.create(requireNotNull(owner.id), roomRequest("친구 모임"))
    }

    private fun <T : Any> persist(entity: T): T = entity.also { em.persist(it) }

    private fun loginAs(user: User) =
        authentication(UsernamePasswordAuthenticationToken(user.id.toString(), null, emptyList()))

    // 11/24~28, 매일 09:00~18:00 (서울)
    private fun roomRequest(name: String) = RoomCreateRequest(
        name = name,
        startDate = LocalDate.parse("2026-11-24"),
        endDate = LocalDate.parse("2026-11-28"),
        dailyStartTime = LocalTime.parse("09:00"),
        dailyEndTime = LocalTime.parse("18:00"),
        timezone = "Asia/Seoul",
        groupId = requireNotNull(ownerGroup.id),
    )

    private fun roomJson(name: String) =
        """{"name":"$name","startDate":"2026-11-24","endDate":"2026-11-28","dailyStartTime":"09:00","dailyEndTime":"18:00","timezone":"Asia/Seoul","groupId": "${code(PublicIdKind.GROUP, ownerGroup.id)}"}"""

    private fun eventJson(title: String = "저녁 약속", start: String = "14:00", version: Long? = null) =
        """{"title":"$title","startAt":"2026-11-25T$start:00+09:00","endAt":"2026-11-25T15:30:00+09:00"${version?.let { ",\"version\":$it" } ?: ""}}"""

    private fun createRoom(key: String?, name: String = "스터디") =
        mockMvc.post("/api/v1/rooms") {
            with(loginAs(owner))
            key?.let { header(IdempotencyService.HEADER, it) }
            contentType = MediaType.APPLICATION_JSON
            content = roomJson(name)
        }

    private fun confirm(key: String?, body: String = eventJson()) =
        mockMvc.post("/api/v1/rooms/${code(PublicIdKind.ROOM, room.id)}/events") {
            with(loginAs(owner))
            key?.let { header(IdempotencyService.HEADER, it) }
            contentType = MediaType.APPLICATION_JSON
            content = body
        }

    private fun update(by: User, eventId: Long, key: String, body: String) =
        mockMvc.patch("/api/v1/rooms/${code(PublicIdKind.ROOM, room.id)}/events/${code(PublicIdKind.EVENT, eventId)}") {
            with(loginAs(by))
            header(IdempotencyService.HEADER, key)
            contentType = MediaType.APPLICATION_JSON
            content = body
        }

    private fun cancel(eventId: Long, key: String) =
        mockMvc.delete("/api/v1/rooms/${code(PublicIdKind.ROOM, room.id)}/events/${code(PublicIdKind.EVENT, eventId)}") {
            with(loginAs(owner))
            header(IdempotencyService.HEADER, key)
        }

    private fun sendChat(by: User, text: String, clientMessageId: String?) =
        mockMvc.post("/api/v1/rooms/${code(PublicIdKind.ROOM, room.id)}/messages") {
            with(loginAs(by))
            contentType = MediaType.APPLICATION_JSON
            content = clientMessageId?.let { """{"content":"$text","clientMessageId":"$it"}""" } ?: """{"content":"$text"}"""
        }

    private fun roomEventCount(): Int =
        mockMvc.get("/api/v1/rooms/${code(PublicIdKind.ROOM, room.id)}/events") {
            with(loginAs(owner))
            param("from", "2026-11-23T15:00:00Z")
            param("to", "2026-11-28T15:00:00Z")
        }.andReturn().response.contentAsString.let { JsonPath.read<List<Any>>(it, "$").size }

    private fun ResultActionsDsl.json(path: String): Any? =
        JsonPath.read(andReturn().response.contentAsString, path)

    private fun roomEntity(): SchedulingRoom =
        em.find(SchedulingRoom::class.java, room.id)

    private fun chatSignals(): Int =
        events.stream(RoomSignal::class.java).filter { it.type == RoomSignalType.CHAT_MESSAGE }.count().toInt()

    @Test
    fun `확정을 같은 키로 다시 보내면 첫 응답을 그대로 받고 일정은 하나다`() {
        // given
        val key = UUID.randomUUID().toString()
        val first = confirm(key).andExpect { status { isCreated() } }.json("$.id")

        // when
        val second = confirm(key)

        // then
        second.andExpect {
            status { isCreated() }
            jsonPath("$.id") { value(first) }
        }
        assertEquals(1, roomEventCount())
    }

    @Test
    fun `Idempotency-Key 헤더가 없으면 400 IDEMPOTENCY_KEY_REQUIRED`() {
        // when
        val result = confirm(key = null)

        // then
        result.andExpect {
            status { isBadRequest() }
            jsonPath("$.code") { value("IDEMPOTENCY_KEY_REQUIRED") }
        }
        assertEquals(0, roomEventCount())
    }

    @Test
    fun `같은 키로 다른 내용을 보내면 422 IDEMPOTENCY_KEY_REUSED`() {
        // given
        val key = UUID.randomUUID().toString()
        confirm(key).andExpect { status { isCreated() } }

        // when
        val result = confirm(key, eventJson(title = "점심 약속"))

        // then
        result.andExpect {
            status { isUnprocessableContent() }
            jsonPath("$.code") { value("IDEMPOTENCY_KEY_REUSED") }
        }
        assertEquals(1, roomEventCount())
    }

    @Test
    fun `수정을 같은 키로 다시 보내면 409가 아니라 첫 응답을 받고 다른 사람의 옛 version은 여전히 409`() {
        // given
        val eventId = pk(PublicIdKind.EVENT, confirm(UUID.randomUUID().toString()).json("$.id") as String)
        val key = UUID.randomUUID().toString()
        val body = eventJson(start = "15:00", version = 0)
        val first = update(owner, eventId, key, body).andExpect { status { isOk() } }.json("$.version")

        // when
        val retry = update(owner, eventId, key, body)
        val others = update(owner, eventId, UUID.randomUUID().toString(), eventJson(start = "13:00", version = 0))

        // then
        retry.andExpect {
            status { isOk() }
            jsonPath("$.version") { value(first) }
        }
        others.andExpect {
            status { isConflict() }
            jsonPath("$.code") { value("EVENT_VERSION_CONFLICT") }
        }
    }

    @Test
    fun `취소를 같은 키로 다시 보내면 404가 아니라 204`() {
        // given
        val eventId = pk(PublicIdKind.EVENT, confirm(UUID.randomUUID().toString()).json("$.id") as String)
        val key = UUID.randomUUID().toString()
        cancel(eventId, key).andExpect { status { isNoContent() } }

        // when
        val retry = cancel(eventId, key)

        // then
        retry.andExpect { status { isNoContent() } }
        assertEquals(0, roomEventCount())
    }

    @Test
    fun `방 만들기를 같은 키로 다시 보내면 같은 방을 받고 방은 하나만 생긴다`() {
        // given
        val key = UUID.randomUUID().toString()
        val first = createRoom(key).andExpect { status { isCreated() } }.json("$.id")

        // when
        val retry = createRoom(key)

        // then
        retry.andExpect {
            status { isCreated() }
            jsonPath("$.id") { value(first) }
        }
        mockMvc.get("/api/v1/rooms") { with(loginAs(owner)) }
            .andExpect { jsonPath("$.length()") { value(2) } } // setUp의 방 + 새 방 하나
    }

    @Test
    fun `채팅을 같은 클라이언트 id로 다시 보내면 같은 메시지를 받고 저장과 방 신호는 한 번이다`() {
        // given
        val clientMessageId = UUID.randomUUID().toString()
        val first = sendChat(owner, "안녕하세요", clientMessageId).andExpect { status { isCreated() } }.json("$.id")

        // when
        val retry = sendChat(owner, "안녕하세요", clientMessageId)

        // then
        retry.andExpect {
            status { isCreated() }
            jsonPath("$.id") { value(first) }
            jsonPath("$.clientMessageId") { value(clientMessageId) }
        }
        val roomPk = room.id
        assertEquals(1, roomMessageRepository.findRecent(roomPk, null, PageRequest.of(0, 10)).size)
        assertEquals(1, chatSignals())
    }

    @Test
    fun `채팅의 클라이언트 id가 비어 있으면 400 INVALID_INPUT`() {
        // when
        val result = sendChat(owner, "안녕하세요", clientMessageId = " ")

        // then
        result.andExpect {
            status { isBadRequest() }
            jsonPath("$.code") { value("INVALID_INPUT") }
            jsonPath("$.errors[0].field") { value("clientMessageId") }
        }
    }

    @Test
    fun `링크로 먼저 참여하면 대기 초대가 닫혀 나간 뒤에도 받은 초대에 다시 보이지 않는다`() {
        // given: 지정 초대를 받은 채 링크로 먼저 들어왔다
        val invitation = roomInvitationService.invite(requireNotNull(owner.id), room.id, RoomInvitationCreateRequest(requireNotNull(guest.id)))
        val token = roomInviteLinkService.issue(requireNotNull(owner.id), room.id).token
        roomInviteLinkService.accept(requireNotNull(guest.id), token, RoomJoinRequest(requireNotNull(guestGroup.id)))
        // 요청마다 트랜잭션이 따로인 실제와 같게, 불러 둔 초대(대기 중)를 비운다
        em.flush()
        em.clear()

        // when
        mockMvc.delete("/api/v1/rooms/${code(PublicIdKind.ROOM, room.id)}/members/me") { with(loginAs(guest)) }
            .andExpect { status { isNoContent() } }

        // then: 남아 있던 초대로 새 초대 없이 돌아올 수 없다
        mockMvc.get("/api/v1/invitations") { with(loginAs(guest)) }
            .andExpect { jsonPath("$.length()") { value(0) } }
        mockMvc.post("/api/v1/invitations/${code(PublicIdKind.ROOM_INVITATION, invitation.id)}/accept") {
            with(loginAs(guest))
            contentType = MediaType.APPLICATION_JSON
            content = """{"groupId": "${code(PublicIdKind.GROUP, guestGroup.id)}"}"""
        }.andExpect {
            status { isConflict() }
            jsonPath("$.code") { value("INVITATION_ALREADY_RESPONDED") }
        }
    }

    @Test
    fun `DB가 같은 방·같은 회원의 대기 초대를 둘 이상 저장하지 못하게 막는다`() {
        // given
        roomInvitationRepository.saveAndFlush(RoomInvitation.create(roomEntity(), owner, guest))

        // when·then
        assertThrows<DataIntegrityViolationException> {
            roomInvitationRepository.saveAndFlush(RoomInvitation.create(roomEntity(), owner, guest))
        }
    }

}

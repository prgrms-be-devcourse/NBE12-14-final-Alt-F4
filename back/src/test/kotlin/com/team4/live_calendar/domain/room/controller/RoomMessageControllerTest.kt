package com.team4.live_calendar.domain.room.controller

import com.team4.live_calendar.domain.calendar.entity.CalendarGroup
import com.team4.live_calendar.domain.room.dto.RoomCreateRequest
import com.team4.live_calendar.domain.room.dto.RoomDetailResponse
import com.team4.live_calendar.domain.room.dto.RoomMessageRequest
import com.team4.live_calendar.domain.room.entity.SchedulingRoom
import com.team4.live_calendar.domain.room.realtime.RoomSignal
import com.team4.live_calendar.domain.room.realtime.RoomSignalType
import com.team4.live_calendar.domain.room.service.RoomMembership
import com.team4.live_calendar.domain.room.service.RoomMessageService
import com.team4.live_calendar.domain.room.service.RoomService
import com.team4.live_calendar.domain.user.entity.User
import com.team4.live_calendar.global.publicid.PublicIdKind
import com.team4.live_calendar.global.publicid.PublicIds
import com.team4.live_calendar.global.publicid.code
import jakarta.persistence.EntityManager
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID
import kotlin.test.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication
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
class RoomMessageControllerTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val roomService: RoomService,
    @Autowired private val roomMembership: RoomMembership,
    @Autowired private val roomMessageService: RoomMessageService,
    @Autowired private val publicIds: PublicIds,
    @Autowired private val em: EntityManager,
) {

    // 생성자 주입은 안 된다 (테스트 인스턴스를 만든 뒤에 등록된다)
    @Autowired
    lateinit var events: ApplicationEvents

    private lateinit var owner: User
    private lateinit var guest: User
    private lateinit var room: RoomDetailResponse

    @BeforeEach
    fun setUp() {
        owner = persist(User.signUp("owner@mail.com", "{bcrypt}hash", "방장"))
        guest = persist(User.signUp("guest@mail.com", "{bcrypt}hash", "손님"))
        val ownerGroup = persist(CalendarGroup.create(owner, "모임", null))
        room = roomService.create(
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
        roomMembership.join(roomEntity(), guest, persist(CalendarGroup.create(guest, "모임", null)))
        events.clear()
    }

    private fun <T : Any> persist(entity: T): T = entity.also { em.persist(it) }

    // 응답의 id는 방 코드라서 디코딩해서 엔티티를 찾는다
    private fun roomEntity(): SchedulingRoom =
        em.find(SchedulingRoom::class.java, room.id)

    private fun loginAs(user: User) =
        authentication(UsernamePasswordAuthenticationToken(user.id.toString(), null, emptyList()))

    private fun send(by: User, text: String, clientMessageId: String = UUID.randomUUID().toString()) =
        mockMvc.post("/api/v1/rooms/${code(PublicIdKind.ROOM, room.id)}/messages") {
            with(loginAs(by))
            contentType = MediaType.APPLICATION_JSON
            content = """{"content": "$text", "clientMessageId": "$clientMessageId"}"""
        }

    private fun messages(user: User, before: Long? = null) =
        mockMvc.get("/api/v1/rooms/${code(PublicIdKind.ROOM, room.id)}/messages") {
            with(loginAs(user))
            before?.let { param("before", code(PublicIdKind.ROOM_MESSAGE, it)) }
        }

    private fun saveMessage(by: User, content: String): Long =
        roomMessageService.send(requireNotNull(by.id), room.id, RoomMessageRequest(content, UUID.randomUUID().toString())).id

    @Test
    fun `참여자가 보내면 보낸 사람 태그와 닉네임이 담긴 메시지가 저장된다`() {
        // when
        val result = send(guest, "안녕하세요")

        // then
        result.andExpect {
            status { isCreated() }
            jsonPath("$.content") { value("안녕하세요") }
            jsonPath("$.nickname") { value("손님") }
            jsonPath("$.senderTag") { value(publicIds.encode(PublicIdKind.USER, requireNotNull(guest.id))) }
        }
    }

    @Test
    fun `보내면 방 주소로 메시지 내용이 담긴 채팅 신호를 발행한다`() {
        // when
        val id = saveMessage(guest, "안녕하세요")

        // then
        val signals = events.stream(RoomSignal::class.java).toList()
        assertEquals(1, signals.size)
        assertEquals(RoomSignalType.CHAT_MESSAGE, signals[0].type)
        assertEquals(code(PublicIdKind.ROOM, room.id), signals[0].roomId)
        assertEquals(id, signals[0].message?.id)
    }

    @Test
    fun `빈칸만 있는 메시지는 400 INVALID_INPUT`() {
        // when
        val result = send(guest, "   ")

        // then
        result.andExpect {
            status { isBadRequest() }
            jsonPath("$.code") { value("INVALID_INPUT") }
        }
    }

    @Test
    fun `1000자를 넘으면 400 INVALID_INPUT`() {
        // when
        val result = send(guest, "가".repeat(1001))

        // then
        result.andExpect { jsonPath("$.code") { value("INVALID_INPUT") } }
    }

    @Test
    fun `참여하지 않은 회원은 보낼 수도 읽을 수도 없다 404 ROOM_NOT_FOUND`() {
        // given
        val stranger = persist(User.signUp("stranger@mail.com", "{bcrypt}hash", "모르는회원"))

        // when
        val sendResult = send(stranger, "안녕하세요")
        val readResult = messages(stranger)

        // then
        sendResult.andExpect { jsonPath("$.code") { value("ROOM_NOT_FOUND") } }
        readResult.andExpect { jsonPath("$.code") { value("ROOM_NOT_FOUND") } }
    }

    @Test
    fun `이력은 최신순이고 before로 그보다 이전 메시지를 받는다`() {
        // given
        val first = saveMessage(owner, "첫째")
        saveMessage(guest, "둘째")
        val third = saveMessage(owner, "셋째")

        // when
        val latest = messages(guest)
        val older = messages(guest, before = third)

        // then
        latest.andExpect {
            jsonPath("$.length()") { value(3) }
            jsonPath("$[0].content") { value("셋째") }
            jsonPath("$[2].id") { value(code(PublicIdKind.ROOM_MESSAGE, first)) }
        }
        older.andExpect {
            jsonPath("$.length()") { value(2) }
            jsonPath("$[0].content") { value("둘째") }
        }
    }

    @Test
    fun `이력은 한 번에 50개까지 준다`() {
        // given
        repeat(51) { saveMessage(owner, "메시지$it") }

        // when
        val result = messages(guest)

        // then
        result.andExpect {
            jsonPath("$.length()") { value(50) }
            jsonPath("$[0].content") { value("메시지50") }
        }
    }

    @Test
    fun `나간 사람이 보낸 메시지도 닉네임과 함께 남는다`() {
        // given
        saveMessage(guest, "먼저 갈게요")
        roomService.leave(requireNotNull(guest.id), room.id)

        // when
        val result = messages(owner)

        // then
        result.andExpect {
            jsonPath("$[0].content") { value("먼저 갈게요") }
            jsonPath("$[0].nickname") { value("손님") }
        }
    }

}

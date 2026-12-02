package com.team4.live_calendar.domain.room.service

import com.team4.live_calendar.domain.calendar.entity.CalendarGroup
import com.team4.live_calendar.domain.calendar.repository.CalendarGroupRepository
import com.team4.live_calendar.domain.calendar.repository.SubscribeRepository
import com.team4.live_calendar.domain.event.dto.EventResponse
import com.team4.live_calendar.domain.room.dto.RoomCreateRequest
import com.team4.live_calendar.domain.room.dto.RoomDetailResponse
import com.team4.live_calendar.domain.room.dto.RoomEventRequest
import com.team4.live_calendar.domain.room.dto.RoomInvitationCreateRequest
import com.team4.live_calendar.domain.room.dto.RoomJoinRequest
import com.team4.live_calendar.domain.room.dto.RoomMessageRequest
import com.team4.live_calendar.domain.user.entity.User
import com.team4.live_calendar.domain.user.repository.UserRepository
import com.team4.live_calendar.global.exception.BusinessException
import com.team4.live_calendar.global.exception.ErrorCode
import com.team4.live_calendar.global.idempotency.IdempotencyService
import com.team4.live_calendar.global.publicid.PublicIds
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// 같은 순간에 겹친 요청이 정확히 처리되는지 본다 (방 삭제와 수락, 동시 초대, 같은 키·같은 메시지 id의 동시 요청)
// 테스트 트랜잭션 없이 실제로 커밋한다. 두 요청을 같은 순간에 출발시키고, 타이밍에 따라 겹치므로 여러 판 반복한다
@SpringBootTest
class RoomConcurrencyTest(
    @Autowired private val roomService: RoomService,
    @Autowired private val roomInviteLinkService: RoomInviteLinkService,
    @Autowired private val roomInvitationService: RoomInvitationService,
    @Autowired private val roomEventService: RoomEventService,
    @Autowired private val roomMessageService: RoomMessageService,
    @Autowired private val roomSharedEventService: RoomSharedEventService,
    @Autowired private val eventService: com.team4.live_calendar.domain.event.service.EventService,
    @Autowired private val idempotencyService: IdempotencyService,
    @Autowired private val userRepository: UserRepository,
    @Autowired private val calendarGroupRepository: CalendarGroupRepository,
    @Autowired private val subscribeRepository: SubscribeRepository,
    @Autowired private val publicIds: PublicIds,
    @Autowired private val jdbcTemplate: JdbcTemplate,
) {

    private val log = LoggerFactory.getLogger(javaClass)
    private lateinit var pool: ExecutorService

    private val users = mutableListOf<User>()
    private val rooms = mutableListOf<RoomDetailResponse>()

    @BeforeEach
    fun setUp() {
        pool = Executors.newFixedThreadPool(2)
    }

    // 커밋된 데이터가 남으면 전체 개수를 세는 다른 테스트가 깨진다. FK 순서대로 지운다
    @AfterEach
    fun cleanUp() {
        pool.shutdownNow()
        pool.awaitTermination(10, TimeUnit.SECONDS)
        rooms.forEach { room ->
            runCatching {
                val roomPk = requireNotNull(publicIds.room.decode(room.id))
                val members = "select id from room_members where room_id = ?"
                jdbcTemplate.update("delete from room_messages where member_id in ($members)", roomPk)
                jdbcTemplate.update("delete from room_shared_events where member_id in ($members)", roomPk)
                jdbcTemplate.update("delete from room_invitations where room_id = ?", roomPk)
                jdbcTemplate.update("delete from room_invite_links where room_id = ?", roomPk)
                jdbcTemplate.update("delete from room_members where room_id = ?", roomPk)
                jdbcTemplate.update("delete from scheduling_rooms where id = ?", roomPk)
                jdbcTemplate.update("delete from event_options where calendar_id = ?", room.calendarId)
                jdbcTemplate.update("delete from subscribes where calendar_id = ?", room.calendarId)
                jdbcTemplate.update("delete from events where calendar_id = ?", room.calendarId)
                jdbcTemplate.update("delete from calendars where id = ?", room.calendarId)
            }.onFailure { log.warn("테스트 정리: 조율방 {} 삭제 실패, 데이터가 남을 수 있다", room.id, it) }
        }
        users.forEach { user ->
            runCatching {
                jdbcTemplate.update("delete from idempotency_keys where user_id = ?", user.id)
                jdbcTemplate.update("delete from calendar_groups where user_id = ?", user.id)
                jdbcTemplate.update("delete from users where id = ?", user.id)
            }.onFailure { log.warn("테스트 정리: 회원 {} 삭제 실패, 데이터가 남을 수 있다", user.id, it) }
        }
    }

    private fun newUser(): User =
        userRepository.save(User.signUp("room-${UUID.randomUUID()}@mail.com", "{bcrypt}hash", "회원")).also { users += it }

    private fun groupOf(user: User): CalendarGroup = calendarGroupRepository.save(CalendarGroup.create(user, "모임", 0))

    // 11/24~28, 매일 09:00~18:00 (서울)
    private fun newRoom(owner: User): RoomDetailResponse =
        roomService.create(
            requireNotNull(owner.id),
            RoomCreateRequest(
                name = "동시 요청",
                startDate = LocalDate.parse("2026-11-24"),
                endDate = LocalDate.parse("2026-11-28"),
                dailyStartTime = LocalTime.parse("09:00"),
                dailyEndTime = LocalTime.parse("18:00"),
                timezone = "Asia/Seoul",
                groupId = requireNotNull(groupOf(owner).id),
            ),
        ).also { rooms += it }

    private fun roomPk(room: RoomDetailResponse): Long = requireNotNull(publicIds.room.decode(room.id))

    private fun count(sql: String, vararg args: Any?): Int = requireNotNull(jdbcTemplate.queryForObject(sql, Int::class.java, *args))

    // 두 작업을 같은 순간에 출발시키고 각각의 결과(성공이면 null, 실패면 예외)를 돌려준다
    private fun runTogether(first: () -> Unit, second: () -> Unit): List<Throwable?> {
        val start = CountDownLatch(1)
        val futures = listOf(first, second).map { task ->
            pool.submit<Throwable?> {
                start.await()
                runCatching(task).exceptionOrNull()
            }
        }
        start.countDown()
        return futures.map { it.get(30, TimeUnit.SECONDS) }
    }

    private fun Throwable?.errorCode(): ErrorCode? = (this as? BusinessException)?.errorCode

    @Test
    fun `방 삭제와 링크 수락이 겹쳐도 삭제된 방의 공통 캘린더가 남지 않는다`() {
        repeat(ROUNDS) { round ->
            // given
            val owner = newUser()
            val joiner = newUser()
            val group = groupOf(joiner)
            val room = newRoom(owner)
            val token = roomInviteLinkService.issue(requireNotNull(owner.id), room.id).token

            // when
            val results = runTogether(
                { roomService.delete(requireNotNull(owner.id), room.id) },
                { roomInviteLinkService.accept(requireNotNull(joiner.id), token, RoomJoinRequest(requireNotNull(group.id))) },
            )

            // then: 삭제는 성공하고, 수락은 성공(삭제가 정리)하거나 404. 어느 쪽이든 공통 캘린더 이용 관계는 없다
            assertEquals(null, results[0], "${round}판: 삭제 실패 ${results[0]}")
            assertTrue(results[1] == null || results[1].errorCode() == ErrorCode.INVITE_LINK_NOT_FOUND, "${round}판: ${results[1]}")
            assertFalse(subscribeRepository.existsByUserIdAndCalendarId(requireNotNull(joiner.id), room.calendarId), "${round}판: 공통 캘린더가 남았다")
        }
    }

    @Test
    fun `방 삭제와 지정 초대 수락이 겹쳐도 삭제된 방의 공통 캘린더가 남지 않는다`() {
        repeat(ROUNDS) { round ->
            // given
            val owner = newUser()
            val invitee = newUser()
            val group = groupOf(invitee)
            val room = newRoom(owner)
            val tag = publicIds.user.encode(requireNotNull(invitee.id))
            val invitation = roomInvitationService.invite(requireNotNull(owner.id), room.id, RoomInvitationCreateRequest(tag))

            // when
            val results = runTogether(
                { roomService.delete(requireNotNull(owner.id), room.id) },
                { roomInvitationService.accept(requireNotNull(invitee.id), invitation.id, RoomJoinRequest(requireNotNull(group.id))) },
            )

            // then
            assertEquals(null, results[0], "${round}판: 삭제 실패 ${results[0]}")
            assertTrue(results[1] == null || results[1].errorCode() == ErrorCode.INVITATION_NOT_FOUND, "${round}판: ${results[1]}")
            assertFalse(subscribeRepository.existsByUserIdAndCalendarId(requireNotNull(invitee.id), room.calendarId), "${round}판: 공통 캘린더가 남았다")
        }
    }

    @Test
    fun `같은 회원을 동시에 두 번 초대하면 하나만 저장되고 다른 하나는 409 DUPLICATE_INVITATION`() {
        repeat(ROUNDS) { round ->
            // given
            val owner = newUser()
            val invitee = newUser()
            val room = newRoom(owner)
            val request = RoomInvitationCreateRequest(publicIds.user.encode(requireNotNull(invitee.id)))

            // when
            val results = runTogether(
                { roomInvitationService.invite(requireNotNull(owner.id), room.id, request) },
                { roomInvitationService.invite(requireNotNull(owner.id), room.id, request) },
            )

            // then
            assertEquals(1, results.count { it == null }, "${round}판: $results")
            assertEquals(ErrorCode.DUPLICATE_INVITATION, results.filterNotNull().single().errorCode(), "${round}판: $results")
            assertEquals(1, count("select count(*) from room_invitations where room_id = ? and status = 'PENDING'", roomPk(room)))
        }
    }

    @Test
    fun `같은 회원이 링크 수락을 동시에 두 번 해도 둘 다 성공하고 참여는 하나다`() {
        repeat(ROUNDS) { round ->
            // given
            val owner = newUser()
            val joiner = newUser()
            val group = groupOf(joiner)
            val room = newRoom(owner)
            val token = roomInviteLinkService.issue(requireNotNull(owner.id), room.id).token
            val request = RoomJoinRequest(requireNotNull(group.id))

            // when
            val results = runTogether(
                { roomInviteLinkService.accept(requireNotNull(joiner.id), token, request) },
                { roomInviteLinkService.accept(requireNotNull(joiner.id), token, request) },
            )

            // then
            assertEquals(listOf(null, null), results, "${round}판: $results")
            assertEquals(1, count("select count(*) from room_members where room_id = ? and user_id = ?", roomPk(room), joiner.id))
        }
    }

    @Test
    fun `같은 Idempotency-Key로 확정이 동시에 두 번 와도 일정은 하나다`() {
        repeat(ROUNDS) { round ->
            // given
            val owner = newUser()
            val room = newRoom(owner)
            val key = UUID.randomUUID().toString()
            val request = RoomEventRequest(
                "저녁 약속",
                OffsetDateTime.parse("2026-11-25T14:00:00+09:00"),
                OffsetDateTime.parse("2026-11-25T15:00:00+09:00"),
            )
            val confirm = {
                idempotencyService.execute(
                    requireNotNull(owner.id), key, "POST /rooms/${room.id}/events", request, EventResponse::class.java,
                ) { roomEventService.confirm(requireNotNull(owner.id), room.id, request) }
                Unit
            }

            // when
            val results = runTogether(confirm, confirm)

            // then: 하나는 실행, 다른 하나는 첫 응답(재생)이거나 409(처리 중)
            assertTrue(results.all { it == null || it.errorCode() == ErrorCode.IDEMPOTENCY_REQUEST_IN_PROGRESS }, "${round}판: $results")
            assertEquals(1, count("select count(*) from events where calendar_id = ?", room.calendarId), "${round}판: 일정이 둘")
        }
    }

    @Test
    fun `같은 클라이언트 id로 채팅이 동시에 두 번 와도 메시지는 하나다`() {
        repeat(ROUNDS) { round ->
            // given
            val owner = newUser()
            val room = newRoom(owner)
            val request = RoomMessageRequest("안녕하세요", UUID.randomUUID().toString())

            // when
            val results = runTogether(
                { roomMessageService.send(requireNotNull(owner.id), room.id, request) },
                { roomMessageService.send(requireNotNull(owner.id), room.id, request) },
            )

            // then
            assertTrue(results.all { it == null || it.errorCode() == ErrorCode.IDEMPOTENCY_REQUEST_IN_PROGRESS }, "${round}판: $results")
            val members = "select id from room_members where room_id = ?"
            assertEquals(1, count("select count(*) from room_messages where member_id in ($members)", roomPk(room)), "${round}판: 메시지가 둘")
        }
    }

    @Test
    fun `실패한 요청은 키가 남지 않아 같은 키로 고쳐 보내면 처리된다`() {
        // given: 조율 범위 밖이라 400으로 실패
        val owner = newUser()
        val room = newRoom(owner)
        val key = UUID.randomUUID().toString()
        fun confirmAt(start: String, end: String) = RoomEventRequest(
            "저녁 약속", OffsetDateTime.parse(start), OffsetDateTime.parse(end),
        ).let { request ->
            idempotencyService.execute(
                requireNotNull(owner.id), key, "POST /rooms/${room.id}/events", request, EventResponse::class.java,
            ) { roomEventService.confirm(requireNotNull(owner.id), room.id, request) }
        }
        val failed = runCatching { confirmAt("2026-11-25T20:00:00+09:00", "2026-11-25T21:00:00+09:00") }.exceptionOrNull()

        // when
        val fixed = confirmAt("2026-11-25T14:00:00+09:00", "2026-11-25T15:00:00+09:00")

        // then
        assertEquals(ErrorCode.OUT_OF_ROOM_RANGE, failed.errorCode())
        assertEquals("저녁 약속", fixed.title)
        assertEquals(1, count("select count(*) from idempotency_keys where user_id = ?", owner.id))
    }

    @Test
    fun `방 삭제와 확정이 겹쳐도 캘린더와 일정이 남지 않는다`() {
        repeat(ROUNDS) {
            val owner = newUser()
            val room = newRoom(owner)
            val results = runTogether(
                { roomService.delete(requireNotNull(owner.id), room.id) },
                { roomEventService.confirm(requireNotNull(owner.id), room.id, RoomEventRequest(
                    "확정", OffsetDateTime.parse("2026-11-25T14:00:00+09:00"), OffsetDateTime.parse("2026-11-25T15:00:00+09:00"),
                )) },
            )
            assertEquals(null, results[0])
            assertTrue(results[1] == null || results[1].errorCode() == ErrorCode.ROOM_NOT_FOUND, "$results")
            assertEquals(0, count("select count(*) from calendars where id=?", room.calendarId))
            assertEquals(0, count("select count(*) from events where calendar_id=?", room.calendarId))
        }
    }

    @Test
    fun `방 삭제와 확정 취소가 겹쳐도 500이나 남은 일정이 없다`() {
        repeat(ROUNDS) {
            val owner = newUser()
            val room = newRoom(owner)
            val event = roomEventService.confirm(requireNotNull(owner.id), room.id, RoomEventRequest(
                "취소", OffsetDateTime.parse("2026-11-25T14:00:00+09:00"), OffsetDateTime.parse("2026-11-25T15:00:00+09:00"),
            ))
            val results = runTogether(
                { roomService.delete(requireNotNull(owner.id), room.id) },
                { roomEventService.cancel(requireNotNull(owner.id), room.id, event.id) },
            )
            assertEquals(null, results[0])
            assertTrue(results[1] == null || results[1].errorCode() == ErrorCode.ROOM_NOT_FOUND, "$results")
            assertEquals(0, count("select count(*) from events where calendar_id=?", room.calendarId))
        }
    }

    @Test
    fun `방 삭제와 나가기가 겹쳐도 이용 관계가 남지 않는다`() {
        repeat(ROUNDS) {
            val owner = newUser()
            val guest = newUser()
            val room = newRoom(owner)
            val token = roomInviteLinkService.issue(requireNotNull(owner.id), room.id).token
            roomInviteLinkService.accept(requireNotNull(guest.id), token, RoomJoinRequest(requireNotNull(groupOf(guest).id)))
            val results = runTogether(
                { roomService.delete(requireNotNull(owner.id), room.id) },
                { roomService.leave(requireNotNull(guest.id), room.id) },
            )
            assertEquals(null, results[0])
            assertTrue(results[1] == null || results[1].errorCode() == ErrorCode.ROOM_NOT_FOUND, "$results")
            assertEquals(0, count("select count(*) from subscribes where calendar_id=?", room.calendarId))
        }
    }

    @Test
    fun `방 삭제와 확정 수정이 겹쳐도 일정이 되살아나지 않는다`() {
        repeat(ROUNDS) {
            val owner = newUser()
            val room = newRoom(owner)
            val start = OffsetDateTime.parse("2026-11-25T14:00:00+09:00")
            val end = OffsetDateTime.parse("2026-11-25T15:00:00+09:00")
            val event = roomEventService.confirm(requireNotNull(owner.id), room.id, RoomEventRequest("확정", start, end))
            val results = runTogether(
                { roomService.delete(requireNotNull(owner.id), room.id) },
                { roomEventService.update(requireNotNull(owner.id), room.id, event.id,
                    com.team4.live_calendar.domain.room.dto.RoomEventUpdateRequest("수정", start, end, event.version)) },
            )
            assertEquals(null, results[0])
            assertTrue(results[1] == null || results[1].errorCode() == ErrorCode.ROOM_NOT_FOUND, "$results")
            assertEquals(0, count("select count(*) from events where calendar_id=?", room.calendarId))
        }
    }

    @Test
    fun `방을 동시에 두 번 삭제해도 둘 다 성공한다`() {
        val owner = newUser()
        val room = newRoom(owner)
        assertEquals(listOf(null, null), runTogether(
            { roomService.delete(requireNotNull(owner.id), room.id) },
            { roomService.delete(requireNotNull(owner.id), room.id) },
        ))
        assertEquals(0, count("select count(*) from calendars where id=?", room.calendarId))
    }

    @Test
    fun `확정 취소와 다른 방 공유가 겹쳐도 FK 오류와 공유 잔여가 없다`() {
        repeat(ROUNDS) {
            val owner = newUser()
            val source = newRoom(owner)
            val target = newRoom(owner)
            val event = roomEventService.confirm(requireNotNull(owner.id), source.id, RoomEventRequest(
                "원본", OffsetDateTime.parse("2026-11-25T14:00:00+09:00"), OffsetDateTime.parse("2026-11-25T15:00:00+09:00"),
            ))
            val results = runTogether(
                { roomEventService.cancel(requireNotNull(owner.id), source.id, event.id) },
                { roomSharedEventService.share(requireNotNull(owner.id), target.id,
                    com.team4.live_calendar.domain.room.dto.SharedEventCreateRequest(listOf(event.id))) },
            )
            assertEquals(null, results[0])
            assertTrue(results[1] == null || results[1].errorCode() == ErrorCode.EVENT_NOT_FOUND, "$results")
            assertEquals(0, count("select count(*) from room_shared_events where event_id=?", event.id))
        }
    }

    @Test
    fun `확정 취소와 숨기기가 겹쳐도 FK 오류나 숨김 잔여가 없다`() {
        repeat(ROUNDS) {
            val owner = newUser()
            val room = newRoom(owner)
            val event = roomEventService.confirm(requireNotNull(owner.id), room.id, RoomEventRequest(
                "원본", OffsetDateTime.parse("2026-11-25T14:00:00+09:00"), OffsetDateTime.parse("2026-11-25T15:00:00+09:00"),
            ))
            val results = runTogether(
                { roomEventService.cancel(requireNotNull(owner.id), room.id, event.id) },
                { eventService.hide(requireNotNull(owner.id), event.id) },
            )
            assertEquals(null, results[0])
            assertTrue(results[1] == null || results[1].errorCode() == ErrorCode.EVENT_NOT_FOUND, "$results")
            assertEquals(0, count("select count(*) from event_options where event_id=?", event.id))
        }
    }

    companion object {
        private const val ROUNDS = 10
    }

}

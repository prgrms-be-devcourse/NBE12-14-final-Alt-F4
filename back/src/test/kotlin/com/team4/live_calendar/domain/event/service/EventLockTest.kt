package com.team4.live_calendar.domain.event.service

import com.team4.live_calendar.global.publicid.PublicIdKind
import com.team4.live_calendar.global.publicid.code
import com.team4.live_calendar.domain.calendar.dto.CalendarDisplayRequest
import com.team4.live_calendar.domain.calendar.dto.CalendarGroupMoveRequest
import com.team4.live_calendar.domain.calendar.entity.Calendar
import com.team4.live_calendar.domain.calendar.entity.CalendarGroup
import com.team4.live_calendar.domain.calendar.entity.CalendarRole
import com.team4.live_calendar.domain.calendar.entity.Subscribe
import com.team4.live_calendar.domain.calendar.repository.CalendarGroupRepository
import com.team4.live_calendar.domain.calendar.repository.CalendarRepository
import com.team4.live_calendar.domain.calendar.repository.SubscribeRepository
import com.team4.live_calendar.domain.calendar.service.CalendarService
import com.team4.live_calendar.domain.calendar.service.SubscribeService
import com.team4.live_calendar.domain.category.dto.CategoryCreateRequest
import com.team4.live_calendar.domain.category.service.CategoryService
import com.team4.live_calendar.domain.event.dto.EventCreateRequest
import com.team4.live_calendar.domain.event.dto.EventResponse
import com.team4.live_calendar.domain.event.dto.EventUpdateRequest
import com.team4.live_calendar.domain.event.dto.RecurrenceScope
import com.team4.live_calendar.domain.event.entity.EventExceptionType
import com.team4.live_calendar.domain.event.repository.EventExceptionRepository
import com.team4.live_calendar.domain.event.repository.EventRepository
import com.team4.live_calendar.domain.user.entity.User
import com.team4.live_calendar.domain.user.repository.UserRepository
import com.team4.live_calendar.global.exception.BusinessException
import com.team4.live_calendar.global.exception.ErrorCode
import com.team4.live_calendar.global.idempotency.IdempotencyService
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.put
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

// 같은 일정에 동시 요청이 오면 일정 줄 잠금으로 차례로 처리되는지 본다
// 테스트 트랜잭션 없이 실제로 커밋한다. 요청1이 커밋 전에 멈춘 사이 요청2를 보내고, 요청2가 기다리는 것을 확인한 뒤 요청1을 푼다
@SpringBootTest
@AutoConfigureMockMvc
class EventLockTest(
    @Autowired private val eventService: EventService,
    @Autowired private val calendarService: CalendarService,
    @Autowired private val categoryService: CategoryService,
    @Autowired private val subscribeService: SubscribeService,
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val eventRepository: EventRepository,
    @Autowired private val eventExceptionRepository: EventExceptionRepository,
    @Autowired private val userRepository: UserRepository,
    @Autowired private val calendarRepository: CalendarRepository,
    @Autowired private val calendarGroupRepository: CalendarGroupRepository,
    @Autowired private val subscribeRepository: SubscribeRepository,
    @Autowired private val jdbcTemplate: JdbcTemplate,
    @Autowired private val idempotencyService: IdempotencyService,
    @Autowired transactionManager: PlatformTransactionManager,
) {

    // 지금 저장된 일정의 version (삭제는 상세 창을 열 때 받은 version을 보낸다)
    private fun versionOf(eventId: Long): Long = eventRepository.findById(eventId).get().version

    private val transactionTemplate = TransactionTemplate(transactionManager)
    private val log = LoggerFactory.getLogger(javaClass)
    private lateinit var pool: ExecutorService

    private lateinit var owner: User
    private lateinit var calendar: Calendar
    private lateinit var group: CalendarGroup
    private lateinit var subscribe: Subscribe

    // 테스트가 더 만든 회원·그룹 (캘린더 삭제로 이용 관계가 지워진 뒤 정리한다)
    private val extraGroups = mutableListOf<CalendarGroup>()
    private val extraUsers = mutableListOf<User>()

    @BeforeEach
    fun setUp() {
        // 캘린더 삭제 테스트는 막는 쪽까지 셋을 쓴다
        pool = Executors.newFixedThreadPool(3)
        owner = userRepository.save(User.signUp("lock-${UUID.randomUUID()}@mail.com", "{bcrypt}hash", "잠금"))
        calendar = calendarRepository.save(Calendar.create("잠금 테스트", null, null))
        group = calendarGroupRepository.save(CalendarGroup.create(owner, "그룹", 0))
        subscribe = subscribeRepository.save(Subscribe.create(owner, group, calendar, CalendarRole.OWNER, null))
    }

    // 스레드가 끝난 뒤 지운다. 커밋된 데이터가 남으면 전체 개수를 세는 다른 테스트가 깨진다
    // 이미 지운 캘린더(404)가 아닌 실패는 데이터가 남을 수 있어 경고를 남긴다 (테스트는 깨지 않는다)
    @AfterEach
    fun cleanUp() {
        pool.shutdownNow()
        pool.awaitTermination(10, TimeUnit.SECONDS)
        jdbcTemplate.update("delete from idempotency_keys where user_id = ?", owner.id)
        runCatching { calendarService.delete(owner.id!!, calendar.id!!) }.onFailure { e ->
            if ((e as? BusinessException)?.errorCode != ErrorCode.CALENDAR_NOT_FOUND) {
                log.warn("테스트 정리: 캘린더 {} 삭제 실패, 데이터가 남을 수 있다", calendar.id, e)
            }
        }
        runCatching { subscribeRepository.delete(subscribe) }
        extraGroups.forEach { runCatching { calendarGroupRepository.delete(it) } }
        extraUsers.forEach { runCatching { userRepository.delete(it) } }
        runCatching { calendarGroupRepository.delete(group) }
        runCatching { calendarRepository.delete(calendar) }
        runCatching { userRepository.delete(owner) }.onFailure { e ->
            log.warn("테스트 정리: 회원 {} 삭제 실패, 데이터가 남을 수 있다", owner.id, e)
        }
    }

    private fun kst(dateTime: String) = OffsetDateTime.parse("${dateTime}:00+09:00")

    private fun createSingle() = eventService.create(
        owner.id!!,
        EventCreateRequest(
            calendarId = calendar.id!!,
            categoryId = null,
            title = "팀 회의",
            description = null,
            location = null,
            startAt = kst("2026-11-18T14:00"),
            endAt = kst("2026-11-18T15:00"),
        ),
    )

    // 매주 월요일 한국 08:00~09:00 반복
    private fun createWeekly() = eventService.create(
        owner.id!!,
        EventCreateRequest(
            calendarId = calendar.id!!,
            categoryId = null,
            title = "주간 회의",
            description = null,
            location = null,
            startAt = kst("2026-11-16T08:00"),
            endAt = kst("2026-11-16T09:00"),
            timezone = "Asia/Seoul",
            rrule = "FREQ=WEEKLY;BYDAY=MO",
        ),
    )

    private fun request(title: String, start: String, end: String, version: Long, rrule: String? = "FREQ=WEEKLY;BYDAY=MO") =
        EventUpdateRequest(
            categoryId = null,
            title = title,
            description = null,
            location = null,
            startAt = kst(start),
            endAt = kst(end),
            rrule = rrule,
            version = version,
        )

    // 11/23 회차만 10시로
    private fun updateThis(event: EventResponse, version: Long) = eventService.update(
        owner.id!!, event.id, request("옮긴 회의", "2026-11-23T10:00", "2026-11-23T11:00", version),
        RecurrenceScope.THIS, kst("2026-11-23T08:00"),
    )

    // 요청1은 트랜잭션 안에서 action을 하고 커밋 전에 멈춘다. 그사이 요청2를 보내 기다리는지 확인한 뒤 요청1을 푼다
    private fun <A, B> race(first: () -> A, second: () -> B, vararg waitingQueries: String = WAITING_QUERIES): Pair<Result<A>, Result<B>> {
        val holding = CountDownLatch(1)
        val release = CountDownLatch(1)
        val future1: Future<A> = pool.submit<A> {
            transactionTemplate.execute {
                first().also {
                    holding.countDown()
                    release.await(10, TimeUnit.SECONDS)
                }
            }
        }
        val future2: Future<B>
        try {
            assertTrue(holding.await(10, TimeUnit.SECONDS), "요청1이 잠금을 잡지 못했다")
            future2 = pool.submit<B> { second() }
            awaitWaitingQueries(1, *waitingQueries)
        } finally {
            release.countDown()
        }
        return runCatching { future1.get(10, TimeUnit.SECONDS) } to runCatching { future2.get(10, TimeUnit.SECONDS) }
    }

    // 다른 연결이 일정 쪽 쿼리(events, event_exceptions, event_options)나 캘린더 줄 잠금(calendars)에서 기다리는 중인지
    // 수정·숨기기는 캘린더 줄을 먼저 S로 잠그므로 캘린더 삭제 뒤에서는 calendars에서 기다린다
    // innodb_trx·data_lock_waits는 Testcontainers test 계정에 권한이 없어 processlist로 본다
    private fun awaitWaitingQueries(count: Int, vararg waitingQueries: String = WAITING_QUERIES) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        val condition = waitingQueries.joinToString(" or ") { "info like ?" }
        while (System.nanoTime() < deadline) {
            val waiting = jdbcTemplate.queryForObject(
                """
                select count(*) from information_schema.processlist
                where id <> connection_id() and command = 'Query' and ($condition)
                """,
                Long::class.java,
                *waitingQueries,
            )
            if (waiting!! >= count) return
            Thread.sleep(20)
        }
        fail("기다리는 쿼리가 ${count}개가 되지 않았다")
    }

    private fun Result<*>.cause(): Throwable? = exceptionOrNull()?.let { it.cause ?: it }

    @Test
    fun `같은 일정을 같은 version으로 동시에 고치면 뒤 요청은 409다`() {
        // given
        val event = createSingle()

        // when
        val (first, second) = race(
            { eventService.update(owner.id!!, event.id, request("요청1의 제목", "2026-11-18T14:00", "2026-11-18T16:00", version = 0, rrule = null)) },
            { eventService.update(owner.id!!, event.id, request("요청2의 제목", "2026-11-18T14:00", "2026-11-18T17:00", version = 0, rrule = null)) },
        )

        // then
        assertTrue(first.isSuccess, "요청1 실패: ${first.cause()}")
        assertEquals(ErrorCode.EVENT_VERSION_CONFLICT, (second.cause() as? BusinessException)?.errorCode, "요청2 결과: ${second.cause()}")
        val saved = eventRepository.findById(event.id).get()
        assertEquals("요청1의 제목", saved.title)
        assertEquals(1, saved.version)
    }

    @Test
    fun `같은 회차를 같은 version으로 동시에 고치고 지우면 뒤 삭제는 409이고 고친 회차가 남는다`() {
        // given
        val event = createWeekly()

        // when: 둘 다 창을 열 때 받은 version(0)을 보낸다
        val (first, second) = race(
            { updateThis(event, version = event.version) },
            { eventService.delete(owner.id!!, event.id, event.version, RecurrenceScope.THIS, kst("2026-11-23T08:00")) },
        )

        // then: 요청2는 잠금 뒤 요청1이 올린 version을 보고 409 (중복 키 500 없음)
        assertTrue(first.isSuccess, "요청1 실패: ${first.cause()}")
        assertEquals(ErrorCode.EVENT_VERSION_CONFLICT, (second.cause() as? BusinessException)?.errorCode, "요청2 결과: ${second.cause()}")
        val exceptions = eventExceptionRepository.findAll().filter { it.event.id == event.id }
        assertEquals(listOf(EventExceptionType.MODIFIED), exceptions.map { it.type })
        assertEquals(1, eventRepository.findById(event.id).get().version)
    }

    @Test
    fun `같은 회차를 고치는 사이 고친 뒤 version으로 지우면 고친 회차를 DELETED로 바꾼다`() {
        // given
        val event = createWeekly()

        // when: 삭제는 수정이 끝난 뒤의 version(1)을 보낸다 (수정 응답을 받고 바로 지운 경우)
        val (first, second) = race(
            { updateThis(event, version = event.version) },
            { eventService.delete(owner.id!!, event.id, event.version + 1, RecurrenceScope.THIS, kst("2026-11-23T08:00")) },
        )

        // then: 요청2는 잠금 뒤 요청1이 만든 예외를 보고 DELETED로 바꾼다 (중복 키 500 없음)
        assertTrue(first.isSuccess, "요청1 실패: ${first.cause()}")
        assertTrue(second.isSuccess, "요청2 실패: ${second.cause()}")
        val exceptions = eventExceptionRepository.findAll().filter { it.event.id == event.id }
        assertEquals(listOf(EventExceptionType.DELETED), exceptions.map { it.type })
        assertEquals(2, eventRepository.findById(event.id).get().version)
    }

    @Test
    fun `캘린더 삭제가 중간에 멈춘 사이 회차를 고쳐도 데드락이 없다`() {
        // given: 숨김 설정 줄(event_options)을 만들고, 막는 쪽이 그 줄을 잠가 캘린더 삭제를 중간에 멈추게 한다
        // (회차 수정이 먼저 잠그고 캘린더 삭제가 기다리는 모양은 잠금이 없어도 통과해서 데드락을 잡지 못한다)
        val event = createWeekly()
        eventService.hide(owner.id!!, event.id)
        val blockerHolding = CountDownLatch(1)
        val blockerRelease = CountDownLatch(1)
        val blocker = pool.submit {
            transactionTemplate.execute {
                jdbcTemplate.queryForList("select id from event_options where event_id = ? for update", event.id)
                blockerHolding.countDown()
                blockerRelease.await(10, TimeUnit.SECONDS)
            }
        }
        val future1: Future<Unit>
        val future2: Future<EventResponse>
        try {
            assertTrue(blockerHolding.await(10, TimeUnit.SECONDS), "막는 쪽이 잠금을 잡지 못했다")
            // 요청1: 캘린더 삭제. 일정 줄을 잠근 채 event_options 삭제에서 멈춘다
            future1 = pool.submit<Unit> { calendarService.delete(owner.id!!, calendar.id!!) }
            // 캘린더 삭제가 event_options 삭제에서 멈출 때까지 기다린다 (calendars 잠금을 실행하는 순간에 넘어가면 원래 상황이 아니다)
            awaitWaitingQueries(1, "%event_options%")
            // 요청2: 같은 캘린더 일정의 회차 수정. 일정 줄 잠금에서 기다린다
            future2 = pool.submit<EventResponse> { updateThis(event, version = 0) }
            awaitWaitingQueries(2)
        } finally {
            blockerRelease.countDown()
        }
        blocker.get(10, TimeUnit.SECONDS)
        val first = runCatching { future1.get(15, TimeUnit.SECONDS) }
        val second = runCatching { future2.get(15, TimeUnit.SECONDS) }

        // then: 캘린더 삭제는 성공, 회차 수정은 잠금 뒤 일정이 이미 지워져 404 (데드락·500 아님)
        // 잠금이 없으면 요청2가 일정 줄을 잡고 event_exceptions에 넣다가 요청1과 서로 기다려 데드락이 난다
        assertTrue(first.isSuccess, "요청1(캘린더 삭제) 실패: ${first.cause()}")
        assertEquals(ErrorCode.EVENT_NOT_FOUND, (second.cause() as? BusinessException)?.errorCode, "요청2(회차 수정) 결과: ${second.cause()}")
        assertFalse(calendarRepository.existsById(calendar.id!!))
    }

    // ===== Idempotency-Key =====

    // 컨트롤러처럼 키를 달고 고친다
    private fun updateWithKey(event: EventResponse, key: String, title: String) =
        idempotencyService.execute(
            owner.id!!, key, "PATCH /events/${event.id}?scope=null&occurrenceStart=null",
            request(title, "2026-11-18T14:00", "2026-11-18T16:00", version = 0, rrule = null), EventResponse::class.java,
        ) {
            eventService.update(owner.id!!, event.id, request(title, "2026-11-18T14:00", "2026-11-18T16:00", version = 0, rrule = null))
        }

    @Test
    fun `다른 키를 단 수정 두 개가 동시에 오면 뒤 요청은 409다`() {
        // given
        val event = createSingle()

        // when: 요청2는 키 줄을 넣은 뒤 일정 줄 잠금에서 기다린다
        val (first, second) = race(
            { updateWithKey(event, "key-1", "요청1의 제목") },
            { updateWithKey(event, "key-2", "요청2의 제목") },
        )

        // then: 키 없을 때와 같다
        // 잠금 조회는 스냅샷과 상관없이 최신 값을 읽는다. 키 확인 조회는 업무 트랜잭션 밖이라 일정 잠금 규칙에 영향이 없다
        assertTrue(first.isSuccess, "요청1 실패: ${first.cause()}")
        assertEquals(ErrorCode.EVENT_VERSION_CONFLICT, (second.cause() as? BusinessException)?.errorCode, "요청2 결과: ${second.cause()}")
        assertEquals(1, eventRepository.findById(event.id).get().version)
    }

    @Test
    fun `같은 키를 단 수정 두 개가 동시에 오면 뒤 요청은 409 IDEMPOTENCY_REQUEST_IN_PROGRESS이고 한 번만 고쳐진다`() {
        // given
        val event = createSingle()

        // when: 요청2는 키 줄 저장에서 요청1의 커밋을 기다린 뒤 UNIQUE에 막힌다
        val (first, second) = race(
            { updateWithKey(event, "same-key", "같은 제목") },
            { updateWithKey(event, "same-key", "같은 제목") },
            "%insert into idempotency_keys%",
        )

        // then
        assertTrue(first.isSuccess, "요청1 실패: ${first.cause()}")
        assertEquals(ErrorCode.IDEMPOTENCY_REQUEST_IN_PROGRESS, (second.cause() as? BusinessException)?.errorCode, "요청2 결과: ${second.cause()}")
        assertEquals(1, eventRepository.findById(event.id).get().version)
    }

    @Test
    fun `같은 키 요청이 끝난 뒤 다시 보내면 첫 응답을 받고 다시 고치지 않는다`() {
        // given
        val event = createSingle()
        val first = updateWithKey(event, "after-key", "같은 제목")

        // when
        val second = updateWithKey(event, "after-key", "같은 제목")

        // then
        assertEquals(first, second)
        assertEquals(1, eventRepository.findById(event.id).get().version)
    }

    // ===== 휴지통 =====

    // 일정을 휴지통에 넣는다 (커밋됨)
    private fun trashedSingle(): EventResponse = createSingle().also { eventService.delete(owner.id!!, it.id, versionOf(it.id)) }

    @Test
    fun `복원 중에 영구 삭제하면 영구 삭제는 404이고 일정은 복원된다`() {
        // given
        val event = trashedSingle()

        // when
        val (first, second) = race(
            { eventService.restore(owner.id!!, event.id) },
            { eventService.deletePermanently(owner.id!!, event.id) },
        )

        // then
        assertTrue(first.isSuccess, "요청1(복원) 실패: ${first.cause()}")
        assertEquals(ErrorCode.EVENT_NOT_FOUND, (second.cause() as? BusinessException)?.errorCode, "요청2(영구 삭제) 결과: ${second.cause()}")
        assertEquals(null, eventRepository.findById(event.id).get().deletedAt)
    }

    @Test
    fun `영구 삭제 중에 복원하면 복원은 404이고 일정은 지워진다`() {
        // given
        val event = trashedSingle()

        // when
        val (first, second) = race(
            { eventService.deletePermanently(owner.id!!, event.id) },
            { eventService.restore(owner.id!!, event.id) },
        )

        // then
        assertTrue(first.isSuccess, "요청1(영구 삭제) 실패: ${first.cause()}")
        assertEquals(ErrorCode.EVENT_NOT_FOUND, (second.cause() as? BusinessException)?.errorCode, "요청2(복원) 결과: ${second.cause()}")
        assertFalse(eventRepository.existsById(event.id))
    }

    @Test
    fun `휴지통 이동 중에 수정하면 수정은 404다`() {
        // given
        val event = createSingle()

        // when
        val (first, second) = race(
            { eventService.delete(owner.id!!, event.id, versionOf(event.id)) },
            { eventService.update(owner.id!!, event.id, request("요청2의 제목", "2026-11-18T14:00", "2026-11-18T16:00", version = 0, rrule = null)) },
        )

        // then
        assertTrue(first.isSuccess, "요청1(휴지통 이동) 실패: ${first.cause()}")
        assertEquals(ErrorCode.EVENT_NOT_FOUND, (second.cause() as? BusinessException)?.errorCode, "요청2(수정) 결과: ${second.cause()}")
        val saved = eventRepository.findById(event.id).get()
        assertEquals("팀 회의", saved.title)
        assertEquals(1, saved.version)
    }

    // 만료된 휴지통 일정 둘(첫 일정은 숨김 설정 포함)을 두고, 막는 쪽이 숨김 줄을 잠가 캘린더 삭제를 중간에 멈추게 한 사이 purge를 보낸다
    // 캘린더 삭제는 일정 줄을 잠근 채 event_options 삭제에서 멈추고, purge는 일정 줄 잠금에서 기다린다
    // 반환: 캘린더 삭제 결과, purge 결과, 두 일정 id
    private fun <T> raceCalendarDeleteWithPurge(purge: (cutoff: Instant, ids: List<Long>) -> T): Triple<Result<Unit>, Result<T>, List<Long>> {
        val first = createSingle()
        eventService.hide(owner.id!!, first.id)
        eventService.delete(owner.id!!, first.id, versionOf(first.id))
        val second = trashedSingle()
        assertEquals(2, jdbcTemplate.update("update events set deleted_at = deleted_at - interval 31 day where id in (?, ?)", first.id, second.id))
        val cutoff = Instant.now().minus(EventService.TRASH_RETENTION)
        val ids = listOf(first.id, second.id)
        val blockerHolding = CountDownLatch(1)
        val blockerRelease = CountDownLatch(1)
        val blocker = pool.submit {
            transactionTemplate.execute {
                jdbcTemplate.queryForList("select id from event_options where event_id = ? for update", first.id)
                blockerHolding.countDown()
                blockerRelease.await(10, TimeUnit.SECONDS)
            }
        }
        val future1: Future<Unit>
        val future2: Future<T>
        try {
            assertTrue(blockerHolding.await(10, TimeUnit.SECONDS), "막는 쪽이 잠금을 잡지 못했다")
            future1 = pool.submit<Unit> { calendarService.delete(owner.id!!, calendar.id!!) }
            // 캘린더 삭제가 event_options 삭제에서 멈출 때까지 기다린다 (calendars 잠금을 실행하는 순간에 넘어가면 자동 삭제가 일정 줄을 먼저 잡는다)
            awaitWaitingQueries(1, "%event_options%")
            future2 = pool.submit<T> { purge(cutoff, ids) }
            awaitWaitingQueries(2)
        } finally {
            blockerRelease.countDown()
        }
        blocker.get(10, TimeUnit.SECONDS)
        val deleteResult = runCatching { future1.get(15, TimeUnit.SECONDS) }
        val purgeResult = runCatching { future2.get(15, TimeUnit.SECONDS) }
        return Triple(deleteResult, purgeResult, ids)
    }

    @Test
    fun `캘린더 삭제가 중간에 멈춘 사이 자동 삭제가 돌아도 데드락이 없다`() {
        // given, when: 일정마다 purgeExpired를 부른다 (스케줄러는 예외를 로그로 삼켜서 결과를 직접 확인한다)
        val (deleteResult, purgeResult, ids) = raceCalendarDeleteWithPurge { cutoff, ids ->
            ids.map { eventService.purgeExpired(it, cutoff) }
        }

        // then: 캘린더 삭제는 성공, 자동 삭제는 잠금 뒤 일정이 없어 건너뛴다 (데드락·예외 없음)
        assertTrue(deleteResult.isSuccess, "요청1(캘린더 삭제) 실패: ${deleteResult.cause()}")
        assertEquals(listOf(false, false), purgeResult.getOrNull(), "요청2(자동 삭제) 결과: ${purgeResult.cause()}")
        assertFalse(calendarRepository.existsById(calendar.id!!))
        ids.forEach { assertFalse(eventRepository.existsById(it)) }
    }

    @Test
    fun `캘린더 삭제가 중간에 멈춘 사이 스케줄러가 돌아도 데드락이 없다`() {
        // given, when: 스케줄러를 직접 만들어 돌린다 (테스트 설정에서는 빈이 없다)
        // 스케줄러가 한꺼번에 FOR UPDATE로 잠그게 바뀌면 캘린더 삭제와 잠금 순서가 달라 데드락이 나고 둘 중 하나가 실패한다
        val scheduler = EventTrashPurgeScheduler(eventService)
        val (deleteResult, purgeResult, ids) = raceCalendarDeleteWithPurge { _, _ -> scheduler.purge() }

        // then
        assertTrue(deleteResult.isSuccess, "요청1(캘린더 삭제) 실패: ${deleteResult.cause()}")
        assertTrue(purgeResult.isSuccess, "요청2(스케줄러) 실패: ${purgeResult.cause()}")
        assertFalse(calendarRepository.existsById(calendar.id!!))
        ids.forEach { assertFalse(eventRepository.existsById(it)) }
    }

    // 11/23 회차를 이 일정만 삭제해 휴지통에 넣은 반복 일정
    private fun weeklyWithTrashedOccurrence(): EventResponse = createWeekly().also {
        eventService.delete(owner.id!!, it.id, versionOf(it.id), RecurrenceScope.THIS, kst("2026-11-23T08:00"))
    }

    private fun occurrenceException(eventId: Long) =
        eventExceptionRepository.findByEventIdAndRecurrenceId(eventId, kst("2026-11-23T08:00").toInstant())

    @Test
    fun `스케줄러는 트랜잭션 밖에서도 만료된 휴지통 회차를 비운다`() {
        // given: 11/23 회차를 휴지통에 넣고 31일 전으로 바꿔 만료시킨다 (커밋됨)
        val event = weeklyWithTrashedOccurrence()
        val exceptionId = requireNotNull(occurrenceException(event.id)?.id)
        assertEquals(1, jdbcTemplate.update("update event_exceptions set deleted_at = deleted_at - interval 31 day where id = ?", exceptionId))

        // when: 테스트 트랜잭션 없이 스케줄러를 돌린다
        // (purgeExpiredOccurrence의 @Transactional이 빠지면 읽기 전용 트랜잭션의 잠금 조회가 MySQL 1792로 실패하고, 스케줄러는 로그만 남긴다)
        EventTrashPurgeScheduler(eventService).purge()

        // then: DELETED 줄은 남고 휴지통 칸과 내용이 비워진다
        val exception = occurrenceException(event.id)
        assertEquals(EventExceptionType.DELETED, exception?.type)
        assertEquals(null, exception?.deletedAt)
        assertEquals(null, exception?.deletedBy)
    }

    @Test
    fun `회차 복원 중에 회차 영구 삭제하면 영구 삭제는 404이고 회차는 복원된다`() {
        // given
        val event = weeklyWithTrashedOccurrence()

        // when
        val (first, second) = race(
            { eventService.restore(owner.id!!, event.id, kst("2026-11-23T08:00")) },
            { eventService.deletePermanently(owner.id!!, event.id, kst("2026-11-23T08:00")) },
        )

        // then
        assertTrue(first.isSuccess, "요청1(회차 복원) 실패: ${first.cause()}")
        assertEquals(ErrorCode.OCCURRENCE_NOT_FOUND, (second.cause() as? BusinessException)?.errorCode, "요청2(회차 영구 삭제) 결과: ${second.cause()}")
        assertEquals(null, occurrenceException(event.id))
    }

    @Test
    fun `회차 영구 삭제 중에 회차 복원하면 복원은 404이고 회차는 계속 지워져 있다`() {
        // given
        val event = weeklyWithTrashedOccurrence()

        // when
        val (first, second) = race(
            { eventService.deletePermanently(owner.id!!, event.id, kst("2026-11-23T08:00")) },
            { eventService.restore(owner.id!!, event.id, kst("2026-11-23T08:00")) },
        )

        // then
        assertTrue(first.isSuccess, "요청1(회차 영구 삭제) 실패: ${first.cause()}")
        assertEquals(ErrorCode.OCCURRENCE_NOT_FOUND, (second.cause() as? BusinessException)?.errorCode, "요청2(회차 복원) 결과: ${second.cause()}")
        val exception = occurrenceException(event.id)
        assertEquals(EventExceptionType.DELETED, exception?.type)
        assertEquals(null, exception?.deletedAt)
    }

    @Test
    fun `일정 휴지통 이동 중에 회차를 복원하면 회차 복원은 404다`() {
        // given
        val event = weeklyWithTrashedOccurrence()

        // when
        val (first, second) = race(
            { eventService.delete(owner.id!!, event.id, versionOf(event.id), RecurrenceScope.ALL) },
            { eventService.restore(owner.id!!, event.id, kst("2026-11-23T08:00")) },
        )

        // then
        assertTrue(first.isSuccess, "요청1(휴지통 이동) 실패: ${first.cause()}")
        assertEquals(ErrorCode.EVENT_NOT_FOUND, (second.cause() as? BusinessException)?.errorCode, "요청2(회차 복원) 결과: ${second.cause()}")
        assertEquals(EventExceptionType.DELETED, occurrenceException(event.id)?.type)
    }

    @Test
    fun `캘린더 삭제가 중간에 멈춘 사이 회차를 복원해도 데드락 없이 404다`() {
        // given
        val event = weeklyWithTrashedOccurrence()

        // when
        val (first, second) = race(
            { calendarService.delete(owner.id!!, calendar.id!!) },
            { eventService.restore(owner.id!!, event.id, kst("2026-11-23T08:00")) },
        )

        // then
        assertTrue(first.isSuccess, "요청1(캘린더 삭제) 실패: ${first.cause()}")
        assertEquals(ErrorCode.EVENT_NOT_FOUND, (second.cause() as? BusinessException)?.errorCode, "요청2(회차 복원) 결과: ${second.cause()}")
        assertFalse(eventRepository.existsById(event.id))
    }

    // ===== 캘린더 삭제와 잠금 순서 =====

    private fun extraUser(name: String): User =
        userRepository.save(User.signUp("$name-${UUID.randomUUID()}@mail.com", "{bcrypt}hash", name)).also { extraUsers += it }

    private fun extraGroup(user: User): CalendarGroup =
        calendarGroupRepository.save(CalendarGroup.create(user, "그룹", 1)).also { extraGroups += it }

    // 이 캘린더를 보기만 하는 구독자
    private fun subscriber(): User {
        val user = extraUser("구독자")
        subscribeRepository.save(Subscribe.create(user, extraGroup(user), calendar, CalendarRole.SUBSCRIBER, null))
        return user
    }

    // 막는 쪽이 소유자 이용 관계 줄을 잡아, 캘린더 삭제가 캘린더 줄을 X로 잡은 채 그 줄에서 멈추게 한다
    // 그사이 other를 보내 기다리게 한 뒤 막는 쪽을 푼다. 반환: 캘린더 삭제 결과, other 결과
    // 캘린더 줄 잠금이 없으면 other가 일정 줄·이용 관계 줄을 잡고 캘린더 줄 S(FK)를 기다려, 이어지는 캘린더 삭제와 데드락이 난다
    private fun <T> raceWithCalendarDelete(other: () -> T): Pair<Result<Unit>, Result<T>> {
        val blockerHolding = CountDownLatch(1)
        val blockerRelease = CountDownLatch(1)
        val blocker = pool.submit {
            transactionTemplate.execute {
                jdbcTemplate.queryForList("select id from subscribes where id = ? for update", subscribe.id)
                blockerHolding.countDown()
                blockerRelease.await(10, TimeUnit.SECONDS)
            }
        }
        val future1: Future<Unit>
        val future2: Future<T>
        try {
            assertTrue(blockerHolding.await(10, TimeUnit.SECONDS), "막는 쪽이 잠금을 잡지 못했다")
            future1 = pool.submit<Unit> { calendarService.delete(owner.id!!, calendar.id!!) }
            awaitWaitingQueries(1, "%subscribes%")
            future2 = pool.submit<T> { other() }
            // 잠금이 없으면 카테고리 숨기기는 category_options INSERT(캘린더 줄 S)에서 기다린다
            awaitWaitingQueries(2, "%subscribes%", "%category_options%", *WAITING_QUERIES)
        } finally {
            blockerRelease.countDown()
        }
        blocker.get(10, TimeUnit.SECONDS)
        return runCatching { future1.get(15, TimeUnit.SECONDS) } to runCatching { future2.get(15, TimeUnit.SECONDS) }
    }

    @Test
    fun `캘린더 삭제가 캘린더 줄을 잡은 사이 이 일정과 이후를 고쳐도 데드락 없이 수정은 404다`() {
        // given: 숨김 줄이 있어 "이후" 수정이 숨김 줄도 새 일정에 복사한다
        val event = createWeekly()
        eventService.hide(owner.id!!, event.id)

        // when
        val (deleted, updated) = raceWithCalendarDelete {
            eventService.update(
                owner.id!!, event.id, request("옮긴 회의", "2026-11-23T10:00", "2026-11-23T11:00", event.version),
                RecurrenceScope.THIS_AND_FOLLOWING, kst("2026-11-23T08:00"),
            )
        }

        // then: 수정은 캘린더 줄 S에서 기다렸다가, 캘린더가 지워진 뒤 일정이 없어 404 (데드락·500 아님)
        assertTrue(deleted.isSuccess, "요청1(캘린더 삭제) 실패: ${deleted.cause()}")
        assertEquals(ErrorCode.EVENT_NOT_FOUND, (updated.cause() as? BusinessException)?.errorCode, "요청2(이후 수정) 결과: ${updated.cause()}")
        assertFalse(calendarRepository.existsById(calendar.id!!))
    }

    private fun updateFollowing(event: EventResponse) = eventService.update(
        owner.id!!, event.id, request("옮긴 회의", "2026-11-23T10:00", "2026-11-23T11:00", event.version),
        RecurrenceScope.THIS_AND_FOLLOWING, kst("2026-11-23T08:00"),
    )

    // 이 회원이 이 일정을 숨긴 줄 수
    private fun hiddenCount(eventId: Long, user: User): Long = jdbcTemplate.queryForObject(
        """
        select count(*) from event_options o join subscribes s on s.id = o.subscribe_id
        where o.event_id = ? and s.user_id = ? and o.is_visible = false
        """,
        Long::class.java, eventId, user.id,
    )!!

    @Test
    fun `구독자가 숨기는 중에 이 일정과 이후를 고치면 숨김도 새 일정에 복사된다`() {
        // given
        val event = createWeekly()
        val viewer = subscriber()

        // when: 숨기기가 커밋 전(숨김 줄 INSERT가 FK로 일정 줄 S)일 때 "이후" 수정을 보낸다. 수정은 일정 줄 X에서 기다린다
        // 수정의 읽기 기준은 그 전에 캘린더 id 일반 조회로 정해져, 복사를 일반 조회로 하면 숨김을 놓친다
        val (hidden, updated) = race({ eventService.hide(viewer.id!!, event.id) }, { updateFollowing(event) }, "%from events%for update%")

        // then
        assertTrue(hidden.isSuccess, "요청1(숨기기) 실패: ${hidden.cause()}")
        assertTrue(updated.isSuccess, "요청2(이후 수정) 실패: ${updated.cause()}")
        assertEquals(1, hiddenCount(updated.getOrThrow().id, viewer))
    }

    @Test
    fun `구독자가 구독을 취소하는 중에 이 일정과 이후를 고쳐도 지워진 숨김을 복사하지 않는다`() {
        // given: 구독자가 숨겨 둔 반복 일정
        val event = createWeekly()
        val viewer = subscriber()
        eventService.hide(viewer.id!!, event.id)

        // when: 구독 취소(캘린더 줄 X, 숨김 줄·이용 관계 삭제)가 커밋 전일 때 "이후" 수정을 보낸다. 수정은 캘린더 줄 S에서 기다린다
        // 복사를 일반 조회로 하면 지워진 숨김을 복사하다 FK 오류(500)가 난다
        val (cancelled, updated) = race(
            { subscribeService.cancel(viewer.id!!, calendar.id!!) },
            { updateFollowing(event) },
            "%from calendars%for share%",
        )

        // then
        assertTrue(cancelled.isSuccess, "요청1(구독 취소) 실패: ${cancelled.cause()}")
        assertTrue(updated.isSuccess, "요청2(이후 수정) 실패: ${updated.cause()}")
        assertEquals(0, hiddenCount(updated.getOrThrow().id, viewer))
    }

    @Test
    fun `캘린더 삭제가 캘린더 줄을 잡은 사이 구독자가 일정을 숨겨도 데드락 없이 숨기기는 404다`() {
        // given
        val event = createSingle()
        val viewer = subscriber()

        // when
        val (deleted, hidden) = raceWithCalendarDelete { eventService.hide(viewer.id!!, event.id) }

        // then
        assertTrue(deleted.isSuccess, "요청1(캘린더 삭제) 실패: ${deleted.cause()}")
        assertEquals(ErrorCode.EVENT_NOT_FOUND, (hidden.cause() as? BusinessException)?.errorCode, "요청2(일정 숨기기) 결과: ${hidden.cause()}")
        assertFalse(calendarRepository.existsById(calendar.id!!))
    }

    @Test
    fun `캘린더 삭제가 캘린더 줄을 잡은 사이 구독자가 카테고리를 숨겨도 데드락 없이 숨기기는 404다`() {
        // given
        val category = categoryService.create(owner.id!!, CategoryCreateRequest(calendar.id!!, "회의"))
        val viewer = subscriber()

        // when
        val (deleted, hidden) = raceWithCalendarDelete { categoryService.hide(viewer.id!!, category.id) }

        // then
        assertTrue(deleted.isSuccess, "요청1(캘린더 삭제) 실패: ${deleted.cause()}")
        assertEquals(ErrorCode.CATEGORY_NOT_FOUND, (hidden.cause() as? BusinessException)?.errorCode, "요청2(카테고리 숨기기) 결과: ${hidden.cause()}")
        assertFalse(calendarRepository.existsById(calendar.id!!))
    }

    // ===== 잠금 대기 초과 =====

    private fun loginAs(user: User) =
        authentication(UsernamePasswordAuthenticationToken(user.id.toString(), null, emptyList()))

    @Test
    fun `잠금 대기 시간이 지나면 500이 아니라 409 CONCURRENT_UPDATE_CONFLICT다`() {
        // given: 막는 쪽이 캘린더 줄을 X로 잡고 있어 숨기기가 캘린더 줄 S에서 기다린다
        val event = createSingle()
        val blockerHolding = CountDownLatch(1)
        val blockerRelease = CountDownLatch(1)
        val blocker = pool.submit {
            transactionTemplate.execute {
                jdbcTemplate.queryForList("select id from calendars where id = ? for update", calendar.id)
                blockerHolding.countDown()
                blockerRelease.await(10, TimeUnit.SECONDS)
            }
        }
        assertTrue(blockerHolding.await(10, TimeUnit.SECONDS), "막는 쪽이 잠금을 잡지 못했다")

        // when: 요청보다 먼저 트랜잭션을 열고 그 연결의 잠금 대기 시간을 1초로 줄인다
        // (MockMvc는 같은 스레드에서 돌아 요청의 @Transactional이 이 트랜잭션에 참여한다. 연결은 풀로 돌아가므로 원래 값으로 되돌린다)
        val result = try {
            transactionTemplate.execute { status ->
                jdbcTemplate.execute("set session innodb_lock_wait_timeout = 1")
                try {
                    mockMvc.put("/api/v1/events/${code(PublicIdKind.EVENT, event.id)}/hidden") { with(loginAs(owner)) }.andReturn()
                } finally {
                    jdbcTemplate.execute("set session innodb_lock_wait_timeout = default")
                    status.setRollbackOnly()
                }
            }!!
        } finally {
            blockerRelease.countDown()
            blocker.get(10, TimeUnit.SECONDS)
        }

        // then
        assertEquals(409, result.response.status, result.response.contentAsString)
        assertTrue(result.response.contentAsString.contains("\"code\":\"CONCURRENT_UPDATE_CONFLICT\""), result.response.contentAsString)
    }

    // ===== 이용 관계 잠금 =====

    @Test
    fun `알림 끄기가 커밋 전일 때 표시를 바꿔도 알림 설정이 되돌아가지 않는다`() {
        // when: 요청1(알림 끄기)이 이용 관계 줄을 잡은 사이 요청2(표시 끄기, 내 색)
        val (first, second) = race(
            { subscribeService.changeNotificationEnabled(owner.id!!, calendar.id!!, false) },
            { calendarService.changeDisplay(owner.id!!, calendar.id!!, CalendarDisplayRequest(isVisible = false, color = "#123456")) },
            "%subscribes%",
        )

        // then: 요청2가 잠금 뒤 최신 줄을 읽어 알림 칸을 옛 값(true)으로 덮어쓰지 않는다
        assertTrue(first.isSuccess, "요청1 실패: ${first.cause()}")
        assertTrue(second.isSuccess, "요청2 실패: ${second.cause()}")
        val saved = subscribeRepository.findById(subscribe.id!!).get()
        assertFalse(saved.notificationEnabled)
        assertFalse(saved.isVisible)
        assertEquals("#123456", saved.color)
    }

    @Test
    fun `알림 끄기가 커밋 전일 때 그룹을 옮겨도 알림 설정이 되돌아가지 않는다`() {
        // given
        val target = extraGroup(owner)

        // when
        val (first, second) = race(
            { subscribeService.changeNotificationEnabled(owner.id!!, calendar.id!!, false) },
            { calendarService.moveGroup(owner.id!!, calendar.id!!, CalendarGroupMoveRequest(target.id)) },
            "%subscribes%",
        )

        // then
        assertTrue(first.isSuccess, "요청1 실패: ${first.cause()}")
        assertTrue(second.isSuccess, "요청2 실패: ${second.cause()}")
        val saved = subscribeRepository.findById(subscribe.id!!).get()
        assertFalse(saved.notificationEnabled)
        assertEquals(target.id, saved.group.id)
    }

    companion object {
        // 일정 쪽 쿼리와 캘린더 줄 잠금
        private val WAITING_QUERIES = arrayOf("%event%", "%calendars%")
    }
}

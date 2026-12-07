package com.team4.live_calendar.global.exception

import com.team4.live_calendar.global.publicid.PublicIdKind
import com.team4.live_calendar.global.publicid.code
import com.team4.live_calendar.domain.calendar.dto.CalendarCreateRequest
import com.team4.live_calendar.domain.calendar.entity.Calendar
import com.team4.live_calendar.domain.calendar.entity.CalendarGroup
import com.team4.live_calendar.domain.calendar.entity.CalendarRole
import com.team4.live_calendar.domain.calendar.entity.Subscribe
import com.team4.live_calendar.domain.calendar.repository.CalendarGroupRepository
import com.team4.live_calendar.domain.calendar.repository.CalendarRepository
import com.team4.live_calendar.domain.calendar.repository.SubscribeRepository
import com.team4.live_calendar.domain.calendar.service.CalendarService
import com.team4.live_calendar.domain.category.dto.CategoryCreateRequest
import com.team4.live_calendar.domain.category.service.CategoryService
import com.team4.live_calendar.domain.user.entity.User
import com.team4.live_calendar.domain.user.repository.UserRepository
import com.team4.live_calendar.global.idempotency.IdempotencyService
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.MvcResult
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.post
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

// 카테고리·그룹을 지우는 순간 그것을 가리키는 줄을 저장하면 FK 검사에 걸린다. 지는 쪽은 500이 아니라 409를 받는다
// 테스트 트랜잭션 없이 실제로 커밋한다 (EventLockTest와 같은 방식). 요청1이 커밋 전에 멈춘 사이 요청2를 보내고,
// 요청2가 기다리는 것을 확인한 뒤 요청1을 푼다
@SpringBootTest
@AutoConfigureMockMvc
class DeleteCreateConflictTest(
    @Autowired private val categoryService: CategoryService,
    @Autowired private val calendarService: CalendarService,
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val userRepository: UserRepository,
    @Autowired private val calendarRepository: CalendarRepository,
    @Autowired private val calendarGroupRepository: CalendarGroupRepository,
    @Autowired private val subscribeRepository: SubscribeRepository,
    @Autowired private val jdbcTemplate: JdbcTemplate,
    @Autowired transactionManager: PlatformTransactionManager,
) {

    private val transactionTemplate = TransactionTemplate(transactionManager)
    private val log = LoggerFactory.getLogger(javaClass)
    private lateinit var pool: ExecutorService

    private lateinit var owner: User
    private lateinit var calendar: Calendar
    private lateinit var group: CalendarGroup

    // 테스트가 더 만든 캘린더·그룹 (정리할 때 지운다)
    private val extraCalendarIds = mutableListOf<Long>()
    private val extraGroups = mutableListOf<CalendarGroup>()

    @BeforeEach
    fun setUp() {
        pool = Executors.newFixedThreadPool(2)
        owner = userRepository.save(User.signUp("fk-${UUID.randomUUID()}@mail.com", "{bcrypt}hash", "충돌"))
        calendar = calendarRepository.save(Calendar.create("충돌 테스트", null, null))
        group = calendarGroupRepository.save(CalendarGroup.create(owner, "그룹", 0))
        subscribeRepository.save(Subscribe.create(owner, group, calendar, CalendarRole.OWNER, null))
    }

    // 스레드가 끝난 뒤 지운다. 커밋된 데이터가 남으면 전체 개수를 세는 다른 테스트가 깨진다
    @AfterEach
    fun cleanUp() {
        pool.shutdownNow()
        pool.awaitTermination(10, TimeUnit.SECONDS)
        jdbcTemplate.update("delete from idempotency_keys where user_id = ?", owner.id)
        (extraCalendarIds + calendar.id!!).forEach { calendarId ->
            runCatching { calendarService.delete(owner.id!!, calendarId) }.onFailure { e ->
                log.warn("테스트 정리: 캘린더 {} 삭제 실패, 데이터가 남을 수 있다", calendarId, e)
            }
        }
        (extraGroups + group).forEach { runCatching { calendarGroupRepository.delete(it) } }
        runCatching { userRepository.delete(owner) }.onFailure { e ->
            log.warn("테스트 정리: 회원 {} 삭제 실패, 데이터가 남을 수 있다", owner.id, e)
        }
    }

    private fun loginAs(user: User) =
        authentication(UsernamePasswordAuthenticationToken(user.id.toString(), null, emptyList()))

    private fun postEvent(categoryId: Long, key: String): MvcResult =
        mockMvc.post("/api/v1/events") {
            with(loginAs(owner))
            header(IdempotencyService.HEADER, key)
            contentType = MediaType.APPLICATION_JSON
            content = """
                {"calendarId": "${code(PublicIdKind.CALENDAR, calendar.id)}", "categoryId": "${code(PublicIdKind.CATEGORY, categoryId)}", "title": "운동",
                 "startAt": "2026-11-18T14:00:00+09:00", "endAt": "2026-11-18T15:00:00+09:00"}
            """.trimIndent()
        }.andReturn()

    private fun deleteGroup(groupId: Long): MvcResult =
        mockMvc.delete("/api/v1/groups/${code(PublicIdKind.GROUP, groupId)}") { with(loginAs(owner)) }.andReturn()

    private fun countEventsInCalendar(): Long =
        jdbcTemplate.queryForObject("select count(*) from events where calendar_id = ?", Long::class.java, calendar.id)!!

    // 요청1은 트랜잭션 안에서 action을 하고 커밋 전에 멈춘다. 그사이 요청2를 보내 기다리는지 확인한 뒤 요청1을 푼다
    private fun <A, B> race(first: () -> A, second: () -> B, waitingQuery: String): Pair<Result<A>, Result<B>> {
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
            awaitWaitingQuery(waitingQuery)
        } finally {
            release.countDown()
        }
        return runCatching { future1.get(10, TimeUnit.SECONDS) } to runCatching { future2.get(10, TimeUnit.SECONDS) }
    }

    // 다른 연결이 그 쿼리에서 기다리는 중인지 (innodb_trx·data_lock_waits는 Testcontainers test 계정에 권한이 없어 processlist로 본다)
    private fun awaitWaitingQuery(waitingQuery: String) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (System.nanoTime() < deadline) {
            val waiting = jdbcTemplate.queryForObject(
                """
                select count(*) from information_schema.processlist
                where id <> connection_id() and command = 'Query' and info like ?
                """,
                Long::class.java,
                waitingQuery,
            )
            if (waiting!! >= 1) return
            Thread.sleep(20)
        }
        fail("기다리는 쿼리($waitingQuery)가 없다")
    }

    @Test
    fun `카테고리를 지우는 중에 그 카테고리로 일정을 만들면 409이고 다시 보내면 400이다`() {
        // given
        val categoryId = categoryService.create(owner.id!!, CategoryCreateRequest(calendar.id, "운동")).id

        // when: 요청2는 일정 INSERT에서 기다리다가, 요청1이 커밋하면 카테고리가 없어 FK(1452)에 걸린다
        val (deleted, created) = race(
            { categoryService.delete(owner.id!!, categoryId) },
            { postEvent(categoryId, "same-key") },
            "%insert into events%",
        )

        // then
        assertTrue(deleted.isSuccess, "요청1 실패: ${deleted.exceptionOrNull()}")
        val response = created.getOrThrow().response
        assertEquals(409, response.status, response.contentAsString)
        assertTrue(response.contentAsString.contains("\"code\":\"CONCURRENT_UPDATE_CONFLICT\""), response.contentAsString)
        assertEquals(0, countEventsInCalendar())

        // 같은 키로 다시 보내면 키 기록도 롤백돼 처음부터 처리하고, 카테고리가 없어 400이다
        val retry = postEvent(categoryId, "same-key").response
        assertEquals(400, retry.status, retry.contentAsString)
        assertTrue(retry.contentAsString.contains("\"code\":\"CATEGORY_NOT_IN_CALENDAR\""), retry.contentAsString)
    }

    @Test
    fun `그룹에 캘린더를 만드는 중에 그 그룹을 지우면 409이고 다시 보내면 GROUP_NOT_EMPTY다`() {
        // given
        val emptyGroup = calendarGroupRepository.save(CalendarGroup.create(owner, "빈 그룹", 1))
        extraGroups += emptyGroup

        // when: 요청2는 빈 그룹으로 보고 지우다가 커밋할 때 DELETE에서 기다리고, 요청1이 커밋하면 캘린더가 들어 있어 FK(1451)에 걸린다
        val (created, deleted) = race(
            { calendarService.create(owner.id!!, CalendarCreateRequest(name = "새 캘린더", groupId = emptyGroup.id)) },
            { deleteGroup(emptyGroup.id!!) },
            "%delete from calendar_groups%",
        )

        // then
        val calendarId = created.getOrThrow().id.also { extraCalendarIds += it }
        val response = deleted.getOrThrow().response
        assertEquals(409, response.status, response.contentAsString)
        assertTrue(response.contentAsString.contains("\"code\":\"CONCURRENT_UPDATE_CONFLICT\""), response.contentAsString)
        assertTrue(calendarGroupRepository.existsById(emptyGroup.id!!))
        assertEquals(emptyGroup.id, subscribeRepository.findByUserIdAndCalendarId(owner.id!!, calendarId)?.group?.id)

        // 다시 보내면 캘린더가 든 그룹이라 409 GROUP_NOT_EMPTY다
        val retry = deleteGroup(emptyGroup.id!!).response
        assertEquals(409, retry.status, retry.contentAsString)
        assertTrue(retry.contentAsString.contains("\"code\":\"GROUP_NOT_EMPTY\""), retry.contentAsString)
    }
}

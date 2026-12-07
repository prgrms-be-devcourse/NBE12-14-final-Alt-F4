package com.team4.live_calendar.global.exception

import com.team4.live_calendar.global.publicid.PublicIdKind
import com.team4.live_calendar.global.publicid.code
import com.team4.live_calendar.domain.calendar.entity.Calendar
import com.team4.live_calendar.domain.calendar.entity.CalendarGroup
import com.team4.live_calendar.domain.calendar.entity.CalendarRole
import com.team4.live_calendar.domain.calendar.entity.Subscribe
import com.team4.live_calendar.domain.calendar.repository.CalendarGroupRepository
import com.team4.live_calendar.domain.calendar.repository.CalendarRepository
import com.team4.live_calendar.domain.calendar.repository.SubscribeRepository
import com.team4.live_calendar.domain.calendar.service.CalendarGroupService
import com.team4.live_calendar.domain.calendar.service.CalendarService
import com.team4.live_calendar.domain.category.dto.CategoryCreateRequest
import com.team4.live_calendar.domain.category.service.CategoryService
import com.team4.live_calendar.domain.user.entity.User
import com.team4.live_calendar.domain.user.repository.UserRepository
import jakarta.persistence.EntityManager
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
import org.springframework.test.web.servlet.patch
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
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

// 카테고리·캘린더·그룹을 고치려고 읽은 사이 다른 요청이 지우고 커밋하면, 고치는 쪽의 UPDATE가 0줄이 된다. 500이 아니라 409를 받는다
// 테스트 트랜잭션 없이 실제로 커밋한다 (DeleteCreateConflictTest와 같은 방식). 요청1(삭제)이 커밋 전에 멈춘 사이 요청2(수정)를 보내고,
// 요청2가 UPDATE에서 기다리는 것을 확인한 뒤 요청1을 푼다
@SpringBootTest
@AutoConfigureMockMvc
class UpdateDeleteConflictTest(
    @Autowired private val categoryService: CategoryService,
    @Autowired private val calendarService: CalendarService,
    @Autowired private val calendarGroupService: CalendarGroupService,
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val userRepository: UserRepository,
    @Autowired private val calendarRepository: CalendarRepository,
    @Autowired private val calendarGroupRepository: CalendarGroupRepository,
    @Autowired private val subscribeRepository: SubscribeRepository,
    @Autowired private val jdbcTemplate: JdbcTemplate,
    @Autowired private val entityManager: EntityManager,
    @Autowired transactionManager: PlatformTransactionManager,
) {

    private val transactionTemplate = TransactionTemplate(transactionManager)
    private val log = LoggerFactory.getLogger(javaClass)
    private lateinit var pool: ExecutorService

    private lateinit var owner: User
    private lateinit var calendar: Calendar
    private lateinit var group: CalendarGroup

    @BeforeEach
    fun setUp() {
        pool = Executors.newFixedThreadPool(2)
        owner = userRepository.save(User.signUp("stale-${UUID.randomUUID()}@mail.com", "{bcrypt}hash", "충돌"))
        calendar = calendarRepository.save(Calendar.create("충돌 테스트", null, null))
        group = calendarGroupRepository.save(CalendarGroup.create(owner, "그룹", 0))
        subscribeRepository.save(Subscribe.create(owner, group, calendar, CalendarRole.OWNER, null))
    }

    // 스레드가 끝난 뒤 지운다. 커밋된 데이터가 남으면 전체 개수를 세는 다른 테스트가 깨진다 (이미 지운 것은 실패해도 된다)
    @AfterEach
    fun cleanUp() {
        pool.shutdownNow()
        pool.awaitTermination(10, TimeUnit.SECONDS)
        if (calendarRepository.existsById(calendar.id!!)) {
            runCatching { calendarService.delete(owner.id!!, calendar.id!!) }.onFailure { e ->
                log.warn("테스트 정리: 캘린더 {} 삭제 실패, 데이터가 남을 수 있다", calendar.id, e)
            }
        }
        calendarGroupRepository.findAllByUserIdOrdered(owner.id!!).forEach { leftover ->
            runCatching { calendarGroupRepository.delete(leftover) }.onFailure { e ->
                log.warn("테스트 정리: 그룹 {} 삭제 실패, 데이터가 남을 수 있다", leftover.id, e)
            }
        }
        runCatching { userRepository.delete(owner) }.onFailure { e ->
            log.warn("테스트 정리: 회원 {} 삭제 실패, 데이터가 남을 수 있다", owner.id, e)
        }
    }

    private fun loginAs(user: User) =
        authentication(UsernamePasswordAuthenticationToken(user.id.toString(), null, emptyList()))

    private fun patch(path: String, body: String): MvcResult =
        mockMvc.patch(path) {
            with(loginAs(owner))
            contentType = MediaType.APPLICATION_JSON
            content = body
        }.andReturn()

    // 요청1은 트랜잭션 안에서 action을 하고 SQL을 내보낸 뒤(flush) 커밋 전에 멈춘다. 그사이 요청2를 보내 기다리는지 확인한 뒤 요청1을 푼다
    private fun <B> race(first: () -> Unit, second: () -> B, waitingQuery: String): Pair<Result<Unit>, Result<B>> {
        val holding = CountDownLatch(1)
        val release = CountDownLatch(1)
        val future1: Future<Unit> = pool.submit<Unit> {
            transactionTemplate.execute {
                first()
                entityManager.flush()
                holding.countDown()
                release.await(10, TimeUnit.SECONDS)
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

    private fun assertConflict(result: Result<MvcResult>) {
        val response = result.getOrThrow().response
        assertEquals(409, response.status, response.contentAsString)
        assertTrue(response.contentAsString.contains("\"code\":\"CONCURRENT_UPDATE_CONFLICT\""), response.contentAsString)
    }

    @Test
    fun `카테고리를 지우는 중에 그 카테고리를 고치면 409이고 다시 보내면 404다`() {
        // given
        val categoryId = categoryService.create(owner.id!!, CategoryCreateRequest(calendar.id, "운동")).id
        val body = """{"name": "헬스"}"""

        // when: 요청2는 UPDATE에서 기다리다가, 요청1이 커밋하면 고칠 줄이 없어 0줄이 된다
        val (deleted, updated) = race(
            { categoryService.delete(owner.id!!, categoryId) },
            { patch("/api/v1/categories/${code(PublicIdKind.CATEGORY, categoryId)}", body) },
            "%update event_categories%",
        )

        // then
        assertTrue(deleted.isSuccess, "요청1 실패: ${deleted.exceptionOrNull()}")
        assertConflict(updated)

        val retry = patch("/api/v1/categories/${code(PublicIdKind.CATEGORY, categoryId)}", body).response
        assertEquals(404, retry.status, retry.contentAsString)
        assertTrue(retry.contentAsString.contains("\"code\":\"CATEGORY_NOT_FOUND\""), retry.contentAsString)
    }

    @Test
    fun `캘린더를 지우는 중에 그 캘린더를 고치면 409이고 다시 보내면 404다`() {
        // given
        val body = """{"name": "새 이름"}"""

        // when
        val (deleted, updated) = race(
            { calendarService.delete(owner.id!!, calendar.id!!) },
            { patch("/api/v1/calendars/${code(PublicIdKind.CALENDAR, calendar.id)}", body) },
            "%update calendars%",
        )

        // then
        assertTrue(deleted.isSuccess, "요청1 실패: ${deleted.exceptionOrNull()}")
        assertConflict(updated)
        assertFalse(calendarRepository.existsById(calendar.id!!))

        val retry = patch("/api/v1/calendars/${code(PublicIdKind.CALENDAR, calendar.id)}", body).response
        assertEquals(404, retry.status, retry.contentAsString)
        assertTrue(retry.contentAsString.contains("\"code\":\"CALENDAR_NOT_FOUND\""), retry.contentAsString)
    }

    @Test
    fun `그룹을 지우는 중에 그 그룹 이름을 바꾸면 409이고 다시 보내면 404다`() {
        // given: 캘린더가 든 그룹은 지울 수 없으므로 빈 그룹
        val emptyGroup = calendarGroupRepository.save(CalendarGroup.create(owner, "빈 그룹", 1))
        val body = """{"name": "새 그룹"}"""

        // when
        val (deleted, renamed) = race(
            { calendarGroupService.delete(owner.id!!, emptyGroup.id!!) },
            { patch("/api/v1/groups/${code(PublicIdKind.GROUP, emptyGroup.id)}", body) },
            "%update calendar_groups%",
        )

        // then
        assertTrue(deleted.isSuccess, "요청1 실패: ${deleted.exceptionOrNull()}")
        assertConflict(renamed)
        assertFalse(calendarGroupRepository.existsById(emptyGroup.id!!))

        val retry = patch("/api/v1/groups/${code(PublicIdKind.GROUP, emptyGroup.id)}", body).response
        assertEquals(404, retry.status, retry.contentAsString)
        assertTrue(retry.contentAsString.contains("\"code\":\"GROUP_NOT_FOUND\""), retry.contentAsString)
    }
}

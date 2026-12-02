package com.team4.live_calendar.domain.calendar.service

import com.team4.live_calendar.domain.calendar.entity.Calendar
import com.team4.live_calendar.domain.calendar.entity.CalendarGroup
import com.team4.live_calendar.domain.calendar.entity.CalendarRole
import com.team4.live_calendar.domain.calendar.entity.Subscribe
import com.team4.live_calendar.domain.calendar.repository.CalendarGroupRepository
import com.team4.live_calendar.domain.calendar.repository.CalendarRepository
import com.team4.live_calendar.domain.calendar.repository.SubscribeRepository
import com.team4.live_calendar.domain.share.dto.ShareCreateRequest
import com.team4.live_calendar.domain.share.repository.ShareInfoRepository
import com.team4.live_calendar.domain.share.service.ShareService
import com.team4.live_calendar.domain.user.dto.UserWithdrawRequest
import com.team4.live_calendar.domain.user.entity.User
import com.team4.live_calendar.domain.user.repository.UserRepository
import com.team4.live_calendar.domain.user.service.UserWithdrawalService
import com.team4.live_calendar.global.exception.BusinessException
import com.team4.live_calendar.global.exception.ErrorCode
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.data.repository.findByIdOrNull
import org.springframework.security.crypto.password.PasswordEncoder
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

// 같은 캘린더에서 마지막 두 사람이 동시에 빠지거나, 같은 회원이 동시에 두 번 탈퇴할 때 결과가 맞는지 본다
// 테스트 트랜잭션 없이 실제로 커밋한다. 두 요청을 같은 순간에 출발시키고, 타이밍에 따라 겹치므로 여러 판 반복한다
@SpringBootTest
class CalendarLeaveConcurrencyTest(
    @Autowired private val calendarService: CalendarService,
    @Autowired private val subscribeService: SubscribeService,
    @Autowired private val shareService: ShareService,
    @Autowired private val shareInfoRepository: ShareInfoRepository,
    @Autowired private val userWithdrawalService: UserWithdrawalService,
    @Autowired private val userRepository: UserRepository,
    @Autowired private val calendarRepository: CalendarRepository,
    @Autowired private val calendarGroupRepository: CalendarGroupRepository,
    @Autowired private val subscribeRepository: SubscribeRepository,
    @Autowired private val passwordEncoder: PasswordEncoder,
) {

    private val log = LoggerFactory.getLogger(javaClass)
    private lateinit var pool: ExecutorService

    // 판마다 만든 데이터 (정리용)
    private val users = mutableListOf<User>()
    private val groups = mutableListOf<CalendarGroup>()
    private val calendars = mutableListOf<Calendar>()
    private val shareOwners = mutableMapOf<Long, Long>()

    @BeforeEach
    fun setUp() {
        pool = Executors.newFixedThreadPool(2)
    }

    // 커밋된 데이터가 남으면 전체 개수를 세는 다른 테스트가 깨진다. FK 순서대로 지운다
    @AfterEach
    fun cleanUp() {
        pool.shutdownNow()
        pool.awaitTermination(10, TimeUnit.SECONDS)
        shareOwners.forEach { (shareId, ownerId) ->
            runCatching { shareService.delete(ownerId, shareId) }
                .onFailure { log.warn("테스트 정리: 공유 {} 삭제 실패, 데이터가 남을 수 있다", shareId, it) }
        }
        calendars.forEach { calendar ->
            runCatching {
                subscribeRepository.deleteAll(subscribeRepository.findAllByCalendarId(requireNotNull(calendar.id)))
                calendarRepository.deleteById(requireNotNull(calendar.id))
            }.onFailure { log.warn("테스트 정리: 캘린더 {} 삭제 실패, 데이터가 남을 수 있다", calendar.id, it) }
        }
        runCatching { calendarGroupRepository.deleteAll(groups.filter { calendarGroupRepository.existsById(requireNotNull(it.id)) }) }
            .onFailure { log.warn("테스트 정리: 그룹 삭제 실패, 데이터가 남을 수 있다", it) }
        runCatching { userRepository.deleteAll(users) }
            .onFailure { log.warn("테스트 정리: 회원 삭제 실패, 데이터가 남을 수 있다", it) }
    }

    private fun newUser(password: String = "hash"): User =
        userRepository.save(User.signUp("leave-${UUID.randomUUID()}@mail.com", passwordEncoder.encode(password)!!, "회원"))
            .also { users += it }

    private fun calendarWithMembers(name: String, vararg members: Pair<User, CalendarRole>): Calendar {
        val calendar = calendarRepository.save(Calendar.create(name, null, null)).also { calendars += it }
        members.forEach { (user, role) ->
            val group = calendarGroupRepository.save(CalendarGroup.create(user, "그룹", 0)).also { groups += it }
            subscribeRepository.save(Subscribe.create(user, group, calendar, role, null))
        }
        return calendar
    }

    // 두 작업을 같은 순간에 출발시키고 각각의 결과(성공이면 null, 실패면 예외)를 돌려준다
    private fun runTogether(first: () -> Unit, second: () -> Unit): List<Throwable?> {
        val start = CountDownLatch(1)
        val futures: List<Future<Throwable?>> = listOf(first, second).map { task ->
            pool.submit<Throwable?> {
                start.await()
                runCatching(task).exceptionOrNull()
            }
        }
        start.countDown()
        return futures.map { it.get(30, TimeUnit.SECONDS) }
    }

    @Test
    fun `마지막 두 구독자가 동시에 구독을 취소해도 캘린더가 남지 않는다`() {
        repeat(ROUNDS) { round ->
            // given
            val first = newUser()
            val second = newUser()
            val calendar = calendarWithMembers("주인 없음", first to CalendarRole.SUBSCRIBER, second to CalendarRole.SUBSCRIBER)
            val calendarId = requireNotNull(calendar.id)

            // when
            val results = runTogether(
                { subscribeService.cancel(requireNotNull(first.id), calendarId) },
                { subscribeService.cancel(requireNotNull(second.id), calendarId) },
            )

            // then
            assertEquals(listOf(null, null), results, "${round}판: 두 취소 모두 성공해야 한다")
            assertEquals(false, calendarRepository.existsById(calendarId), "${round}판: 고아 캘린더가 남았다")
        }
    }

    @Test
    fun `마지막 두 이용자 중 한 명은 탈퇴하고 한 명은 구독을 취소해도 캘린더가 남지 않는다`() {
        repeat(ROUNDS) { round ->
            // given
            val leaver = newUser(PASSWORD)
            val subscriber = newUser()
            val calendar = calendarWithMembers("주인 없음", leaver to CalendarRole.EDITOR, subscriber to CalendarRole.SUBSCRIBER)
            val calendarId = requireNotNull(calendar.id)

            // when
            val results = runTogether(
                { userWithdrawalService.withdraw(requireNotNull(leaver.id), UserWithdrawRequest(PASSWORD)) },
                { subscribeService.cancel(requireNotNull(subscriber.id), calendarId) },
            )

            // then
            assertEquals(listOf(null, null), results, "${round}판: 탈퇴와 취소 모두 성공해야 한다")
            assertEquals(false, calendarRepository.existsById(calendarId), "${round}판: 고아 캘린더가 남았다")
        }
    }

    @Test
    fun `공개 공유의 마지막 두 캘린더를 동시에 삭제해도 공유가 비공개로 바뀐다`() {
        repeat(ROUNDS) { round ->
            val owner = newUser()
            val ownerId = requireNotNull(owner.id)
            val firstCalendar = calendarWithMembers("첫 캘린더", owner to CalendarRole.OWNER)
            val secondCalendar = calendarWithMembers("둘째 캘린더", owner to CalendarRole.OWNER)
            val firstCalendarId = requireNotNull(firstCalendar.id)
            val secondCalendarId = requireNotNull(secondCalendar.id)
            val shareId = shareService.create(
                ownerId,
                ShareCreateRequest(
                    title = "공개 공유",
                    calendarIds = listOf(firstCalendarId, secondCalendarId),
                    isPublic = true,
                ),
            )
            shareOwners[shareId] = ownerId

            val results = runTogether(
                { calendarService.delete(ownerId, firstCalendarId) },
                { calendarService.delete(ownerId, secondCalendarId) },
            )

            assertEquals(listOf(null, null), results, "${round}판: 두 삭제 모두 성공해야 한다")
            val share = assertNotNull(shareInfoRepository.findByIdOrNull(shareId))
            assertEquals(false, share.isPublic, "${round}판: 공유가 비공개로 바뀌어야 한다")
        }
    }

    @Test
    fun `같은 회원이 동시에 두 번 탈퇴하면 한 번만 처리되고 다른 하나는 404 USER_NOT_FOUND`() {
        repeat(ROUNDS) { round ->
            // given
            val leaver = newUser(PASSWORD)

            // when
            val results = runTogether(
                { userWithdrawalService.withdraw(requireNotNull(leaver.id), UserWithdrawRequest(PASSWORD)) },
                { userWithdrawalService.withdraw(requireNotNull(leaver.id), UserWithdrawRequest(PASSWORD)) },
            )

            // then
            assertEquals(1, results.count { it == null }, "${round}판: 한 번만 성공해야 한다. 결과 $results")
            val failure = results.filterNotNull().single()
            assertEquals(ErrorCode.USER_NOT_FOUND, (failure as? BusinessException)?.errorCode, "${round}판: $failure")
            assertNotNull(requireNotNull(userRepository.findByIdOrNull(requireNotNull(leaver.id))).deletedAt)
        }
    }

    companion object {
        private const val ROUNDS = 10
        private const val PASSWORD = "password1!"
    }

}

package com.team4.live_calendar.domain.calendar.service

import com.team4.live_calendar.domain.calendar.dto.CalendarCreateRequest
import com.team4.live_calendar.domain.calendar.entity.CalendarGroup
import com.team4.live_calendar.domain.calendar.repository.CalendarRepository
import com.team4.live_calendar.domain.calendar.repository.SubscribeRepository
import com.team4.live_calendar.domain.room.dto.RoomCreateRequest
import com.team4.live_calendar.domain.room.service.RoomService
import com.team4.live_calendar.domain.user.entity.User
import jakarta.persistence.EntityManager
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.time.LocalTime
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// 마지막 이용 관계가 빠진 캘린더 정리 (구독 취소, 조율방 캘린더 제외). 회원 탈퇴 경로는 UserWithdrawControllerTest
@SpringBootTest
@Transactional
class CalendarDeleteIfUnusedTest(
    @Autowired private val calendarService: CalendarService,
    @Autowired private val subscribeService: SubscribeService,
    @Autowired private val roomService: RoomService,
    @Autowired private val calendarRepository: CalendarRepository,
    @Autowired private val subscribeRepository: SubscribeRepository,
    @Autowired private val em: EntityManager,
) {

    private lateinit var owner: User
    private lateinit var subscriber: User
    private lateinit var subscriberGroup: CalendarGroup

    @BeforeEach
    fun setUp() {
        owner = User.signUp("owner@mail.com", "{bcrypt}hash", "주인").also { em.persist(it) }
        subscriber = User.signUp("subscriber@mail.com", "{bcrypt}hash", "구독자").also { em.persist(it) }
        subscriberGroup = CalendarGroup.create(subscriber, "구독", 0).also { em.persist(it) }
    }

    private fun createCalendar(): Long =
        calendarService.create(requireNotNull(owner.id), CalendarCreateRequest("공개 일정")).id

    private fun flushAndClear() {
        em.flush()
        em.clear()
    }

    @Test
    fun `주인이 없는 캘린더에서 마지막 구독자가 구독을 취소하면 캘린더를 지운다`() {
        // given: 주인이 탈퇴해 OWNER 관계가 없고 구독자만 남았다
        val calendarId = createCalendar()
        subscribeService.subscribe(requireNotNull(subscriber.id), requireNotNull(subscriberGroup.id), calendarId)
        em.remove(requireNotNull(subscribeRepository.findByUserIdAndCalendarId(requireNotNull(owner.id), calendarId)))

        // when
        subscribeService.cancel(requireNotNull(subscriber.id), calendarId)

        // then
        flushAndClear()
        assertFalse(calendarRepository.existsById(calendarId))
    }

    @Test
    fun `주인이 있는 캘린더는 구독자가 모두 빠져도 그대로다`() {
        // given
        val calendarId = createCalendar()
        subscribeService.subscribe(requireNotNull(subscriber.id), requireNotNull(subscriberGroup.id), calendarId)

        // when
        subscribeService.cancel(requireNotNull(subscriber.id), calendarId)

        // then
        flushAndClear()
        assertTrue(calendarRepository.existsById(calendarId))
    }

    @Test
    fun `삭제된 조율방의 공통 캘린더는 이용 관계가 없어도 지우지 않는다`() {
        // given: 방을 삭제하면 공통 캘린더의 이용 관계가 모두 지워지지만 방이 캘린더를 가리킨다
        val ownerGroup = CalendarGroup.create(owner, "모임", 0).also { em.persist(it) }
        val room = roomService.create(
            requireNotNull(owner.id),
            RoomCreateRequest(
                name = "모임",
                startDate = LocalDate.parse("2026-12-07"),
                endDate = LocalDate.parse("2026-12-11"),
                dailyStartTime = LocalTime.parse("09:00"),
                dailyEndTime = LocalTime.parse("18:00"),
                timezone = "Asia/Seoul",
                groupId = requireNotNull(ownerGroup.id),
            ),
        )
        roomService.delete(requireNotNull(owner.id), room.id)

        // when
        calendarService.deleteIfUnused(room.calendarId)

        // then
        flushAndClear()
        assertTrue(calendarRepository.existsById(room.calendarId))
    }

}

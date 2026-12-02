package com.team4.live_calendar.global.config

import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.ApplicationContext
import org.springframework.context.annotation.Bean
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertTrue

// 예약 작업(@Scheduled)이 실시간 하트비트 스케줄러가 아니라 예약 작업 전용 스케줄러에서 도는지 본다
@SpringBootTest
class SchedulingConfigTest(
    @Autowired private val context: ApplicationContext,
) {

    // 테스트 전용 예약 작업: 시작하자마자 한 번 돌고 그 뒤로는 1분마다 (컨텍스트가 테스트 내내 재사용돼도 부담이 없다)
    // 처음 실행된 스레드 이름만 기록한다
    class ThreadRecorder {
        val firstThreadName = AtomicReference<String>()
        val ran = CountDownLatch(1)

        @Scheduled(fixedDelay = 60_000)
        fun record() {
            firstThreadName.compareAndSet(null, Thread.currentThread().name)
            ran.countDown()
        }
    }

    @TestConfiguration
    class ThreadRecorderConfig {
        @Bean
        fun threadRecorder() = ThreadRecorder()
    }

    @Test
    fun `예약 작업은 하트비트 스케줄러가 아니라 scheduling 스레드에서 돈다`() {
        // given
        val recorder = context.getBean(ThreadRecorder::class.java)

        // when
        val ran = recorder.ran.await(5, TimeUnit.SECONDS)

        // then
        assertTrue(ran, "예약 작업이 5초 안에 돌지 않았다")
        assertTrue(recorder.firstThreadName.get().startsWith("scheduling-"), "실행 스레드: ${recorder.firstThreadName.get()}")
    }

    @Test
    fun `예약 작업 스케줄러는 하트비트 스케줄러와 따로 있고 스레드가 4개다`() {
        // when
        val taskScheduler = context.getBean("taskScheduler", ThreadPoolTaskScheduler::class.java)
        val brokerScheduler = context.getBean("messageBrokerTaskScheduler", ThreadPoolTaskScheduler::class.java)

        // then
        assertNotSame(brokerScheduler, taskScheduler)
        // poolSize는 지금 살아 있는 스레드 수라서, 설정한 크기는 실행기의 corePoolSize로 본다
        assertEquals(4, taskScheduler.scheduledThreadPoolExecutor.corePoolSize)
    }
}

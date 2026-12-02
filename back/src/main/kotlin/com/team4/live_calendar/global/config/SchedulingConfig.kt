package com.team4.live_calendar.global.config

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler

// 예약 작업(@Scheduled) 전용 스케줄러
// Spring Boot는 TaskScheduler 빈이 하나라도 있으면 예약 작업용을 따로 만들지 않는다. 그러면 예약 작업이
// STOMP 하트비트용 messageBrokerTaskScheduler(스레드 수 = CPU 수)의 스레드를 같이 써서, 긴 작업이 스레드를 잡으면
// (CPU가 적은 서버일수록) 하트비트·알림이 밀릴 수 있다
// 스케줄러 빈이 여럿이면 @Scheduled는 이름이 taskScheduler인 빈을 쓴다 (하트비트는 WebSocketConfig가 이름으로 받아 그대로 쓴다)
@Configuration
class SchedulingConfig {

    // 스레드는 예약 작업 수만큼 둬서 작업끼리도 서로 기다리지 않는다 (알림 보내기, 휴지통·멱등성 키·리프레시 토큰 정리)
    // 예약 작업을 늘리면 스레드 수도 같이 늘린다
    @Bean
    fun taskScheduler(): ThreadPoolTaskScheduler =
        ThreadPoolTaskScheduler().apply {
            poolSize = 4
            setThreadNamePrefix("scheduling-")
        }
}

package com.team4.live_calendar.domain.auth.service

import com.team4.live_calendar.domain.auth.repository.RefreshTokenRepository
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

// 만료된 Refresh Token을 매일 지운다. 재발급에 쓴 토큰도 재사용 감지를 위해 만료까지 남기므로 정리가 필요하다
@Component
@ConditionalOnProperty(
    prefix = "app.auth.token-cleanup",
    name = ["enabled"],
    havingValue = "true",
    matchIfMissing = true,
)
class RefreshTokenCleanupScheduler(
    private val refreshTokenRepository: RefreshTokenRepository,
) {

    @Scheduled(cron = "0 30 4 * * *", zone = "UTC")
    @Transactional
    fun cleanUp() {
        val deleted = refreshTokenRepository.deleteExpired(Instant.now())
        logger.info("Deleted {} expired refresh tokens", deleted)
    }

    companion object {
        private val logger = LoggerFactory.getLogger(RefreshTokenCleanupScheduler::class.java)
    }
}

package com.team4.live_calendar.global.idempotency

import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

// 보관 기간(24시간)이 지난 멱등성 키를 매시간 지운다. 키 행끼리는 서로 참조하지 않아 한 문장으로 지운다
@Component
@ConditionalOnProperty(
    prefix = "app.idempotency.cleanup",
    name = ["enabled"],
    havingValue = "true",
    matchIfMissing = true,
)
class IdempotencyKeyCleanupScheduler(
    private val idempotencyKeyRepository: IdempotencyKeyRepository,
) {

    @Scheduled(cron = "0 10 * * * *", zone = "UTC")
    @Transactional
    fun cleanUp() {
        val deleted = idempotencyKeyRepository.deleteCreatedBefore(Instant.now().minus(IdempotencyService.RETENTION))
        logger.info("Deleted {} expired idempotency keys", deleted)
    }

    companion object {
        private val logger = LoggerFactory.getLogger(IdempotencyKeyCleanupScheduler::class.java)
    }
}

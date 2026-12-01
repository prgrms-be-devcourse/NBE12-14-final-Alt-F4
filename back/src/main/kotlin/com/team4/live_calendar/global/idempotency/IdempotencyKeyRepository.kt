package com.team4.live_calendar.global.idempotency

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.Instant

interface IdempotencyKeyRepository : JpaRepository<IdempotencyKey, Long> {

    fun findByUserIdAndKey(userId: Long, key: String): IdempotencyKey?

    // 보관 기간이 지난 키 (정리 스케줄러)
    @Modifying
    @Query("delete from IdempotencyKey k where k.createdAt < :cutoff")
    fun deleteCreatedBefore(cutoff: Instant): Int
}

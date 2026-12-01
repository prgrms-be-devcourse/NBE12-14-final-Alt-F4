package com.team4.live_calendar.global.idempotency

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EntityListeners
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.springframework.data.annotation.CreatedDate
import org.springframework.data.jpa.domain.support.AuditingEntityListener
import java.time.Instant

// 처리한 멱등성 키 하나. 업무 처리와 같은 트랜잭션에 저장되어, 성공한 요청만 남는다 (실패하면 함께 롤백)
// 회원은 id로만 둔다 (기록용, 24시간 뒤 지운다)
@Entity
@EntityListeners(AuditingEntityListener::class)
@Table(name = "idempotency_keys")
class IdempotencyKey protected constructor(
    userId: Long,
    key: String,
    requestHash: String,
) {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null
        protected set

    @Column(name = "user_id", nullable = false, updatable = false)
    var userId: Long = userId
        protected set

    @Column(name = "idem_key", nullable = false, updatable = false, length = 100)
    var key: String = key
        protected set

    // 요청 경로와 본문의 SHA-256. 같은 키로 다른 요청이 오면 거절하려고 남긴다
    @Column(name = "request_hash", nullable = false, updatable = false, length = 64)
    var requestHash: String = requestHash
        protected set

    // 첫 응답 본문(JSON). 본문이 없는 응답(204)은 null
    @Column(name = "response_body", columnDefinition = "TEXT")
    var responseBody: String? = null
        protected set

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    lateinit var createdAt: Instant
        protected set

    fun complete(responseBody: String?) {
        this.responseBody = responseBody
    }

    companion object {
        fun start(userId: Long, key: String, requestHash: String): IdempotencyKey =
            IdempotencyKey(userId = userId, key = key, requestHash = requestHash)
    }
}

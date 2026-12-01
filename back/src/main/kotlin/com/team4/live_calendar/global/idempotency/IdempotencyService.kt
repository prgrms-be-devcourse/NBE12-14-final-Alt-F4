package com.team4.live_calendar.global.idempotency

import com.team4.live_calendar.global.exception.BusinessException
import com.team4.live_calendar.global.exception.ErrorCode
import com.team4.live_calendar.global.security.OpaqueToken
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper
import java.time.Duration

// 같은 Idempotency-Key로 다시 온 요청은 실행하지 않고 첫 응답을 그대로 돌려준다 (응답이 유실돼 다시 보낸 경우)
// 한 번만 실행돼야 하는 쓰기 API(조율방 만들기, 일정 확정·수정·취소)의 컨트롤러가 감싸서 부른다
//
// 1. 저장된 키가 있으면: 같은 요청이면 첫 응답, 다른 요청이면 422
// 2. 없으면 새 트랜잭션에서: 키 저장 → 업무 처리(같은 트랜잭션에 참여) → 응답 기록
//    업무가 실패하면 키도 롤백되어 남지 않는다. 입력을 고쳐 다시 보내면 새로 처리된다
//    같은 키가 동시에 오면 두 번째 저장이 UNIQUE에 막혀 409 (첫 요청이 끝난 뒤 다시 보내면 첫 응답을 받는다)
//
// 키 확인은 업무 트랜잭션 밖(별도 조회)에서 한다. 업무 트랜잭션 안의 첫 쿼리가 일반 조회면 InnoDB가 그때 읽기 기준을 정해서,
// 일정 잠금처럼 "첫 쿼리가 잠금이어야 하는" 처리가 앞 요청이 넣은 줄을 못 볼 수 있다. 키 저장(INSERT)은 읽기 기준을 정하지 않는다
@Service
class IdempotencyService(
    private val idempotencyKeyRepository: IdempotencyKeyRepository,
    private val jsonMapper: JsonMapper,
    transactionManager: PlatformTransactionManager,
) {

    private val transactionTemplate = TransactionTemplate(transactionManager)

    // scope: 요청을 구분하는 값 (메서드와 경로, 예: "POST /rooms/AB12CD/events"). 같은 키로 다른 경로에 보내면 422
    // request: 요청 본문 (없으면 null). JSON으로 바꿔 scope와 함께 해시한다
    fun <T> execute(userId: Long, key: String?, scope: String, request: Any?, responseType: Class<T>, action: () -> T): T {
        val validKey = validKey(key)
        val requestHash = OpaqueToken.hash(scope + "\n" + jsonMapper.writeValueAsString(request))

        idempotencyKeyRepository.findByUserIdAndKey(userId, validKey)?.let { saved ->
            if (saved.requestHash != requestHash) throw BusinessException(ErrorCode.IDEMPOTENCY_KEY_REUSED)
            return replay(saved, responseType)
        }

        @Suppress("UNCHECKED_CAST")
        return transactionTemplate.execute {
            val record = try {
                idempotencyKeyRepository.saveAndFlush(IdempotencyKey.start(userId, validKey, requestHash))
            } catch (e: DataIntegrityViolationException) {
                throw BusinessException(ErrorCode.IDEMPOTENCY_REQUEST_IN_PROGRESS)
            }
            val result = action()
            record.complete(result?.takeUnless { it is Unit }?.let(jsonMapper::writeValueAsString))
            result
        } as T
    }

    private fun <T> replay(saved: IdempotencyKey, responseType: Class<T>): T {
        val body = saved.responseBody
        @Suppress("UNCHECKED_CAST")
        if (body == null) return Unit as T
        return jsonMapper.readValue(body, responseType)
    }

    // 프론트는 UUID를 보낸다. 빈 값·너무 긴 값은 키로 쓰지 않는다
    private fun validKey(key: String?): String {
        val trimmed = key?.trim()
        if (trimmed.isNullOrEmpty()) throw BusinessException(ErrorCode.IDEMPOTENCY_KEY_REQUIRED)
        if (trimmed.length > MAX_KEY_LENGTH) throw BusinessException(ErrorCode.INVALID_INPUT, "Idempotency-Key는 ${MAX_KEY_LENGTH}자 이하여야 합니다.")
        return trimmed
    }

    companion object {
        const val HEADER = "Idempotency-Key"
        // Stripe와 같은 보관 기간. 응답 유실 뒤 재시도는 길어야 몇 분이다
        val RETENTION: Duration = Duration.ofHours(24)
        private const val MAX_KEY_LENGTH = 100
    }
}

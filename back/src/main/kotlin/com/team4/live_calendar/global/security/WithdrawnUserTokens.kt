package com.team4.live_calendar.global.security

import com.team4.live_calendar.domain.user.repository.UserRepository
import org.springframework.beans.factory.SmartInitializingSingleton
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

// 탈퇴한 회원의 남은 Access Token을 거절하기 위한 목록. JWT는 서버가 지울 수 없어서 "이 회원의 토큰은 받지 않는다"를 기록한다
// Access Token 수명이 지나면 토큰도 만료되므로 그만큼만 둔다 (DB를 보지 않아 모든 요청에서 확인해도 비용이 거의 없다)
// 서버가 한 대라 메모리로 충분하다. 여러 대가 되면 Redis 같은 공용 저장소로 옮겨야 한다
@Component
class WithdrawnUserTokens(
    private val userRepository: UserRepository,
    jwtProperties: JwtProperties,
) : SmartInitializingSingleton {

    private val tokenLifetime = jwtProperties.accessTokenExpiry
    private val blockedUntil = ConcurrentHashMap<Long, Instant>()

    fun isWithdrawn(userId: Long): Boolean {
        val until = blockedUntil[userId] ?: return false
        if (Instant.now().isBefore(until)) return true
        blockedUntil.remove(userId, until)
        return false
    }

    // 커밋 뒤에만 넣는다: 탈퇴가 롤백됐는데 로그인만 막히는 일이 없게
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun onWithdrawn(event: UserWithdrawnEvent) {
        block(event.userId, event.withdrawnAt)
    }

    // 서버가 다시 켜지면 목록이 비므로, Access Token이 아직 살아 있을 수 있는 최근 탈퇴 회원을 다시 읽는다
    // 웹 서버가 요청을 받기 전(모든 빈을 만든 직후)에 채운다
    override fun afterSingletonsInstantiated() {
        userRepository.findAllByDeletedAtAfter(Instant.now().minus(tokenLifetime))
            .forEach { user -> block(requireNotNull(user.id), requireNotNull(user.deletedAt)) }
    }

    private fun block(userId: Long, withdrawnAt: Instant) {
        val now = Instant.now()
        // 탈퇴는 드물어서 넣을 때 만료된 줄을 함께 치운다 (다시 오지 않는 회원의 줄이 쌓이지 않게)
        blockedUntil.entries.removeIf { !now.isBefore(it.value) }
        blockedUntil[userId] = withdrawnAt.plus(tokenLifetime)
    }
}

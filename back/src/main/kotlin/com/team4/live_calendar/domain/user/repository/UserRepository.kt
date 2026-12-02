package com.team4.live_calendar.domain.user.repository

import com.team4.live_calendar.domain.user.entity.User
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import java.time.Instant

interface UserRepository : JpaRepository<User, Long> {
    fun existsByEmail(email: String): Boolean
    fun findByEmail(email: String): User?

    // 탈퇴하지 않은 회원만. 내 정보, 태그 검색, 지정 초대처럼 "지금 있는 회원"을 찾는 곳이 쓴다
    fun findByIdAndDeletedAtIsNull(id: Long): User?

    // 회원 탈퇴: 같은 회원의 동시 탈퇴를 차례로 처리한다. 뒤의 요청은 앞의 탈퇴가 커밋된 뒤 최신 줄을 읽어 못 찾는다
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.id = :id and u.deletedAt is null")
    fun findActiveForUpdate(id: Long): User?

    // 서버가 다시 켜질 때 남은 Access Token을 거절할 최근 탈퇴 회원 (WithdrawnUserTokens)
    fun findAllByDeletedAtAfter(since: Instant): List<User>
}
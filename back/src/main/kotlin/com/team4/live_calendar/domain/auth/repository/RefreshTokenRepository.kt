package com.team4.live_calendar.domain.auth.repository

import com.team4.live_calendar.domain.auth.entity.RefreshToken
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.Instant

interface RefreshTokenRepository : JpaRepository<RefreshToken, Long> {

    fun findByTokenHash(tokenHash: String): RefreshToken?

    // 재발급: 같은 토큰의 동시 요청을 차례로 처리한다 (뒤의 요청은 앞 요청이 남긴 사용 시각을 본다)
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from RefreshToken r where r.tokenHash = :tokenHash")
    fun findByTokenHashForUpdate(tokenHash: String): RefreshToken?

    // 재사용 감지·로그아웃: 같은 로그인에서 이어진 토큰 전체
    @Modifying
    @Query("delete from RefreshToken r where r.familyId = :familyId")
    fun deleteAllByFamilyId(familyId: String): Int

    // 정리 스케줄러: 만료된 토큰 (쓴 토큰도 만료까지는 재사용 감지에 쓰고, 만료되면 지운다)
    @Modifying
    @Query("delete from RefreshToken r where r.expiresAt < :now")
    fun deleteExpired(now: Instant): Int

    // 회원 탈퇴: 모든 기기의 Refresh Token
    @Modifying
    @Query("delete from RefreshToken r where r.user.id = :userId")
    fun deleteAllByUserId(userId: Long): Int
}
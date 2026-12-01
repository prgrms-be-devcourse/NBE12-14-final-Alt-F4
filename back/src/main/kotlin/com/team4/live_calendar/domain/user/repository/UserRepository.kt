package com.team4.live_calendar.domain.user.repository

import com.team4.live_calendar.domain.user.entity.User
import org.springframework.data.jpa.repository.JpaRepository

interface UserRepository : JpaRepository<User, Long> {
    fun existsByEmail(email: String): Boolean
    fun findByEmail(email: String): User?

    // 탈퇴하지 않은 회원만. 내 정보, 태그 검색, 지정 초대처럼 "지금 있는 회원"을 찾는 곳이 쓴다
    fun findByIdAndDeletedAtIsNull(id: Long): User?
}
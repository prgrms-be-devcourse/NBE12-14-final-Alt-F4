package com.team4.live_calendar.domain.user.entity

import jakarta.persistence.*
import org.springframework.data.annotation.CreatedDate
import org.springframework.data.annotation.LastModifiedDate
import org.springframework.data.jpa.domain.support.AuditingEntityListener
import java.time.Instant

@Entity
@EntityListeners(AuditingEntityListener::class)
@Table(
    name = "users",
    uniqueConstraints = [UniqueConstraint(name = "uk_users_email", columnNames = ["email"])],
)
class User protected constructor(
    email: String?,
    passwordHash: String?,
    nickname: String,
) {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null
        protected set

    @Column(name = "email", length = 255)
    var email: String? = email
        protected set

    @Column(name = "password_hash", length = 255)
    var passwordHash: String? = passwordHash
        protected set

    @Column(name = "nickname", nullable = false, length = 50)
    var nickname: String = nickname
        protected set

    // 탈퇴 시각. null이면 탈퇴하지 않은 회원
    @Column(name = "deleted_at")
    var deletedAt: Instant? = null
        protected set

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    lateinit var createdAt: Instant
        protected set

    @LastModifiedDate
    @Column(name = "updated_at", nullable = false)
    lateinit var updatedAt: Instant
        protected set

    // 규칙 검사는 요청 DTO(@Nickname)에서 한다. 가입과 같이 앞뒤 공백만 정리한다
    fun changeNickname(nickname: String) {
        this.nickname = nickname.trim()
    }

    // 줄은 남기고 개인정보만 지운다. 이메일을 비워 같은 이메일로 다시 가입할 수 있고 로그인은 막힌다
    // 다른 사람이 보는 일정·채팅·초대에는 바뀐 닉네임이 보인다
    fun withdraw(now: Instant) {
        email = null
        passwordHash = null
        nickname = WITHDRAWN_NICKNAME
        deletedAt = now
    }

    companion object {
        const val WITHDRAWN_NICKNAME = "탈퇴한 회원"

        fun signUp(email: String, passwordHash: String, nickname: String): User =
            User(
                email = normalizeEmail(email),
                passwordHash = passwordHash,
                nickname = nickname.trim(),
            )

        fun normalizeEmail(email: String): String = email.trim().lowercase()
    }
}

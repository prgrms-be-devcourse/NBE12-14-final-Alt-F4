package com.team4.live_calendar.domain.event.entity

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EntityListeners
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.FetchType
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import org.springframework.data.annotation.CreatedDate
import org.springframework.data.annotation.LastModifiedDate
import org.springframework.data.jpa.domain.support.AuditingEntityListener
import java.time.Instant

// 반복 일정의 특정 회차 예외 (삭제 또는 수정). recurrenceId는 원래 회차의 시작 일시
// 휴지통: "이 일정만" 삭제한 회차는 DELETED + deletedAt·deletedBy. 바꿔 둔 내용은 복원용으로 남긴다
// deletedAt이 null인 DELETED는 휴지통에 없는 지운 회차 (V9 전 줄, 영구 삭제한 회차)
@Entity
@EntityListeners(AuditingEntityListener::class)
@Table(
    name = "event_exceptions",
    uniqueConstraints = [
        UniqueConstraint(
            name = "uk_event_exceptions_event_recurrence",
            columnNames = ["event_id", "recurrence_id"],
        ),
    ],
)
class EventException protected constructor(
    event: Event,
    recurrenceId: Instant,
    type: EventExceptionType,
    title: String?,
    description: String?,
    location: String?,
    startAt: Instant?,
    endAt: Instant?,
) {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null
        protected set

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "event_id", nullable = false, updatable = false)
    var event: Event = event
        protected set

    @Column(name = "recurrence_id", nullable = false, updatable = false)
    var recurrenceId: Instant = recurrenceId
        protected set

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "type", nullable = false, length = 20)
    var type: EventExceptionType = type
        protected set

    @Column(name = "title", length = 200)
    var title: String? = title
        protected set

    @Column(name = "description", columnDefinition = "TEXT")
    var description: String? = description
        protected set

    @Column(name = "location", length = 255)
    var location: String? = location
        protected set

    @Column(name = "start_at")
    var startAt: Instant? = startAt
        protected set

    @Column(name = "end_at")
    var endAt: Instant? = endAt
        protected set

    // 휴지통으로 옮긴 시각. null이면 휴지통에 없음
    @Column(name = "deleted_at")
    var deletedAt: Instant? = null
        protected set

    // 휴지통으로 옮긴 회원 id (FK 없음)
    @Column(name = "deleted_by")
    var deletedBy: Long? = null
        protected set

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    lateinit var createdAt: Instant
        protected set

    @LastModifiedDate
    @Column(name = "updated_at", nullable = false)
    lateinit var updatedAt: Instant
        protected set

    // 이 회차만 수정: 바뀐 내용 전체로 덮어쓴다
    fun modify(title: String, description: String?, location: String?, startAt: Instant, endAt: Instant) {
        this.type = EventExceptionType.MODIFIED
        this.title = title.trim()
        this.description = description
        this.location = location
        this.startAt = startAt
        this.endAt = endAt
    }

    // 이 회차만 삭제: 휴지통으로 옮긴다. 바꿔 둔 내용은 복원용으로 그대로 둔다
    fun moveToTrash(userId: Long, now: Instant) {
        this.type = EventExceptionType.DELETED
        this.deletedAt = now
        this.deletedBy = userId
    }

    // 휴지통에서 되돌린다. 바꿔 둔 내용이 있으면 MODIFIED로 돌리고 true, 없으면 false (서비스가 줄을 지워 원래 회차로 돌린다)
    fun restoreFromTrash(): Boolean {
        if (startAt == null) return false
        this.type = EventExceptionType.MODIFIED
        this.deletedAt = null
        this.deletedBy = null
        return true
    }

    // 영구 삭제·만료: 휴지통 칸과 남겨 둔 내용을 비운다. DELETED는 그대로라 회차는 계속 지워진 상태다
    fun clearTrash() {
        this.deletedAt = null
        this.deletedBy = null
        this.title = null
        this.description = null
        this.location = null
        this.startAt = null
        this.endAt = null
    }

    companion object {
        fun create(
            event: Event,
            recurrenceId: Instant,
            type: EventExceptionType,
            title: String? = null,
            description: String? = null,
            location: String? = null,
            startAt: Instant? = null,
            endAt: Instant? = null,
        ): EventException =
            EventException(
                event = event,
                recurrenceId = recurrenceId,
                type = type,
                title = title?.trim(),
                description = description,
                location = location,
                startAt = startAt,
                endAt = endAt,
            )
    }
}

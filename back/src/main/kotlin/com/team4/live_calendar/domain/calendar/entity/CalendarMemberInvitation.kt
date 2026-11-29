package com.team4.live_calendar.domain.calendar.entity

import com.team4.live_calendar.domain.user.entity.User
import jakarta.persistence.*
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import org.springframework.data.annotation.CreatedDate
import org.springframework.data.annotation.LastModifiedDate
import org.springframework.data.jpa.domain.support.AuditingEntityListener
import java.time.Instant

@Entity
@EntityListeners(AuditingEntityListener::class)
@Table(name = "calendar_member_invitations")
class CalendarMemberInvitation protected constructor(
    calendar: Calendar,
    inviter: User,
    invitee: User,
    role: CalendarRole,
) {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null
        protected set

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "calendar_id", nullable = false, updatable = false)
    var calendar: Calendar = calendar
        protected set

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "inviter_id", nullable = false, updatable = false)
    var inviter: User = inviter
        protected set

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "invitee_id", nullable = false, updatable = false)
    var invitee: User = invitee
        protected set

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "role", nullable = false, updatable = false, length = 20)
    var role: CalendarRole = role
        protected set

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 20)
    var status: CalendarMemberInvitationStatus = CalendarMemberInvitationStatus.PENDING
        protected set

    @Column(name = "responded_at")
    var respondedAt: Instant? = null
        protected set

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    lateinit var createdAt: Instant
        protected set

    @LastModifiedDate
    @Column(name = "updated_at", nullable = false)
    lateinit var updatedAt: Instant
        protected set

    fun accept(now: Instant) {
        status = CalendarMemberInvitationStatus.ACCEPTED
        respondedAt = now
    }

    fun decline(now: Instant) {
        status = CalendarMemberInvitationStatus.DECLINED
        respondedAt = now
    }

    companion object {
        fun create(
            calendar: Calendar,
            inviter: User,
            invitee: User,
            role: CalendarRole,
        ): CalendarMemberInvitation =
            CalendarMemberInvitation(calendar, inviter, invitee, role)
    }
}

package com.team4.live_calendar.domain.room.entity

import com.team4.live_calendar.domain.calendar.entity.Calendar
import com.team4.live_calendar.domain.user.entity.User
import jakarta.persistence.*
import org.springframework.data.annotation.CreatedDate
import org.springframework.data.annotation.LastModifiedDate
import org.springframework.data.jpa.domain.support.AuditingEntityListener
import java.time.*

// 일정 조율방. 날짜와 시간대는 timezone 기준의 현지 날짜/시각
@Entity
@EntityListeners(AuditingEntityListener::class)
@Table(
    name = "scheduling_rooms",
    // 공통 캘린더 하나는 방 하나에만 쓴다
    uniqueConstraints = [UniqueConstraint(name = "uk_scheduling_rooms_calendar", columnNames = ["calendar_id"])],
)
class SchedulingRoom protected constructor(
    owner: User,
    calendar: Calendar,
    name: String,
    startDate: LocalDate,
    endDate: LocalDate?,
    dailyStartTime: LocalTime,
    dailyEndTime: LocalTime,
    timezone: String,
) {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null
        protected set

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "owner_id", nullable = false)
    var owner: User = owner
        protected set

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "calendar_id")
    var calendar: Calendar? = calendar
        protected set

    @Column(name = "name", nullable = false, length = 100)
    var name: String = name
        protected set

    @Column(name = "start_date", nullable = false)
    var startDate: LocalDate = startDate
        protected set

    // 조율 범위의 마지막 날. null이면 시작일부터 계속 조율하며, 방은 삭제 전까지 유지된다.
    @Column(name = "end_date")
    var endDate: LocalDate? = endDate
        protected set

    @Column(name = "daily_start_time", nullable = false)
    var dailyStartTime: LocalTime = dailyStartTime
        protected set

    @Column(name = "daily_end_time", nullable = false)
    var dailyEndTime: LocalTime = dailyEndTime
        protected set

    @Column(name = "timezone", nullable = false, length = 100)
    var timezone: String = timezone
        protected set

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    lateinit var createdAt: Instant
        protected set

    @LastModifiedDate
    @Column(name = "updated_at", nullable = false)
    lateinit var updatedAt: Instant
        protected set

    // 비어 있으면 사용 중인 방. 삭제 후에도 방·채팅 기록은 보관한다.
    @Column(name = "deleted_at")
    var deletedAt: Instant? = null
        protected set

    // 처음 지운 시각을 지킨다
    fun delete(now: Instant) {
        if (deletedAt == null) deletedAt = now
    }

    // 삭제된 방·채팅은 보관하고 캘린더 연결만 끊는다. 사용 중인 방은 항상 캘린더를 가진다.
    fun detachCalendar() {
        check(deletedAt != null)
        calendar = null
    }

    fun requireCalendar(): Calendar = checkNotNull(calendar) { "Active room must have a calendar" }
    fun calendarId(): Long = checkNotNull(requireCalendar().id)

    // owner는 LAZY 프록시지만 id만 읽으면 DB를 다시 조회하지 않는다
    fun isOwner(userId: Long): Boolean = owner.id == userId

    // 그날(date)의 조율 시간 범위를 UTC 순간으로
    // 끝이 시작보다 이르거나 같으면 다음 날 그 시각까지 (22:00~02:00, 00:00~00:00 = 24시간)
    fun windowOn(date: LocalDate): Pair<Instant, Instant> {
        val zone = ZoneId.of(timezone)
        val endDate = if (dailyEndTime.isAfter(dailyStartTime)) date else date.plusDays(1)
        return ZonedDateTime.of(date, dailyStartTime, zone).toInstant() to
                ZonedDateTime.of(endDate, dailyEndTime, zone).toInstant()
    }

    // 조율 기간 전체를 UTC 순간으로: 시작 날짜 0시 ~ (마지막 날 다음 날 0시, 마지막 날 범위의 끝 중 늦은 쪽)
    // 끝 날짜가 없으면 끝도 null (끝 없음). 쓰는 쪽이 조회 구간 끝으로 자른다
    fun period(): Pair<Instant, Instant?> {
        val zone = ZoneId.of(timezone)
        val start = startDate.atStartOfDay(zone).toInstant()
        val end = endDate?.let { maxOf(it.plusDays(1).atStartOfDay(zone).toInstant(), windowOn(it).second) }
        return start to end
    }

    // [from, to)와 겹치는 날짜별 조율 시간 범위를 [from, to) 안으로 잘라서 돌려준다
    // 전날 범위가 자정을 넘어 from 뒤까지 이어질 수 있어서 하루 앞 날짜부터 본다
    fun windowsIn(from: Instant, to: Instant): List<Pair<Instant, Instant>> {
        if (from >= to) return emptyList()
        // 24시간 방은 날짜 수에 관계없이 하나의 연속 범위다.
        if (dailyStartTime == dailyEndTime) {
            val start = maxOf(from, windowOn(startDate).first)
            val end = minOf(to, endDate?.let { windowOn(it).second } ?: to)
            return if (start < end) listOf(start to end) else emptyList()
        }
        val zone = ZoneId.of(timezone)
        val first = maxOf(startDate, from.atZone(zone).toLocalDate().minusDays(1))
        // 끝 없는 방은 조회 구간의 마지막 날짜까지
        val toDate = to.atZone(zone).toLocalDate()
        val last = endDate?.let { minOf(it, toDate) } ?: toDate
        val windows = generateSequence(first) { it.plusDays(1) }
            .takeWhile { !it.isAfter(last) }
            .map { windowOn(it) }
            .filter { (start, end) -> start < end && start < to && end > from }
            .map { (start, end) -> maxOf(start, from) to minOf(end, to) }
            .toList()
        return mergeWindows(windows)
    }

    // 확정·수정도 조회와 같은 연속 범위로 검사한다. 긴 잘못된 입력 때문에 날짜 전체를 순회하지 않는다.
    fun containsInterval(start: Instant, end: Instant): Boolean {
        if (start >= end) return false
        if (dailyStartTime == dailyEndTime) return windowsIn(start, end).any { it.first == start && it.second == end }
        val date = start.atZone(ZoneId.of(timezone)).toLocalDate()
        val windows = listOf(date.minusDays(1), date)
            .filter { it >= startDate && (endDate == null || it <= endDate) }
            .map(::windowOn)
        return mergeWindows(windows).any { (from, to) -> start >= from && end <= to }
    }

    private fun mergeWindows(windows: List<Pair<Instant, Instant>>): List<Pair<Instant, Instant>> {
        val merged = mutableListOf<Pair<Instant, Instant>>()
        windows.filter { it.first < it.second }.sortedBy { it.first }.forEach { window ->
            val last = merged.lastOrNull()
            if (last != null && window.first <= last.second) {
                merged[merged.lastIndex] = last.first to maxOf(last.second, window.second)
            } else merged.add(window)
        }
        return merged
    }

    companion object {
        fun create(
            owner: User,
            calendar: Calendar,
            name: String,
            startDate: LocalDate,
            endDate: LocalDate?,
            dailyStartTime: LocalTime,
            dailyEndTime: LocalTime,
            timezone: String,
        ): SchedulingRoom =
            SchedulingRoom(
                owner = owner,
                calendar = calendar,
                name = name.trim(),
                startDate = startDate,
                endDate = endDate,
                dailyStartTime = dailyStartTime,
                dailyEndTime = dailyEndTime,
                timezone = timezone,
            )
    }
}

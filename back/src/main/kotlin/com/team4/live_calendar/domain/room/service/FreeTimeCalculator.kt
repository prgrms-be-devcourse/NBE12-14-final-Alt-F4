package com.team4.live_calendar.domain.room.service

import java.time.Instant

// 조율 시간 범위들(windows)에서 바쁜 구간을 뺀 나머지를 구한다. 입출력 시각은 모두 UTC 순간
// 범위가 자정을 넘는지, 어느 시간대인지는 모른다. 범위는 SchedulingRoom.windowsIn이 만든다
object FreeTimeCalculator {

    data class Slot(val startAt: Instant, val endAt: Instant)

    fun calculate(windows: List<Slot>, busy: List<Slot>): List<Slot> {
        val merged = merge(busy)
        return merge(windows).flatMap { subtract(it, merged) }
    }

    // 시작 순으로 정렬해 겹치거나 맞닿은 구간을 하나로 합친다
    private fun merge(slots: List<Slot>): List<Slot> {
        val result = mutableListOf<Slot>()
        slots.filter { it.startAt < it.endAt }.sortedBy { it.startAt }.forEach { slot ->
            val last = result.lastOrNull()
            if (last != null && slot.startAt <= last.endAt) {
                result[result.lastIndex] = Slot(last.startAt, maxOf(last.endAt, slot.endAt))
            } else {
                result.add(slot)
            }
        }
        return result
    }

    // 하루 범위를 앞에서부터 훑으며 바쁜 구간 사이의 틈만 남긴다
    private fun subtract(window: Slot, busy: List<Slot>): List<Slot> {
        val free = mutableListOf<Slot>()
        var cursor = window.startAt
        for (slot in busy) {
            if (slot.endAt <= cursor) continue
            if (slot.startAt >= window.endAt) break
            if (slot.startAt > cursor) free.add(Slot(cursor, slot.startAt))
            cursor = maxOf(cursor, slot.endAt)
        }
        if (cursor < window.endAt) free.add(Slot(cursor, window.endAt))
        return free
    }
}

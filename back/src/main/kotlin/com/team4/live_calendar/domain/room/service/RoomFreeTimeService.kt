package com.team4.live_calendar.domain.room.service

import com.team4.live_calendar.domain.event.service.EventOccurrenceReader
import com.team4.live_calendar.domain.room.dto.FreeTimeResponse
import com.team4.live_calendar.domain.room.dto.TimeSlotResponse
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset

@Service
@Transactional(readOnly = true)
class RoomFreeTimeService(
    private val roomAccess: RoomAccess,
    private val roomSharedEventService: RoomSharedEventService,
) {

    // 현재 참여자가 공유한 일정만 바쁜 시간으로 본다 (확정 일정은 포함하지 않는다)
    // roomId는 방 코드(Sqids). 화면이 보는 구간 [from, to)만 계산한다 (최대 93일, 검사는 occurrencesInRoom)
    fun find(userId: Long, roomId: String, from: OffsetDateTime, to: OffsetDateTime): FreeTimeResponse {
        val room = roomAccess.currentMember(roomId, userId).room
        val zone = ZoneId.of(room.timezone)
        val (fromAt, toAt) = from.toInstant() to to.toInstant()
        // occurrencesInRoom이 from·to를 먼저 검사한다 (93일 초과면 windowsIn을 돌기 전에 400)
        val busy = roomSharedEventService.occurrencesInRoom(room, fromAt, toAt)
            .map { (_, occurrence) -> toBusy(occurrence, zone) }
        val windows = room.windowsIn(fromAt, toAt).map { (start, end) -> FreeTimeCalculator.Slot(start, end) }

        return FreeTimeResponse(
            windows = windows.map { TimeSlotResponse(it.startAt, it.endAt) },
            freeTimes = FreeTimeCalculator.calculate(windows, busy).map { TimeSlotResponse(it.startAt, it.endAt) },
        )
    }

    // 종일 일정은 UTC 자정으로 날짜만 저장되어 있다 → 그 날짜들을 방 시간대의 하루 전체로 본다
    private fun toBusy(occurrence: EventOccurrenceReader.Occurrence, zone: ZoneId): FreeTimeCalculator.Slot =
        if (occurrence.event.isAllDay) {
            FreeTimeCalculator.Slot(
                occurrence.startAt.atOffset(ZoneOffset.UTC).toLocalDate().atStartOfDay(zone).toInstant(),
                occurrence.endAt.atOffset(ZoneOffset.UTC).toLocalDate().atStartOfDay(zone).toInstant(),
            )
        } else {
            FreeTimeCalculator.Slot(occurrence.startAt, occurrence.endAt)
        }
}

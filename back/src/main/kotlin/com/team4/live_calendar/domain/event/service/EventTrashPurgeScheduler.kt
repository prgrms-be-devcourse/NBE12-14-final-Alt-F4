package com.team4.live_calendar.domain.event.service

import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Instant

// 30일 지난 휴지통 항목을 매일 한 번 정리한다: 일정은 딸린 줄까지 지우고, 회차는 DELETED 줄의 내용만 비운다
// 한 번에 잠가 지우지 않는다: 대상만 고른 뒤 하나씩 EventService(호출마다 새 트랜잭션)로 처리한다
// (deleted_at 조건으로 한꺼번에 FOR UPDATE하면 표 전체가 잠기고, 캘린더 삭제(id 순)와 잠금 순서가 달라 데드락이 난다)
@Component
@ConditionalOnProperty(
    prefix = "app.event.trash-purge",
    name = ["enabled"],
    havingValue = "true",
    matchIfMissing = true,
)
class EventTrashPurgeScheduler(
    private val eventService: EventService,
) {

    @Scheduled(cron = "0 0 4 * * *", zone = "UTC")
    fun purge() {
        val cutoff = Instant.now().minus(EventService.TRASH_RETENTION)
        var purgedEvents = 0
        eventService.findExpiredTrashIds(cutoff).forEach { id ->
            try {
                if (eventService.purgeExpired(id, cutoff)) purgedEvents++
            } catch (exception: Exception) {
                logger.error("Failed to purge trashed event id={}", id, exception)
            }
        }
        var clearedOccurrences = 0
        eventService.findExpiredTrashedOccurrences(cutoff).forEach { occurrence ->
            try {
                if (eventService.purgeExpiredOccurrence(occurrence.exceptionId, occurrence.eventId, cutoff)) clearedOccurrences++
            } catch (exception: Exception) {
                logger.error("Failed to clear trashed occurrence id={}", occurrence.exceptionId, exception)
            }
        }
        logger.info("Purged {} expired trashed events, cleared {} expired trashed occurrences", purgedEvents, clearedOccurrences)
    }

    companion object {
        private val logger = LoggerFactory.getLogger(EventTrashPurgeScheduler::class.java)
    }
}

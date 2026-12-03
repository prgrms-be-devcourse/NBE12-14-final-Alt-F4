package com.team4.live_calendar.domain.share.service

import com.team4.live_calendar.domain.calendar.entity.CalendarRole
import com.team4.live_calendar.domain.calendar.repository.CalendarRepository
import com.team4.live_calendar.domain.calendar.repository.SubscribeRepository
import com.team4.live_calendar.domain.category.repository.EventCategoryRepository
import com.team4.live_calendar.domain.event.service.EventService
import com.team4.live_calendar.domain.share.dto.MyShareResponse
import com.team4.live_calendar.domain.share.dto.ShareCalendarPreviewResponse
import com.team4.live_calendar.domain.share.dto.ShareCreateRequest
import com.team4.live_calendar.domain.share.dto.ShareDetailResponse
import com.team4.live_calendar.domain.share.dto.ShareSummaryResponse
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import com.team4.live_calendar.domain.share.dto.ShareUpdateRequest
import com.team4.live_calendar.domain.share.entity.ShareCalendarConnection
import com.team4.live_calendar.domain.share.entity.ShareInfo
import com.team4.live_calendar.domain.share.entity.ShareTagConnection
import com.team4.live_calendar.domain.share.repository.ShareCalendarConnectionRepository
import com.team4.live_calendar.domain.share.repository.ShareInfoRepository
import com.team4.live_calendar.domain.share.repository.ShareTagConnectionRepository
import com.team4.live_calendar.domain.share.repository.TagRepository
import com.team4.live_calendar.domain.user.repository.UserRepository
import com.team4.live_calendar.global.exception.BusinessException
import com.team4.live_calendar.global.exception.ErrorCode
import com.team4.live_calendar.global.publicid.PublicIds
import org.slf4j.LoggerFactory
import org.springframework.data.domain.PageRequest
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.web.multipart.MultipartFile
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime

@Service
class ShareService(
    private val shareInfoRepository: ShareInfoRepository,
    private val shareCalendarConnectionRepository: ShareCalendarConnectionRepository,
    private val shareTagConnectionRepository: ShareTagConnectionRepository,
    private val tagRepository: TagRepository,
    private val subscribeRepository: SubscribeRepository,
    private val calendarRepository: CalendarRepository,
    private val userRepository: UserRepository,
    private val publicIds: PublicIds,
    private val eventService: EventService,
    private val eventCategoryRepository: EventCategoryRepository,
    private val shareImageStorage: ShareImageStorage,
    private val jsonMapper: JsonMapper,
) {
    @Transactional
    fun create(userId: Long, request: ShareCreateRequest, image: MultipartFile? = null): Long {
        val calendarIds = request.calendarIds.distinct()
        val tagNames = request.tags.map { it?.trim().orEmpty() }
        if (calendarIds.isEmpty() || tagNames.any { it.isEmpty() || it.length > MAX_TAG_NAME_LENGTH }) {
            throw BusinessException(ErrorCode.INVALID_INPUT)
        }

        val ownerCount = subscribeRepository.countByUserIdAndCalendarIdInAndRole(
            userId = userId,
            calendarIds = calendarIds,
            role = CalendarRole.OWNER,
        )
        if (ownerCount != calendarIds.size.toLong()) {
            throw BusinessException(ErrorCode.FORBIDDEN)
        }

        val share = shareInfoRepository.save(
            ShareInfo.create(
                user = userRepository.getReferenceById(userId),
                title = request.title,
                groupName = null,
                content = request.content,
                isPublic = request.isPublic,
            ),
        )

        if (image != null) {
            val objectKey = shareImageStorage.upload(checkNotNull(share.id), image)
            share.assignImageObjectKey(objectKey)
            registerImageCompensation(objectKey)
        }

        val connections = calendarIds.mapIndexed { index, calendarId ->
            ShareCalendarConnection.create(
                share = share,
                calendar = calendarRepository.getReferenceById(calendarId),
                displayOrder = index + 1,
            )
        }
        shareCalendarConnectionRepository.saveAll(connections)
        saveTagConnections(share, tagNames)

        return checkNotNull(share.id)
    }

    private fun saveTagConnections(share: ShareInfo, tagNames: List<String>) {
        if (tagNames.isEmpty()) return

        val orderedNames = tagRepository.sortNamesForInsert(jsonMapper.writeValueAsString(tagNames.distinct()))
        val tags = orderedNames.map { name ->
            tagRepository.insertIfAbsent(name)
            checkNotNull(tagRepository.findByNameForUpdate(name))
        }
        // DB에서 같은 이름으로 비교되는 태그는 공유 페이지에도 한 번만 연결한다
        val connections = tags.distinctBy { it.id }.map { ShareTagConnection.create(share, it) }
        shareTagConnectionRepository.saveAll(connections)
    }

    @Transactional
    fun update(userId: Long, shareId: Long, request: ShareUpdateRequest, image: MultipartFile? = null) {
        val calendarIds = request.calendarIds?.distinct()
        // 캘린더 삭제와 같은 순서로 캘린더를 먼저 잠그고 공유 페이지를 잠근다
        val calendarsExist = calendarIds?.sorted()?.all { calendarRepository.lockForShare(it) != null } ?: true
        val share = findOwnedShareForUpdate(userId, shareId)
        if (request.isPublic && calendarIds == null && !shareCalendarConnectionRepository.existsByShareId(shareId)) {
            throw BusinessException(ErrorCode.INVALID_INPUT)
        }
        share.update(request.title, request.content, request.isPublic)
        if (calendarIds != null) {
            if (calendarIds.isEmpty()) throw BusinessException(ErrorCode.INVALID_INPUT)
            if (!calendarsExist) throw BusinessException(ErrorCode.FORBIDDEN)
            val ownerCount = subscribeRepository.countByUserIdAndCalendarIdInAndRole(
                userId = userId,
                calendarIds = calendarIds,
                role = CalendarRole.OWNER,
            )
            if (ownerCount != calendarIds.size.toLong()) throw BusinessException(ErrorCode.FORBIDDEN)

            shareCalendarConnectionRepository.replaceAllByShareId(shareId)
            shareCalendarConnectionRepository.saveAll(
                calendarIds.mapIndexed { index, calendarId ->
                    ShareCalendarConnection.create(
                        share = share,
                        calendar = calendarRepository.getReferenceById(calendarId),
                        displayOrder = index + 1,
                    )
                },
            )
        }
        request.tags?.let { requestedTags ->
            val tagNames = requestedTags.map(String::trim)
            if (tagNames.any { it.isEmpty() || it.length > MAX_TAG_NAME_LENGTH }) {
                throw BusinessException(ErrorCode.INVALID_INPUT)
            }
            shareTagConnectionRepository.replaceAllByShareId(shareId)
            saveTagConnections(share, tagNames)
        }
        if (image != null) {
            val previousObjectKey = share.imageObjectKey
            val newObjectKey = shareImageStorage.upload(shareId, image)
            share.assignImageObjectKey(newObjectKey)
            registerImageCompensation(newObjectKey)
            previousObjectKey?.takeIf { it != newObjectKey }?.let(::deleteImageAfterCommit)
        }
    }

    @Transactional
    fun deleteImage(userId: Long, shareId: Long) {
        val share = findOwnedShareForUpdate(userId, shareId)
        val previousObjectKey = share.imageObjectKey
        share.assignImageObjectKey(null)
        previousObjectKey?.let(::deleteImageAfterCommit)
    }

    @Transactional
    fun delete(userId: Long, shareId: Long) {
        val share = findOwnedShareForUpdate(userId, shareId)
        val imageObjectKey = share.imageObjectKey
        if (imageObjectKey != null) {
            try {
                shareImageStorage.delete(imageObjectKey)
            } catch (exception: Exception) {
                logger.error("Failed to delete S3 share image before deleting share: {}", imageObjectKey, exception)
                throw BusinessException(ErrorCode.SHARE_IMAGE_DELETE_FAILED)
            }
        }
        shareCalendarConnectionRepository.deleteAllByShareId(shareId)
        shareTagConnectionRepository.deleteAllByShareId(shareId)
        shareInfoRepository.deleteById(shareId)
    }

    @Transactional(readOnly = true)
    fun getDetail(shareId: Long): ShareDetailResponse {
        val share = shareInfoRepository.findByIdOrNull(shareId)
            ?.takeIf { it.isPublic }
            ?: throw BusinessException(ErrorCode.SHARE_NOT_FOUND)

        val connections = shareCalendarConnectionRepository.findAllWithCalendarByShareId(shareId)
        if (connections.isEmpty()) {
            throw BusinessException(ErrorCode.SHARE_NOT_FOUND)
        }

        return ShareDetailResponse.from(
            share,
            connections,
            publicIds,
            share.imageObjectKey?.let(shareImageStorage::presignedGetUrl),
        )
    }

    @Transactional(readOnly = true)
    fun getCalendarPreview(
        shareId: Long,
        calendarId: Long,
        from: OffsetDateTime,
        to: OffsetDateTime,
        timezone: String?,
    ): ShareCalendarPreviewResponse {
        // 구독 전에도, 이 공개 공유 페이지에 연결된 캘린더만 미리 볼 수 있다.
        if (shareCalendarConnectionRepository.countPublicShareCalendars(shareId, listOf(calendarId)) == 0L) {
            throw BusinessException(ErrorCode.SHARE_NOT_FOUND)
        }

        // 공유 미리보기에는 달력과 일정 목록에서 쓰는 필드만 포함한다.
        val events = eventService.findForSharePreview(calendarId, from, to, timezone).map { event ->
            ShareCalendarPreviewResponse.PreviewEvent(
                id = event.id,
                categoryId = event.categoryId,
                title = event.title,
                startAt = event.startAt,
                endAt = event.endAt,
                isAllDay = event.isAllDay,
                occurrenceStart = event.occurrenceStart,
            )
        }
        // 현재 기간에 일정이 없는 카테고리도 선택할 수 있도록 목록 전체를 내려준다.
        val categories = eventCategoryRepository.findAllByCalendarIdInOrderByIdAsc(listOf(calendarId)).map { category ->
            ShareCalendarPreviewResponse.PreviewCategory(
                id = requireNotNull(category.id),
                name = category.name,
                color = category.color,
            )
        }
        return ShareCalendarPreviewResponse(calendarId = calendarId, categories = categories, events = events)
    }

    @Transactional(readOnly = true)
    fun findPublicShares(
        keyword: String? = null,
        tag: String? = null,
        pageable: Pageable,
    ): Page<ShareSummaryResponse> {
        val normalizedKeyword = keyword?.trim()?.takeIf { it.isNotEmpty() }
        val normalizedTag = tag?.trim()?.takeIf { it.isNotEmpty() }

        return shareInfoRepository.searchPublicShares(
            keyword = normalizedKeyword,
            tag = normalizedTag,
            pageable = pageable,
        ).map { share ->
            ShareSummaryResponse.from(share, publicIds, share.imageObjectKey?.let(shareImageStorage::presignedGetUrl))
        }
    }

    @Transactional(readOnly = true)
    fun findMyShares(userId: Long, keyword: String? = null): List<MyShareResponse> {
        val normalizedKeyword = keyword?.trim()?.takeIf { it.isNotEmpty() }
        return shareInfoRepository.searchMyShares(userId, normalizedKeyword).map { share ->
            MyShareResponse.from(
                share = share,
                publicIds = publicIds,
                imageUrl = share.imageObjectKey?.let(shareImageStorage::presignedGetUrl),
                connections = shareCalendarConnectionRepository.findAllWithCalendarByShareId(requireNotNull(share.id)),
                tags = shareTagConnectionRepository.findAllWithTagByShareId(requireNotNull(share.id)).map { it.tag.name },
            )
        }
    }

    @Transactional(readOnly = true)
    fun findTagSuggestions(userId: Long, keyword: String?): List<String> {
        val normalizedKeyword = keyword?.trim()?.takeIf { it.isNotEmpty() } ?: return emptyList()
        return tagRepository.findVisibleTagNames(userId, normalizedKeyword, PageRequest.of(0, TAG_SUGGESTION_LIMIT))
    }

    private fun registerImageCompensation(objectKey: String) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) return
        TransactionSynchronizationManager.registerSynchronization(object : TransactionSynchronization {
            override fun afterCompletion(status: Int) {
                if (status != TransactionSynchronization.STATUS_COMMITTED) {
                    deleteImageSafely(objectKey, "transaction rollback")
                }
            }
        })
    }

    private fun deleteImageAfterCommit(objectKey: String) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            deleteImageSafely(objectKey, "completed database update")
            return
        }
        TransactionSynchronizationManager.registerSynchronization(object : TransactionSynchronization {
            override fun afterCommit() {
                deleteImageSafely(objectKey, "completed database update")
            }
        })
    }

    private fun deleteImageSafely(objectKey: String, reason: String) {
        runCatching { shareImageStorage.delete(objectKey) }
            .onFailure { logger.error("Failed to delete S3 share image after {}: {}", reason, objectKey, it) }
    }

    private fun findOwnedShareForUpdate(userId: Long, shareId: Long): ShareInfo {
        val share = shareInfoRepository.findByIdForUpdate(shareId)
            ?: throw BusinessException(ErrorCode.SHARE_NOT_FOUND)
        if (share.user.id != userId) throw BusinessException(ErrorCode.FORBIDDEN)
        return share
    }

    companion object {
        private const val MAX_TAG_NAME_LENGTH = 100
        private const val TAG_SUGGESTION_LIMIT = 10
        private val logger = LoggerFactory.getLogger(ShareService::class.java)
    }
}

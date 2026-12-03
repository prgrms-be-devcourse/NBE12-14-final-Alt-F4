package com.team4.live_calendar.domain.share.controller

import com.team4.live_calendar.domain.calendar.dto.SubscribeBatchRequest
import com.team4.live_calendar.domain.calendar.dto.SubscribeBatchResponse
import com.team4.live_calendar.domain.calendar.service.SubscribeService
import com.team4.live_calendar.domain.share.dto.ShareCalendarPreviewResponse
import com.team4.live_calendar.domain.share.dto.ShareCreateRequest
import com.team4.live_calendar.domain.share.dto.ShareCreateResponse
import com.team4.live_calendar.domain.share.dto.ShareDetailResponse
import com.team4.live_calendar.domain.share.dto.MyShareResponse
import com.team4.live_calendar.domain.share.dto.ShareSummaryResponse
import com.team4.live_calendar.domain.share.dto.ShareUpdateRequest
import com.team4.live_calendar.domain.share.service.ShareService
import com.team4.live_calendar.global.exception.BusinessException
import com.team4.live_calendar.global.exception.ErrorCode
import com.team4.live_calendar.global.publicid.PublicIds
import com.team4.live_calendar.global.security.CurrentUserId
import io.swagger.v3.oas.annotations.security.SecurityRequirements
import jakarta.validation.Valid
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.domain.Sort
import org.springframework.data.web.PageableDefault
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RequestPart
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile
import java.time.OffsetDateTime

@RestController
@RequestMapping("/api/v1/shares")
class ShareController(
    private val shareService: ShareService,
    private val subscribeService: SubscribeService,
    private val publicIds: PublicIds,
) {
    @PostMapping(consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    @ResponseStatus(HttpStatus.CREATED)
    fun create(
        @CurrentUserId userId: Long,
        @Valid @RequestPart("request") request: ShareCreateRequest,
        @RequestPart("image", required = false) image: MultipartFile?,
    ): ShareCreateResponse {
        val shareId = shareService.create(userId, request, image)
        return ShareCreateResponse(shareId = publicIds.share.encode(shareId))
    }

    @PostMapping(consumes = [MediaType.APPLICATION_JSON_VALUE])
    @ResponseStatus(HttpStatus.CREATED)
    fun createWithoutImage(
        @CurrentUserId userId: Long,
        @Valid @RequestBody request: ShareCreateRequest,
    ): ShareCreateResponse {
        val shareId = shareService.create(userId, request)
        return ShareCreateResponse(shareId = publicIds.share.encode(shareId))
    }

    @PatchMapping("/{shareId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun update(
        @CurrentUserId userId: Long,
        @PathVariable("shareId") shareCode: String,
        @Valid @RequestBody request: ShareUpdateRequest,
    ) {
        val shareId = publicIds.share.decode(shareCode)
            ?: throw BusinessException(ErrorCode.SHARE_NOT_FOUND)
        shareService.update(userId, shareId, request)
    }

    @PatchMapping(path = ["/{shareId}"], consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun updateWithImage(
        @CurrentUserId userId: Long,
        @PathVariable("shareId") shareCode: String,
        @Valid @RequestPart("request") request: ShareUpdateRequest,
        @RequestPart("image", required = false) image: MultipartFile?,
    ) {
        val shareId = publicIds.share.decode(shareCode)
            ?: throw BusinessException(ErrorCode.SHARE_NOT_FOUND)
        shareService.update(userId, shareId, request, image)
    }

    @DeleteMapping("/{shareId}/image")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun deleteImage(
        @CurrentUserId userId: Long,
        @PathVariable("shareId") shareCode: String,
    ) {
        val shareId = publicIds.share.decode(shareCode)
            ?: throw BusinessException(ErrorCode.SHARE_NOT_FOUND)
        shareService.deleteImage(userId, shareId)
    }

    @DeleteMapping("/{shareId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(
        @CurrentUserId userId: Long,
        @PathVariable("shareId") shareCode: String,
    ) {
        val shareId = publicIds.share.decode(shareCode)
            ?: throw BusinessException(ErrorCode.SHARE_NOT_FOUND)
        shareService.delete(userId, shareId)
    }

    // 조회 세 개는 로그인하지 않아도 부른다 (SecurityConfig). Swagger가 자물쇠를 붙이지 않게 인증 표시를 비운다
    @SecurityRequirements
    @GetMapping
    fun findPublicShares(
        @RequestParam(required = false) keyword: String?,
        @RequestParam(required = false) tag: String?,
        @PageableDefault(size = 12, sort = ["createdAt", "id"], direction = Sort.Direction.DESC) pageable: Pageable,
    ): Page<ShareSummaryResponse> =
        shareService.findPublicShares(keyword = keyword, tag = tag, pageable = pageable)

    @GetMapping("/mine")
    fun findMyShares(
        @CurrentUserId userId: Long,
        @RequestParam(required = false) keyword: String?,
    ): List<MyShareResponse> = shareService.findMyShares(userId, keyword)

    @GetMapping("/tags")
    fun findTagSuggestions(
        @CurrentUserId userId: Long,
        @RequestParam(required = false) keyword: String?,
    ): List<String> =
        shareService.findTagSuggestions(userId, keyword)

    @SecurityRequirements
    @GetMapping("/{shareId}")
    fun getDetail(
        @PathVariable("shareId") shareCode: String,
    ): ShareDetailResponse {
        val shareId = publicIds.share.decode(shareCode)
            ?: throw BusinessException(ErrorCode.SHARE_NOT_FOUND)

        return shareService.getDetail(shareId)
    }

    // 월간 화면에 필요한 기간 [from, to)의 일정과 캘린더의 카테고리를 조회한다.
    @SecurityRequirements
    @GetMapping("/{shareId}/calendars/{calendarId}")
    fun getCalendarPreview(
        @PathVariable("shareId") shareCode: String,
        @PathVariable calendarId: Long,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) from: OffsetDateTime,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) to: OffsetDateTime,
        @RequestParam(required = false) timezone: String?,
    ): ShareCalendarPreviewResponse {
        val shareId = publicIds.share.decode(shareCode)
            ?: throw BusinessException(ErrorCode.SHARE_NOT_FOUND)

        return shareService.getCalendarPreview(shareId, calendarId, from, to, timezone)
    }

    @PostMapping("/{shareId}/subscriptions")
    @ResponseStatus(HttpStatus.CREATED)
    fun subscribe(
        @CurrentUserId userId: Long,
        @PathVariable("shareId") shareCode: String,
        @Valid @RequestBody request: SubscribeBatchRequest,
    ): SubscribeBatchResponse {
        val shareId = publicIds.share.decode(shareCode)
            ?: throw BusinessException(ErrorCode.PUBLIC_SHARE_CALENDAR_NOT_FOUND)

        return SubscribeBatchResponse(
            subscriptionIds = subscribeService.subscribeBatchFromShare(userId, shareId, request),
        )
    }
}

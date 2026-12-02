package com.team4.live_calendar.domain.explore.service

import com.team4.live_calendar.domain.explore.dto.ExploreHomeCategoryRequest
import com.team4.live_calendar.domain.explore.dto.ExploreHomeCategoryResponse
import com.team4.live_calendar.domain.explore.dto.ExploreHomeResponse
import com.team4.live_calendar.domain.explore.dto.ExploreHomeUpdateRequest
import com.team4.live_calendar.domain.explore.entity.ExploreHomeCategory
import com.team4.live_calendar.domain.explore.repository.ExploreHomeCategoryRepository
import com.team4.live_calendar.domain.share.repository.ShareInfoRepository
import com.team4.live_calendar.domain.user.repository.UserRepository
import com.team4.live_calendar.global.config.AdminProperties
import com.team4.live_calendar.global.exception.BusinessException
import com.team4.live_calendar.global.exception.ErrorCode
import com.team4.live_calendar.global.publicid.PublicIds
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
@Transactional(readOnly = true)
class ExploreHomeAdminService(
    private val categoryRepository: ExploreHomeCategoryRepository,
    private val shareInfoRepository: ShareInfoRepository,
    private val userRepository: UserRepository,
    private val adminProperties: AdminProperties,
    private val publicIds: PublicIds,
) {
    fun get(userId: Long): ExploreHomeResponse {
        requireAdmin(userId)
        return toResponse(categoryRepository.findAllByOrderByDisplayOrderAscIdAsc())
    }

    @Transactional
    fun update(userId: Long, request: ExploreHomeUpdateRequest): ExploreHomeResponse {
        requireAdmin(userId)
        val existing = categoryRepository.findAll()
        val existingById = existing.associateBy { requireNotNull(it.id) }
        val requestedIds = request.categories.mapNotNull { it.id }
        if (requestedIds.size != requestedIds.distinct().size || requestedIds.any { it !in existingById }) {
            throw BusinessException(ErrorCode.INVALID_INPUT)
        }

        val decodedCategories = request.categories.map(::decodeCategory)
        val shareIds = decodedCategories.flatMap { it.shareIds }.distinct()
        val shares = shareInfoRepository.findAllById(shareIds).associateBy { requireNotNull(it.id) }
        if (shares.size != shareIds.size || shares.values.any { !it.isPublic }) {
            throw BusinessException(ErrorCode.SHARE_NOT_FOUND)
        }

        val retainedIds = requestedIds.toSet()
        categoryRepository.deleteAll(existing.filter { it.id !in retainedIds })
        val updated = decodedCategories.map { item ->
            val category = item.id?.let(existingById::get)
            if (category == null) {
                ExploreHomeCategory.create(item.displayOrder, item.categoryName, item.shareIds)
            } else {
                category.update(item.displayOrder, item.categoryName, item.shareIds)
                category
            }
        }
        categoryRepository.saveAll(updated)
        return toResponse(categoryRepository.findAllByOrderByDisplayOrderAscIdAsc())
    }

    private fun decodeCategory(request: ExploreHomeCategoryRequest): DecodedCategory {
        val name = request.categoryName.trim()
        if (name.isEmpty() || name.length > 50 || request.shareIds.size != request.shareIds.distinct().size) {
            throw BusinessException(ErrorCode.INVALID_INPUT)
        }
        val ids = request.shareIds.map { code ->
            publicIds.share.decode(code) ?: throw BusinessException(ErrorCode.SHARE_NOT_FOUND)
        }
        if (ids.size != ids.distinct().size) throw BusinessException(ErrorCode.INVALID_INPUT)
        return DecodedCategory(request.id, request.displayOrder, name, ids)
    }

    private fun toResponse(categories: List<ExploreHomeCategory>) = ExploreHomeResponse(
        categories.map { category ->
            ExploreHomeCategoryResponse(
                id = requireNotNull(category.id),
                displayOrder = category.displayOrder,
                categoryName = category.categoryName,
                shareIds = category.shareIds.map(publicIds.share::encode),
            )
        },
    )

    private fun requireAdmin(userId: Long) {
        val configuredEmail = adminProperties.email.trim().lowercase()
        val userEmail = userRepository.findByIdAndDeletedAtIsNull(userId)?.email?.trim()?.lowercase()
        if (configuredEmail.isEmpty() || userEmail == null || userEmail != configuredEmail) {
            throw BusinessException(ErrorCode.FORBIDDEN)
        }
    }

    private data class DecodedCategory(
        val id: Long?,
        val displayOrder: Int,
        val categoryName: String,
        val shareIds: List<Long>,
    )
}

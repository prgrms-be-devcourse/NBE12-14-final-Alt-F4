package com.team4.live_calendar.domain.explore.entity

import jakarta.persistence.AttributeConverter
import jakarta.persistence.Column
import jakarta.persistence.Convert
import jakarta.persistence.Converter
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table

@Entity
@Table(name = "explore_home_categories")
class ExploreHomeCategory protected constructor(
    displayOrder: Int,
    categoryName: String,
    shareIds: List<Long>,
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null
        protected set

    @Column(name = "display_order", nullable = false)
    var displayOrder: Int = displayOrder
        protected set

    @Column(name = "category_name", nullable = false, length = 50)
    var categoryName: String = categoryName
        protected set

    @Convert(converter = ShareIdsJsonConverter::class)
    @Column(name = "share_ids", nullable = false, columnDefinition = "TEXT")
    var shareIds: List<Long> = shareIds
        protected set

    fun update(displayOrder: Int, categoryName: String, shareIds: List<Long>) {
        this.displayOrder = displayOrder
        this.categoryName = categoryName.trim()
        this.shareIds = shareIds.toList()
    }

    companion object {
        fun create(displayOrder: Int, categoryName: String, shareIds: List<Long>) =
            ExploreHomeCategory(displayOrder, categoryName.trim(), shareIds.toList())
    }
}

@Converter
class ShareIdsJsonConverter : AttributeConverter<List<Long>, String> {
    override fun convertToDatabaseColumn(attribute: List<Long>?): String =
        attribute.orEmpty().joinToString(prefix = "[", postfix = "]")

    override fun convertToEntityAttribute(dbData: String?): List<Long> {
        val value = dbData?.trim() ?: return emptyList()
        if (value == "[]") return emptyList()
        require(value.startsWith("[") && value.endsWith("]")) { "Invalid share_ids JSON" }
        return value.substring(1, value.length - 1).split(',').map { it.trim().toLong() }
    }
}

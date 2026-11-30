package com.team4.live_calendar.domain.share.service

import org.springframework.web.multipart.MultipartFile

interface ShareImageStorage {
    fun upload(sharePageId: Long, image: MultipartFile): String

    fun presignedGetUrl(objectKey: String): String

    fun delete(objectKey: String)
}

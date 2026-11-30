package com.team4.live_calendar.domain.share.service

import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties(prefix = "cloud.aws.s3")
data class ShareImageProperties(
    val region: String = "ap-northeast-2",
    val bucket: String = "team04-s3-alt-f4",
    val presignedUrlExpiration: Long = 3600,
) {
    init {
        require(presignedUrlExpiration > 0) { "S3 presigned URL expiration must be positive" }
    }
}

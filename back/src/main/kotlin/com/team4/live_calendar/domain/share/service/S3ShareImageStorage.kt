package com.team4.live_calendar.domain.share.service

import com.team4.live_calendar.global.exception.BusinessException
import com.team4.live_calendar.global.exception.ErrorCode
import org.springframework.stereotype.Component
import org.springframework.web.multipart.MultipartFile
import software.amazon.awssdk.core.sync.RequestBody
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest
import software.amazon.awssdk.services.s3.model.GetObjectRequest
import software.amazon.awssdk.services.s3.model.PutObjectRequest
import software.amazon.awssdk.services.s3.presigner.S3Presigner
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest
import java.time.Duration
import java.util.UUID

@Component
class S3ShareImageStorage(
    private val s3Client: S3Client,
    private val s3Presigner: S3Presigner,
    private val properties: ShareImageProperties,
) : ShareImageStorage {

    override fun upload(sharePageId: Long, image: MultipartFile): String {
        val mediaType = image.contentType?.lowercase()?.substringBefore(';')
            ?: throw BusinessException(ErrorCode.INVALID_INPUT)
        val extension = EXTENSIONS[mediaType] ?: throw BusinessException(ErrorCode.INVALID_INPUT)
        if (image.isEmpty) throw BusinessException(ErrorCode.INVALID_INPUT)
        val originalExtension = image.originalFilename?.substringAfterLast('.', "")
            ?.lowercase()
            ?.takeIf { it.isNotEmpty() }
        if (originalExtension != null && originalExtension !in FILENAME_EXTENSIONS[mediaType].orEmpty()) {
            throw BusinessException(ErrorCode.INVALID_INPUT)
        }
        val bytes = image.bytes
        if (bytes.size > MAX_FILE_SIZE || !matchesSignature(mediaType, bytes)) {
            throw BusinessException(ErrorCode.INVALID_INPUT)
        }

        val objectKey = "share-pages/$sharePageId/${UUID.randomUUID()}.$extension"
        s3Client.putObject(
            PutObjectRequest.builder()
                .bucket(properties.bucket)
                .key(objectKey)
                .contentType(mediaType)
                .build(),
            RequestBody.fromBytes(bytes),
        )
        return objectKey
    }

    override fun presignedGetUrl(objectKey: String): String {
        val getObjectRequest = GetObjectRequest.builder()
            .bucket(properties.bucket)
            .key(objectKey)
            .build()
        val presignRequest = GetObjectPresignRequest.builder()
            .signatureDuration(Duration.ofSeconds(properties.presignedUrlExpiration))
            .getObjectRequest(getObjectRequest)
            .build()
        return s3Presigner.presignGetObject(presignRequest).url().toString()
    }

    override fun delete(objectKey: String) {
        s3Client.deleteObject(
            DeleteObjectRequest.builder()
                .bucket(properties.bucket)
                .key(objectKey)
                .build(),
        )
    }

    private fun matchesSignature(mediaType: String, bytes: ByteArray): Boolean = when (mediaType) {
        "image/jpeg" -> bytes.size >= 3 &&
            bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()
        "image/png" -> bytes.size >= 8 && bytes.copyOfRange(0, 8).contentEquals(PNG_SIGNATURE)
        "image/webp" -> bytes.size >= 12 &&
            bytes.copyOfRange(0, 4).decodeToString() == "RIFF" &&
            bytes.copyOfRange(8, 12).decodeToString() == "WEBP"
        else -> false
    }

    companion object {
        const val MAX_FILE_SIZE = 5 * 1024 * 1024
        private val EXTENSIONS = mapOf(
            "image/jpeg" to "jpg",
            "image/png" to "png",
            "image/webp" to "webp",
        )
        private val FILENAME_EXTENSIONS = mapOf(
            "image/jpeg" to setOf("jpg", "jpeg"),
            "image/png" to setOf("png"),
            "image/webp" to setOf("webp"),
        )
        private val PNG_SIGNATURE = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        )
    }
}

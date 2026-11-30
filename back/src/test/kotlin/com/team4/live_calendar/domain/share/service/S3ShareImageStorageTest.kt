package com.team4.live_calendar.domain.share.service

import com.team4.live_calendar.global.exception.BusinessException
import org.mockito.ArgumentCaptor
import org.mockito.Mockito
import org.junit.jupiter.api.Test
import org.springframework.mock.web.MockMultipartFile
import software.amazon.awssdk.core.sync.RequestBody
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest
import software.amazon.awssdk.services.s3.model.GetObjectRequest
import software.amazon.awssdk.services.s3.model.PutObjectRequest
import software.amazon.awssdk.services.s3.presigner.S3Presigner
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest
import java.net.URI
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class S3ShareImageStorageTest {
    private val s3Client = Mockito.mock(S3Client::class.java)
    private val s3Presigner = Mockito.mock(S3Presigner::class.java)
    private val properties = ShareImageProperties(bucket = "team04-s3-alt-f4", presignedUrlExpiration = 3600)
    private val storage = S3ShareImageStorage(
        s3Client,
        s3Presigner,
        properties,
    )

    @Test
    fun `Object Key로 1시간 유효한 Presigned GET URL을 만든다`() {
        val objectKey = "share-pages/42/cover.jpg"
        val expectedUrl = URI.create("https://s3.example.test/presigned").toURL()
        val presignedRequest = Mockito.mock(PresignedGetObjectRequest::class.java)
        Mockito.doReturn(expectedUrl).`when`(presignedRequest).url()
        Mockito.doReturn(presignedRequest).`when`(s3Presigner)
            .presignGetObject(Mockito.any(GetObjectPresignRequest::class.java))

        assertEquals(expectedUrl.toString(), storage.presignedGetUrl(objectKey))

        val requestCaptor = ArgumentCaptor.forClass(GetObjectPresignRequest::class.java)
        Mockito.verify(s3Presigner).presignGetObject(requestCaptor.capture())
        assertEquals(Duration.ofSeconds(3600), requestCaptor.value.signatureDuration())
        assertEquals("team04-s3-alt-f4", requestCaptor.value.getObjectRequest().bucket())
        assertEquals(objectKey, requestCaptor.value.getObjectRequest().key())
    }

    @Test
    fun `검증된 PNG는 share-pages 경로와 이미지 Content-Type으로 업로드한다`() {
        val image = MockMultipartFile("image", "cover.png", "image/png", pngBytes())

        val objectKey = storage.upload(42L, image)

        assertTrue(objectKey.matches(Regex("share-pages/42/[0-9a-f-]{36}\\.png")))
        val request = ArgumentCaptor.forClass(PutObjectRequest::class.java)
        Mockito.verify(s3Client).putObject(request.capture(), Mockito.any(RequestBody::class.java))
        assertEquals("team04-s3-alt-f4", request.value.bucket())
        assertEquals(objectKey, request.value.key())
        assertEquals("image/png", request.value.contentType())
        assertEquals(null, request.value.acl())
    }

    @Test
    fun `허용하지 않은 형식은 S3 업로드 전에 거부한다`() {
        val image = MockMultipartFile("image", "cover.gif", "image/gif", byteArrayOf(1, 2, 3))

        assertFailsWith<BusinessException> { storage.upload(42L, image) }
        Mockito.verifyNoInteractions(s3Client)
    }

    @Test
    fun `5MB를 초과하는 파일은 S3 업로드 전에 거부한다`() {
        val bytes = pngBytes() + ByteArray(S3ShareImageStorage.MAX_FILE_SIZE - 7)
        val image = MockMultipartFile("image", "cover.png", "image/png", bytes)

        assertFailsWith<BusinessException> { storage.upload(42L, image) }
        Mockito.verifyNoInteractions(s3Client)
    }

    @Test
    fun `확장자와 다른 파일 내용은 거부한다`() {
        val image = MockMultipartFile("image", "cover.png", "image/png", byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8))

        assertFailsWith<BusinessException> { storage.upload(42L, image) }
        Mockito.verifyNoInteractions(s3Client)
    }

    @Test
    fun `파일 확장자와 MIME Type이 다르면 거부한다`() {
        val image = MockMultipartFile("image", "cover.jpg", "image/png", pngBytes())

        assertFailsWith<BusinessException> { storage.upload(42L, image) }
        Mockito.verifyNoInteractions(s3Client)
    }

    @Test
    fun `빈 파일은 S3 업로드 전에 거부한다`() {
        val image = MockMultipartFile("image", "empty.png", "image/png", byteArrayOf())

        assertFailsWith<BusinessException> { storage.upload(42L, image) }
        Mockito.verifyNoInteractions(s3Client)
    }

    @Test
    fun `Object Key에 해당하는 S3 객체를 삭제한다`() {
        val objectKey = "share-pages/42/cover.png"

        storage.delete(objectKey)

        val request = ArgumentCaptor.forClass(DeleteObjectRequest::class.java)
        Mockito.verify(s3Client).deleteObject(request.capture())
        assertEquals("team04-s3-alt-f4", request.value.bucket())
        assertEquals(objectKey, request.value.key())
    }

    private fun pngBytes() = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
    )
}

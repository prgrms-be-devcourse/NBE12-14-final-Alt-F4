package com.team4.live_calendar.global.config

import com.team4.live_calendar.domain.share.service.ShareImageProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.presigner.S3Presigner

@Configuration
@EnableConfigurationProperties(ShareImageProperties::class)
class S3Config {
    @Bean(destroyMethod = "close")
    fun awsCredentialsProvider(): DefaultCredentialsProvider = DefaultCredentialsProvider.builder().build()

    @Bean(destroyMethod = "close")
    fun s3Client(properties: ShareImageProperties, credentialsProvider: AwsCredentialsProvider): S3Client = S3Client.builder()
        .region(Region.of(properties.region))
        .credentialsProvider(credentialsProvider)
        .build()

    @Bean(destroyMethod = "close")
    fun s3Presigner(properties: ShareImageProperties, credentialsProvider: AwsCredentialsProvider): S3Presigner =
        S3Presigner.builder()
            .region(Region.of(properties.region))
            .credentialsProvider(credentialsProvider)
            .build()
}

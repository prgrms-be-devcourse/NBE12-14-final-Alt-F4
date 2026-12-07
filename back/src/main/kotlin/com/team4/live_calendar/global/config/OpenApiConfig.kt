package com.team4.live_calendar.global.config

import com.team4.live_calendar.global.publicid.PublicId
import io.swagger.v3.oas.models.Components
import io.swagger.v3.oas.models.OpenAPI
import io.swagger.v3.oas.models.media.Schema
import io.swagger.v3.oas.models.security.SecurityRequirement
import io.swagger.v3.oas.models.security.SecurityScheme
import io.swagger.v3.oas.models.servers.Server
import org.springdoc.core.customizers.ParameterCustomizer
import org.springdoc.core.customizers.PropertyCustomizer
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

// Swagger UI의 Authorize 버튼: Access Token을 넣으면 모든 요청에 Authorization: Bearer 헤더를 붙인다
@Configuration
class OpenApiConfig(
    @Value("\${spring.profiles.active:local}") private val activeProfile: String,
) {

    @Bean
    fun openApi(): OpenAPI =
        OpenAPI()
            .servers(
                listOf(
                    Server().url(
                        if (activeProfile == "prod") {
                            "https://dev-api.livecalendar.cc"
                        } else {
                            "http://localhost:8080"
                        },
                    ),
                ),
            )
            .components(
                Components().addSecuritySchemes(
                    BEARER_AUTH,
                    SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT"),
                ),
            )
            .addSecurityItem(SecurityRequirement().addList(BEARER_AUTH))

    // 컨트롤러 내부의 Long 대신 실제 HTTP에서 사용하는 공개 ID 형식을 문서에 표시한다.
    @Bean
    fun publicIdParameterCustomizer(): ParameterCustomizer = ParameterCustomizer { parameter, methodParameter ->
        if (methodParameter.hasParameterAnnotation(PublicId::class.java)) {
            parameter.schema?.usePublicIdType()
        }
        parameter
    }

    @Bean
    fun publicIdPropertyCustomizer(): PropertyCustomizer = PropertyCustomizer { property, type ->
        if (type.ctxAnnotations?.any { it is PublicId } == true) {
            property?.usePublicIdType()
        }
        property
    }

    private fun Schema<*>.usePublicIdType() {
        val idSchema = items ?: this
        idSchema.type = "string"
        // OpenAPI 3.1에서는 단일 타입과 null 허용을 types 목록으로 나타낼 수 있다.
        idSchema.types = idSchema.types?.map { if (it == "integer") "string" else it }?.toSet()
        idSchema.format = null
        idSchema.minimum = null
        idSchema.maximum = null
        idSchema.exclusiveMinimum = null
        idSchema.exclusiveMaximum = null
        idSchema.exclusiveMinimumValue = null
        idSchema.exclusiveMaximumValue = null
    }

    companion object {
        const val BEARER_AUTH = "bearerAuth"
    }
}
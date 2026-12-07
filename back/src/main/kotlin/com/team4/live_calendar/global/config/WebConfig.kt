package com.team4.live_calendar.global.config

import com.team4.live_calendar.global.publicid.PublicIdFormatterFactory
import com.team4.live_calendar.global.security.CurrentUserIdArgumentResolver
import org.springframework.context.annotation.Configuration
import org.springframework.format.FormatterRegistry
import org.springframework.web.method.support.HandlerMethodArgumentResolver
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer

@Configuration
class WebConfig(
    private val currentUserIdArgumentResolver: CurrentUserIdArgumentResolver,
    private val publicIdFormatterFactory: PublicIdFormatterFactory,
) : WebMvcConfigurer {

    override fun addFormatters(registry: FormatterRegistry) {
        registry.addFormatterForFieldAnnotation(publicIdFormatterFactory)
    }

    override fun addArgumentResolvers(resolvers: MutableList<HandlerMethodArgumentResolver>) {
        resolvers.add(currentUserIdArgumentResolver)
    }
}

package com.team4.live_calendar.global.testsupport.config

import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties(prefix = "app.test-support")
data class TestSupportProperties(
    val enabled: Boolean = false,
    val secret: String = "",
)
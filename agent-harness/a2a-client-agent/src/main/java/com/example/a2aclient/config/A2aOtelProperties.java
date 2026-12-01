package com.example.a2aclient.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code a2a.otel.*}：仅控制台 span 输出配置（本模块不接 OTLP exporter）。
 */
@ConfigurationProperties(prefix = "a2a.otel")
public record A2aOtelProperties(
        @DefaultValue("a2a-client-agent") String serviceName,
        @DefaultValue("true") boolean consoleEnabled) {}

package com.example.sandboxagent.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * sandbox-agent.otel.*：OTel tracing 的本地配置。
 *
 * <p>默认指向本机 otel-collector 的 OTLP/HTTP traces 入口；exporter 与 console 输出都可以
 * 单独关闭。OTel 初始化/导出失败不影响 agent 主流程。
 *
 * @param enabled 是否启用 OTLP 外发
 * @param consoleEnabled 是否打印控制台 span 摘要
 * @param endpoint OTLP/HTTP traces endpoint
 * @param serviceName OTel service.name
 * @param exportTimeoutSeconds 单次导出的 HTTP 超时
 */
@ConfigurationProperties(prefix = "sandbox-agent.otel")
public record SandboxOtelProperties(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("true") boolean consoleEnabled,
        @DefaultValue("http://127.0.0.1:4318/v1/traces") String endpoint,
        @DefaultValue("sandbox-agent") String serviceName,
        @DefaultValue("5") int exportTimeoutSeconds) {}

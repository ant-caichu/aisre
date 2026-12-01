package com.example.evalagent.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * OTel 外发配置。默认指向本机 otel-collector 的 OTLP/HTTP traces 入口；
 * service-name 对应 Python agentscope.init(project=...) 的 project 语义（OTel service.name）。
 */
@ConfigurationProperties(prefix = "eval.otel")
public record EvalOtelProperties(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("http://127.0.0.1:4318/v1/traces") String endpoint,
        @DefaultValue("eval-agent") String serviceName,
        @DefaultValue("5") int exportTimeoutSeconds) {}

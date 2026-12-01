package com.example.knowledgegraph.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** 启动期提示未配置 DashScope key；不阻塞规则抽取/图查询/页面。 */
@Component
public class CredentialValidator implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(CredentialValidator.class);
    private static final String PLACEHOLDER = "not-configured";

    private final String apiKey;

    public CredentialValidator(
            @Value("${agentscope.dashscope.api-key:}") String apiKey) {
        this.apiKey = apiKey;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (apiKey == null || apiKey.isBlank() || PLACEHOLDER.equals(apiKey.trim())) {
            log.warn(
                    "DASHSCOPE_API_KEY 未配置：图抽取使用规则兜底，/api/graph 与 /api/graph/query 可用；"
                            + "/api/chat/stream 会以 SSE error 结束。启动前请 export DASHSCOPE_API_KEY=...");
        }
    }
}

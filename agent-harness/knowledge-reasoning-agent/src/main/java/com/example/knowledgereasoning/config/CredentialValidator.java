package com.example.knowledgereasoning.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * 启动期提示未配置 DashScope key。
 *
 * <p>`agentscope-dashscope-spring-boot-starter` 在 key 为空白时直接启动失败，所以 yml 用
 * `not-configured` 占位；这里只 WARN，不阻止检索/静态页使用。聊天会以 SSE error 结束。
 */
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
                    "DASHSCOPE_API_KEY 未配置：/api/retrieve、/api/knowledge、/ 可用，"
                            + "但 /api/chat/stream 会以 SSE error 结束，/api/chat 返回错误响应。"
                            + "启动前请 export DASHSCOPE_API_KEY=...");
        }
    }
}

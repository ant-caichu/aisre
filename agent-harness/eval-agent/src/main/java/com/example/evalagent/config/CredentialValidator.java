package com.example.evalagent.config;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 凭据检查：缺 DASHSCOPE key 时 warn，不阻塞启动；真正调用模型时由 SDK 报鉴权错误。
 *
 * <p>本项目规范: key 只从环境变量注入, 严禁在 yml 写默认值兜底(存量模块的坏先例不继承)。
 */
@Component
public class CredentialValidator {

    private static final Logger log = LoggerFactory.getLogger(CredentialValidator.class);

    private final String dashscopeApiKey;

    public CredentialValidator(@Value("${agentscope.dashscope.api-key:}") String dashscopeApiKey) {
        this.dashscopeApiKey = dashscopeApiKey;
    }

    @PostConstruct
    void validate() {
        if (dashscopeApiKey == null || dashscopeApiKey.isBlank()) {
            log.warn("agentscope.dashscope.api-key 未配置, 聊天演示将无法调用模型");
        }
    }
}

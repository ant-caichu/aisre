package com.example.knowledgegraph.web.dto;

/** /api/chat* 请求体；字段都可缺省。 */
public record ChatRequest(
        String sessionId, String userId, String message, Integer maxHops) {}

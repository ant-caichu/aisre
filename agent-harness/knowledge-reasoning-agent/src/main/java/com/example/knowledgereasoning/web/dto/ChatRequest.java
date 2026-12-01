package com.example.knowledgereasoning.web.dto;

/** /api/chat* 请求体；sessionId/userId/topK 都可缺省。 */
public record ChatRequest(String sessionId, String userId, String message, Integer topK) {}

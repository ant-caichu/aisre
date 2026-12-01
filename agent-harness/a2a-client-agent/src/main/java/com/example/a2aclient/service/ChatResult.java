package com.example.a2aclient.service;

/**
 * 一次 A2A 转发的结果：答案、traceId（便于与两端控制台日志对照）与耗时。
 */
public record ChatResult(String answer, String traceId, long elapsedMs) {}

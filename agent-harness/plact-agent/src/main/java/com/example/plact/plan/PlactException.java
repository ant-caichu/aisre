package com.example.plact.plan;

/** 领域错误(计划解析失败等), controller 统一映射为 502/400。 */
public class PlactException extends RuntimeException {

    public PlactException(String message) {
        super(message);
    }

    public PlactException(String message, Throwable cause) {
        super(message, cause);
    }
}

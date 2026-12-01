package com.example.a2aclient.web;

import java.util.Map;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

/**
 * 把控制器抛出的 {@link ResponseStatusException} 统一渲染为
 * {@code {"status":..., "message":...}}，让 400/502/504 的原因在响应体可见。
 */
@RestControllerAdvice
public class ApiExceptionHandler {

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, Object>> handle(ResponseStatusException ex) {
        HttpStatusCode status = ex.getStatusCode();
        String message = ex.getReason() == null ? status.toString() : ex.getReason();
        return ResponseEntity.status(status)
                .body(Map.of("status", status.value(), "message", message));
    }
}

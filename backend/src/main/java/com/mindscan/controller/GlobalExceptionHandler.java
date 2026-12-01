package com.mindscan.controller;

import com.mindscan.dto.Dtos;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;

import java.util.stream.Collectors;

/**
 * Global exception handler — converts all exceptions to a consistent JSON shape.
 * Shape: { success: false, message: "...", data: null }
 */
@RestControllerAdvice
@Slf4j
public class GlobalExceptionHandler {

    /** @Valid / @Validated failures — return 400 with field-level messages */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Dtos.ApiResponse<Void>> handleValidation(
            MethodArgumentNotValidException ex) {
        String message = ex.getBindingResult().getFieldErrors().stream()
                .map(e -> e.getField() + ": " + e.getDefaultMessage())
                .collect(Collectors.joining("; "));
        log.warn("Validation failed: {}", message);
        return ResponseEntity.badRequest()
                .body(Dtos.ApiResponse.<Void>builder().success(false).message(message).build());
    }

    /** Business rule violations */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Dtos.ApiResponse<Void>> handleIllegalArgument(
            IllegalArgumentException ex) {
        log.warn("Bad request: {}", ex.getMessage());
        return ResponseEntity.badRequest()
                .body(Dtos.ApiResponse.<Void>builder().success(false).message(ex.getMessage()).build());
    }

    /** Spring Security authentication failure */
    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<Dtos.ApiResponse<Void>> handleAuthenticationException(
            AuthenticationException ex) {
        log.warn("Authentication failed: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(Dtos.ApiResponse.<Void>builder().success(false)
                        .message("Authentication required").build());
    }

    /** Spring Security access denied */
    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<Dtos.ApiResponse<Void>> handleAccessDenied(
            AccessDeniedException ex) {
        log.warn("Access denied: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(Dtos.ApiResponse.<Void>builder().success(false)
                        .message("Access denied").build());
    }

    /** ML service or downstream errors */
    @ExceptionHandler(RuntimeException.class)
    public ResponseEntity<Dtos.ApiResponse<Void>> handleRuntime(
            RuntimeException ex, WebRequest request) {
        log.error("Runtime error at {}: {}", request.getDescription(false), ex.getMessage(), ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(Dtos.ApiResponse.<Void>builder().success(false)
                        .message("Service error: " + ex.getMessage()).build());
    }

    /** Catch-all */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<Dtos.ApiResponse<Void>> handleGeneral(
            Exception ex, WebRequest request) {
        log.error("Unexpected error at {}: {}", request.getDescription(false), ex.getMessage(), ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(Dtos.ApiResponse.<Void>builder().success(false)
                        .message("An unexpected error occurred. Please try again.").build());
    }
}

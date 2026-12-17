package com.azblog.azblog_backend.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.ModelAndView;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Maps domain 404 and client validation/binding 400 errors to JSON responses for API/AJAX
 * callers and editorial HTML error templates for browser requests.
 */
@ControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(ResourceNotFoundException.class)
    public Object handleNotFound(ResourceNotFoundException ex, HttpServletRequest request) {
        String message = sanitizeMessage(ex.getMessage(), "Resurs tapılmadı.");
        if (wantsJson(request)) {
            return jsonError(HttpStatus.NOT_FOUND, "Not Found", message);
        }
        return new ModelAndView("error/404", HttpStatus.NOT_FOUND);
    }

    @ExceptionHandler({
            MethodArgumentNotValidException.class,
            ConstraintViolationException.class,
            MethodArgumentTypeMismatchException.class,
            HttpMessageNotReadableException.class,
            IllegalArgumentException.class
    })
    public Object handleBadRequest(Exception ex, HttpServletRequest request) {
        String message = extractBadRequestMessage(ex);
        log.debug("Handled 400 on {} {}: {}", request.getMethod(), request.getRequestURI(), message);
        if (wantsJson(request)) {
            return jsonError(HttpStatus.BAD_REQUEST, "Bad Request", message);
        }
        ModelAndView mav = new ModelAndView("error/error", HttpStatus.BAD_REQUEST);
        mav.addObject("status", HttpStatus.BAD_REQUEST.value());
        return mav;
    }

    static boolean wantsJson(HttpServletRequest request) {
        if (request == null) {
            return false;
        }
        if ("XMLHttpRequest".equalsIgnoreCase(request.getHeader("X-Requested-With"))) {
            return true;
        }
        String uri = request.getRequestURI();
        if (uri != null && uri.startsWith("/api/")) {
            return true;
        }
        String accept = request.getHeader("Accept");
        if (accept != null) {
            String lower = accept.toLowerCase(java.util.Locale.ROOT);
            return lower.contains(MediaType.APPLICATION_JSON_VALUE) && !lower.contains(MediaType.TEXT_HTML_VALUE);
        }
        return false;
    }

    private ResponseEntity<Map<String, Object>> jsonError(HttpStatus status, String error, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", false);
        body.put("status", status.value());
        body.put("error", error);
        body.put("message", message);
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body);
    }

    private String extractBadRequestMessage(Exception ex) {
        if (ex instanceof MethodArgumentNotValidException manve) {
            String fieldMsg = manve.getBindingResult().getFieldErrors().stream()
                    .map(fe -> fe.getField() + ": " + fe.getDefaultMessage())
                    .collect(Collectors.joining("; "));
            return sanitizeMessage(fieldMsg, "Sorğu parametrləri etibarsızdır.");
        }
        if (ex instanceof ConstraintViolationException cve) {
            String violations = cve.getConstraintViolations().stream()
                    .map(v -> v.getPropertyPath() + ": " + v.getMessage())
                    .collect(Collectors.joining("; "));
            return sanitizeMessage(violations, "Sorğu parametrləri etibarsızdır.");
        }
        if (ex instanceof MethodArgumentTypeMismatchException mtme) {
            return "Parametr formatı yanlışdır: " + mtme.getName();
        }
        if (ex instanceof HttpMessageNotReadableException) {
            return "JSON sorğu gövdəsi oxuna bilmədi.";
        }
        return sanitizeMessage(ex.getMessage(), "Sorğu parametrləri etibarsızdır.");
    }

    private String sanitizeMessage(String raw, String fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        return raw.length() > 300 ? raw.substring(0, 300) : raw;
    }
}

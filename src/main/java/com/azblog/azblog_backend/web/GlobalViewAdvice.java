package com.azblog.azblog_backend.web;

import com.azblog.azblog_backend.media.MediaUrlResolver;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/**
 * Exposes {@code mediaUrls} as a standard Thymeleaf model attribute so templates
 * never need restricted {@code @beanName} SpEL expressions inside {@code th:href}/{@code th:src}.
 */
@ControllerAdvice
public class GlobalViewAdvice {

    private final MediaUrlResolver mediaUrlResolver;

    public GlobalViewAdvice(MediaUrlResolver mediaUrlResolver) {
        this.mediaUrlResolver = mediaUrlResolver;
    }

    @ModelAttribute("mediaUrls")
    public MediaUrlResolver mediaUrls() {
        return mediaUrlResolver;
    }
}

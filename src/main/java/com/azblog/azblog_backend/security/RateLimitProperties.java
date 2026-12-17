package com.azblog.azblog_backend.security;

import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "azblog.security.rate-limit")
public record RateLimitProperties(
        @DefaultValue("true") boolean enabled,
        @Min(1) @DefaultValue("5") int loginPerMinute,
        @Min(1) @DefaultValue("30") int searchApiPerMinute,
        @Min(1) @DefaultValue("150") int publicPerMinute,
        @Min(1) @DefaultValue("300") int mediaPerMinute,
        @Min(100) @DefaultValue("10000") int maxTrackedKeys
) {

    public static RateLimitProperties defaults() {
        return new RateLimitProperties(true, 5, 30, 150, 300, 10_000);
    }
}

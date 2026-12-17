package com.azblog.azblog_backend.blog;

import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import java.time.LocalDate;

@Validated
@ConfigurationProperties(prefix = "azblog.hosting")
public record HostingProperties(
        @NotNull @DefaultValue("2015-01-01") LocalDate mirrorBeforeDate,
        @DefaultValue("") String publicBaseUrl
) {

    public HostingProperties {
        publicBaseUrl = publicBaseUrl != null ? publicBaseUrl : "";
    }

    public static HostingProperties defaults() {
        return new HostingProperties(LocalDate.of(2015, 1, 1), "");
    }
}

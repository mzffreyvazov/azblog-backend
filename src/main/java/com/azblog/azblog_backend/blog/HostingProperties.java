package com.azblog.azblog_backend.blog;

import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.LocalDate;

@Validated
@ConfigurationProperties(prefix = "azblog.hosting")
public class HostingProperties {

    @NotNull
    private LocalDate mirrorBeforeDate = LocalDate.of(2015, 1, 1);
    private String publicBaseUrl = "";

    public LocalDate getMirrorBeforeDate() {
        return mirrorBeforeDate;
    }

    public void setMirrorBeforeDate(LocalDate mirrorBeforeDate) {
        if (mirrorBeforeDate != null) {
            this.mirrorBeforeDate = mirrorBeforeDate;
        }
    }

    public String getPublicBaseUrl() {
        return publicBaseUrl;
    }

    public void setPublicBaseUrl(String publicBaseUrl) {
        this.publicBaseUrl = publicBaseUrl != null ? publicBaseUrl : "";
    }
}

package com.azblog.azblog_backend.blog;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.LocalDate;

@ConfigurationProperties(prefix = "azblog.hosting")
public class HostingProperties {

    private LocalDate mirrorBeforeDate = LocalDate.of(2015, 1, 1);

    public LocalDate getMirrorBeforeDate() {
        return mirrorBeforeDate;
    }

    public void setMirrorBeforeDate(LocalDate mirrorBeforeDate) {
        if (mirrorBeforeDate != null) {
            this.mirrorBeforeDate = mirrorBeforeDate;
        }
    }
}

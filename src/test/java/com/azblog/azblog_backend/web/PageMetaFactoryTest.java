package com.azblog.azblog_backend.web;

import com.azblog.azblog_backend.blog.HostingProperties;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PageMetaFactoryTest {

    @Test
    void forFeedSafelyEncodesCurlyBracesAndAzerbaijaniQueryCharacters() {
        HostingProperties props = new HostingProperties(LocalDate.of(2015, 1, 1), "https://azblog.az");
        PageMetaFactory factory = new PageMetaFactory(
                props,
                new PlaceholderBannerService(List.of("/images/placeholders/banner-image-1.jpeg"))
        );

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/");
        PageMeta meta = factory.forFeed(
                request,
                "archive",
                "",
                "",
                "",
                "",
                "",
                "",
                "a { b } & şəhər",
                2
        );

        assertThat(meta.canonicalUrl())
                .isEqualTo("https://azblog.az/?mode=archive&q=a%20%7B%20b%20%7D%20%26%20%C5%9F%C9%99h%C9%99r&page=2");
        assertThat(meta.noindex()).isTrue();
    }
}

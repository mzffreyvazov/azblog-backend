package com.azblog.azblog_backend.web;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;

/**
 * Serves dynamic, cached XML sitemap ({@code /sitemap.xml}) and public RSS 2.0 feed ({@code /feed.xml}).
 */
@RestController
public class SeoFeedController {

    private static final MediaType APPLICATION_XML_UTF8 = MediaType.parseMediaType("application/xml;charset=UTF-8");
    private static final MediaType APPLICATION_RSS_UTF8 = MediaType.parseMediaType("application/rss+xml;charset=UTF-8");

    private final SeoFeedService seoFeedService;
    private final PageMetaFactory pageMetaFactory;

    public SeoFeedController(SeoFeedService seoFeedService, PageMetaFactory pageMetaFactory) {
        this.seoFeedService = seoFeedService;
        this.pageMetaFactory = pageMetaFactory;
    }

    @GetMapping("/sitemap.xml")
    public ResponseEntity<String> sitemap(HttpServletRequest request) {
        String origin = pageMetaFactory.resolveBaseOrigin(request);
        String xml = seoFeedService.generateSitemapXml(origin);
        return ResponseEntity.ok()
                .contentType(APPLICATION_XML_UTF8)
                .cacheControl(CacheControl.maxAge(Duration.ofMinutes(10)).cachePublic())
                .body(xml);
    }

    @GetMapping("/feed.xml")
    public ResponseEntity<String> rssFeed(HttpServletRequest request) {
        String origin = pageMetaFactory.resolveBaseOrigin(request);
        String xml = seoFeedService.generateRssFeedXml(origin);
        return ResponseEntity.ok()
                .contentType(APPLICATION_RSS_UTF8)
                .cacheControl(CacheControl.maxAge(Duration.ofMinutes(10)).cachePublic())
                .body(xml);
    }
}

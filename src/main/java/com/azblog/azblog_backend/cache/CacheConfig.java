package com.azblog.azblog_backend.cache;

import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.caffeine.CaffeineCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * Configures Caffeine-backed application caches for daily feed rankings and public topic summaries.
 */
@Configuration
@EnableCaching
public class CacheConfig {

    public static final String DAILY_RANKED_FEED = "dailyRankedFeed";
    public static final String PUBLIC_TOPIC_SUMMARIES = "publicTopicSummaries";

    @Bean
    public CacheManager cacheManager() {
        CaffeineCacheManager manager = new CaffeineCacheManager(DAILY_RANKED_FEED, PUBLIC_TOPIC_SUMMARIES);
        manager.setCaffeine(Caffeine.newBuilder()
                .maximumSize(256)
                .expireAfterWrite(Duration.ofMinutes(10)));
        manager.setAllowNullValues(false);
        return manager;
    }
}

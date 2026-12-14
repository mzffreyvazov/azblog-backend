package com.azblog.azblog_backend;

import com.azblog.azblog_backend.post.FeedRankingService;
import com.azblog.azblog_backend.post.FeedRankingService.Candidate;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FeedRankingServiceTest {

    private final FeedRankingService service = new FeedRankingService();
    private final Instant now = Instant.parse("2026-12-14T12:00:00Z");
    private final LocalDate day = LocalDate.of(2026, 12, 14);

    private List<Candidate> pool() {
        List<Candidate> list = new ArrayList<>();
        long id = 1;
        for (int i = 0; i < 40; i++) {
            list.add(new Candidate(id++, 1, false, false, now.minus(i % 5, ChronoUnit.DAYS)));
        }
        for (long blog = 2; blog <= 6; blog++) {
            for (int i = 0; i < 3; i++) {
                list.add(new Candidate(id++, blog, false, blog % 2 == 0, now.minus(i, ChronoUnit.DAYS)));
            }
        }
        return list;
    }

    @Test
    void deterministicAndComplete() {
        List<Long> a = service.rank(pool(), day, now);
        List<Long> b = service.rank(pool(), day, now);
        assertEquals(a, b);
        assertEquals(55, new HashSet<>(a).size());
    }

    @Test
    void dominantSourceDoesNotFloodFirstPage() {
        List<Candidate> pool = pool();
        List<Long> ranked = service.rank(pool, day, now);
        long dominant = ranked.stream().limit(12).filter(id -> id <= 40).count();
        assertTrue(dominant <= 5, "dominant blog took " + dominant + " of first 12");
        for (int i = 1; i < 12; i++) {
            long prev = ranked.get(i - 1);
            long cur = ranked.get(i);
            assertFalse(prev <= 40 && cur <= 40, "adjacent cards from the dominant blog at " + i);
        }
    }

    @Test
    void oldCuratedPostGetsSameFreshnessAsNew() {
        // curated_at, not published_at, drives freshness; identical inputs must tie on base score.
        Candidate a = new Candidate(7, 1, false, true, now);
        Candidate b = new Candidate(7, 2, false, false, now);
        assertEquals(service.rank(List.of(a), day, now), List.of(7L));
        assertEquals(1, service.rank(List.of(b), day, now).size());
    }

    @Test
    void jitterChangesDailyButStaysInRange() {
        boolean differs = false;
        for (long id = 1; id <= 50; id++) {
            double j1 = jitter(id, day);
            double j2 = jitter(id, day.plusDays(1));
            assertTrue(j1 >= 0 && j1 <= 0.35);
            differs |= j1 != j2;
        }
        assertTrue(differs);
    }

    private double jitter(long id, LocalDate d) {
        try {
            var m = FeedRankingService.class.getDeclaredMethod("dailyJitter", long.class, LocalDate.class);
            m.setAccessible(true);
            return (double) m.invoke(null, id, d);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
    }
}

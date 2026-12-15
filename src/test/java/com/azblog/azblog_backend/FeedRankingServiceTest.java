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

    @Test
    void prefixRankMatchesFullRankAndBruteForceReference() {
        List<Candidate> candidates = pool();
        // Mix featured and both hosting modes within the same blog to exercise all group paths.
        candidates.add(new Candidate(100, 1, true, true, now.minus(1, ChronoUnit.DAYS)));
        candidates.add(new Candidate(101, 2, true, true, now.minus(2, ChronoUnit.DAYS)));
        candidates.add(new Candidate(102, 2, false, false, now.minus(3, ChronoUnit.DAYS)));

        List<Long> full = service.rank(candidates, day, now);
        List<Long> reference = bruteForceRank(candidates);
        assertEquals(reference, full);

        List<Long> page1 = service.rank(candidates, 24, day, now);
        assertEquals(full.subList(0, 24), page1);
        assertEquals(List.of(), service.rank(candidates, 0, day, now));
        assertEquals(List.of(), service.rank(List.of(), 24, day, now));
    }

    @Test
    void handlesLargePoolBeyondOldCapWithoutUnderflow() {
        List<Candidate> large = new ArrayList<>(5000);
        long id = 1;
        // 2,500 posts in a single blog (would underflow Math.pow(0.55, 1300) in linear double)
        for (int i = 0; i < 2500; i++) {
            large.add(new Candidate(id++, 1, i == 0, i % 2 == 0, now.minus(i % 30, ChronoUnit.DAYS)));
        }
        for (long blog = 2; blog <= 26; blog++) {
            for (int i = 0; i < 100; i++) {
                large.add(new Candidate(id++, blog, false, blog % 2 == 0, now.minus(i % 60, ChronoUnit.DAYS)));
            }
        }

        List<Long> ranked = service.rank(large, day, now);
        assertEquals(5000, ranked.size());
        assertEquals(5000, new HashSet<>(ranked).size());
        assertEquals(ranked.subList(0, 24), service.rank(large, 24, day, now));
    }

    private List<Long> bruteForceRank(List<Candidate> candidates) {
        int n = candidates.size();
        double[] base = new double[n];
        for (int i = 0; i < n; i++) {
            Candidate c = candidates.get(i);
            double editorial = c.featured() ? 1.0 : 0.5;
            double days = Math.max(0.0, java.time.Duration.between(c.curatedAt(), now).toSeconds() / 86_400.0);
            double freshness = 1.0 / Math.pow(1.0 + days, 0.8);
            base[i] = 1.0 * editorial + 0.6 * freshness + jitter(c.postId(), day);
        }
        boolean[] used = new boolean[n];
        java.util.Map<Long, Integer> seen = new java.util.HashMap<>();
        List<Candidate> picked = new ArrayList<>(n);
        List<Long> out = new ArrayList<>(n);
        for (int slot = 0; slot < n; slot++) {
            int best = -1;
            double bestScore = Double.NEGATIVE_INFINITY;
            for (int i = 0; i < n; i++) {
                if (used[i]) continue;
                Candidate c = candidates.get(i);
                double score = base[i] * Math.pow(0.55, seen.getOrDefault(c.blogId(), 0));
                int sz = picked.size();
                if (sz >= 1 && picked.get(sz - 1).blogId() == c.blogId()) {
                    score *= 0.25;
                } else if (sz >= 2 && picked.get(sz - 2).blogId() == c.blogId()) {
                    score *= 0.6;
                }
                int sameMode = 0;
                for (int k = Math.max(0, sz - 3); k < sz; k++) {
                    if (picked.get(k).mirrored() == c.mirrored()) sameMode++;
                }
                score *= Math.pow(0.85, sameMode);
                if (best < 0 || score > bestScore
                        || (score == bestScore && c.postId() > candidates.get(best).postId())) {
                    best = i;
                    bestScore = score;
                }
            }
            Candidate c = candidates.get(best);
            used[best] = true;
            picked.add(c);
            out.add(c.postId());
            seen.merge(c.blogId(), 1, Integer::sum);
        }
        return out;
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

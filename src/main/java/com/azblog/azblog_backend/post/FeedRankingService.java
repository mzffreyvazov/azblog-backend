package com.azblog.azblog_backend.post;

import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Two-pass homepage ranking.
 * <ol>
 *   <li><b>Pass 1 - BaseScore</b>: editorial weight + freshness against {@code curated_at}
 *       (not {@code published_at}, so archive essays are not buried) + deterministic daily jitter.</li>
 *   <li><b>Pass 2 - greedy diversity re-rank</b>: exponential decay per source, an adjacency penalty,
 *       and a mild decay to interleave active and archived posts.</li>
 * </ol>
 * The ranking is a pure function of (candidates, day), so pagination is stable for the whole day.
 */
@Component
public class FeedRankingService {

    public static final ZoneId FEED_ZONE = ZoneId.of("Asia/Baku");

    static final double W_EDITORIAL = 1.0;
    static final double W_FRESHNESS = 0.6;
    static final double W_JITTER = 1.0;
    static final double MAX_JITTER = 0.35;
    static final double GRAVITY = 0.8;

    static final double SOURCE_DECAY = 0.55;
    static final double MODE_DECAY = 0.85;
    static final int MODE_WINDOW = 3;
    static final double ADJACENT_PENALTY = 0.25;
    static final double SECOND_ADJACENT_PENALTY = 0.6;

    /** Lightweight projection of a candidate post. */
    public record Candidate(long postId, long blogId, boolean featured, boolean mirrored, Instant curatedAt) {
    }

    public List<Long> rank(List<Candidate> candidates) {
        return rank(candidates, LocalDate.now(FEED_ZONE), Instant.now());
    }

    public List<Long> rank(List<Candidate> candidates, LocalDate day, Instant now) {
        int n = candidates.size();
        double[] base = new double[n];
        for (int i = 0; i < n; i++) {
            base[i] = baseScore(candidates.get(i), day, now);
        }

        boolean[] used = new boolean[n];
        Map<Long, Integer> seenPerBlog = new HashMap<>();
        List<Candidate> picked = new ArrayList<>(n);
        List<Long> result = new ArrayList<>(n);

        for (int slot = 0; slot < n; slot++) {
            int best = -1;
            double bestScore = Double.NEGATIVE_INFINITY;
            for (int i = 0; i < n; i++) {
                if (used[i]) {
                    continue;
                }
                double score = effectiveScore(candidates.get(i), base[i], seenPerBlog, picked);
                if (best < 0 || score > bestScore
                        || (score == bestScore && candidates.get(i).postId() > candidates.get(best).postId())) {
                    best = i;
                    bestScore = score;
                }
            }
            Candidate c = candidates.get(best);
            used[best] = true;
            picked.add(c);
            result.add(c.postId());
            seenPerBlog.merge(c.blogId(), 1, Integer::sum);
        }
        return result;
    }

    double baseScore(Candidate c, LocalDate day, Instant now) {
        double editorial = c.featured() ? 1.0 : 0.5;
        double days = c.curatedAt() == null ? 0.0
                : Math.max(0.0, Duration.between(c.curatedAt(), now).toSeconds() / 86_400.0);
        double freshness = 1.0 / Math.pow(1.0 + days, GRAVITY);
        return W_EDITORIAL * editorial + W_FRESHNESS * freshness + W_JITTER * dailyJitter(c.postId(), day);
    }

    private double effectiveScore(Candidate c, double base, Map<Long, Integer> seenPerBlog, List<Candidate> picked) {
        double score = base * Math.pow(SOURCE_DECAY, seenPerBlog.getOrDefault(c.blogId(), 0));

        int size = picked.size();
        if (size >= 1 && picked.get(size - 1).blogId() == c.blogId()) {
            score *= ADJACENT_PENALTY;
        } else if (size >= 2 && picked.get(size - 2).blogId() == c.blogId()) {
            score *= SECOND_ADJACENT_PENALTY;
        }

        int sameMode = 0;
        for (int k = Math.max(0, size - MODE_WINDOW); k < size; k++) {
            if (picked.get(k).mirrored() == c.mirrored()) {
                sameMode++;
            }
        }
        return score * Math.pow(MODE_DECAY, sameMode);
    }

    /** Deterministic pseudo-random value in [0, MAX_JITTER] seeded by (postId, day). */
    static double dailyJitter(long postId, LocalDate day) {
        long z = postId * 0x9E3779B97F4A7C15L + day.toEpochDay();
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        z ^= (z >>> 31);
        double unit = (z >>> 11) * 0x1.0p-53;
        return unit * MAX_JITTER;
    }
}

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

    private static final double LOG_SOURCE_DECAY = Math.log(SOURCE_DECAY);
    private static final double LOG_MODE_DECAY = Math.log(MODE_DECAY);
    private static final double LOG_ADJACENT_PENALTY = Math.log(ADJACENT_PENALTY);
    private static final double LOG_SECOND_ADJACENT_PENALTY = Math.log(SECOND_ADJACENT_PENALTY);

    /** Lightweight projection of a candidate post. */
    public record Candidate(long postId, long blogId, boolean featured, boolean mirrored, Instant curatedAt) {
    }

    public List<Long> rank(List<Candidate> candidates) {
        return rank(candidates, candidates != null ? candidates.size() : 0, LocalDate.now(FEED_ZONE), Instant.now());
    }

    public List<Long> rank(List<Candidate> candidates, int limit) {
        return rank(candidates, limit, LocalDate.now(FEED_ZONE), Instant.now());
    }

    public List<Long> rank(List<Candidate> candidates, LocalDate day, Instant now) {
        return rank(candidates, candidates != null ? candidates.size() : 0, day, now);
    }

    /**
     * Ranks up to {@code limit} slots using grouped log-space greedy re-ranking.
     *
     * <p>Every candidate in the same {@code (blogId, mirrored)} group receives the exact same
     * dynamic penalty multiplier at any slot, so only the highest-base-score remaining candidate
     * per group can win that slot. This reduces complexity from {@code O(N^2)} to
     * {@code O(N log N + limit * groups)} and avoids IEEE-754 underflow for large blogs.
     */
    public List<Long> rank(List<Candidate> candidates, int limit, LocalDate day, Instant now) {
        int n = candidates == null ? 0 : candidates.size();
        int target = Math.min(n, Math.max(0, limit));
        if (target == 0) {
            return List.of();
        }

        Map<Long, Integer> blogIndexById = new HashMap<>();
        List<List<ScoredCandidate>> buckets = new ArrayList<>();
        int blogCount = 0;

        for (int i = 0; i < n; i++) {
            Candidate c = candidates.get(i);
            Integer existingIdx = blogIndexById.get(c.blogId());
            int blogIdx;
            if (existingIdx == null) {
                blogIdx = blogCount++;
                blogIndexById.put(c.blogId(), blogIdx);
                buckets.add(new ArrayList<>());
                buckets.add(new ArrayList<>());
            } else {
                blogIdx = existingIdx;
            }
            double logBase = Math.log(baseScore(c, day, now));
            buckets.get(blogIdx * 2 + (c.mirrored() ? 1 : 0))
                    .add(new ScoredCandidate(c.postId(), logBase));
        }

        List<Group> activeList = new ArrayList<>();
        for (int idx = 0; idx < buckets.size(); idx++) {
            List<ScoredCandidate> list = buckets.get(idx);
            if (list.isEmpty()) {
                continue;
            }
            list.sort((a, b) -> {
                int cmp = Double.compare(b.logBase(), a.logBase());
                return cmp != 0 ? cmp : Long.compare(b.postId(), a.postId());
            });
            activeList.add(new Group(idx / 2, (idx & 1) == 1, list.toArray(ScoredCandidate[]::new)));
        }

        Group[] active = activeList.toArray(Group[]::new);
        int activeCount = active.length;
        int[] seenPerBlog = new int[blogCount];
        int prev1Blog = -1;
        int prev2Blog = -1;
        boolean[] recentModes = new boolean[MODE_WINDOW];
        int recentMirrored = 0;
        int recentExternal = 0;
        List<Long> result = new ArrayList<>(target);

        for (int slot = 0; slot < target; slot++) {
            int bestPos = -1;
            double bestScore = Double.NEGATIVE_INFINITY;
            long bestPostId = Long.MIN_VALUE;

            for (int g = 0; g < activeCount; g++) {
                Group group = active[g];
                ScoredCandidate head = group.items[group.cursor];
                double score = head.logBase() + seenPerBlog[group.blogIdx] * LOG_SOURCE_DECAY;
                if (group.blogIdx == prev1Blog) {
                    score += LOG_ADJACENT_PENALTY;
                } else if (group.blogIdx == prev2Blog) {
                    score += LOG_SECOND_ADJACENT_PENALTY;
                }
                int sameMode = group.mirrored ? recentMirrored : recentExternal;
                if (sameMode > 0) {
                    score += sameMode * LOG_MODE_DECAY;
                }

                if (bestPos < 0 || score > bestScore
                        || (score == bestScore && head.postId() > bestPostId)) {
                    bestPos = g;
                    bestScore = score;
                    bestPostId = head.postId();
                }
            }

            Group chosen = active[bestPos];
            result.add(bestPostId);
            seenPerBlog[chosen.blogIdx]++;
            prev2Blog = prev1Blog;
            prev1Blog = chosen.blogIdx;

            if (slot >= MODE_WINDOW) {
                if (recentModes[slot % MODE_WINDOW]) {
                    recentMirrored--;
                } else {
                    recentExternal--;
                }
            }
            recentModes[slot % MODE_WINDOW] = chosen.mirrored;
            if (chosen.mirrored) {
                recentMirrored++;
            } else {
                recentExternal++;
            }

            chosen.cursor++;
            if (chosen.cursor >= chosen.items.length) {
                activeCount--;
                active[bestPos] = active[activeCount];
            }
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

    /** Deterministic pseudo-random value in [0, MAX_JITTER] seeded by (postId, day). */
    static double dailyJitter(long postId, LocalDate day) {
        long z = postId * 0x9E3779B97F4A7C15L + day.toEpochDay();
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        z ^= (z >>> 31);
        double unit = (z >>> 11) * 0x1.0p-53;
        return unit * MAX_JITTER;
    }

    private record ScoredCandidate(long postId, double logBase) {
    }

    private static final class Group {
        final int blogIdx;
        final boolean mirrored;
        final ScoredCandidate[] items;
        int cursor = 0;

        Group(int blogIdx, boolean mirrored, ScoredCandidate[] items) {
            this.blogIdx = blogIdx;
            this.mirrored = mirrored;
            this.items = items;
        }
    }
}

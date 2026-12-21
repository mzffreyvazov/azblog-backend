package com.azblog.azblog_backend.ingestion;

import com.azblog.azblog_backend.media.AudioEmbed;
import com.azblog.azblog_backend.media.VideoEmbed;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Heuristic Phase-1 quality filter for sources with {@code requires_triage = true}.
 * Posts that pass the check are auto-published; posts deemed potentially NOT worthy
 * (short wire-news clippings or thin snippets) are flagged for editorial triage.
 */
@Component
public class NoteworthyEvaluator {

    private static final int STRONG_WORD_COUNT = 220;
    private static final int LONG_ESSAY_WORD_COUNT = 400;
    private static final int MIN_WORTHY_WORDS = 150;
    private static final int MIN_VIDEO_COMMENTARY_WORDS = 60;

    private static final Pattern NEWS_WIRE_OPENING = Pattern.compile(
            "(verdiyi xəbərə görə|xəbər verir|apa-nın|lent\\.az|day\\.az|trend\\.az|reuters|mətbuat xidməti|məlumatına görə)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE
    );

    private static final Set<String> ESSAY_TAGS = Set.of(
            "kitablar", "ədəbiyyat", "kino", "mədəniyyət", "tarix", "fəlsəfə",
            "cəmiyyət", "təhsil", "media", "incəsənət", "musiqi", "siyasət",
            "resenziya", "esse", "tənqid", "din", "psixologiya", "iqtisadiyyat",
            "tərcümə", "elm", "dil", "azərbaycan"
    );

    public Evaluation evaluate(String title, String bodyMarkdown, String rawText, int wordCount, List<String> tags) {
        String text = rawText != null ? rawText.trim() : "";
        String opening = text.length() > 260 ? text.substring(0, 260) : text;
        boolean wireClipping = NEWS_WIRE_OPENING.matcher(opening).find();

        int paragraphs = countParagraphs(bodyMarkdown, text);
        boolean hasEssayTag = hasMatchingEssayTag(tags);
        int videoCount = VideoEmbed.countInMarkdown(bodyMarkdown);
        int audioCount = AudioEmbed.countInMarkdown(bodyMarkdown);
        int mediaEmbedCount = videoCount + audioCount;

        int qualityScore = 0;
        if (wordCount >= LONG_ESSAY_WORD_COUNT) {
            qualityScore += 3;
        } else if (wordCount >= STRONG_WORD_COUNT) {
            qualityScore += 2;
        } else if (wordCount >= MIN_WORTHY_WORDS) {
            qualityScore += 1;
        }

        if (mediaEmbedCount > 0 && !wireClipping && wordCount >= MIN_VIDEO_COMMENTARY_WORDS) {
            qualityScore += 2;
        }

        if (paragraphs >= 4) {
            qualityScore += 1;
        }
        if (hasEssayTag && wordCount >= MIN_WORTHY_WORDS) {
            qualityScore += 1;
        }
        if (!wireClipping && wordCount >= MIN_WORTHY_WORDS) {
            qualityScore += 1;
        } else if (wireClipping && wordCount < STRONG_WORD_COUNT) {
            qualityScore -= 2;
        }

        boolean worthyToAutoPublish = (wordCount >= MIN_WORTHY_WORDS && qualityScore >= 3)
                || (mediaEmbedCount > 0 && !wireClipping && wordCount >= MIN_VIDEO_COMMENTARY_WORDS && qualityScore >= 2);
        if (worthyToAutoPublish) {
            return new Evaluation(false, null);
        }

        List<String> flagReasons = new ArrayList<>();
        if (videoCount > 0 && audioCount > 0 && wordCount < MIN_WORTHY_WORDS) {
            flagReasons.add("Media yazı (" + wordCount + " söz · " + videoCount + " video, " + audioCount + " audio)");
        } else if (videoCount > 0 && wordCount < MIN_WORTHY_WORDS) {
            flagReasons.add("Video yazı (" + wordCount + " söz · " + videoCount + " video)");
        } else if (audioCount > 0 && wordCount < MIN_WORTHY_WORDS) {
            flagReasons.add("Audio yazı (" + wordCount + " söz · " + audioCount + " audio)");
        } else if (wordCount < MIN_WORTHY_WORDS) {
            flagReasons.add("Qısa yazı (" + wordCount + " söz)");
        } else {
            flagReasons.add("Orta həcmli (" + wordCount + " söz)");
        }
        if (wireClipping) {
            flagReasons.add("Xəbər agentliyi istinadı");
        }
        if (paragraphs < 3 && wordCount >= MIN_WORTHY_WORDS) {
            flagReasons.add("Az abzaslı struktur");
        }
        return new Evaluation(true, String.join(" · ", flagReasons));
    }

    private int countParagraphs(String markdown, String fallbackText) {
        String source = (markdown != null && !markdown.isBlank()) ? markdown : fallbackText;
        if (source == null || source.isBlank()) {
            return 0;
        }
        String[] blocks = source.split("\\n\\s*\\n");
        int count = 0;
        for (String block : blocks) {
            if (block.trim().length() >= 25) {
                count++;
            }
        }
        return count;
    }

    private boolean hasMatchingEssayTag(List<String> tags) {
        if (tags == null || tags.isEmpty()) {
            return false;
        }
        for (String tag : tags) {
            if (tag != null && ESSAY_TAGS.contains(tag.trim().toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    /**
     * @param flaggedForReview true if the post is deemed potentially NOT worthy to auto-publish and should go to triage.
     * @param reason           human-readable reason shown in triage when flagged.
     */
    public record Evaluation(boolean flaggedForReview, String reason) {
    }
}

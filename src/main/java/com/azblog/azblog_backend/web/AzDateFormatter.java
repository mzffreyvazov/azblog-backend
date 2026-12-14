package com.azblog.azblog_backend.web;

import com.azblog.azblog_backend.ingestion.UrlNormalizer;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;

/**
 * Formatting helpers for Azerbaijani editorial dates and source domain labels.
 */
@Component("azDates")
public class AzDateFormatter {

    private static final Map<Integer, String> SHORT_MONTHS = Map.ofEntries(
            Map.entry(1, "YAN"),
            Map.entry(2, "FEV"),
            Map.entry(3, "MAR"),
            Map.entry(4, "APR"),
            Map.entry(5, "MAY"),
            Map.entry(6, "İYUN"),
            Map.entry(7, "İYUL"),
            Map.entry(8, "AVQ"),
            Map.entry(9, "SEN"),
            Map.entry(10, "OKT"),
            Map.entry(11, "NOY"),
            Map.entry(12, "DEK")
    );

    private static final Map<Integer, String> FULL_MONTHS = Map.ofEntries(
            Map.entry(1, "yanvar"),
            Map.entry(2, "fevral"),
            Map.entry(3, "mart"),
            Map.entry(4, "aprel"),
            Map.entry(5, "may"),
            Map.entry(6, "iyun"),
            Map.entry(7, "iyul"),
            Map.entry(8, "avqust"),
            Map.entry(9, "sentyabr"),
            Map.entry(10, "oktyabr"),
            Map.entry(11, "noyabr"),
            Map.entry(12, "dekabr")
    );

    public String day(OffsetDateTime dt) {
        if (dt == null) {
            return "--";
        }
        return String.format("%02d", dt.withOffsetSameInstant(ZoneOffset.UTC).getDayOfMonth());
    }

    public String shortMonth(OffsetDateTime dt) {
        if (dt == null) {
            return "";
        }
        int month = dt.withOffsetSameInstant(ZoneOffset.UTC).getMonthValue();
        return SHORT_MONTHS.getOrDefault(month, "");
    }

    public String year(OffsetDateTime dt) {
        if (dt == null) {
            return "";
        }
        return String.valueOf(dt.withOffsetSameInstant(ZoneOffset.UTC).getYear());
    }

    public String fullDate(OffsetDateTime dt) {
        if (dt == null) {
            return "";
        }
        OffsetDateTime utc = dt.withOffsetSameInstant(ZoneOffset.UTC);
        return String.format("%02d %s %d",
                utc.getDayOfMonth(),
                FULL_MONTHS.getOrDefault(utc.getMonthValue(), ""),
                utc.getYear());
    }

    public String domainLabel(String url) {
        String host = UrlNormalizer.extractHost(url);
        if (host.startsWith("www.")) {
            return host.substring(4);
        }
        return host;
    }

    public String linkLabel(String key) {
        if (key == null || key.isBlank()) {
            return "Keçid";
        }
        return switch (key.trim().toLowerCase()) {
            case "facebook" -> "Facebook";
            case "twitter", "x" -> "X (Twitter)";
            case "youtube" -> "YouTube";
            case "instagram" -> "Instagram";
            case "telegram" -> "Telegram";
            case "linkedin" -> "LinkedIn";
            case "website", "blog" -> "Veb-sayt";
            default -> key.trim();
        };
    }
}

package com.example.tasksyncprojectmanagementapp.domain;

import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

public final class DataUtils {

    public interface TimeSource {
        long currentTimeMillis();
    }

    private DataUtils() {
    }

    public static String newStableId() {
        return UUID.randomUUID().toString();
    }

    public static long nowUtcMillis() {
        return ValidationUtils.requireNonNegativeTimestamp(
                System.currentTimeMillis(),
                "current timestamp"
        );
    }

    public static long nowUtcMillis(TimeSource timeSource) {
        TimeSource source = Objects.requireNonNull(timeSource, "timeSource");
        return ValidationUtils.requireNonNegativeTimestamp(
                source.currentTimeMillis(),
                "current timestamp"
        );
    }

    public static long nextUpdatedAt(long previousUpdatedAt) {
        ValidationUtils.requireNonNegativeTimestamp(previousUpdatedAt, "previous updatedAt");
        long now = nowUtcMillis();
        if (now > previousUpdatedAt) {
            return now;
        }
        return previousUpdatedAt == Long.MAX_VALUE
                ? Long.MAX_VALUE
                : previousUpdatedAt + 1L;
    }

    public static int compareTimestamps(long firstTimestampMillis, long secondTimestampMillis) {
        ValidationUtils.requireNonNegativeTimestamp(firstTimestampMillis, "first timestamp");
        ValidationUtils.requireNonNegativeTimestamp(secondTimestampMillis, "second timestamp");
        return Long.compare(firstTimestampMillis, secondTimestampMillis);
    }

    public static long latestMutation(long updatedAtMillis, long deletedAtMillis) {
        ValidationUtils.requireNonNegativeTimestamp(updatedAtMillis, "updatedAt");
        ValidationUtils.requireNonNegativeTimestamp(deletedAtMillis, "deletedAt");
        return Math.max(updatedAtMillis, deletedAtMillis);
    }

    public static int clampProgress(int progress) {
        return Math.max(0, Math.min(100, progress));
    }

    public static String trimmed(String value) {
        return value == null ? "" : value.trim();
    }

    public static boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    static String canonicalKey(String value) {
        if (value == null) {
            return "";
        }
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        normalized = normalized.replace('&', '_');
        normalized = normalized.replaceAll("[\\s\\-]+", "_");
        normalized = normalized.replaceAll("_+", "_");
        return normalized.replaceAll("^_+|_+$", "");
    }

    static String requireKnown(
            String originalValue,
            String normalizedValue,
            String valueType
    ) {
        if (normalizedValue == null) {
            throw new IllegalArgumentException(
                    "Unknown " + valueType + " value: " + String.valueOf(originalValue)
            );
        }
        return normalizedValue;
    }
}

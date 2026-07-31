package com.example.tasksyncprojectmanagementapp.domain;

import java.nio.charset.StandardCharsets;
import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Objects;
import java.util.TimeZone;

public final class ValidationUtils {

    public static final int FIRESTORE_DOCUMENT_ID_MAX_UTF8_BYTES = 1_500;

    private ValidationUtils() {
    }

    public static boolean isIsoDate(String value) {
        if (value == null || !value.matches("\\d{4}-\\d{2}-\\d{2}")) {
            return false;
        }
        ParsePosition position = new ParsePosition(0);
        Date parsed = isoDateFormat().parse(value, position);
        return parsed != null
                && position.getErrorIndex() < 0
                && position.getIndex() == value.length();
    }

    /**
     * Validates and returns the same canonical {@code yyyy-MM-dd} value.
     */
    public static String requireIsoDate(String value, String fieldName) {
        if (!isIsoDate(value)) {
            throw new IllegalArgumentException(safeFieldName(fieldName) + " must use yyyy-MM-dd");
        }
        return value;
    }

    public static String requireText(String value, String fieldName, int maxLength) {
        if (maxLength < 1) {
            throw new IllegalArgumentException("maxLength must be at least 1");
        }
        String name = safeFieldName(fieldName);
        if (value == null) {
            throw new IllegalArgumentException(name + " is required");
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException(name + " is required");
        }
        if (trimmed.length() > maxLength) {
            throw new IllegalArgumentException(name + " exceeds " + maxLength + " characters");
        }
        return trimmed;
    }

    /**
     * Validates an ID that is safe to use as a single Firestore document path segment.
     */
    public static String requireStableId(String value) {
        String id = requireText(
                value,
                "stableId",
                FIRESTORE_DOCUMENT_ID_MAX_UTF8_BYTES
        );
        if (".".equals(id) || "..".equals(id) || id.indexOf('/') >= 0) {
            throw new IllegalArgumentException("stableId is not a valid document ID");
        }
        if (id.getBytes(StandardCharsets.UTF_8).length > FIRESTORE_DOCUMENT_ID_MAX_UTF8_BYTES) {
            throw new IllegalArgumentException("stableId exceeds the Firestore UTF-8 byte limit");
        }
        return id;
    }

    public static boolean isValidStableId(String value) {
        try {
            requireStableId(value);
            return true;
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    public static long requireNonNegativeTimestamp(long timestampMillis, String fieldName) {
        if (timestampMillis < 0L) {
            throw new IllegalArgumentException(
                    safeFieldName(fieldName) + " must not be negative"
            );
        }
        return timestampMillis;
    }

    public static int requireProgress(int progress) {
        if (progress < 0 || progress > 100) {
            throw new IllegalArgumentException("progress must be between 0 and 100");
        }
        return progress;
    }

    private static String safeFieldName(String fieldName) {
        String value = Objects.requireNonNull(fieldName, "fieldName").trim();
        if (value.isEmpty()) {
            throw new IllegalArgumentException("fieldName must not be blank");
        }
        return value;
    }

    private static SimpleDateFormat isoDateFormat() {
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        format.setLenient(false);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        return format;
    }
}

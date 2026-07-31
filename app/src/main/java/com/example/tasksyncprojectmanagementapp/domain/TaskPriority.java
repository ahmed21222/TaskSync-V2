package com.example.tasksyncprojectmanagementapp.domain;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

public final class TaskPriority {

    public static final String LOW = "low";
    public static final String MEDIUM = "medium";
    public static final String HIGH = "high";

    private static final Set<String> ALL = Collections.unmodifiableSet(
            new LinkedHashSet<>(Arrays.asList(LOW, MEDIUM, HIGH))
    );

    private TaskPriority() {
    }

    /**
     * Normalizes a legacy value, defaulting unknown or empty values to {@link #LOW}.
     */
    public static String normalize(String value) {
        String normalized = normalizeOrNull(value);
        return normalized == null ? LOW : normalized;
    }

    public static String normalizeOrNull(String value) {
        String key = DataUtils.canonicalKey(value);
        switch (key) {
            case "low":
            case "minor":
            case "trivial":
                return LOW;
            case "medium":
            case "normal":
            case "default":
                return MEDIUM;
            case "high":
            case "urgent":
            case "critical":
                return HIGH;
            default:
                return null;
        }
    }

    public static String requireKnown(String value) {
        return DataUtils.requireKnown(value, normalizeOrNull(value), "task priority");
    }

    public static boolean isKnown(String value) {
        return normalizeOrNull(value) != null;
    }

    public static boolean isCanonical(String value) {
        return ALL.contains(value);
    }

    public static boolean matches(String value, String canonicalPriority) {
        if (!isCanonical(canonicalPriority)) {
            throw new IllegalArgumentException(
                    "Not a canonical task priority: " + canonicalPriority
            );
        }
        String normalized = normalizeOrNull(value);
        return canonicalPriority.equals(normalized);
    }

    public static Set<String> all() {
        return ALL;
    }
}

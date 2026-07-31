package com.example.tasksyncprojectmanagementapp.domain;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

public final class TaskStatus {

    public static final String PENDING = "pending";
    public static final String IN_PROGRESS = "in_progress";
    public static final String COMPLETED = "completed";
    public static final String OVERDUE = "overdue";

    private static final Set<String> ALL = Collections.unmodifiableSet(
            new LinkedHashSet<>(Arrays.asList(PENDING, IN_PROGRESS, COMPLETED, OVERDUE))
    );

    private TaskStatus() {
    }

    /**
     * Normalizes a legacy value, defaulting unknown or empty values to {@link #PENDING}.
     */
    public static String normalize(String value) {
        String normalized = normalizeOrNull(value);
        return normalized == null ? PENDING : normalized;
    }

    public static String normalizeOrNull(String value) {
        String key = DataUtils.canonicalKey(value);
        switch (key) {
            case "pending":
            case "todo":
            case "to_do":
            case "not_started":
            case "open":
            case "new":
                return PENDING;
            case "in_progress":
            case "progress":
            case "active":
            case "working":
            case "started":
            case "ongoing":
                return IN_PROGRESS;
            case "completed":
            case "complete":
            case "done":
            case "finished":
                return COMPLETED;
            case "overdue":
            case "late":
            case "past_due":
                return OVERDUE;
            default:
                return null;
        }
    }

    public static String requireKnown(String value) {
        return DataUtils.requireKnown(value, normalizeOrNull(value), "task status");
    }

    public static boolean isKnown(String value) {
        return normalizeOrNull(value) != null;
    }

    public static boolean isCanonical(String value) {
        return ALL.contains(value);
    }

    public static boolean matches(String value, String canonicalStatus) {
        if (!isCanonical(canonicalStatus)) {
            throw new IllegalArgumentException("Not a canonical task status: " + canonicalStatus);
        }
        String normalized = normalizeOrNull(value);
        return canonicalStatus.equals(normalized);
    }

    public static boolean isCompleted(String value) {
        return matches(value, COMPLETED);
    }

    public static Set<String> all() {
        return ALL;
    }
}

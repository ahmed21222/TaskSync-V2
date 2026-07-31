package com.example.tasksyncprojectmanagementapp.domain;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

public final class ProjectStatus {

    public static final String ACTIVE = "active";
    public static final String AT_RISK = "at_risk";
    public static final String COMPLETED = "completed";
    public static final String ARCHIVED = "archived";

    private static final Set<String> ALL = Collections.unmodifiableSet(
            new LinkedHashSet<>(Arrays.asList(ACTIVE, AT_RISK, COMPLETED, ARCHIVED))
    );

    private ProjectStatus() {
    }

    /**
     * Normalizes a legacy value, defaulting unknown or empty values to {@link #ACTIVE}.
     */
    public static String normalize(String value) {
        String normalized = normalizeOrNull(value);
        return normalized == null ? ACTIVE : normalized;
    }

    /**
     * Normalizes a known legacy value and returns {@code null} for an unknown value.
     */
    public static String normalizeOrNull(String value) {
        String key = DataUtils.canonicalKey(value);
        switch (key) {
            case "active":
            case "ongoing":
            case "in_progress":
                return ACTIVE;
            case "at_risk":
            case "atrisk":
            case "risk":
            case "risky":
                return AT_RISK;
            case "completed":
            case "complete":
            case "done":
            case "finished":
                return COMPLETED;
            case "archived":
            case "archive":
            case "inactive":
                return ARCHIVED;
            default:
                return null;
        }
    }

    public static String requireKnown(String value) {
        return DataUtils.requireKnown(
                value,
                normalizeOrNull(value),
                "project status"
        );
    }

    public static boolean isKnown(String value) {
        return normalizeOrNull(value) != null;
    }

    public static boolean isCanonical(String value) {
        return ALL.contains(value);
    }

    public static boolean matches(String value, String canonicalStatus) {
        if (!isCanonical(canonicalStatus)) {
            throw new IllegalArgumentException("Not a canonical project status: " + canonicalStatus);
        }
        String normalized = normalizeOrNull(value);
        return canonicalStatus.equals(normalized);
    }

    public static Set<String> all() {
        return ALL;
    }
}

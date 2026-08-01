package com.example.tasksyncprojectmanagementapp.domain;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;







public final class SyncStatus {

    public static final String PENDING = "pending";
    public static final String SYNCED = "synced";
    public static final String DELETED = "deleted";
    public static final String FAILED = "failed";

    private static final Set<String> ALL = Collections.unmodifiableSet(
            new LinkedHashSet<>(Arrays.asList(PENDING, SYNCED, DELETED, FAILED))
    );

    private SyncStatus() {
    }

    


    public static String normalize(String value) {
        String normalized = normalizeOrNull(value);
        return normalized == null ? PENDING : normalized;
    }

    public static String normalizeOrNull(String value) {
        String key = DataUtils.canonicalKey(value);
        switch (key) {
            case "pending":
            case "dirty":
            case "unsynced":
            case "not_synced":
            case "modified":
            case "queued":
            case "syncing":
            case "in_progress":
                return PENDING;
            case "synced":
            case "synchronized":
            case "clean":
            case "uploaded":
                return SYNCED;
            case "deleted":
            case "tombstone":
            case "pending_deletion":
            case "pending_delete":
                return DELETED;
            case "failed":
            case "error":
                return FAILED;
            default:
                return null;
        }
    }

    public static String requireKnown(String value) {
        return DataUtils.requireKnown(value, normalizeOrNull(value), "sync status");
    }

    public static boolean isKnown(String value) {
        return normalizeOrNull(value) != null;
    }

    public static boolean isCanonical(String value) {
        return ALL.contains(value);
    }

    public static boolean matches(String value, String canonicalStatus) {
        if (!isCanonical(canonicalStatus)) {
            throw new IllegalArgumentException("Not a canonical sync status: " + canonicalStatus);
        }
        String normalized = normalizeOrNull(value);
        return canonicalStatus.equals(normalized);
    }

    public static Set<String> all() {
        return ALL;
    }
}

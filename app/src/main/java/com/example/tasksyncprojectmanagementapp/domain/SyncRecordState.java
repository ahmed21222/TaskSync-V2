package com.example.tasksyncprojectmanagementapp.domain;

import java.util.Objects;

public final class SyncRecordState {

    private final String stableId;
    private final long updatedAtMillis;
    private final long deletedAtMillis;

    public SyncRecordState(String stableId, long updatedAtMillis, long deletedAtMillis) {
        this.stableId = ValidationUtils.requireStableId(stableId);
        this.updatedAtMillis = ValidationUtils.requireNonNegativeTimestamp(
                updatedAtMillis,
                "updatedAt"
        );
        this.deletedAtMillis = ValidationUtils.requireNonNegativeTimestamp(
                deletedAtMillis,
                "deletedAt"
        );
    }

    public static SyncRecordState active(String stableId, long updatedAtMillis) {
        return new SyncRecordState(stableId, updatedAtMillis, 0L);
    }

    public static SyncRecordState deleted(
            String stableId,
            long updatedAtMillis,
            long deletedAtMillis
    ) {
        if (deletedAtMillis == 0L) {
            throw new IllegalArgumentException("A tombstone requires a positive deletedAt");
        }
        return new SyncRecordState(stableId, updatedAtMillis, deletedAtMillis);
    }

    public String getStableId() {
        return stableId;
    }

    public long getUpdatedAtMillis() {
        return updatedAtMillis;
    }

    public long getDeletedAtMillis() {
        return deletedAtMillis;
    }

    public long getLatestMutationMillis() {
        return DataUtils.latestMutation(updatedAtMillis, deletedAtMillis);
    }

    public boolean isDeleted() {
        return deletedAtMillis > 0L;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof SyncRecordState)) {
            return false;
        }
        SyncRecordState that = (SyncRecordState) other;
        return updatedAtMillis == that.updatedAtMillis
                && deletedAtMillis == that.deletedAtMillis
                && stableId.equals(that.stableId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(stableId, updatedAtMillis, deletedAtMillis);
    }
}

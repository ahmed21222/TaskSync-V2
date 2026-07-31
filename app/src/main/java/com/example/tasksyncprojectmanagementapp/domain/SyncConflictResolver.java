package com.example.tasksyncprojectmanagementapp.domain;

import java.util.Objects;

/**
 * Last-mutation-wins conflict policy with deletion-wins tombstones.
 *
 * <p>There is no restore operation in the application, so a tombstone always wins over a live
 * record regardless of timestamp. This prevents an offline live copy from resurrecting a deleted
 * item. When both sides have the same deletion state, their latest mutation timestamp decides.
 * Equal live/live or tombstone/tombstone timestamps are idempotent and perform no write.</p>
 */
public final class SyncConflictResolver {

    public enum Resolution {
        /** Upload the local value or tombstone; clear its dirty flag only after that write succeeds. */
        UPLOAD_LOCAL,
        /** Apply the remote value or tombstone to local storage. */
        APPLY_REMOTE,
        /** Both sides are already equivalent for conflict purposes. */
        NO_ACTION
    }

    private SyncConflictResolver() {
    }

    /**
     * Resolves a record. A {@code null} side means that the record is absent on that side.
     */
    public static Resolution resolve(SyncRecordState local, SyncRecordState remote) {
        if (local == null && remote == null) {
            return Resolution.NO_ACTION;
        }
        if (local == null) {
            return Resolution.APPLY_REMOTE;
        }
        if (remote == null) {
            return Resolution.UPLOAD_LOCAL;
        }

        if (!local.getStableId().equals(remote.getStableId())) {
            throw new IllegalArgumentException("Cannot resolve records with different stable IDs");
        }

        if (local.isDeleted() && !remote.isDeleted()) {
            return Resolution.UPLOAD_LOCAL;
        }
        if (!local.isDeleted() && remote.isDeleted()) {
            return Resolution.APPLY_REMOTE;
        }

        int timestampOrder = DataUtils.compareTimestamps(
                local.getLatestMutationMillis(),
                remote.getLatestMutationMillis()
        );
        if (timestampOrder > 0) {
            return Resolution.UPLOAD_LOCAL;
        }
        if (timestampOrder < 0) {
            return Resolution.APPLY_REMOTE;
        }
        return Resolution.NO_ACTION;
    }

    public static Resolution resolve(
            String stableId,
            long localUpdatedAt,
            long localDeletedAt,
            long remoteUpdatedAt,
            long remoteDeletedAt
    ) {
        Objects.requireNonNull(stableId, "stableId");
        return resolve(
                new SyncRecordState(stableId, localUpdatedAt, localDeletedAt),
                new SyncRecordState(stableId, remoteUpdatedAt, remoteDeletedAt)
        );
    }
}

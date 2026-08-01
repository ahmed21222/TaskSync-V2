package com.example.tasksyncprojectmanagementapp.domain;

import java.util.Objects;









public final class SyncConflictResolver {

    public enum Resolution {
        
        UPLOAD_LOCAL,
        
        APPLY_REMOTE,
        
        NO_ACTION
    }

    private SyncConflictResolver() {
    }

    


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

package com.example.tasksyncprojectmanagementapp.data.remote;

import java.util.Objects;

/**
 * Immutable representation of a project document. Timestamps are UTC epoch
 * milliseconds and a {@code deletedAt} value of {@code 0} means the document
 * is not a tombstone.
 */
public final class RemoteProjectSnapshot {

    private final String stableId;
    private final String ownerUid;
    private final String title;
    private final int members;
    private final String status;
    private final int progress;
    private final long createdAt;
    private final long updatedAt;
    private final long deletedAt;
    private final boolean canonicalWriteRequired;

    public RemoteProjectSnapshot(
            String stableId,
            String ownerUid,
            String title,
            int members,
            String status,
            int progress,
            long createdAt,
            long updatedAt,
            long deletedAt,
            boolean canonicalWriteRequired
    ) {
        this.stableId = Objects.requireNonNull(stableId, "stableId");
        this.ownerUid = Objects.requireNonNull(ownerUid, "ownerUid");
        this.title = title == null ? "" : title;
        this.members = members;
        this.status = status == null ? "" : status;
        this.progress = progress;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
        this.deletedAt = deletedAt;
        this.canonicalWriteRequired = canonicalWriteRequired;
    }

    public String getStableId() {
        return stableId;
    }

    public String getOwnerUid() {
        return ownerUid;
    }

    public String getTitle() {
        return title;
    }

    public int getMembers() {
        return members;
    }

    public String getStatus() {
        return status;
    }

    public int getProgress() {
        return progress;
    }

    public long getCreatedAt() {
        return createdAt;
    }

    public long getUpdatedAt() {
        return updatedAt;
    }

    public long getDeletedAt() {
        return deletedAt;
    }

    public boolean isDeleted() {
        return deletedAt > 0L;
    }

    public boolean isCanonicalWriteRequired() {
        return canonicalWriteRequired;
    }
}

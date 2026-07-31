package com.example.tasksyncprojectmanagementapp.data.remote;

import java.util.Objects;

/**
 * Immutable representation of a task document. The project relationship uses
 * the project's stable cross-device ID, never a device-local SQLite row ID.
 */
public final class RemoteTaskSnapshot {

    private final String stableId;
    private final String ownerUid;
    private final String projectStableId;
    private final String title;
    private final String squad;
    private final String status;
    private final String dueDate;
    private final String priority;
    private final String assignee;
    private final long createdAt;
    private final long updatedAt;
    private final long deletedAt;
    private final boolean canonicalWriteRequired;

    public RemoteTaskSnapshot(
            String stableId,
            String ownerUid,
            String projectStableId,
            String title,
            String squad,
            String status,
            String dueDate,
            String priority,
            String assignee,
            long createdAt,
            long updatedAt,
            long deletedAt,
            boolean canonicalWriteRequired
    ) {
        this.stableId = Objects.requireNonNull(stableId, "stableId");
        this.ownerUid = Objects.requireNonNull(ownerUid, "ownerUid");
        this.projectStableId = projectStableId == null ? "" : projectStableId;
        this.title = title == null ? "" : title;
        this.squad = squad == null ? "" : squad;
        this.status = status == null ? "" : status;
        this.dueDate = dueDate == null ? "" : dueDate;
        this.priority = priority == null ? "" : priority;
        this.assignee = assignee == null ? "" : assignee;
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

    public String getProjectStableId() {
        return projectStableId;
    }

    public String getTitle() {
        return title;
    }

    public String getSquad() {
        return squad;
    }

    public String getStatus() {
        return status;
    }

    public String getDueDate() {
        return dueDate;
    }

    public String getPriority() {
        return priority;
    }

    public String getAssignee() {
        return assignee;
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

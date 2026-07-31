package com.example.tasksyncprojectmanagementapp;

public class PendingDeletion {

    private final int id;
    private final int userId;
    private final String entityType;
    private final String stableId;
    private final String firebaseId;
    private final long createdAt;
    private final long updatedAt;

    public PendingDeletion(int id, String entityType, String firebaseId) {
        this(id, -1, entityType, null, firebaseId, 0L, 0L);
    }

    public PendingDeletion(
            int id,
            int userId,
            String entityType,
            String stableId,
            String firebaseId,
            long createdAt,
            long updatedAt
    ) {
        this.id = id;
        this.userId = userId;
        this.entityType = entityType;
        this.stableId = stableId;
        this.firebaseId = firebaseId;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }

    public int getId() {
        return id;
    }

    public String getEntityType() {
        return entityType;
    }

    public int getUserId() {
        return userId;
    }

    public String getStableId() {
        return stableId;
    }

    public String getFirebaseId() {
        return firebaseId;
    }

    public long getCreatedAt() {
        return createdAt;
    }

    public long getUpdatedAt() {
        return updatedAt;
    }
}

package com.example.tasksyncprojectmanagementapp;

import com.example.tasksyncprojectmanagementapp.domain.ProjectStatus;
import com.example.tasksyncprojectmanagementapp.domain.SyncStatus;

import java.util.ArrayList;
import java.util.List;

public class Project {

    private int id;
    private int userId;
    private String stableId;
    private String title;
    private int members;
    private String status;
    private int progress;
    private String firebaseId;
    private String syncStatus;
    private long createdAt;
    private long updatedAt;
    private long deletedAt;
    private List<Task> tasks;

    public Project(int id, String title, int members, String status, int progress) {
        this(
                id,
                -1,
                null,
                title,
                members,
                status,
                progress,
                null,
                SyncStatus.PENDING,
                0L,
                0L,
                0L
        );
    }

    public Project(int id, String title, int members, String status, int progress,
                   String firebaseId, String syncStatus, long createdAt, long updatedAt) {
        this(
                id,
                -1,
                null,
                title,
                members,
                status,
                progress,
                firebaseId,
                syncStatus,
                createdAt,
                updatedAt,
                0L
        );
    }

    public Project(
            int id,
            int userId,
            String stableId,
            String title,
            int members,
            String status,
            int progress,
            String firebaseId,
            String syncStatus,
            long createdAt,
            long updatedAt,
            long deletedAt
    ) {
        this.id = id;
        this.userId = userId;
        this.stableId = stableId;
        this.title = title;
        this.members = members;
        this.status = ProjectStatus.normalize(status);
        this.progress = progress;
        this.firebaseId = firebaseId;
        this.syncStatus = SyncStatus.normalize(syncStatus);
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
        this.deletedAt = deletedAt;
        this.tasks = new ArrayList<>();
    }

    public Project(String title, int members, String status, int progress) {
        this(0, title, members, status, progress, null,
                SyncStatus.PENDING, 0L, 0L);
    }

    public int getId() { return id; }
    public int getUserId() { return userId; }
    public String getStableId() { return stableId; }
    public String getTitle() { return title; }
    public int getMembers() { return members; }
    public String getStatus() { return status; }
    public int getProgress() { return progress; }
    public String getFirebaseId() { return firebaseId; }
    public String getSyncStatus() { return syncStatus; }
    public long getCreatedAt() { return createdAt; }
    public long getUpdatedAt() { return updatedAt; }
    public long getDeletedAt() { return deletedAt; }
    public boolean isDeleted() { return deletedAt > 0L; }
    public List<Task> getTasks() { return tasks; }

    public void setId(int id) { this.id = id; }
    public void setUserId(int userId) { this.userId = userId; }
    public void setStableId(String stableId) { this.stableId = stableId; }
    public void setTitle(String title) { this.title = title; }
    public void setMembers(int members) { this.members = members; }
    public void setStatus(String status) {
        this.status = ProjectStatus.normalize(status);
    }
    public void setProgress(int progress) { this.progress = progress; }
    public void setFirebaseId(String firebaseId) { this.firebaseId = firebaseId; }
    public void setSyncStatus(String syncStatus) {
        this.syncStatus = SyncStatus.normalize(syncStatus);
    }
    public void setCreatedAt(long createdAt) { this.createdAt = createdAt; }
    public void setUpdatedAt(long updatedAt) { this.updatedAt = updatedAt; }
    public void setDeletedAt(long deletedAt) { this.deletedAt = Math.max(0L, deletedAt); }

    public void addTask(Task task) {
        this.tasks.add(task);
    }

    @Override
    public String toString() {
        return title;
    }
}

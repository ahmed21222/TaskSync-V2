package com.example.tasksyncprojectmanagementapp;

import com.example.tasksyncprojectmanagementapp.domain.SyncStatus;
import com.example.tasksyncprojectmanagementapp.domain.TaskPriority;
import com.example.tasksyncprojectmanagementapp.domain.TaskStatus;

public class Task {
    private int id;
    private int userId;
    private String stableId;
    private String title;
    private int projectId;
    private String projectStableId;
    private String projectTitle;
    private String squad;
    private String status;
    private String dueDate;
    private String priority;
    private String assignee;
    private String firebaseId;
    private String syncStatus;
    private long createdAt;
    private long updatedAt;
    private long deletedAt;

    public Task(int id, String title, String projectTitle, String squad, String status, String dueDate, String priority, String assignee) {
        this(id, -1, title, projectTitle, squad, status, dueDate, priority, assignee,
                null, SyncStatus.PENDING, 0L, 0L);
    }

    public Task(int id, int projectId, String title, String projectTitle, String squad,
                String status, String dueDate, String priority, String assignee,
                String firebaseId, String syncStatus, long createdAt, long updatedAt) {
        this(
                id,
                -1,
                null,
                projectId,
                null,
                title,
                projectTitle,
                squad,
                status,
                dueDate,
                priority,
                assignee,
                firebaseId,
                syncStatus,
                createdAt,
                updatedAt,
                0L
        );
    }

    public Task(
            int id,
            int userId,
            String stableId,
            int projectId,
            String projectStableId,
            String title,
            String projectTitle,
            String squad,
            String status,
            String dueDate,
            String priority,
            String assignee,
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
        this.projectId = projectId;
        this.projectStableId = projectStableId;
        this.projectTitle = projectTitle;
        this.squad = squad;
        this.status = TaskStatus.normalize(status);
        this.dueDate = dueDate;
        this.priority = TaskPriority.normalize(priority);
        this.assignee = assignee;
        this.firebaseId = firebaseId;
        this.syncStatus = SyncStatus.normalize(syncStatus);
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
        this.deletedAt = deletedAt;
    }

    public Task(String title, String projectTitle, String squad, String status, String dueDate, String priority, String assignee) {
        this(0, -1, title, projectTitle, squad, status, dueDate, priority, assignee,
                null, SyncStatus.PENDING, 0L, 0L);
    }

    public Task(String title, int projectId, String projectTitle, String squad,
                String status, String dueDate, String priority, String assignee) {
        this(0, projectId, title, projectTitle, squad, status, dueDate, priority, assignee,
                null, SyncStatus.PENDING, 0L, 0L);
    }

    public int getId() { return id; }
    public int getUserId() { return userId; }
    public String getStableId() { return stableId; }
    public String getTitle() { return title; }
    public int getProjectId() { return projectId; }
    public String getProjectStableId() { return projectStableId; }
    public String getProjectTitle() { return projectTitle; }
    public String getSquad() { return squad; }
    public String getStatus() { return status; }
    public String getDueDate() { return dueDate; }
    public String getPriority() { return priority; }
    public String getAssignee() { return assignee; }
    public String getFirebaseId() { return firebaseId; }
    public String getSyncStatus() { return syncStatus; }
    public long getCreatedAt() { return createdAt; }
    public long getUpdatedAt() { return updatedAt; }
    public long getDeletedAt() { return deletedAt; }
    public boolean isDeleted() { return deletedAt > 0L; }

    public void setId(int id) { this.id = id; }
    public void setUserId(int userId) { this.userId = userId; }
    public void setStableId(String stableId) { this.stableId = stableId; }
    public void setTitle(String title) { this.title = title; }
    public void setProjectId(int projectId) { this.projectId = projectId; }
    public void setProjectStableId(String projectStableId) {
        this.projectStableId = projectStableId;
    }
    public void setProjectTitle(String projectTitle) { this.projectTitle = projectTitle; }
    public void setSquad(String squad) { this.squad = squad; }
    public void setStatus(String status) {
        this.status = TaskStatus.normalize(status);
    }
    public void setDueDate(String dueDate) { this.dueDate = dueDate; }
    public void setPriority(String priority) {
        this.priority = TaskPriority.normalize(priority);
    }
    public void setAssignee(String assignee) { this.assignee = assignee; }
    public void setFirebaseId(String firebaseId) { this.firebaseId = firebaseId; }
    public void setSyncStatus(String syncStatus) {
        this.syncStatus = SyncStatus.normalize(syncStatus);
    }
    public void setCreatedAt(long createdAt) { this.createdAt = createdAt; }
    public void setUpdatedAt(long updatedAt) { this.updatedAt = updatedAt; }
    public void setDeletedAt(long deletedAt) { this.deletedAt = Math.max(0L, deletedAt); }
}

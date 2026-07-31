package com.example.tasksyncprojectmanagementapp;

import android.content.Context;

import androidx.annotation.StringRes;

import com.example.tasksyncprojectmanagementapp.domain.ProjectStatus;
import com.example.tasksyncprojectmanagementapp.domain.TaskPriority;
import com.example.tasksyncprojectmanagementapp.domain.TaskStatus;

/**
 * Maps locale-independent stored values to localized UI labels and spinner
 * positions. Translated labels are never written to SQLite or Firestore.
 */
public final class StatusDisplay {

    private StatusDisplay() {
    }

    public static String projectLabel(Context context, String value) {
        return context.getString(projectLabelResource(value));
    }

    public static String taskLabel(Context context, String value) {
        return context.getString(taskLabelResource(value));
    }

    public static String priorityLabel(Context context, String value) {
        return context.getString(priorityLabelResource(value));
    }

    @StringRes
    public static int projectLabelResource(String value) {
        switch (ProjectStatus.normalize(value)) {
            case ProjectStatus.AT_RISK:
                return R.string.status_project_at_risk;
            case ProjectStatus.COMPLETED:
                return R.string.status_project_completed;
            case ProjectStatus.ARCHIVED:
                return R.string.status_project_archived;
            case ProjectStatus.ACTIVE:
            default:
                return R.string.status_project_active;
        }
    }

    @StringRes
    public static int taskLabelResource(String value) {
        switch (TaskStatus.normalize(value)) {
            case TaskStatus.IN_PROGRESS:
                return R.string.status_task_in_progress;
            case TaskStatus.COMPLETED:
                return R.string.status_task_completed;
            case TaskStatus.OVERDUE:
                return R.string.status_task_overdue;
            case TaskStatus.PENDING:
            default:
                return R.string.status_task_pending;
        }
    }

    @StringRes
    public static int priorityLabelResource(String value) {
        switch (TaskPriority.normalize(value)) {
            case TaskPriority.HIGH:
                return R.string.priority_high_label;
            case TaskPriority.MEDIUM:
                return R.string.priority_medium_label;
            case TaskPriority.LOW:
            default:
                return R.string.priority_low_label;
        }
    }

    public static int projectPosition(String value) {
        switch (ProjectStatus.normalize(value)) {
            case ProjectStatus.AT_RISK:
                return 1;
            case ProjectStatus.COMPLETED:
                return 2;
            case ProjectStatus.ARCHIVED:
                return 3;
            case ProjectStatus.ACTIVE:
            default:
                return 0;
        }
    }

    public static String projectValueAt(int position) {
        switch (position) {
            case 1:
                return ProjectStatus.AT_RISK;
            case 2:
                return ProjectStatus.COMPLETED;
            case 3:
                return ProjectStatus.ARCHIVED;
            case 0:
            default:
                return ProjectStatus.ACTIVE;
        }
    }

    public static int taskPosition(String value) {
        switch (TaskStatus.normalize(value)) {
            case TaskStatus.IN_PROGRESS:
                return 1;
            case TaskStatus.COMPLETED:
                return 2;
            case TaskStatus.OVERDUE:
                return 3;
            case TaskStatus.PENDING:
            default:
                return 0;
        }
    }

    public static String taskValueAt(int position) {
        switch (position) {
            case 1:
                return TaskStatus.IN_PROGRESS;
            case 2:
                return TaskStatus.COMPLETED;
            case 3:
                return TaskStatus.OVERDUE;
            case 0:
            default:
                return TaskStatus.PENDING;
        }
    }

    public static int priorityPosition(String value) {
        switch (TaskPriority.normalize(value)) {
            case TaskPriority.MEDIUM:
                return 1;
            case TaskPriority.LOW:
                return 2;
            case TaskPriority.HIGH:
            default:
                return 0;
        }
    }

    public static String priorityValueAt(int position) {
        switch (position) {
            case 1:
                return TaskPriority.MEDIUM;
            case 2:
                return TaskPriority.LOW;
            case 0:
            default:
                return TaskPriority.HIGH;
        }
    }
}

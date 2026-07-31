package com.example.tasksyncprojectmanagementapp.domain;

import java.util.Objects;

public final class ProjectProgressCalculator {

    private ProjectProgressCalculator() {
    }

    public static Result calculate(
            Iterable<String> taskStatuses,
            String currentProjectStatus
    ) {
        Objects.requireNonNull(taskStatuses, "taskStatuses");
        int total = 0;
        int completed = 0;
        for (String taskStatus : taskStatuses) {
            if (total == Integer.MAX_VALUE) {
                throw new IllegalArgumentException("task count exceeds supported range");
            }
            total++;
            if (TaskStatus.isCompleted(taskStatus)) {
                completed++;
            }
        }
        return calculate(total, completed, currentProjectStatus);
    }

    public static Result calculate(
            int totalTasks,
            int completedTasks,
            String currentProjectStatus
    ) {
        if (totalTasks < 0) {
            throw new IllegalArgumentException("totalTasks must not be negative");
        }
        if (completedTasks < 0 || completedTasks > totalTasks) {
            throw new IllegalArgumentException(
                    "completedTasks must be between 0 and totalTasks"
            );
        }

        String currentStatus = ProjectStatus.normalize(currentProjectStatus);
        int progress = totalTasks == 0
                ? 0
                : (int) Math.round((completedTasks * 100.0d) / totalTasks);

        String resultingStatus;
        if (ProjectStatus.ARCHIVED.equals(currentStatus)) {
            // Archiving is an explicit user lifecycle choice and is never undone automatically.
            resultingStatus = ProjectStatus.ARCHIVED;
        } else if (totalTasks > 0 && completedTasks == totalTasks) {
            resultingStatus = ProjectStatus.COMPLETED;
        } else if (ProjectStatus.COMPLETED.equals(currentStatus)) {
            // Reopening or adding an incomplete task reopens a previously completed project.
            resultingStatus = ProjectStatus.ACTIVE;
        } else {
            // In particular, an explicit at-risk status is preserved while work remains.
            resultingStatus = currentStatus;
        }

        return new Result(totalTasks, completedTasks, progress, resultingStatus);
    }

    public static final class Result {
        private final int totalTasks;
        private final int completedTasks;
        private final int progress;
        private final String status;

        Result(int totalTasks, int completedTasks, int progress, String status) {
            this.totalTasks = totalTasks;
            this.completedTasks = completedTasks;
            this.progress = ValidationUtils.requireProgress(progress);
            this.status = ProjectStatus.requireKnown(status);
        }

        public int getTotalTasks() {
            return totalTasks;
        }

        public int getCompletedTasks() {
            return completedTasks;
        }

        public int getProgress() {
            return progress;
        }

        public String getStatus() {
            return status;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof Result)) {
                return false;
            }
            Result that = (Result) other;
            return totalTasks == that.totalTasks
                    && completedTasks == that.completedTasks
                    && progress == that.progress
                    && status.equals(that.status);
        }

        @Override
        public int hashCode() {
            return Objects.hash(totalTasks, completedTasks, progress, status);
        }

        @Override
        public String toString() {
            return "Result{"
                    + "totalTasks=" + totalTasks
                    + ", completedTasks=" + completedTasks
                    + ", progress=" + progress
                    + ", status='" + status + '\''
                    + '}';
        }
    }
}

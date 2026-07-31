package com.example.tasksyncprojectmanagementapp;

public class CalendarDay {

    private final int dayNumber;
    private final String dateKey;
    private final int taskCount;
    private final boolean today;
    private final boolean overdue;
    private final boolean highPriority;

    public CalendarDay(int dayNumber, String dateKey, int taskCount,
                       boolean today, boolean overdue, boolean highPriority) {
        this.dayNumber = dayNumber;
        this.dateKey = dateKey;
        this.taskCount = taskCount;
        this.today = today;
        this.overdue = overdue;
        this.highPriority = highPriority;
    }

    public static CalendarDay empty() {
        return new CalendarDay(0, null, 0, false, false, false);
    }

    public int getDayNumber() {
        return dayNumber;
    }

    public String getDateKey() {
        return dateKey;
    }

    public int getTaskCount() {
        return taskCount;
    }

    public boolean isToday() {
        return today;
    }

    public boolean hasOverdueTask() {
        return overdue;
    }

    public boolean hasHighPriorityTask() {
        return highPriority;
    }

    public boolean hasDate() {
        return dateKey != null;
    }
}

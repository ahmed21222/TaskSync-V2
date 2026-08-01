package com.example.tasksyncprojectmanagementapp;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;





public final class TaskScheduleReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) {
            return;
        }
        String action = intent.getAction();
        if (Intent.ACTION_TIMEZONE_CHANGED.equals(action)
                || Intent.ACTION_TIME_CHANGED.equals(action)) {
            TaskNotificationScheduler.reschedule(context);
        }
    }
}

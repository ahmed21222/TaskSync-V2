package com.example.tasksyncprojectmanagementapp;

import android.app.Application;

import androidx.core.os.LocaleListCompat;
import androidx.appcompat.app.AppCompatDelegate;

import com.example.tasksyncprojectmanagementapp.sync.SyncScheduler;

public class TaskSyncApplication extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        boolean darkModeEnabled = new SessionManager(this).isDarkModeEnabled();
        AppearanceMode.apply(this, darkModeEnabled);
        String language = new SessionManager(this).getLanguage();
        AppCompatDelegate.setApplicationLocales(
                LocaleListCompat.forLanguageTags(language)
        );
        SyncScheduler.scheduleForCurrentUser(this);
        TaskNotificationScheduler.reschedule(this);
    }
}

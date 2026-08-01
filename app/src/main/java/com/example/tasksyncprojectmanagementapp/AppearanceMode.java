package com.example.tasksyncprojectmanagementapp;

import android.app.UiModeManager;
import android.content.Context;
import android.os.Build;

import androidx.appcompat.app.AppCompatDelegate;


final class AppearanceMode {

    private AppearanceMode() {
    }

    static void apply(Context context, boolean darkModeEnabled) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            UiModeManager manager = context.getSystemService(UiModeManager.class);
            if (manager != null) {
                manager.setApplicationNightMode(darkModeEnabled
                        ? UiModeManager.MODE_NIGHT_YES
                        : UiModeManager.MODE_NIGHT_NO);
            }
            return;
        }
        AppCompatDelegate.setDefaultNightMode(darkModeEnabled
                ? AppCompatDelegate.MODE_NIGHT_YES
                : AppCompatDelegate.MODE_NIGHT_NO);
    }
}

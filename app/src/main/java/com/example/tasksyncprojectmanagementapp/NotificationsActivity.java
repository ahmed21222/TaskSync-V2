package com.example.tasksyncprojectmanagementapp;

import android.Manifest;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.widget.ImageButton;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.SwitchCompat;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.core.content.ContextCompat;

public class NotificationsActivity extends AppCompatActivity {

    private SessionManager sessionManager;
    private SwitchCompat swMobile;
    private ActivityResultLauncher<String> notificationPermissionLauncher;
    private boolean updatingSwitch;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_notifications);

        sessionManager = new SessionManager(this);
        notificationPermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestPermission(),
                granted -> {
                    setMobileSwitchChecked(granted);
                    sessionManager.setMobileNotificationsEnabled(granted);
                    if (granted) {
                        TaskNotificationScheduler.schedule(this);
                    }
                }
        );

        ImageButton btnBack = findViewById(R.id.btnBack);
        swMobile = findViewById(R.id.swMobile);

        boolean notificationsEnabled = sessionManager.areMobileNotificationsEnabled();
        if (notificationsEnabled && !hasNotificationPermission()) {
            sessionManager.setMobileNotificationsEnabled(false);
            notificationsEnabled = false;
        }
        setMobileSwitchChecked(notificationsEnabled);

        swMobile.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (updatingSwitch) {
                return;
            }
            if (isChecked && !hasNotificationPermission()) {
                setMobileSwitchChecked(false);
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
                return;
            }
            sessionManager.setMobileNotificationsEnabled(isChecked);
            if (isChecked) {
                TaskNotificationScheduler.schedule(this);
            }
        });
        btnBack.setOnClickListener(v -> finish());
    }

    private boolean hasNotificationPermission() {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
                || ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED;
    }

    private void setMobileSwitchChecked(boolean checked) {
        updatingSwitch = true;
        swMobile.setChecked(checked);
        updatingSwitch = false;
    }
}

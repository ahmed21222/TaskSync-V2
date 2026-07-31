package com.example.tasksyncprojectmanagementapp;

import android.Manifest;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import com.example.tasksyncprojectmanagementapp.data.local.AppDatabaseHelper;
import com.example.tasksyncprojectmanagementapp.data.local.ProjectDao;
import com.example.tasksyncprojectmanagementapp.data.local.SyncMetadataDao;
import com.example.tasksyncprojectmanagementapp.data.local.TaskDao;
import com.example.tasksyncprojectmanagementapp.domain.ValidationUtils;
import com.example.tasksyncprojectmanagementapp.domain.TaskNotificationPolicy;
import com.example.tasksyncprojectmanagementapp.domain.TaskStatus;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class TaskReminderWorker extends Worker {

    private static final String CHANNEL_ID = "task_deadline_reminders";
    public TaskReminderWorker(
            @NonNull Context appContext,
            @NonNull WorkerParameters workerParams
    ) {
        super(appContext, workerParams);
    }

    @NonNull
    @Override
    public Result doWork() {
        synchronized (TaskNotificationScheduler.NOTIFICATION_LOCK) {
            return reconcileNotifications();
        }
    }

    private Result reconcileNotifications() {
        Context context = getApplicationContext();
        SessionManager session = new SessionManager(context);
        int localUserId = session.getUserId();
        String firebaseUid = session.getFirebaseUid();
        String expectedUid = getInputData().getString(
                TaskNotificationScheduler.INPUT_EXPECTED_FIREBASE_UID
        );

        if (!session.isLoggedIn()
                || localUserId == -1
                || !ValidationUtils.isValidStableId(firebaseUid)
                || expectedUid == null
                || !firebaseUid.equals(expectedUid)) {
            return Result.success();
        }
        if (!session.areMobileNotificationsEnabled()) {
            TaskNotificationScheduler.cancel(context);
            return Result.success();
        }

        final List<Task> tasks;
        try (AppDatabaseHelper database = new AppDatabaseHelper(context)) {
            SyncMetadataDao syncMetadataDao = new SyncMetadataDao(database);
            ProjectDao projectDao = new ProjectDao(database, syncMetadataDao);
            TaskDao taskDao = new TaskDao(database, projectDao, syncMetadataDao);
            tasks = taskDao.getUserTasksIncludingDeleted(localUserId);
        } catch (RuntimeException databaseFailure) {
            return Result.retry();
        }

        createNotificationChannel(context);
        NotificationManagerCompat notificationManager =
                NotificationManagerCompat.from(context);
        SharedPreferences history = TaskNotificationScheduler.history(context);
        boolean canPostNotifications = hasPostNotificationsPermission(context)
                && notificationManager.areNotificationsEnabled();
        String today = new SimpleDateFormat("yyyy-MM-dd", Locale.US)
                .format(new Date());
        Set<String> encounteredHistoryKeys = new HashSet<>();

        for (Task task : tasks) {
            String taskStableId = task.getStableId();
            if (!ValidationUtils.isValidStableId(taskStableId)) {
                TaskNotificationScheduler.cancelTaskNotification(
                        context,
                        firebaseUid,
                        taskStableId,
                        task.getId()
                );
                continue;
            }

            String historyKey = TaskNotificationScheduler.historyKey(
                    firebaseUid,
                    taskStableId
            );
            encounteredHistoryKeys.add(historyKey);
            TaskNotificationPolicy.Decision decision =
                    TaskNotificationPolicy.decide(
                            task.getDueDate(),
                            task.getStatus(),
                            task.getDeletedAt(),
                            today
                    );

            if (decision == TaskNotificationPolicy.Decision.NONE) {
                TaskNotificationScheduler.cancelTaskNotification(
                        context,
                        firebaseUid,
                        taskStableId,
                        task.getId()
                );
                continue;
            }
            if (!canPostNotifications) {
                continue;
            }

            String fingerprint = TaskNotificationPolicy.fingerprint(
                    firebaseUid,
                    taskStableId,
                    task.getDueDate(),
                    TaskStatus.normalize(task.getStatus()),
                    task.getUpdatedAt(),
                    decision
            );
            if (fingerprint.equals(history.getString(historyKey, null))) {
                continue;
            }

            int notificationId = TaskNotificationPolicy.stableNotificationId(
                    firebaseUid,
                    taskStableId
            );
            PendingIntent pendingIntent = createContentIntent(
                    context,
                    notificationId
            );
            String content = notificationContent(context, task);
            NotificationCompat.Builder notification =
                    new NotificationCompat.Builder(context, CHANNEL_ID)
                            .setSmallIcon(android.R.drawable.ic_dialog_info)
                            .setColor(ContextCompat.getColor(context, R.color.primary))
                            .setContentTitle(context.getString(titleResource(decision)))
                            .setContentText(content)
                            .setStyle(new NotificationCompat.BigTextStyle().bigText(content))
                            .setCategory(NotificationCompat.CATEGORY_REMINDER)
                            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                            .setAutoCancel(true)
                            .setContentIntent(pendingIntent);

            try {
                notificationManager.notify(notificationId, notification.build());
                history.edit().putString(historyKey, fingerprint).apply();
            } catch (SecurityException permissionChangedDuringWork) {
                // Do not store the fingerprint; a later permission grant can retry this reminder.
            }
        }

        TaskNotificationScheduler.cancelMissingTaskNotifications(
                context,
                firebaseUid,
                encounteredHistoryKeys
        );
        return Result.success();
    }

    private PendingIntent createContentIntent(Context context, int notificationId) {
        Intent intent = new Intent(context, CalendarActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(
                context,
                notificationId,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
    }

    private String notificationContent(Context context, Task task) {
        String title = hasText(task.getTitle())
                ? task.getTitle().trim()
                : context.getString(R.string.notification_untitled_task);
        if (!hasText(task.getProjectTitle())) {
            return context.getString(
                    R.string.notification_task_without_project_content,
                    title
            );
        }
        return context.getString(
                R.string.notification_task_content,
                title,
                task.getProjectTitle().trim()
        );
    }

    private int titleResource(TaskNotificationPolicy.Decision decision) {
        switch (decision) {
            case TODAY:
                return R.string.notification_task_due_today_title;
            case TOMORROW:
                return R.string.notification_task_due_tomorrow_title;
            case OVERDUE:
                return R.string.notification_task_overdue_title;
            case NONE:
            default:
                throw new IllegalArgumentException(
                        "A suppressed task has no notification title"
                );
        }
    }

    private void createNotificationChannel(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.task_reminder_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT
        );
        channel.setDescription(
                context.getString(R.string.task_reminder_channel_description)
        );
        NotificationManager manager =
                context.getSystemService(NotificationManager.class);
        if (manager != null) {
            manager.createNotificationChannel(channel);
        }
    }

    private boolean hasPostNotificationsPermission(Context context) {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
                || ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }
}

package com.example.tasksyncprojectmanagementapp;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import androidx.core.app.NotificationManagerCompat;
import androidx.work.BackoffPolicy;
import androidx.work.Data;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.ExistingWorkPolicy;
import androidx.work.OneTimeWorkRequest;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;

import com.example.tasksyncprojectmanagementapp.data.local.AppDatabaseHelper;
import com.example.tasksyncprojectmanagementapp.data.local.ProjectDao;
import com.example.tasksyncprojectmanagementapp.data.local.SyncMetadataDao;
import com.example.tasksyncprojectmanagementapp.data.local.TaskDao;
import com.example.tasksyncprojectmanagementapp.domain.ValidationUtils;
import com.example.tasksyncprojectmanagementapp.domain.TaskNotificationPolicy;

import java.nio.charset.StandardCharsets;
import java.util.Calendar;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

public final class TaskNotificationScheduler {

    static final String INPUT_EXPECTED_FIREBASE_UID = "expected_firebase_uid";
    static final String HISTORY_PREFERENCES = "TaskNotificationHistory";
    static final Object NOTIFICATION_LOCK = new Object();

    private static final String PERIODIC_WORK_NAME = "tasksync-daily-task-reminders";
    private static final String IMMEDIATE_WORK_NAME =
            "tasksync-immediate-task-reminder-check";
    private static final String HISTORY_PREFIX = "task-fingerprint-v2:";
    private static final int LEGACY_NOTIFICATION_ID_OFFSET = 10_000;
    private static final long RETRY_BACKOFF_SECONDS = 30L;

    private TaskNotificationScheduler() {
    }

    /**
     * Enables the daily reminder and performs one immediate state reconciliation.
     */
    public static void schedule(Context context) {
        Context appContext = context.getApplicationContext();
        SessionManager session = new SessionManager(appContext);
        if (!canSchedule(session)) {
            cancel(appContext);
            return;
        }

        enqueueImmediate(appContext, session.getFirebaseUid());
        enqueuePeriodic(
                appContext,
                session.getFirebaseUid(),
                ExistingPeriodicWorkPolicy.UPDATE
        );
    }

    /**
     * Recalculates the delay to 08:00 in the device's current local time zone.
     *
     * <p>Call this on app start and after a known time-zone change. Existing notification history
     * is retained, so the immediate reconciliation remains idempotent.</p>
     */
    public static void reschedule(Context context) {
        Context appContext = context.getApplicationContext();
        SessionManager session = new SessionManager(appContext);
        if (!canSchedule(session)) {
            cancel(appContext);
            return;
        }

        enqueueImmediate(appContext, session.getFirebaseUid());
        enqueuePeriodic(
                appContext,
                session.getFirebaseUid(),
                ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE
        );
    }

    /**
     * Enqueues a unique immediate recheck after a task mutation.
     */
    public static void requestImmediateCheck(Context context) {
        Context appContext = context.getApplicationContext();
        SessionManager session = new SessionManager(appContext);
        if (!canSchedule(session)) {
            return;
        }
        enqueueImmediate(appContext, session.getFirebaseUid());
    }

    /**
     * Cancels reminder work, posted reminders, and fingerprint history for the current user.
     */
    public static void cancel(Context context) {
        Context appContext = context.getApplicationContext();
        SessionManager session = new SessionManager(appContext);
        cancelForUser(appContext, session.getUserId(), session.getFirebaseUid());
    }

    static void cancelForUser(
            Context context,
            int localUserId,
            String firebaseUid
    ) {
        Context appContext = context.getApplicationContext();
        cancelWork(appContext);
        synchronized (NOTIFICATION_LOCK) {
            cancelCurrentUserNotifications(appContext, localUserId, firebaseUid);
        }
    }

    static SharedPreferences history(Context context) {
        return context.getApplicationContext().getSharedPreferences(
                HISTORY_PREFERENCES,
                Context.MODE_PRIVATE
        );
    }

    static String historyKey(String firebaseUid, String taskStableId) {
        String uid = ValidationUtils.requireStableId(firebaseUid);
        String taskId = ValidationUtils.requireStableId(taskStableId);
        return historyPrefix(uid) + encode(taskId);
    }

    static void cancelTaskNotification(
            Context context,
            String firebaseUid,
            String taskStableId,
            int legacyLocalTaskId
    ) {
        if (!ValidationUtils.isValidStableId(firebaseUid)
                || !ValidationUtils.isValidStableId(taskStableId)) {
            cancelLegacyNotification(context, legacyLocalTaskId);
            return;
        }

        NotificationManagerCompat manager = NotificationManagerCompat.from(context);
        manager.cancel(TaskNotificationPolicy.stableNotificationId(
                firebaseUid,
                taskStableId
        ));
        cancelLegacyNotification(context, legacyLocalTaskId);
        history(context).edit()
                .remove(historyKey(firebaseUid, taskStableId))
                .apply();
    }

    static void cancelMissingTaskNotifications(
            Context context,
            String firebaseUid,
            Set<String> encounteredHistoryKeys
    ) {
        if (!ValidationUtils.isValidStableId(firebaseUid)) {
            return;
        }
        Set<String> encountered = encounteredHistoryKeys == null
                ? new HashSet<>()
                : encounteredHistoryKeys;
        SharedPreferences preferences = history(context);
        String prefix = historyPrefix(firebaseUid);
        SharedPreferences.Editor editor = preferences.edit();
        NotificationManagerCompat manager = NotificationManagerCompat.from(context);

        for (String key : preferences.getAll().keySet()) {
            if (!key.startsWith(prefix) || encountered.contains(key)) {
                continue;
            }
            String taskStableId = decode(key.substring(prefix.length()));
            if (ValidationUtils.isValidStableId(taskStableId)) {
                manager.cancel(TaskNotificationPolicy.stableNotificationId(
                        firebaseUid,
                        taskStableId
                ));
            }
            editor.remove(key);
        }
        editor.apply();
    }

    private static void enqueueImmediate(Context context, String firebaseUid) {
        OneTimeWorkRequest immediateCheck =
                new OneTimeWorkRequest.Builder(TaskReminderWorker.class)
                        .setInputData(identityData(firebaseUid))
                        .setBackoffCriteria(
                                BackoffPolicy.EXPONENTIAL,
                                RETRY_BACKOFF_SECONDS,
                                TimeUnit.SECONDS
                        )
                        .build();
        WorkManager.getInstance(context).enqueueUniqueWork(
                IMMEDIATE_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                immediateCheck
        );
    }

    private static void enqueuePeriodic(
            Context context,
            String firebaseUid,
            ExistingPeriodicWorkPolicy workPolicy
    ) {
        PeriodicWorkRequest dailyCheck =
                new PeriodicWorkRequest.Builder(
                        TaskReminderWorker.class,
                        24L,
                        TimeUnit.HOURS
                )
                        .setInputData(identityData(firebaseUid))
                        .setInitialDelay(
                                delayUntilNextLocalEight(),
                                TimeUnit.MILLISECONDS
                        )
                        .setBackoffCriteria(
                                BackoffPolicy.EXPONENTIAL,
                                RETRY_BACKOFF_SECONDS,
                                TimeUnit.SECONDS
                        )
                        .build();
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                PERIODIC_WORK_NAME,
                workPolicy,
                dailyCheck
        );
    }

    private static void cancelWork(Context context) {
        WorkManager workManager = WorkManager.getInstance(context);
        workManager.cancelUniqueWork(PERIODIC_WORK_NAME);
        workManager.cancelUniqueWork(IMMEDIATE_WORK_NAME);
    }

    private static void cancelCurrentUserNotifications(
            Context context,
            int localUserId,
            String firebaseUid
    ) {
        if (!ValidationUtils.isValidStableId(firebaseUid)) {
            return;
        }

        NotificationManagerCompat manager = NotificationManagerCompat.from(context);
        Set<String> cancelledStableIds = new HashSet<>();
        if (localUserId != -1) {
            try (AppDatabaseHelper database = new AppDatabaseHelper(context)) {
                SyncMetadataDao syncMetadataDao = new SyncMetadataDao(database);
                ProjectDao projectDao = new ProjectDao(database, syncMetadataDao);
                TaskDao taskDao = new TaskDao(database, projectDao, syncMetadataDao);
                List<Task> tasks = taskDao.getUserTasksIncludingDeleted(localUserId);
                for (Task task : tasks) {
                    String stableId = task.getStableId();
                    if (ValidationUtils.isValidStableId(stableId)
                            && cancelledStableIds.add(stableId)) {
                        manager.cancel(TaskNotificationPolicy.stableNotificationId(
                                firebaseUid,
                                stableId
                        ));
                    }
                    cancelLegacyNotification(context, task.getId());
                }
            } catch (RuntimeException ignored) {
                // History below still contains enough information to cancel stable notifications.
            }
        }

        SharedPreferences preferences = history(context);
        String prefix = historyPrefix(firebaseUid);
        SharedPreferences.Editor editor = preferences.edit();
        Map<String, ?> entries = preferences.getAll();
        for (String key : entries.keySet()) {
            if (!key.startsWith(prefix)) {
                continue;
            }
            String stableId = decode(key.substring(prefix.length()));
            if (ValidationUtils.isValidStableId(stableId)
                    && cancelledStableIds.add(stableId)) {
                manager.cancel(TaskNotificationPolicy.stableNotificationId(
                        firebaseUid,
                        stableId
                ));
            }
            editor.remove(key);
        }
        editor.apply();
    }

    private static void cancelLegacyNotification(Context context, int localTaskId) {
        if (localTaskId > 0) {
            NotificationManagerCompat.from(context).cancel(
                    LEGACY_NOTIFICATION_ID_OFFSET + localTaskId
            );
        }
    }

    private static boolean canSchedule(SessionManager session) {
        return session.isLoggedIn()
                && session.areMobileNotificationsEnabled()
                && session.getUserId() != -1
                && ValidationUtils.isValidStableId(session.getFirebaseUid());
    }

    private static Data identityData(String firebaseUid) {
        return new Data.Builder()
                .putString(INPUT_EXPECTED_FIREBASE_UID, firebaseUid)
                .build();
    }

    private static String historyPrefix(String firebaseUid) {
        return HISTORY_PREFIX + encode(firebaseUid) + ':';
    }

    private static String encode(String value) {
        return Base64.encodeToString(
                value.getBytes(StandardCharsets.UTF_8),
                Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING
        );
    }

    private static String decode(String value) {
        try {
            byte[] decoded = Base64.decode(
                    value,
                    Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING
            );
            return new String(decoded, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException invalidBase64) {
            return "";
        }
    }

    private static long delayUntilNextLocalEight() {
        Calendar now = Calendar.getInstance();
        Calendar nextRun = (Calendar) now.clone();
        nextRun.set(Calendar.HOUR_OF_DAY, 8);
        nextRun.set(Calendar.MINUTE, 0);
        nextRun.set(Calendar.SECOND, 0);
        nextRun.set(Calendar.MILLISECOND, 0);
        if (!nextRun.after(now)) {
            nextRun.add(Calendar.DAY_OF_MONTH, 1);
        }
        return Math.max(0L, nextRun.getTimeInMillis() - now.getTimeInMillis());
    }
}

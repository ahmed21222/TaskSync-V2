package com.example.tasksyncprojectmanagementapp.sync;

import android.content.Context;

import androidx.work.BackoffPolicy;
import androidx.work.Constraints;
import androidx.work.Data;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;

import com.example.tasksyncprojectmanagementapp.SessionManager;

import java.util.concurrent.TimeUnit;

public final class SyncScheduler {

    static final String INPUT_LOCAL_USER_ID = "local_user_id";
    static final String INPUT_FIREBASE_UID = "firebase_uid";
    static final String OUTPUT_STATUS = "sync_status";
    static final String OUTPUT_UPLOADED = "uploaded_records";
    static final String OUTPUT_DOWNLOADED = "downloaded_records";
    static final String OUTPUT_FAILED = "failed_records";

    private static final String IMMEDIATE_PREFIX = "tasksync-immediate-sync-";
    private static final String PERIODIC_PREFIX = "tasksync-periodic-sync-";
    private static final String SYNC_TAG = "tasksync-sync";
    private static final long PERIODIC_INTERVAL_HOURS = 6L;
    private static final long INITIAL_BACKOFF_SECONDS = 30L;

    private SyncScheduler() {
    }

    public static void scheduleForCurrentUser(Context context) {
        Context appContext = context.getApplicationContext();
        SessionManager session = new SessionManager(appContext);
        int localUserId = session.getUserId();
        String uid = session.getFirebaseUid();
        if (!session.isLoggedIn()
                || localUserId == -1
                || uid == null
                || uid.trim().isEmpty()) {
            return;
        }
        schedulePeriodic(appContext, localUserId, uid);
        requestImmediate(appContext, localUserId, uid);
    }

    public static void requestImmediate(Context context) {
        Context appContext = context.getApplicationContext();
        SessionManager session = new SessionManager(appContext);
        if (!session.isLoggedIn()) {
            return;
        }
        requestImmediate(appContext, session.getUserId(), session.getFirebaseUid());
    }

    public static void requestImmediate(
            Context context,
            int localUserId,
            String uid
    ) {
        Context appContext = context.getApplicationContext();
        if (!isCurrentIdentity(appContext, localUserId, uid)) {
            return;
        }
        OneTimeWorkRequest request = new OneTimeWorkRequest.Builder(SyncWorker.class)
                .setInputData(identityData(localUserId, uid))
                .setConstraints(networkConstraints())
                .setBackoffCriteria(
                        BackoffPolicy.EXPONENTIAL,
                        INITIAL_BACKOFF_SECONDS,
                        TimeUnit.SECONDS
                )
                .addTag(SYNC_TAG)
                .build();
        WorkManager.getInstance(appContext)
                .enqueueUniqueWork(
                        immediateWorkName(uid),
                        ExistingWorkPolicy.KEEP,
                        request
                );
    }

    public static void schedulePeriodic(
            Context context,
            int localUserId,
            String uid
    ) {
        Context appContext = context.getApplicationContext();
        if (!isCurrentIdentity(appContext, localUserId, uid)) {
            return;
        }
        PeriodicWorkRequest request =
                new PeriodicWorkRequest.Builder(
                        SyncWorker.class,
                        PERIODIC_INTERVAL_HOURS,
                        TimeUnit.HOURS
                )
                        .setInputData(identityData(localUserId, uid))
                        .setConstraints(networkConstraints())
                        .setBackoffCriteria(
                                BackoffPolicy.EXPONENTIAL,
                                INITIAL_BACKOFF_SECONDS,
                                TimeUnit.SECONDS
                        )
                        .addTag(SYNC_TAG)
                        .build();
        WorkManager.getInstance(appContext)
                .enqueueUniquePeriodicWork(
                        periodicWorkName(uid),
                        ExistingPeriodicWorkPolicy.UPDATE,
                        request
                );
    }

    public static void cancelForUser(Context context, String uid) {
        if (uid == null || uid.trim().isEmpty()) {
            return;
        }
        WorkManager workManager =
                WorkManager.getInstance(context.getApplicationContext());
        workManager.cancelUniqueWork(immediateWorkName(uid));
        workManager.cancelUniqueWork(periodicWorkName(uid));
    }

    private static Constraints networkConstraints() {
        return new Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build();
    }

    private static Data identityData(int localUserId, String uid) {
        return new Data.Builder()
                .putInt(INPUT_LOCAL_USER_ID, localUserId)
                .putString(INPUT_FIREBASE_UID, uid)
                .build();
    }

    private static boolean validIdentity(int localUserId, String uid) {
        return localUserId != -1 && uid != null && !uid.trim().isEmpty();
    }

    private static boolean isCurrentIdentity(
            Context context,
            int localUserId,
            String uid
    ) {
        if (!validIdentity(localUserId, uid)) {
            return false;
        }
        SessionManager session = new SessionManager(context);
        return session.isLoggedIn()
                && session.getUserId() == localUserId
                && uid.equals(session.getFirebaseUid());
    }

    private static String immediateWorkName(String uid) {
        return IMMEDIATE_PREFIX + uid;
    }

    private static String periodicWorkName(String uid) {
        return PERIODIC_PREFIX + uid;
    }
}

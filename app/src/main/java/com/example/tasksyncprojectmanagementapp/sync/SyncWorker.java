package com.example.tasksyncprojectmanagementapp.sync;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.work.Data;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import com.example.tasksyncprojectmanagementapp.SessionManager;
import com.example.tasksyncprojectmanagementapp.TaskNotificationScheduler;
import com.example.tasksyncprojectmanagementapp.data.repository.SyncRepository;

public final class SyncWorker extends Worker {

    private static final int MAX_RETRY_ATTEMPTS = 5;

    public SyncWorker(
            @NonNull Context appContext,
            @NonNull WorkerParameters workerParams
    ) {
        super(appContext, workerParams);
    }

    @NonNull
    @Override
    public Result doWork() {
        int localUserId = getInputData().getInt(
                SyncScheduler.INPUT_LOCAL_USER_ID,
                -1
        );
        String expectedUid = getInputData().getString(
                SyncScheduler.INPUT_FIREBASE_UID
        );

        SessionManager session = new SessionManager(getApplicationContext());
        if (!session.isLoggedIn()
                || localUserId == -1
                || expectedUid == null
                || session.getUserId() != localUserId
                || !expectedUid.equals(session.getFirebaseUid())) {
            return Result.failure(output(SyncResult.authenticationRequired()));
        }

        SyncResult syncResult = SyncRepository
                .getInstance(getApplicationContext())
                .syncNow(localUserId, expectedUid);
        if (syncResult.getDownloadedRecords() > 0
                && session.isLoggedIn()
                && localUserId == session.getUserId()
                && expectedUid.equals(session.getFirebaseUid())) {
            // Remote completion, deletion, and rescheduling must update stable notifications
            // now, rather than leaving stale notices until the next daily worker run.
            TaskNotificationScheduler.requestImmediateCheck(getApplicationContext());
        }
        Data output = output(syncResult);

        switch (syncResult.getStatus()) {
            case SUCCESS:
                return Result.success(output);
            case AUTHENTICATION_REQUIRED:
                return Result.failure(output);
            case PARTIAL_SUCCESS:
            case OFFLINE:
            case FAILED:
            default:
                if (syncResult.shouldRetry()
                        && getRunAttemptCount() < MAX_RETRY_ATTEMPTS) {
                    return Result.retry();
                }
                return Result.failure(output);
        }
    }

    private Data output(SyncResult result) {
        return new Data.Builder()
                .putString(
                        SyncScheduler.OUTPUT_STATUS,
                        result.getStatus().name()
                )
                .putInt(
                        SyncScheduler.OUTPUT_UPLOADED,
                        result.getUploadedRecords()
                )
                .putInt(
                        SyncScheduler.OUTPUT_DOWNLOADED,
                        result.getDownloadedRecords()
                )
                .putInt(
                        SyncScheduler.OUTPUT_FAILED,
                        result.getFailedRecords()
                )
                .build();
    }
}

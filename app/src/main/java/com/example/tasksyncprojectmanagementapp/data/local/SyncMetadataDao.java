package com.example.tasksyncprojectmanagementapp.data.local;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import com.example.tasksyncprojectmanagementapp.PendingDeletion;
import com.example.tasksyncprojectmanagementapp.domain.DataUtils;
import com.example.tasksyncprojectmanagementapp.domain.SyncStatus;

import java.util.ArrayList;
import java.util.List;

/**
 * Durable deletion intents and sync-work metadata.
 */
public final class SyncMetadataDao {

    public static final String ENTITY_PROJECT = "project";
    public static final String ENTITY_TASK = "task";

    private final AppDatabaseHelper databaseHelper;

    public SyncMetadataDao(AppDatabaseHelper databaseHelper) {
        if (databaseHelper == null) {
            throw new IllegalArgumentException("databaseHelper is required");
        }
        this.databaseHelper = databaseHelper;
    }

    public boolean queueDeletion(
            String entityType,
            String stableId,
            String firebaseId,
            int userId,
            long deletedAt
    ) {
        return queueDeletion(
                databaseHelper.getWritableDatabase(),
                entityType,
                stableId,
                firebaseId,
                userId,
                deletedAt
        );
    }

    boolean queueDeletion(
            SQLiteDatabase database,
            String entityType,
            String stableId,
            String firebaseId,
            int userId,
            long deletedAt
    ) {
        if (!isEntityType(entityType) || !DataUtils.hasText(stableId)
                || userId <= 0 || deletedAt <= 0L || !userExists(database, userId)) {
            return false;
        }
        String safeStableId = stableId.trim();
        String safeFirebaseId = DataUtils.trimmed(firebaseId);
        ContentValues insertValues = new ContentValues();
        insertValues.put(DatabaseContract.SyncDeletions.ENTITY_TYPE, entityType);
        insertValues.put(DatabaseContract.SyncDeletions.STABLE_ID, safeStableId);
        if (safeFirebaseId.isEmpty()) {
            insertValues.putNull(DatabaseContract.SyncDeletions.FIREBASE_ID);
        } else {
            insertValues.put(DatabaseContract.SyncDeletions.FIREBASE_ID, safeFirebaseId);
        }
        insertValues.put(DatabaseContract.SyncDeletions.USER_ID, userId);
        insertValues.put(DatabaseContract.SyncDeletions.CREATED_AT, deletedAt);
        insertValues.put(DatabaseContract.SyncDeletions.UPDATED_AT, deletedAt);
        long inserted = database.insertWithOnConflict(
                DatabaseContract.SyncDeletions.TABLE,
                null,
                insertValues,
                SQLiteDatabase.CONFLICT_IGNORE
        );
        if (inserted != -1L) {
            return true;
        }

        ContentValues updateValues = new ContentValues();
        if (!safeFirebaseId.isEmpty()) {
            updateValues.put(DatabaseContract.SyncDeletions.FIREBASE_ID, safeFirebaseId);
        }
        updateValues.put(DatabaseContract.SyncDeletions.UPDATED_AT, deletedAt);
        return database.update(
                DatabaseContract.SyncDeletions.TABLE,
                updateValues,
                DatabaseContract.SyncDeletions.USER_ID + "=? AND " +
                        DatabaseContract.SyncDeletions.ENTITY_TYPE + "=? AND " +
                        DatabaseContract.SyncDeletions.STABLE_ID + "=? AND " +
                        DatabaseContract.SyncDeletions.UPDATED_AT + "<=?",
                new String[]{
                        String.valueOf(userId),
                        entityType,
                        safeStableId,
                        String.valueOf(deletedAt)
                }
        ) == 1;
    }

    public List<PendingDeletion> getPendingDeletions(int userId) {
        List<PendingDeletion> result = new ArrayList<>();
        if (userId <= 0) {
            return result;
        }
        try (Cursor cursor = databaseHelper.getReadableDatabase().query(
                DatabaseContract.SyncDeletions.TABLE,
                new String[]{
                        DatabaseContract.SyncDeletions.ID,
                        DatabaseContract.SyncDeletions.USER_ID,
                        DatabaseContract.SyncDeletions.ENTITY_TYPE,
                        DatabaseContract.SyncDeletions.STABLE_ID,
                        DatabaseContract.SyncDeletions.FIREBASE_ID,
                        DatabaseContract.SyncDeletions.CREATED_AT,
                        DatabaseContract.SyncDeletions.UPDATED_AT
                },
                DatabaseContract.SyncDeletions.USER_ID + "=?",
                new String[]{String.valueOf(userId)},
                null,
                null,
                DatabaseContract.SyncDeletions.UPDATED_AT + "," +
                        DatabaseContract.SyncDeletions.ID
        )) {
            while (cursor.moveToNext()) {
                result.add(new PendingDeletion(
                        cursor.getInt(0),
                        cursor.getInt(1),
                        cursor.getString(2),
                        cursor.getString(3),
                        cursor.getString(4),
                        cursor.getLong(5),
                        cursor.getLong(6)
                ));
            }
        }
        return result;
    }

    public boolean removeIfUnchanged(int userId, int deletionId, long expectedUpdatedAt) {
        if (userId <= 0 || deletionId <= 0 || expectedUpdatedAt <= 0L) {
            return false;
        }
        return databaseHelper.getWritableDatabase().delete(
                DatabaseContract.SyncDeletions.TABLE,
                DatabaseContract.SyncDeletions.ID + "=? AND " +
                        DatabaseContract.SyncDeletions.USER_ID + "=? AND " +
                        DatabaseContract.SyncDeletions.UPDATED_AT + "=?",
                new String[]{
                        String.valueOf(deletionId),
                        String.valueOf(userId),
                        String.valueOf(expectedUpdatedAt)
                }
        ) == 1;
    }

    public boolean hasPendingSyncWork(int userId) {
        if (userId <= 0) {
            return false;
        }
        try (Cursor cursor = databaseHelper.getReadableDatabase().rawQuery(
                "SELECT EXISTS(SELECT 1 FROM " + DatabaseContract.Projects.TABLE +
                        " WHERE " + DatabaseContract.Projects.USER_ID + "=? AND " +
                        DatabaseContract.Projects.SYNC_STATUS + "<>? LIMIT 1) OR " +
                        "EXISTS(SELECT 1 FROM " + DatabaseContract.Tasks.TABLE +
                        " WHERE " + DatabaseContract.Tasks.USER_ID + "=? AND " +
                        DatabaseContract.Tasks.SYNC_STATUS + "<>? LIMIT 1) OR " +
                        "EXISTS(SELECT 1 FROM " + DatabaseContract.SyncDeletions.TABLE +
                        " WHERE " + DatabaseContract.SyncDeletions.USER_ID + "=? LIMIT 1)",
                new String[]{
                        String.valueOf(userId),
                        SyncStatus.SYNCED,
                        String.valueOf(userId),
                        SyncStatus.SYNCED,
                        String.valueOf(userId)
                }
        )) {
            return cursor.moveToFirst() && cursor.getInt(0) != 0;
        }
    }

    private static boolean isEntityType(String entityType) {
        return ENTITY_PROJECT.equals(entityType) || ENTITY_TASK.equals(entityType);
    }

    private static boolean userExists(SQLiteDatabase database, int userId) {
        try (Cursor cursor = database.query(
                DatabaseContract.Users.TABLE,
                new String[]{DatabaseContract.Users.ID},
                DatabaseContract.Users.ID + "=?",
                new String[]{String.valueOf(userId)},
                null,
                null,
                null,
                "1"
        )) {
            return cursor.moveToFirst();
        }
    }
}

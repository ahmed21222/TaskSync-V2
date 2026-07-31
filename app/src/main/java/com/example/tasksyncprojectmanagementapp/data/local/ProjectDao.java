package com.example.tasksyncprojectmanagementapp.data.local;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteConstraintException;
import android.database.sqlite.SQLiteDatabase;

import com.example.tasksyncprojectmanagementapp.Project;
import com.example.tasksyncprojectmanagementapp.domain.DataUtils;
import com.example.tasksyncprojectmanagementapp.domain.ValidationUtils;
import com.example.tasksyncprojectmanagementapp.domain.ProjectStatus;
import com.example.tasksyncprojectmanagementapp.domain.SyncStatus;
import com.example.tasksyncprojectmanagementapp.domain.TaskStatus;

import java.util.ArrayList;
import java.util.List;

/**
 * Owner-scoped project persistence, tombstones, conflict-safe remote application and progress.
 */
public final class ProjectDao {

    private static final int MAX_TITLE_LENGTH = 200;
    private static final int MAX_MEMBERS = 10_000;

    private static final String[] PROJECT_COLUMNS = {
            DatabaseContract.Projects.ID,
            DatabaseContract.Projects.USER_ID,
            DatabaseContract.Projects.STABLE_ID,
            DatabaseContract.Projects.TITLE,
            DatabaseContract.Projects.MEMBERS,
            DatabaseContract.Projects.STATUS,
            DatabaseContract.Projects.PROGRESS,
            DatabaseContract.Projects.FIREBASE_ID,
            DatabaseContract.Projects.SYNC_STATUS,
            DatabaseContract.Projects.CREATED_AT,
            DatabaseContract.Projects.UPDATED_AT,
            DatabaseContract.Projects.DELETED_AT
    };

    private final AppDatabaseHelper databaseHelper;
    private final SyncMetadataDao syncMetadataDao;

    public ProjectDao(
            AppDatabaseHelper databaseHelper,
            SyncMetadataDao syncMetadataDao
    ) {
        if (databaseHelper == null || syncMetadataDao == null) {
            throw new IllegalArgumentException("databaseHelper and syncMetadataDao are required");
        }
        this.databaseHelper = databaseHelper;
        this.syncMetadataDao = syncMetadataDao;
    }

    public boolean addProject(
            String title,
            int members,
            String status,
            int progress,
            int userId
    ) {
        Project project = new Project(title, members, status, progress);
        project.setUserId(userId);
        return addProject(project);
    }

    public boolean addProject(Project project) {
        if (!isValidLocalProject(project)
                || !userExists(databaseHelper.getReadableDatabase(), project.getUserId())) {
            return false;
        }
        long now = DataUtils.nowUtcMillis();
        String stableId = DataUtils.hasText(project.getStableId())
                ? project.getStableId().trim()
                : DataUtils.newStableId();
        ContentValues values = projectValues(
                project.getUserId(),
                stableId,
                null,
                project.getTitle(),
                project.getMembers(),
                project.getStatus(),
                project.getProgress(),
                SyncStatus.PENDING,
                now,
                now,
                0L
        );
        try {
            long inserted = databaseHelper.getWritableDatabase().insertOrThrow(
                    DatabaseContract.Projects.TABLE,
                    null,
                    values
            );
            if (inserted <= 0L || inserted > Integer.MAX_VALUE) {
                return false;
            }
            project.setId((int) inserted);
            project.setStableId(stableId);
            project.setStatus(ProjectStatus.normalize(project.getStatus()));
            project.setProgress(DataUtils.clampProgress(project.getProgress()));
            project.setSyncStatus(SyncStatus.PENDING);
            project.setCreatedAt(now);
            project.setUpdatedAt(now);
            project.setDeletedAt(0L);
            return true;
        } catch (SQLiteConstraintException exception) {
            return false;
        }
    }

    public List<Project> getUserProjects(int userId) {
        return queryProjects(userId, false);
    }

    public List<Project> getUserProjectsIncludingDeleted(int userId) {
        return queryProjects(userId, true);
    }

    public Project getProjectById(int projectId, int userId) {
        return getProjectById(projectId, userId, false);
    }

    public Project getProjectByIdIncludingDeleted(int projectId, int userId) {
        return getProjectById(projectId, userId, true);
    }

    public int getProjectIdByStableId(String stableId, int userId) {
        return getProjectIdByColumn(
                DatabaseContract.Projects.STABLE_ID,
                stableId,
                userId
        );
    }

    public boolean updateProject(Project project) {
        if (!isValidLocalProject(project) || project.getId() <= 0
                || project.getUserId() <= 0 || project.isDeleted()) {
            return false;
        }
        SQLiteDatabase database = databaseHelper.getWritableDatabase();
        database.beginTransaction();
        try {
            Project stored = getProjectById(database, project.getId(), project.getUserId(), true);
            if (stored == null || stored.isDeleted()
                    || !stored.getStableId().equals(project.getStableId())) {
                return false;
            }
            long updatedAt = DataUtils.nextUpdatedAt(stored.getUpdatedAt());
            ContentValues values = new ContentValues();
            values.put(
                    DatabaseContract.Projects.TITLE,
                    DataUtils.trimmed(project.getTitle())
            );
            values.put(DatabaseContract.Projects.MEMBERS, project.getMembers());
            values.put(
                    DatabaseContract.Projects.STATUS,
                    ProjectStatus.normalize(project.getStatus())
            );
            values.put(
                    DatabaseContract.Projects.PROGRESS,
                    DataUtils.clampProgress(project.getProgress())
            );
            values.put(
                    DatabaseContract.Projects.SYNC_STATUS,
                    SyncStatus.PENDING
            );
            values.put(DatabaseContract.Projects.UPDATED_AT, updatedAt);
            boolean updated = database.update(
                    DatabaseContract.Projects.TABLE,
                    values,
                    DatabaseContract.Projects.ID + "=? AND " +
                            DatabaseContract.Projects.USER_ID + "=? AND " +
                            DatabaseContract.Projects.STABLE_ID + "=? AND " +
                            DatabaseContract.Projects.DELETED_AT + "=0",
                    new String[]{
                            String.valueOf(project.getId()),
                            String.valueOf(project.getUserId()),
                            project.getStableId()
                    }
            ) == 1;
            if (!updated) {
                return false;
            }
            recalculateProjectProgress(database, project.getId(), true);
            Project refreshed = getProjectById(
                    database,
                    project.getId(),
                    project.getUserId(),
                    false
            );
            if (refreshed != null) {
                copyMutableState(refreshed, project);
            }
            database.setTransactionSuccessful();
            return true;
        } finally {
            database.endTransaction();
        }
    }

    public boolean deleteProject(int projectId) {
        Project stored = findProjectByIdWithoutOwner(projectId);
        return stored != null && deleteProject(projectId, stored.getUserId());
    }

    public boolean deleteProject(int projectId, int userId) {
        if (projectId <= 0 || userId <= 0) {
            return false;
        }
        SQLiteDatabase database = databaseHelper.getWritableDatabase();
        database.beginTransaction();
        try {
            Project project = getProjectById(database, projectId, userId, true);
            if (project == null) {
                return false;
            }
            if (project.isDeleted()) {
                database.setTransactionSuccessful();
                return true;
            }
            long deletedAt = DataUtils.nextUpdatedAt(project.getUpdatedAt());
            if (!syncMetadataDao.queueDeletion(
                    database,
                    SyncMetadataDao.ENTITY_PROJECT,
                    project.getStableId(),
                    project.getFirebaseId(),
                    userId,
                    deletedAt
            )) {
                return false;
            }
            cascadeDeleteTasks(
                    database,
                    projectId,
                    userId,
                    deletedAt,
                    true
            );
            ContentValues values = tombstoneValues(deletedAt, SyncStatus.PENDING);
            boolean deleted = database.update(
                    DatabaseContract.Projects.TABLE,
                    values,
                    DatabaseContract.Projects.ID + "=? AND " +
                            DatabaseContract.Projects.USER_ID + "=? AND " +
                            DatabaseContract.Projects.DELETED_AT + "=0",
                    new String[]{String.valueOf(projectId), String.valueOf(userId)}
            ) == 1;
            if (!deleted) {
                return false;
            }
            database.setTransactionSuccessful();
            return true;
        } finally {
            database.endTransaction();
        }
    }

    public int upsertProjectFromRemote(
            int userId,
            String stableId,
            String firebaseId,
            String title,
            int members,
            String status,
            int progress,
            long createdAt,
            long updatedAt,
            long deletedAt
    ) {
        String safeStableId = DataUtils.trimmed(stableId);
        String safeTitle = DataUtils.trimmed(title);
        long safeUpdatedAt = updatedAt > 0L
                ? updatedAt
                : (createdAt > 0L ? createdAt : DataUtils.nowUtcMillis());
        long safeCreatedAt = createdAt > 0L ? createdAt : safeUpdatedAt;
        long safeDeletedAt = Math.max(0L, deletedAt);
        if (userId <= 0
                || !ValidationUtils.isValidStableId(safeStableId)
                || safeTitle.isEmpty()
                || safeTitle.length() > MAX_TITLE_LENGTH
                || members < 0
                || members > MAX_MEMBERS
                || !ProjectStatus.isKnown(status)
                || progress < 0
                || progress > 100
                || !userExists(databaseHelper.getReadableDatabase(), userId)) {
            return -1;
        }

        SQLiteDatabase database = databaseHelper.getWritableDatabase();
        database.beginTransaction();
        try {
            Project byStable = getProjectByStableId(database, safeStableId, userId);
            Project byFirebase = DataUtils.hasText(firebaseId)
                    ? getProjectByFirebaseId(database, firebaseId.trim(), userId)
                    : null;
            if (byStable != null && byFirebase != null && byStable.getId() != byFirebase.getId()) {
                return -1;
            }
            Project existing = byStable != null ? byStable : byFirebase;
            if (existing != null) {
                if (existing.isDeleted() && safeDeletedAt == 0L) {
                    database.setTransactionSuccessful();
                    return existing.getId();
                }
                boolean remoteTombstoneDeletesLive =
                        !existing.isDeleted() && safeDeletedAt > 0L;
                if (!remoteTombstoneDeletesLive
                        && safeUpdatedAt < existing.getUpdatedAt()) {
                    attachFirebaseIdIfMissing(database, existing, firebaseId);
                    database.setTransactionSuccessful();
                    return existing.getId();
                }

                boolean stableMismatch = !safeStableId.equals(existing.getStableId());
                long appliedUpdatedAt = remoteTombstoneDeletesLive
                        ? Math.max(
                                Math.max(safeUpdatedAt, safeDeletedAt),
                                DataUtils.nextUpdatedAt(existing.getUpdatedAt())
                        )
                        : safeUpdatedAt;
                ContentValues values;
                if (remoteTombstoneDeletesLive
                        && safeUpdatedAt < existing.getUpdatedAt()) {
                    // Deletion wins, but an older tombstone must not roll back newer live fields.
                    values = new ContentValues();
                    values.put(DatabaseContract.Projects.DELETED_AT, appliedUpdatedAt);
                    values.put(DatabaseContract.Projects.UPDATED_AT, appliedUpdatedAt);
                    values.put(
                            DatabaseContract.Projects.SYNC_STATUS,
                            stableMismatch
                                    ? SyncStatus.PENDING
                                    : SyncStatus.SYNCED
                    );
                    if (DataUtils.hasText(firebaseId)) {
                        values.put(DatabaseContract.Projects.FIREBASE_ID, firebaseId.trim());
                    }
                } else {
                    values = projectValues(
                            userId,
                            existing.getStableId(),
                            firebaseId,
                            safeTitle,
                            members,
                            status,
                            progress,
                            stableMismatch
                                    ? SyncStatus.PENDING
                                    : SyncStatus.SYNCED,
                            Math.min(existing.getCreatedAt(), safeCreatedAt),
                            appliedUpdatedAt,
                            safeDeletedAt > 0L ? Math.max(safeDeletedAt, appliedUpdatedAt) : 0L
                    );
                }
                int changed = database.update(
                        DatabaseContract.Projects.TABLE,
                        values,
                        DatabaseContract.Projects.ID + "=? AND " +
                                DatabaseContract.Projects.USER_ID + "=? AND " +
                                DatabaseContract.Projects.UPDATED_AT + "=?",
                        new String[]{
                                String.valueOf(existing.getId()),
                                String.valueOf(userId),
                                String.valueOf(existing.getUpdatedAt())
                        }
                );
                if (changed != 1) {
                    return existing.getId();
                }
                if (safeDeletedAt > 0L) {
                    cascadeDeleteTasks(
                            database,
                            existing.getId(),
                            userId,
                            Math.max(safeDeletedAt, appliedUpdatedAt),
                            true
                    );
                }
                database.setTransactionSuccessful();
                return existing.getId();
            }

            ContentValues values = projectValues(
                    userId,
                    safeStableId,
                    firebaseId,
                    safeTitle,
                    members,
                    status,
                    progress,
                    SyncStatus.SYNCED,
                    safeCreatedAt,
                    safeUpdatedAt,
                    safeDeletedAt
            );
            long inserted = database.insertOrThrow(
                    DatabaseContract.Projects.TABLE,
                    null,
                    values
            );
            if (inserted <= 0L || inserted > Integer.MAX_VALUE) {
                return -1;
            }
            database.setTransactionSuccessful();
            return (int) inserted;
        } catch (SQLiteConstraintException exception) {
            return -1;
        } finally {
            database.endTransaction();
        }
    }

    public boolean markSyncedIfUnchanged(
            int localId,
            String stableId,
            long expectedUpdatedAt
    ) {
        return markSyncedIfUnchanged(localId, stableId, null, expectedUpdatedAt);
    }

    public boolean markSyncedIfUnchanged(
            int localId,
            String stableId,
            String firebaseId,
            long expectedUpdatedAt
    ) {
        if (localId <= 0 || !DataUtils.hasText(stableId) || expectedUpdatedAt <= 0L) {
            return false;
        }
        ContentValues values = new ContentValues();
        values.put(DatabaseContract.Projects.SYNC_STATUS, SyncStatus.SYNCED);
        if (DataUtils.hasText(firebaseId)) {
            values.put(DatabaseContract.Projects.FIREBASE_ID, firebaseId.trim());
        }
        try {
            return databaseHelper.getWritableDatabase().update(
                    DatabaseContract.Projects.TABLE,
                    values,
                    DatabaseContract.Projects.ID + "=? AND " +
                            DatabaseContract.Projects.STABLE_ID + "=? AND " +
                            DatabaseContract.Projects.UPDATED_AT + "=?",
                    new String[]{
                            String.valueOf(localId),
                            stableId.trim(),
                            String.valueOf(expectedUpdatedAt)
                    }
            ) == 1;
        } catch (SQLiteConstraintException exception) {
            return false;
        }
    }

    public boolean markLegacySynced(int localId, String firebaseId) {
        Project project = findProjectByIdWithoutOwner(localId);
        if (project == null || !DataUtils.hasText(firebaseId)) {
            return false;
        }
        return markSyncedIfUnchanged(
                localId,
                project.getStableId(),
                firebaseId,
                project.getUpdatedAt()
        );
    }

    public boolean markPendingWithUpdatedAt(int localId, long updatedAt) {
        if (localId <= 0 || updatedAt <= 0L) {
            return false;
        }
        ContentValues values = new ContentValues();
        values.put(DatabaseContract.Projects.SYNC_STATUS, SyncStatus.PENDING);
        values.put(DatabaseContract.Projects.UPDATED_AT, updatedAt);
        return databaseHelper.getWritableDatabase().update(
                DatabaseContract.Projects.TABLE,
                values,
                DatabaseContract.Projects.ID + "=? AND " +
                        DatabaseContract.Projects.UPDATED_AT + "<=?",
                new String[]{String.valueOf(localId), String.valueOf(updatedAt)}
        ) == 1;
    }

    public void recalculateAllProjectProgress(int userId, boolean markPendingOnlyWhenChanged) {
        if (userId <= 0) {
            return;
        }
        List<Integer> ids = new ArrayList<>();
        SQLiteDatabase database = databaseHelper.getWritableDatabase();
        try (Cursor cursor = database.query(
                DatabaseContract.Projects.TABLE,
                new String[]{DatabaseContract.Projects.ID},
                DatabaseContract.Projects.USER_ID + "=? AND " +
                        DatabaseContract.Projects.DELETED_AT + "=0",
                new String[]{String.valueOf(userId)},
                null,
                null,
                null
        )) {
            while (cursor.moveToNext()) {
                ids.add(cursor.getInt(0));
            }
        }
        database.beginTransaction();
        try {
            for (int projectId : ids) {
                recalculateProjectProgress(
                        database,
                        projectId,
                        markPendingOnlyWhenChanged
                );
            }
            database.setTransactionSuccessful();
        } finally {
            database.endTransaction();
        }
    }

    boolean recalculateProjectProgress(
            SQLiteDatabase database,
            int projectId,
            boolean markPendingOnlyWhenChanged
    ) {
        Project project = findProjectByIdWithoutOwner(database, projectId);
        if (project == null || project.isDeleted()) {
            return false;
        }
        int total = 0;
        int completed = 0;
        try (Cursor cursor = database.rawQuery(
                "SELECT COUNT(*),SUM(CASE WHEN " + DatabaseContract.Tasks.STATUS +
                        "=? THEN 1 ELSE 0 END) FROM " + DatabaseContract.Tasks.TABLE +
                        " WHERE " + DatabaseContract.Tasks.PROJECT_ID + "=? AND " +
                        DatabaseContract.Tasks.USER_ID + "=? AND " +
                        DatabaseContract.Tasks.DELETED_AT + "=0",
                new String[]{
                        TaskStatus.COMPLETED,
                        String.valueOf(projectId),
                        String.valueOf(project.getUserId())
                }
        )) {
            if (cursor.moveToFirst()) {
                total = cursor.getInt(0);
                completed = cursor.isNull(1) ? 0 : cursor.getInt(1);
            }
        }
        int progress = total == 0 ? 0 : Math.round(completed * 100f / total);
        String status = AppDatabaseHelper.computedProjectStatus(
                project.getStatus(),
                total,
                completed
        );
        if (progress == project.getProgress() && status.equals(project.getStatus())) {
            return false;
        }
        ContentValues values = new ContentValues();
        values.put(DatabaseContract.Projects.PROGRESS, progress);
        values.put(DatabaseContract.Projects.STATUS, status);
        if (markPendingOnlyWhenChanged) {
            values.put(
                    DatabaseContract.Projects.SYNC_STATUS,
                    SyncStatus.PENDING
            );
            values.put(
                    DatabaseContract.Projects.UPDATED_AT,
                    DataUtils.nextUpdatedAt(project.getUpdatedAt())
            );
        }
        return database.update(
                DatabaseContract.Projects.TABLE,
                values,
                DatabaseContract.Projects.ID + "=? AND " +
                        DatabaseContract.Projects.USER_ID + "=? AND " +
                        DatabaseContract.Projects.UPDATED_AT + "=?",
                new String[]{
                        String.valueOf(projectId),
                        String.valueOf(project.getUserId()),
                        String.valueOf(project.getUpdatedAt())
                }
        ) == 1;
    }

    private List<Project> queryProjects(int userId, boolean includeDeleted) {
        List<Project> result = new ArrayList<>();
        if (userId <= 0) {
            return result;
        }
        String selection = DatabaseContract.Projects.USER_ID + "=?";
        if (!includeDeleted) {
            selection += " AND " + DatabaseContract.Projects.DELETED_AT + "=0";
        }
        try (Cursor cursor = databaseHelper.getReadableDatabase().query(
                DatabaseContract.Projects.TABLE,
                PROJECT_COLUMNS,
                selection,
                new String[]{String.valueOf(userId)},
                null,
                null,
                DatabaseContract.Projects.UPDATED_AT + " DESC," +
                        DatabaseContract.Projects.ID + " DESC"
        )) {
            while (cursor.moveToNext()) {
                result.add(readProject(cursor));
            }
        }
        return result;
    }

    private Project getProjectById(int projectId, int userId, boolean includeDeleted) {
        return getProjectById(
                databaseHelper.getReadableDatabase(),
                projectId,
                userId,
                includeDeleted
        );
    }

    private static Project getProjectById(
            SQLiteDatabase database,
            int projectId,
            int userId,
            boolean includeDeleted
    ) {
        String selection = DatabaseContract.Projects.ID + "=? AND " +
                DatabaseContract.Projects.USER_ID + "=?";
        if (!includeDeleted) {
            selection += " AND " + DatabaseContract.Projects.DELETED_AT + "=0";
        }
        try (Cursor cursor = database.query(
                DatabaseContract.Projects.TABLE,
                PROJECT_COLUMNS,
                selection,
                new String[]{String.valueOf(projectId), String.valueOf(userId)},
                null,
                null,
                null,
                "1"
        )) {
            return cursor.moveToFirst() ? readProject(cursor) : null;
        }
    }

    private int getProjectIdByColumn(String column, String value, int userId) {
        if (userId <= 0 || !DataUtils.hasText(value)) {
            return -1;
        }
        try (Cursor cursor = databaseHelper.getReadableDatabase().query(
                DatabaseContract.Projects.TABLE,
                new String[]{DatabaseContract.Projects.ID},
                column + "=? AND " + DatabaseContract.Projects.USER_ID + "=?",
                new String[]{value.trim(), String.valueOf(userId)},
                null,
                null,
                null,
                "1"
        )) {
            return cursor.moveToFirst() ? cursor.getInt(0) : -1;
        }
    }

    private static Project getProjectByStableId(
            SQLiteDatabase database,
            String stableId,
            int userId
    ) {
        return getProjectByColumn(database, DatabaseContract.Projects.STABLE_ID, stableId, userId);
    }

    private static Project getProjectByFirebaseId(
            SQLiteDatabase database,
            String firebaseId,
            int userId
    ) {
        return getProjectByColumn(
                database,
                DatabaseContract.Projects.FIREBASE_ID,
                firebaseId,
                userId
        );
    }

    private static Project getProjectByColumn(
            SQLiteDatabase database,
            String column,
            String value,
            int userId
    ) {
        try (Cursor cursor = database.query(
                DatabaseContract.Projects.TABLE,
                PROJECT_COLUMNS,
                column + "=? AND " + DatabaseContract.Projects.USER_ID + "=?",
                new String[]{value, String.valueOf(userId)},
                null,
                null,
                null,
                "1"
        )) {
            return cursor.moveToFirst() ? readProject(cursor) : null;
        }
    }

    private Project findProjectByIdWithoutOwner(int projectId) {
        return findProjectByIdWithoutOwner(databaseHelper.getReadableDatabase(), projectId);
    }

    private static Project findProjectByIdWithoutOwner(
            SQLiteDatabase database,
            int projectId
    ) {
        if (projectId <= 0) {
            return null;
        }
        try (Cursor cursor = database.query(
                DatabaseContract.Projects.TABLE,
                PROJECT_COLUMNS,
                DatabaseContract.Projects.ID + "=?",
                new String[]{String.valueOf(projectId)},
                null,
                null,
                null,
                "1"
        )) {
            return cursor.moveToFirst() ? readProject(cursor) : null;
        }
    }

    private void cascadeDeleteTasks(
            SQLiteDatabase database,
            int projectId,
            int userId,
            long tombstoneAt,
            boolean pending
    ) {
        try (Cursor cursor = database.query(
                DatabaseContract.Tasks.TABLE,
                new String[]{
                        DatabaseContract.Tasks.ID,
                        DatabaseContract.Tasks.STABLE_ID,
                        DatabaseContract.Tasks.FIREBASE_ID,
                        DatabaseContract.Tasks.UPDATED_AT
                },
                DatabaseContract.Tasks.PROJECT_ID + "=? AND " +
                        DatabaseContract.Tasks.USER_ID + "=? AND " +
                        DatabaseContract.Tasks.DELETED_AT + "=0",
                new String[]{String.valueOf(projectId), String.valueOf(userId)},
                null,
                null,
                null
        )) {
            while (cursor.moveToNext()) {
                long childDeletedAt = Math.max(
                        tombstoneAt,
                        DataUtils.nextUpdatedAt(cursor.getLong(3))
                );
                if (pending) {
                    syncMetadataDao.queueDeletion(
                            database,
                            SyncMetadataDao.ENTITY_TASK,
                            cursor.getString(1),
                            cursor.getString(2),
                            userId,
                            childDeletedAt
                    );
                }
                database.update(
                        DatabaseContract.Tasks.TABLE,
                        tombstoneValues(
                                childDeletedAt,
                                pending
                                        ? SyncStatus.PENDING
                                        : SyncStatus.SYNCED
                        ),
                        DatabaseContract.Tasks.ID + "=? AND " +
                                DatabaseContract.Tasks.USER_ID + "=? AND " +
                                DatabaseContract.Tasks.UPDATED_AT + "=?",
                        new String[]{
                                String.valueOf(cursor.getInt(0)),
                                String.valueOf(userId),
                                String.valueOf(cursor.getLong(3))
                        }
                );
            }
        }
    }

    private static void attachFirebaseIdIfMissing(
            SQLiteDatabase database,
            Project existing,
            String firebaseId
    ) {
        if (DataUtils.hasText(existing.getFirebaseId())
                || !DataUtils.hasText(firebaseId)) {
            return;
        }
        ContentValues values = new ContentValues();
        values.put(DatabaseContract.Projects.FIREBASE_ID, firebaseId.trim());
        database.update(
                DatabaseContract.Projects.TABLE,
                values,
                DatabaseContract.Projects.ID + "=? AND " +
                        DatabaseContract.Projects.USER_ID + "=? AND " +
                        DatabaseContract.Projects.FIREBASE_ID + " IS NULL",
                new String[]{
                        String.valueOf(existing.getId()),
                        String.valueOf(existing.getUserId())
                }
        );
    }

    private static ContentValues projectValues(
            int userId,
            String stableId,
            String firebaseId,
            String title,
            int members,
            String status,
            int progress,
            String syncStatus,
            long createdAt,
            long updatedAt,
            long deletedAt
    ) {
        ContentValues values = new ContentValues();
        values.put(DatabaseContract.Projects.USER_ID, userId);
        values.put(DatabaseContract.Projects.STABLE_ID, stableId);
        values.put(DatabaseContract.Projects.TITLE, DataUtils.trimmed(title));
        values.put(DatabaseContract.Projects.MEMBERS, Math.max(0, members));
        values.put(
                DatabaseContract.Projects.STATUS,
                ProjectStatus.normalize(status)
        );
        values.put(
                DatabaseContract.Projects.PROGRESS,
                DataUtils.clampProgress(progress)
        );
        if (DataUtils.hasText(firebaseId)) {
            values.put(DatabaseContract.Projects.FIREBASE_ID, firebaseId.trim());
        } else {
            values.putNull(DatabaseContract.Projects.FIREBASE_ID);
        }
        values.put(
                DatabaseContract.Projects.SYNC_STATUS,
                SyncStatus.normalize(syncStatus)
        );
        values.put(DatabaseContract.Projects.CREATED_AT, createdAt);
        values.put(DatabaseContract.Projects.UPDATED_AT, updatedAt);
        values.put(DatabaseContract.Projects.DELETED_AT, Math.max(0L, deletedAt));
        return values;
    }

    private static ContentValues tombstoneValues(long deletedAt, String syncStatus) {
        ContentValues values = new ContentValues();
        values.put(DatabaseContract.Projects.DELETED_AT, deletedAt);
        values.put(DatabaseContract.Projects.UPDATED_AT, deletedAt);
        values.put(DatabaseContract.Projects.SYNC_STATUS, syncStatus);
        return values;
    }

    private static Project readProject(Cursor cursor) {
        return new Project(
                cursor.getInt(0),
                cursor.getInt(1),
                cursor.getString(2),
                cursor.getString(3),
                cursor.getInt(4),
                cursor.getString(5),
                cursor.getInt(6),
                cursor.getString(7),
                cursor.getString(8),
                cursor.getLong(9),
                cursor.getLong(10),
                cursor.getLong(11)
        );
    }

    private static boolean isValidLocalProject(Project project) {
        String title = project == null
                ? ""
                : DataUtils.trimmed(project.getTitle());
        return project != null
                && project.getUserId() > 0
                && !title.isEmpty()
                && title.length() <= MAX_TITLE_LENGTH
                && project.getMembers() >= 0
                && project.getMembers() <= MAX_MEMBERS
                && ProjectStatus.isCanonical(project.getStatus())
                && project.getProgress() >= 0
                && project.getProgress() <= 100
                && (!DataUtils.hasText(project.getStableId())
                || ValidationUtils.isValidStableId(project.getStableId().trim()));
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

    private static void copyMutableState(Project source, Project destination) {
        destination.setTitle(source.getTitle());
        destination.setMembers(source.getMembers());
        destination.setStatus(source.getStatus());
        destination.setProgress(source.getProgress());
        destination.setFirebaseId(source.getFirebaseId());
        destination.setSyncStatus(source.getSyncStatus());
        destination.setCreatedAt(source.getCreatedAt());
        destination.setUpdatedAt(source.getUpdatedAt());
        destination.setDeletedAt(source.getDeletedAt());
    }
}

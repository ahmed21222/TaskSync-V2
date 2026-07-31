package com.example.tasksyncprojectmanagementapp.data.local;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteConstraintException;
import android.database.sqlite.SQLiteDatabase;

import com.example.tasksyncprojectmanagementapp.Project;
import com.example.tasksyncprojectmanagementapp.Task;
import com.example.tasksyncprojectmanagementapp.domain.DataUtils;
import com.example.tasksyncprojectmanagementapp.domain.ValidationUtils;
import com.example.tasksyncprojectmanagementapp.domain.SyncStatus;
import com.example.tasksyncprojectmanagementapp.domain.TaskPriority;
import com.example.tasksyncprojectmanagementapp.domain.TaskStatus;

import java.util.ArrayList;
import java.util.List;

/**
 * Owner/project-scoped task persistence and conflict-safe tombstone handling.
 */
public final class TaskDao {

    private static final int MAX_TITLE_LENGTH = 200;
    private static final int MAX_PERSON_OR_SQUAD_LENGTH = 120;
    private static final int MAX_DUE_DATE_LENGTH = 64;

    private final AppDatabaseHelper databaseHelper;
    private final ProjectDao projectDao;
    private final SyncMetadataDao syncMetadataDao;

    public TaskDao(
            AppDatabaseHelper databaseHelper,
            ProjectDao projectDao,
            SyncMetadataDao syncMetadataDao
    ) {
        if (databaseHelper == null || projectDao == null || syncMetadataDao == null) {
            throw new IllegalArgumentException("TaskDao dependencies are required");
        }
        this.databaseHelper = databaseHelper;
        this.projectDao = projectDao;
        this.syncMetadataDao = syncMetadataDao;
    }

    public boolean addTask(Task task, int userId) {
        if (!isValidLocalTask(task) || userId <= 0) {
            return false;
        }
        SQLiteDatabase database = databaseHelper.getWritableDatabase();
        int projectId = task.getProjectId();
        if (projectId <= 0) {
            projectId = findProjectIdByTitle(database, userId, task.getProjectTitle());
        }
        Project project = projectDao.getProjectById(projectId, userId);
        if (project == null || project.isDeleted()) {
            return false;
        }

        long now = DataUtils.nowUtcMillis();
        String stableId = DataUtils.hasText(task.getStableId())
                ? task.getStableId().trim()
                : DataUtils.newStableId();
        ContentValues values = taskValues(
                userId,
                stableId,
                null,
                projectId,
                project.getStableId(),
                task.getTitle(),
                task.getSquad(),
                task.getStatus(),
                task.getDueDate(),
                task.getPriority(),
                task.getAssignee(),
                SyncStatus.PENDING,
                now,
                now,
                0L
        );
        database.beginTransaction();
        try {
            long inserted = database.insertOrThrow(
                    DatabaseContract.Tasks.TABLE,
                    null,
                    values
            );
            if (inserted <= 0L || inserted > Integer.MAX_VALUE) {
                return false;
            }
            projectDao.recalculateProjectProgress(database, projectId, true);
            task.setId((int) inserted);
            task.setUserId(userId);
            task.setStableId(stableId);
            task.setProjectId(projectId);
            task.setProjectStableId(project.getStableId());
            task.setProjectTitle(project.getTitle());
            task.setStatus(TaskStatus.normalize(task.getStatus()));
            task.setPriority(TaskPriority.normalize(task.getPriority()));
            task.setSyncStatus(SyncStatus.PENDING);
            task.setCreatedAt(now);
            task.setUpdatedAt(now);
            task.setDeletedAt(0L);
            database.setTransactionSuccessful();
            return true;
        } catch (SQLiteConstraintException exception) {
            return false;
        } finally {
            database.endTransaction();
        }
    }

    public List<Task> getUserTasks(int userId) {
        return queryTasks(
                "t." + DatabaseContract.Tasks.USER_ID + "=?",
                new String[]{String.valueOf(userId)},
                false
        );
    }

    public List<Task> getUserTasksIncludingDeleted(int userId) {
        return queryTasks(
                "t." + DatabaseContract.Tasks.USER_ID + "=?",
                new String[]{String.valueOf(userId)},
                true
        );
    }

    public List<Task> getTasksByProjectId(int projectId, int userId) {
        return queryTasks(
                "t." + DatabaseContract.Tasks.PROJECT_ID + "=? AND t." +
                        DatabaseContract.Tasks.USER_ID + "=?",
                new String[]{String.valueOf(projectId), String.valueOf(userId)},
                false
        );
    }

    public List<Task> getTasksByProjectIdIncludingDeleted(int projectId, int userId) {
        return queryTasks(
                "t." + DatabaseContract.Tasks.PROJECT_ID + "=? AND t." +
                        DatabaseContract.Tasks.USER_ID + "=?",
                new String[]{String.valueOf(projectId), String.valueOf(userId)},
                true
        );
    }

    public Task getTaskById(int taskId, int userId) {
        return getTaskById(taskId, userId, false);
    }

    public Task getTaskByIdIncludingDeleted(int taskId, int userId) {
        return getTaskById(taskId, userId, true);
    }

    public int getTaskIdByStableId(String stableId, int userId) {
        return getTaskIdByColumn(DatabaseContract.Tasks.STABLE_ID, stableId, userId);
    }

    public boolean updateTask(Task task) {
        if (task == null || task.getId() <= 0 || task.getUserId() <= 0
                || task.isDeleted() || !isValidLocalTask(task)) {
            return false;
        }
        SQLiteDatabase database = databaseHelper.getWritableDatabase();
        database.beginTransaction();
        try {
            Task stored = getTaskById(database, task.getId(), task.getUserId(), true);
            if (stored == null || stored.isDeleted()
                    || !stored.getStableId().equals(task.getStableId())) {
                return false;
            }
            Project destination = projectDao.getProjectById(
                    task.getProjectId(),
                    task.getUserId()
            );
            if (destination == null || destination.isDeleted()) {
                return false;
            }
            long updatedAt = DataUtils.nextUpdatedAt(stored.getUpdatedAt());
            ContentValues values = taskValues(
                    task.getUserId(),
                    stored.getStableId(),
                    stored.getFirebaseId(),
                    destination.getId(),
                    destination.getStableId(),
                    task.getTitle(),
                    task.getSquad(),
                    task.getStatus(),
                    task.getDueDate(),
                    task.getPriority(),
                    task.getAssignee(),
                    SyncStatus.PENDING,
                    stored.getCreatedAt(),
                    updatedAt,
                    0L
            );
            boolean updated = database.update(
                    DatabaseContract.Tasks.TABLE,
                    values,
                    DatabaseContract.Tasks.ID + "=? AND " +
                            DatabaseContract.Tasks.USER_ID + "=? AND " +
                            DatabaseContract.Tasks.STABLE_ID + "=? AND " +
                            DatabaseContract.Tasks.UPDATED_AT + "=? AND " +
                            DatabaseContract.Tasks.DELETED_AT + "=0",
                    new String[]{
                            String.valueOf(task.getId()),
                            String.valueOf(task.getUserId()),
                            stored.getStableId(),
                            String.valueOf(stored.getUpdatedAt())
                    }
            ) == 1;
            if (!updated) {
                return false;
            }
            projectDao.recalculateProjectProgress(database, destination.getId(), true);
            if (stored.getProjectId() > 0
                    && stored.getProjectId() != destination.getId()) {
                projectDao.recalculateProjectProgress(
                        database,
                        stored.getProjectId(),
                        true
                );
            }
            task.setProjectStableId(destination.getStableId());
            task.setProjectTitle(destination.getTitle());
            task.setStatus(TaskStatus.normalize(task.getStatus()));
            task.setPriority(TaskPriority.normalize(task.getPriority()));
            task.setSyncStatus(SyncStatus.PENDING);
            task.setUpdatedAt(updatedAt);
            database.setTransactionSuccessful();
            return true;
        } finally {
            database.endTransaction();
        }
    }

    public boolean deleteTask(int taskId) {
        Task stored = findTaskByIdWithoutOwner(taskId);
        return stored != null && deleteTask(taskId, stored.getUserId());
    }

    public boolean deleteTask(int taskId, int userId) {
        if (taskId <= 0 || userId <= 0) {
            return false;
        }
        SQLiteDatabase database = databaseHelper.getWritableDatabase();
        database.beginTransaction();
        try {
            Task task = getTaskById(database, taskId, userId, true);
            if (task == null) {
                return false;
            }
            if (task.isDeleted()) {
                database.setTransactionSuccessful();
                return true;
            }
            long deletedAt = DataUtils.nextUpdatedAt(task.getUpdatedAt());
            if (!syncMetadataDao.queueDeletion(
                    database,
                    SyncMetadataDao.ENTITY_TASK,
                    task.getStableId(),
                    task.getFirebaseId(),
                    userId,
                    deletedAt
            )) {
                return false;
            }
            boolean deleted = database.update(
                    DatabaseContract.Tasks.TABLE,
                    tombstoneValues(deletedAt, SyncStatus.PENDING),
                    DatabaseContract.Tasks.ID + "=? AND " +
                            DatabaseContract.Tasks.USER_ID + "=? AND " +
                            DatabaseContract.Tasks.UPDATED_AT + "=? AND " +
                            DatabaseContract.Tasks.DELETED_AT + "=0",
                    new String[]{
                            String.valueOf(taskId),
                            String.valueOf(userId),
                            String.valueOf(task.getUpdatedAt())
                    }
            ) == 1;
            if (!deleted) {
                return false;
            }
            if (task.getProjectId() > 0) {
                projectDao.recalculateProjectProgress(
                        database,
                        task.getProjectId(),
                        true
                );
            }
            database.setTransactionSuccessful();
            return true;
        } finally {
            database.endTransaction();
        }
    }

    public int upsertTaskFromRemote(
            int userId,
            String stableId,
            String firebaseId,
            int localProjectId,
            String projectStableId,
            String title,
            String squad,
            String status,
            String dueDate,
            String priority,
            String assignee,
            long createdAt,
            long updatedAt,
            long deletedAt
    ) {
        return upsertTaskFromRemoteInternal(
                userId,
                stableId,
                firebaseId,
                localProjectId,
                projectStableId,
                title,
                squad,
                status,
                dueDate,
                priority,
                assignee,
                createdAt,
                updatedAt,
                deletedAt,
                true
        );
    }

    /**
     * Bulk-sync variant. The coordinator recalculates all affected projects
     * once after every remote task has been applied, avoiding intermediate
     * progress values and timestamp churn.
     */
    public int upsertTaskFromRemoteDuringBulkSync(
            int userId,
            String stableId,
            String firebaseId,
            int localProjectId,
            String projectStableId,
            String title,
            String squad,
            String status,
            String dueDate,
            String priority,
            String assignee,
            long createdAt,
            long updatedAt,
            long deletedAt
    ) {
        return upsertTaskFromRemoteInternal(
                userId,
                stableId,
                firebaseId,
                localProjectId,
                projectStableId,
                title,
                squad,
                status,
                dueDate,
                priority,
                assignee,
                createdAt,
                updatedAt,
                deletedAt,
                false
        );
    }

    private int upsertTaskFromRemoteInternal(
            int userId,
            String stableId,
            String firebaseId,
            int localProjectId,
            String projectStableId,
            String title,
            String squad,
            String status,
            String dueDate,
            String priority,
            String assignee,
            long createdAt,
            long updatedAt,
            long deletedAt,
            boolean recalculateDerivedProject
    ) {
        String safeStableId = DataUtils.trimmed(stableId);
        String safeProjectStableId = DataUtils.trimmed(projectStableId);
        String safeTitle = DataUtils.trimmed(title);
        long safeUpdatedAt = updatedAt > 0L
                ? updatedAt
                : (createdAt > 0L ? createdAt : DataUtils.nowUtcMillis());
        long safeCreatedAt = createdAt > 0L ? createdAt : safeUpdatedAt;
        long safeDeletedAt = Math.max(0L, deletedAt);
        String safeSquad = DataUtils.trimmed(squad);
        String safeDueDate = DataUtils.trimmed(dueDate);
        String safeAssignee = DataUtils.trimmed(assignee);
        if (userId <= 0
                || !ValidationUtils.isValidStableId(safeStableId)
                || safeTitle.isEmpty()
                || safeTitle.length() > MAX_TITLE_LENGTH
                || safeSquad.length() > MAX_PERSON_OR_SQUAD_LENGTH
                || safeAssignee.length() > MAX_PERSON_OR_SQUAD_LENGTH
                || safeDueDate.length() > MAX_DUE_DATE_LENGTH
                || (safeDeletedAt == 0L && !ValidationUtils.isIsoDate(safeDueDate))
                || !TaskStatus.isKnown(status)
                || !TaskPriority.isKnown(priority)) {
            return -1;
        }

        Project project = localProjectId > 0
                ? projectDao.getProjectByIdIncludingDeleted(localProjectId, userId)
                : null;
        if (safeDeletedAt == 0L && (project == null || project.isDeleted())) {
            return -1;
        }
        if (project != null) {
            if (!safeProjectStableId.isEmpty()
                    && !safeProjectStableId.equals(project.getStableId())) {
                return -1;
            }
            safeProjectStableId = project.getStableId();
        } else if (safeDeletedAt == 0L || safeProjectStableId.isEmpty()) {
            // Orphans are retained only as remote tombstones with a stable parent reference.
            return -1;
        }

        SQLiteDatabase database = databaseHelper.getWritableDatabase();
        database.beginTransaction();
        try {
            Task byStable = getTaskByColumn(
                    database,
                    DatabaseContract.Tasks.STABLE_ID,
                    safeStableId,
                    userId
            );
            Task byFirebase = DataUtils.hasText(firebaseId)
                    ? getTaskByColumn(
                            database,
                            DatabaseContract.Tasks.FIREBASE_ID,
                            firebaseId.trim(),
                            userId
                    )
                    : null;
            if (byStable != null && byFirebase != null && byStable.getId() != byFirebase.getId()) {
                return -1;
            }
            Task existing = byStable != null ? byStable : byFirebase;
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
                    values = tombstoneValues(
                            appliedUpdatedAt,
                            stableMismatch
                                    ? SyncStatus.PENDING
                                    : SyncStatus.SYNCED
                    );
                    if (DataUtils.hasText(firebaseId)) {
                        values.put(DatabaseContract.Tasks.FIREBASE_ID, firebaseId.trim());
                    }
                    values.put(
                            DatabaseContract.Tasks.PROJECT_STABLE_ID,
                            safeProjectStableId
                    );
                } else {
                    values = taskValues(
                            userId,
                            existing.getStableId(),
                            firebaseId,
                            project == null ? -1 : project.getId(),
                            safeProjectStableId,
                            safeTitle,
                            squad,
                            status,
                            dueDate,
                            priority,
                            assignee,
                            stableMismatch
                                    ? SyncStatus.PENDING
                                    : SyncStatus.SYNCED,
                            Math.min(existing.getCreatedAt(), safeCreatedAt),
                            appliedUpdatedAt,
                            safeDeletedAt > 0L
                                    ? Math.max(safeDeletedAt, appliedUpdatedAt)
                                    : 0L
                    );
                }
                boolean changed = database.update(
                        DatabaseContract.Tasks.TABLE,
                        values,
                        DatabaseContract.Tasks.ID + "=? AND " +
                                DatabaseContract.Tasks.USER_ID + "=? AND " +
                                DatabaseContract.Tasks.UPDATED_AT + "=?",
                        new String[]{
                                String.valueOf(existing.getId()),
                                String.valueOf(userId),
                                String.valueOf(existing.getUpdatedAt())
                        }
                ) == 1;
                if (!changed) {
                    return existing.getId();
                }
                recalculateAffectedProjects(
                        database,
                        existing.getProjectId(),
                        project == null ? -1 : project.getId(),
                        recalculateDerivedProject
                );
                database.setTransactionSuccessful();
                return existing.getId();
            }

            ContentValues values = taskValues(
                    userId,
                    safeStableId,
                    firebaseId,
                    project == null ? -1 : project.getId(),
                    safeProjectStableId,
                    safeTitle,
                    squad,
                    status,
                    dueDate,
                    priority,
                    assignee,
                    SyncStatus.SYNCED,
                    safeCreatedAt,
                    safeUpdatedAt,
                    safeDeletedAt
            );
            long inserted = database.insertOrThrow(
                    DatabaseContract.Tasks.TABLE,
                    null,
                    values
            );
            if (inserted <= 0L || inserted > Integer.MAX_VALUE) {
                return -1;
            }
            if (project != null && recalculateDerivedProject) {
                projectDao.recalculateProjectProgress(database, project.getId(), true);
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
        values.put(DatabaseContract.Tasks.SYNC_STATUS, SyncStatus.SYNCED);
        if (DataUtils.hasText(firebaseId)) {
            values.put(DatabaseContract.Tasks.FIREBASE_ID, firebaseId.trim());
        }
        try {
            return databaseHelper.getWritableDatabase().update(
                    DatabaseContract.Tasks.TABLE,
                    values,
                    DatabaseContract.Tasks.ID + "=? AND " +
                            DatabaseContract.Tasks.STABLE_ID + "=? AND " +
                            DatabaseContract.Tasks.UPDATED_AT + "=?",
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
        Task task = findTaskByIdWithoutOwner(localId);
        return task != null && DataUtils.hasText(firebaseId)
                && markSyncedIfUnchanged(
                localId,
                task.getStableId(),
                firebaseId,
                task.getUpdatedAt()
        );
    }

    public boolean markPendingWithUpdatedAt(int localId, long updatedAt) {
        if (localId <= 0 || updatedAt <= 0L) {
            return false;
        }
        ContentValues values = new ContentValues();
        values.put(DatabaseContract.Tasks.SYNC_STATUS, SyncStatus.PENDING);
        values.put(DatabaseContract.Tasks.UPDATED_AT, updatedAt);
        return databaseHelper.getWritableDatabase().update(
                DatabaseContract.Tasks.TABLE,
                values,
                DatabaseContract.Tasks.ID + "=? AND " +
                        DatabaseContract.Tasks.UPDATED_AT + "<=?",
                new String[]{String.valueOf(localId), String.valueOf(updatedAt)}
        ) == 1;
    }

    private List<Task> queryTasks(
            String callerSelection,
            String[] arguments,
            boolean includeDeleted
    ) {
        List<Task> result = new ArrayList<>();
        String selection = callerSelection;
        if (!includeDeleted) {
            selection += " AND t." + DatabaseContract.Tasks.DELETED_AT +
                    "=0 AND (p." + DatabaseContract.Projects.ID + " IS NULL OR p." +
                    DatabaseContract.Projects.DELETED_AT + "=0)";
        }
        String sql = selectTaskSql() + " WHERE " + selection +
                " ORDER BY t." + DatabaseContract.Tasks.UPDATED_AT +
                " DESC,t." + DatabaseContract.Tasks.ID + " DESC";
        try (Cursor cursor = databaseHelper.getReadableDatabase().rawQuery(sql, arguments)) {
            while (cursor.moveToNext()) {
                result.add(readTask(cursor));
            }
        }
        return result;
    }

    private Task getTaskById(int taskId, int userId, boolean includeDeleted) {
        return getTaskById(
                databaseHelper.getReadableDatabase(),
                taskId,
                userId,
                includeDeleted
        );
    }

    private static Task getTaskById(
            SQLiteDatabase database,
            int taskId,
            int userId,
            boolean includeDeleted
    ) {
        String selection = "t." + DatabaseContract.Tasks.ID + "=? AND t." +
                DatabaseContract.Tasks.USER_ID + "=?";
        if (!includeDeleted) {
            selection += " AND t." + DatabaseContract.Tasks.DELETED_AT +
                    "=0 AND (p." + DatabaseContract.Projects.ID + " IS NULL OR p." +
                    DatabaseContract.Projects.DELETED_AT + "=0)";
        }
        try (Cursor cursor = database.rawQuery(
                selectTaskSql() + " WHERE " + selection + " LIMIT 1",
                new String[]{String.valueOf(taskId), String.valueOf(userId)}
        )) {
            return cursor.moveToFirst() ? readTask(cursor) : null;
        }
    }

    private int getTaskIdByColumn(String column, String value, int userId) {
        if (userId <= 0 || !DataUtils.hasText(value)) {
            return -1;
        }
        try (Cursor cursor = databaseHelper.getReadableDatabase().query(
                DatabaseContract.Tasks.TABLE,
                new String[]{DatabaseContract.Tasks.ID},
                column + "=? AND " + DatabaseContract.Tasks.USER_ID + "=?",
                new String[]{value.trim(), String.valueOf(userId)},
                null,
                null,
                null,
                "1"
        )) {
            return cursor.moveToFirst() ? cursor.getInt(0) : -1;
        }
    }

    private static Task getTaskByColumn(
            SQLiteDatabase database,
            String column,
            String value,
            int userId
    ) {
        try (Cursor cursor = database.rawQuery(
                selectTaskSql() + " WHERE t." + column + "=? AND t." +
                        DatabaseContract.Tasks.USER_ID + "=? LIMIT 1",
                new String[]{value, String.valueOf(userId)}
        )) {
            return cursor.moveToFirst() ? readTask(cursor) : null;
        }
    }

    private Task findTaskByIdWithoutOwner(int taskId) {
        if (taskId <= 0) {
            return null;
        }
        try (Cursor cursor = databaseHelper.getReadableDatabase().rawQuery(
                selectTaskSql() + " WHERE t." + DatabaseContract.Tasks.ID + "=? LIMIT 1",
                new String[]{String.valueOf(taskId)}
        )) {
            return cursor.moveToFirst() ? readTask(cursor) : null;
        }
    }

    private static String selectTaskSql() {
        return "SELECT t." + DatabaseContract.Tasks.ID +
                ",t." + DatabaseContract.Tasks.USER_ID +
                ",t." + DatabaseContract.Tasks.STABLE_ID +
                ",t." + DatabaseContract.Tasks.PROJECT_ID +
                ",COALESCE(t." + DatabaseContract.Tasks.PROJECT_STABLE_ID +
                ",p." + DatabaseContract.Projects.STABLE_ID + ")" +
                ",t." + DatabaseContract.Tasks.TITLE +
                ",COALESCE(p." + DatabaseContract.Projects.TITLE + ",'')" +
                ",t." + DatabaseContract.Tasks.SQUAD +
                ",t." + DatabaseContract.Tasks.STATUS +
                ",t." + DatabaseContract.Tasks.DUE_DATE +
                ",t." + DatabaseContract.Tasks.PRIORITY +
                ",t." + DatabaseContract.Tasks.ASSIGNEE +
                ",t." + DatabaseContract.Tasks.FIREBASE_ID +
                ",t." + DatabaseContract.Tasks.SYNC_STATUS +
                ",t." + DatabaseContract.Tasks.CREATED_AT +
                ",t." + DatabaseContract.Tasks.UPDATED_AT +
                ",t." + DatabaseContract.Tasks.DELETED_AT +
                " FROM " + DatabaseContract.Tasks.TABLE + " t LEFT JOIN " +
                DatabaseContract.Projects.TABLE + " p ON p." +
                DatabaseContract.Projects.ID + "=t." +
                DatabaseContract.Tasks.PROJECT_ID + " AND p." +
                DatabaseContract.Projects.USER_ID + "=t." +
                DatabaseContract.Tasks.USER_ID;
    }

    private static Task readTask(Cursor cursor) {
        return new Task(
                cursor.getInt(0),
                cursor.getInt(1),
                cursor.getString(2),
                cursor.isNull(3) ? -1 : cursor.getInt(3),
                cursor.getString(4),
                cursor.getString(5),
                cursor.getString(6),
                cursor.getString(7),
                cursor.getString(8),
                cursor.getString(9),
                cursor.getString(10),
                cursor.getString(11),
                cursor.getString(12),
                cursor.getString(13),
                cursor.getLong(14),
                cursor.getLong(15),
                cursor.getLong(16)
        );
    }

    private void recalculateAffectedProjects(
            SQLiteDatabase database,
            int oldProjectId,
            int newProjectId,
            boolean recalculateDerivedProject
    ) {
        if (!recalculateDerivedProject) {
            return;
        }
        if (oldProjectId > 0) {
            projectDao.recalculateProjectProgress(database, oldProjectId, true);
        }
        if (newProjectId > 0 && newProjectId != oldProjectId) {
            projectDao.recalculateProjectProgress(database, newProjectId, true);
        }
    }

    private static void attachFirebaseIdIfMissing(
            SQLiteDatabase database,
            Task existing,
            String firebaseId
    ) {
        if (DataUtils.hasText(existing.getFirebaseId())
                || !DataUtils.hasText(firebaseId)) {
            return;
        }
        ContentValues values = new ContentValues();
        values.put(DatabaseContract.Tasks.FIREBASE_ID, firebaseId.trim());
        database.update(
                DatabaseContract.Tasks.TABLE,
                values,
                DatabaseContract.Tasks.ID + "=? AND " +
                        DatabaseContract.Tasks.USER_ID + "=? AND " +
                        DatabaseContract.Tasks.FIREBASE_ID + " IS NULL",
                new String[]{
                        String.valueOf(existing.getId()),
                        String.valueOf(existing.getUserId())
                }
        );
    }

    private static ContentValues taskValues(
            int userId,
            String stableId,
            String firebaseId,
            int projectId,
            String projectStableId,
            String title,
            String squad,
            String status,
            String dueDate,
            String priority,
            String assignee,
            String syncStatus,
            long createdAt,
            long updatedAt,
            long deletedAt
    ) {
        ContentValues values = new ContentValues();
        values.put(DatabaseContract.Tasks.USER_ID, userId);
        values.put(DatabaseContract.Tasks.STABLE_ID, stableId);
        if (projectId > 0) {
            values.put(DatabaseContract.Tasks.PROJECT_ID, projectId);
        } else {
            values.putNull(DatabaseContract.Tasks.PROJECT_ID);
        }
        if (DataUtils.hasText(projectStableId)) {
            values.put(DatabaseContract.Tasks.PROJECT_STABLE_ID, projectStableId.trim());
        } else {
            values.putNull(DatabaseContract.Tasks.PROJECT_STABLE_ID);
        }
        values.put(DatabaseContract.Tasks.TITLE, DataUtils.trimmed(title));
        values.put(DatabaseContract.Tasks.SQUAD, DataUtils.trimmed(squad));
        values.put(
                DatabaseContract.Tasks.STATUS,
                TaskStatus.normalize(status)
        );
        values.put(DatabaseContract.Tasks.DUE_DATE, DataUtils.trimmed(dueDate));
        values.put(
                DatabaseContract.Tasks.PRIORITY,
                TaskPriority.normalize(priority)
        );
        values.put(DatabaseContract.Tasks.ASSIGNEE, DataUtils.trimmed(assignee));
        if (DataUtils.hasText(firebaseId)) {
            values.put(DatabaseContract.Tasks.FIREBASE_ID, firebaseId.trim());
        } else {
            values.putNull(DatabaseContract.Tasks.FIREBASE_ID);
        }
        values.put(
                DatabaseContract.Tasks.SYNC_STATUS,
                SyncStatus.normalize(syncStatus)
        );
        values.put(DatabaseContract.Tasks.CREATED_AT, createdAt);
        values.put(DatabaseContract.Tasks.UPDATED_AT, updatedAt);
        values.put(DatabaseContract.Tasks.DELETED_AT, Math.max(0L, deletedAt));
        return values;
    }

    private static ContentValues tombstoneValues(long deletedAt, String syncStatus) {
        ContentValues values = new ContentValues();
        values.put(DatabaseContract.Tasks.DELETED_AT, deletedAt);
        values.put(DatabaseContract.Tasks.UPDATED_AT, deletedAt);
        values.put(DatabaseContract.Tasks.SYNC_STATUS, syncStatus);
        return values;
    }

    private static boolean isValidLocalTask(Task task) {
        String title = task == null ? "" : DataUtils.trimmed(task.getTitle());
        String squad = task == null ? "" : DataUtils.trimmed(task.getSquad());
        String assignee = task == null ? "" : DataUtils.trimmed(task.getAssignee());
        return task != null
                && !title.isEmpty()
                && title.length() <= MAX_TITLE_LENGTH
                && squad.length() <= MAX_PERSON_OR_SQUAD_LENGTH
                && assignee.length() <= MAX_PERSON_OR_SQUAD_LENGTH
                && TaskStatus.isCanonical(task.getStatus())
                && TaskPriority.isCanonical(task.getPriority())
                && ValidationUtils.isIsoDate(DataUtils.trimmed(task.getDueDate()))
                && (!DataUtils.hasText(task.getStableId())
                || ValidationUtils.isValidStableId(task.getStableId().trim()));
    }

    private static int findProjectIdByTitle(
            SQLiteDatabase database,
            int userId,
            String title
    ) {
        if (!DataUtils.hasText(title)) {
            return -1;
        }
        try (Cursor cursor = database.query(
                DatabaseContract.Projects.TABLE,
                new String[]{DatabaseContract.Projects.ID},
                DatabaseContract.Projects.USER_ID + "=? AND " +
                        DatabaseContract.Projects.TITLE + "=? AND " +
                        DatabaseContract.Projects.DELETED_AT + "=0",
                new String[]{String.valueOf(userId), title.trim()},
                null,
                null,
                DatabaseContract.Projects.ID,
                "1"
        )) {
            return cursor.moveToFirst() ? cursor.getInt(0) : -1;
        }
    }
}

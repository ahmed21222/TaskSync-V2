package com.example.tasksyncprojectmanagementapp.data.local;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import android.database.sqlite.SQLiteOpenHelper;

import com.example.tasksyncprojectmanagementapp.domain.DataUtils;
import com.example.tasksyncprojectmanagementapp.domain.ValidationUtils;
import com.example.tasksyncprojectmanagementapp.domain.ProjectProgressCalculator;
import com.example.tasksyncprojectmanagementapp.domain.ProjectStatus;
import com.example.tasksyncprojectmanagementapp.domain.SyncStatus;
import com.example.tasksyncprojectmanagementapp.domain.TaskPriority;
import com.example.tasksyncprojectmanagementapp.domain.TaskStatus;

import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Owns schema creation and non-destructive migrations. Data access belongs in the DAO classes.
 */
public final class AppDatabaseHelper extends SQLiteOpenHelper {

    private static final String USERS_V7 = "users_v7";
    private static final String PROJECTS_V7 = "projects_v7";
    private static final String TASKS_V7 = "tasks_v7";
    private static final String DELETIONS_V7 = "sync_deletions_v7";
    private static final int MAX_MIGRATABLE_LEGACY_CREDENTIAL_LENGTH = 4_096;

    public AppDatabaseHelper(Context context) {
        this(context, DatabaseContract.DATABASE_NAME);
    }

    public AppDatabaseHelper(Context context, String databaseName) {
        super(
                context.getApplicationContext(),
                DataUtils.hasText(databaseName)
                        ? databaseName
                        : DatabaseContract.DATABASE_NAME,
                null,
                DatabaseContract.DATABASE_VERSION
        );
    }

    @Override
    public void onConfigure(SQLiteDatabase database) {
        super.onConfigure(database);
        database.setForeignKeyConstraintsEnabled(true);
        // secure_delete returns a result row on Android's SQLite implementation. Using
        // execSQL() here fails on some devices before onCreate()/onUpgrade() can run.
        try (Cursor cursor = database.rawQuery("PRAGMA secure_delete=ON", null)) {
            if (!cursor.moveToFirst() || cursor.getInt(0) != 1) {
                throw new SQLiteException("Could not enable secure deletion");
            }
        }
    }

    @Override
    public void onCreate(SQLiteDatabase database) {
        database.execSQL(createUsersTableSql(DatabaseContract.Users.TABLE));
        database.execSQL(createProjectsTableSql(
                DatabaseContract.Projects.TABLE,
                DatabaseContract.Users.TABLE
        ));
        database.execSQL(createTasksTableSql(
                DatabaseContract.Tasks.TABLE,
                DatabaseContract.Projects.TABLE,
                DatabaseContract.Users.TABLE
        ));
        database.execSQL(createSyncDeletionsTableSql(
                DatabaseContract.SyncDeletions.TABLE,
                DatabaseContract.Users.TABLE
        ));
        database.execSQL(createLegacyOrphanDeletionsTableSql());
        createIndexes(database);
    }

    @Override
    public void onUpgrade(SQLiteDatabase database, int oldVersion, int newVersion) {
        if (oldVersion < 4 || oldVersion > DatabaseContract.DATABASE_VERSION) {
            throw new SQLiteException("Unsupported TaskSync database version " + oldVersion);
        }
        if (oldVersion < 5) {
            migrateLegacyTitleRelationshipToV5(database);
        }
        if (oldVersion < 6) {
            database.execSQL(createLegacySyncDeletionsTableSql());
        }
        if (oldVersion < 7) {
            // Some early/internal v6 builds did not create this table consistently.
            database.execSQL(createLegacySyncDeletionsTableSql());
            migrateToV7(database);
        }
        if (oldVersion < 8) {
            migrateToV8(database);
        }
    }

    @Override
    public void onDowngrade(SQLiteDatabase database, int oldVersion, int newVersion) {
        throw new SQLiteException(
                "Database downgrade would risk user data (" + oldVersion + " to " + newVersion + ")"
        );
    }

    private static String createUsersTableSql(String table) {
        return "CREATE TABLE " + table + " (" +
                DatabaseContract.Users.ID + " INTEGER PRIMARY KEY AUTOINCREMENT, " +
                DatabaseContract.Users.FULL_NAME + " TEXT NOT NULL, " +
                // Runtime DAOs require a valid email. Nullable storage is retained solely so a
                // legacy row with no email can survive migration without inventing an identity.
                DatabaseContract.Users.EMAIL + " TEXT UNIQUE, " +
                DatabaseContract.Users.PHONE + " TEXT NOT NULL DEFAULT '', " +
                DatabaseContract.Users.USERNAME + " TEXT, " +
                DatabaseContract.Users.FIREBASE_UID + " TEXT UNIQUE, " +
                DatabaseContract.Users.LEGACY_PASSWORD_HASH + " BLOB, " +
                DatabaseContract.Users.LEGACY_PASSWORD_SALT + " BLOB, " +
                DatabaseContract.Users.LEGACY_PASSWORD_ITERATIONS + " INTEGER, " +
                DatabaseContract.Users.PASSWORD_RESET_REQUIRED +
                " INTEGER NOT NULL DEFAULT 0 CHECK(" +
                DatabaseContract.Users.PASSWORD_RESET_REQUIRED + " IN (0,1)))";
    }

    private static String createProjectsTableSql(String table, String usersTable) {
        return "CREATE TABLE " + table + " (" +
                DatabaseContract.Projects.ID + " INTEGER PRIMARY KEY AUTOINCREMENT, " +
                DatabaseContract.Projects.STABLE_ID + " TEXT NOT NULL, " +
                DatabaseContract.Projects.TITLE + " TEXT NOT NULL, " +
                DatabaseContract.Projects.MEMBERS + " INTEGER NOT NULL DEFAULT 0 CHECK(" +
                DatabaseContract.Projects.MEMBERS + ">=0), " +
                DatabaseContract.Projects.STATUS + " TEXT NOT NULL DEFAULT '" +
                ProjectStatus.ACTIVE + "' CHECK(" +
                DatabaseContract.Projects.STATUS + " IN ('" +
                ProjectStatus.ACTIVE + "','" +
                ProjectStatus.AT_RISK + "','" +
                ProjectStatus.COMPLETED + "','" +
                ProjectStatus.ARCHIVED + "')), " +
                DatabaseContract.Projects.PROGRESS + " INTEGER NOT NULL DEFAULT 0 CHECK(" +
                DatabaseContract.Projects.PROGRESS + " BETWEEN 0 AND 100), " +
                DatabaseContract.Projects.USER_ID + " INTEGER NOT NULL, " +
                DatabaseContract.Projects.FIREBASE_ID + " TEXT, " +
                DatabaseContract.Projects.SYNC_STATUS + " TEXT NOT NULL DEFAULT '" +
                SyncStatus.PENDING + "' CHECK(" +
                DatabaseContract.Projects.SYNC_STATUS + " IN ('" +
                SyncStatus.PENDING + "','" +
                SyncStatus.SYNCED + "','" +
                SyncStatus.DELETED + "','" +
                SyncStatus.FAILED + "')), " +
                DatabaseContract.Projects.CREATED_AT + " INTEGER NOT NULL, " +
                DatabaseContract.Projects.UPDATED_AT + " INTEGER NOT NULL, " +
                DatabaseContract.Projects.DELETED_AT + " INTEGER NOT NULL DEFAULT 0, " +
                "UNIQUE(" + DatabaseContract.Projects.USER_ID + "," +
                DatabaseContract.Projects.STABLE_ID + "), " +
                "UNIQUE(" + DatabaseContract.Projects.ID + "," +
                DatabaseContract.Projects.USER_ID + "), " +
                "FOREIGN KEY(" + DatabaseContract.Projects.USER_ID + ") REFERENCES " +
                usersTable + "(" + DatabaseContract.Users.ID + ") ON DELETE CASCADE)";
    }

    private static String createTasksTableSql(
            String table,
            String projectsTable,
            String usersTable
    ) {
        return "CREATE TABLE " + table + " (" +
                DatabaseContract.Tasks.ID + " INTEGER PRIMARY KEY AUTOINCREMENT, " +
                DatabaseContract.Tasks.STABLE_ID + " TEXT NOT NULL, " +
                DatabaseContract.Tasks.TITLE + " TEXT NOT NULL, " +
                DatabaseContract.Tasks.PROJECT_ID + " INTEGER, " +
                DatabaseContract.Tasks.PROJECT_STABLE_ID + " TEXT, " +
                DatabaseContract.Tasks.SQUAD + " TEXT NOT NULL DEFAULT '', " +
                DatabaseContract.Tasks.STATUS + " TEXT NOT NULL DEFAULT '" +
                TaskStatus.PENDING + "' CHECK(" +
                DatabaseContract.Tasks.STATUS + " IN ('" +
                TaskStatus.PENDING + "','" +
                TaskStatus.IN_PROGRESS + "','" +
                TaskStatus.COMPLETED + "','" +
                TaskStatus.OVERDUE + "')), " +
                DatabaseContract.Tasks.DUE_DATE + " TEXT NOT NULL DEFAULT '', " +
                DatabaseContract.Tasks.PRIORITY + " TEXT NOT NULL DEFAULT '" +
                TaskPriority.LOW + "' CHECK(" +
                DatabaseContract.Tasks.PRIORITY + " IN ('" +
                TaskPriority.LOW + "','" +
                TaskPriority.MEDIUM + "','" +
                TaskPriority.HIGH + "')), " +
                DatabaseContract.Tasks.ASSIGNEE + " TEXT NOT NULL DEFAULT '', " +
                DatabaseContract.Tasks.USER_ID + " INTEGER NOT NULL, " +
                DatabaseContract.Tasks.FIREBASE_ID + " TEXT, " +
                DatabaseContract.Tasks.SYNC_STATUS + " TEXT NOT NULL DEFAULT '" +
                SyncStatus.PENDING + "' CHECK(" +
                DatabaseContract.Tasks.SYNC_STATUS + " IN ('" +
                SyncStatus.PENDING + "','" +
                SyncStatus.SYNCED + "','" +
                SyncStatus.DELETED + "','" +
                SyncStatus.FAILED + "')), " +
                DatabaseContract.Tasks.CREATED_AT + " INTEGER NOT NULL, " +
                DatabaseContract.Tasks.UPDATED_AT + " INTEGER NOT NULL, " +
                DatabaseContract.Tasks.DELETED_AT + " INTEGER NOT NULL DEFAULT 0, " +
                "UNIQUE(" + DatabaseContract.Tasks.USER_ID + "," +
                DatabaseContract.Tasks.STABLE_ID + "), " +
                "FOREIGN KEY(" + DatabaseContract.Tasks.PROJECT_ID + "," +
                DatabaseContract.Tasks.USER_ID + ") REFERENCES " + projectsTable + "(" +
                DatabaseContract.Projects.ID + "," + DatabaseContract.Projects.USER_ID +
                ") ON DELETE CASCADE, " +
                "FOREIGN KEY(" + DatabaseContract.Tasks.USER_ID + ") REFERENCES " +
                usersTable + "(" + DatabaseContract.Users.ID + ") ON DELETE CASCADE)";
    }

    private static String createSyncDeletionsTableSql(String table, String usersTable) {
        return "CREATE TABLE " + table + " (" +
                DatabaseContract.SyncDeletions.ID +
                " INTEGER PRIMARY KEY AUTOINCREMENT, " +
                DatabaseContract.SyncDeletions.ENTITY_TYPE +
                " TEXT NOT NULL CHECK(" + DatabaseContract.SyncDeletions.ENTITY_TYPE +
                " IN ('project','task')), " +
                DatabaseContract.SyncDeletions.STABLE_ID + " TEXT NOT NULL, " +
                DatabaseContract.SyncDeletions.FIREBASE_ID + " TEXT, " +
                DatabaseContract.SyncDeletions.USER_ID + " INTEGER NOT NULL, " +
                DatabaseContract.SyncDeletions.CREATED_AT + " INTEGER NOT NULL, " +
                DatabaseContract.SyncDeletions.UPDATED_AT + " INTEGER NOT NULL, " +
                "UNIQUE(" + DatabaseContract.SyncDeletions.USER_ID + "," +
                DatabaseContract.SyncDeletions.ENTITY_TYPE + "," +
                DatabaseContract.SyncDeletions.STABLE_ID + "), " +
                "FOREIGN KEY(" + DatabaseContract.SyncDeletions.USER_ID + ") REFERENCES " +
                usersTable + "(" + DatabaseContract.Users.ID + ") ON DELETE CASCADE)";
    }

    private static String createLegacyOrphanDeletionsTableSql() {
        return "CREATE TABLE IF NOT EXISTS " +
                DatabaseContract.LegacyOrphanDeletions.TABLE + " (" +
                DatabaseContract.LegacyOrphanDeletions.ID + " INTEGER PRIMARY KEY, " +
                DatabaseContract.LegacyOrphanDeletions.ENTITY_TYPE + " TEXT, " +
                DatabaseContract.LegacyOrphanDeletions.FIREBASE_ID + " TEXT, " +
                DatabaseContract.LegacyOrphanDeletions.LEGACY_USER_ID +
                " INTEGER NOT NULL, " +
                DatabaseContract.LegacyOrphanDeletions.CREATED_AT +
                " INTEGER NOT NULL, " +
                DatabaseContract.LegacyOrphanDeletions.UPDATED_AT +
                " INTEGER NOT NULL, " +
                DatabaseContract.LegacyOrphanDeletions.REASON + " TEXT NOT NULL)";
    }

    private static void createIndexes(SQLiteDatabase database) {
        database.execSQL("CREATE INDEX IF NOT EXISTS idx_projects_user_visible_updated ON " +
                DatabaseContract.Projects.TABLE + "(" +
                DatabaseContract.Projects.USER_ID + "," +
                DatabaseContract.Projects.DELETED_AT + "," +
                DatabaseContract.Projects.UPDATED_AT + ")");
        database.execSQL("CREATE INDEX IF NOT EXISTS idx_projects_user_dirty ON " +
                DatabaseContract.Projects.TABLE + "(" +
                DatabaseContract.Projects.USER_ID + "," +
                DatabaseContract.Projects.SYNC_STATUS + "," +
                DatabaseContract.Projects.UPDATED_AT + ")");
        database.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS idx_projects_owner_firebase ON " +
                DatabaseContract.Projects.TABLE + "(" +
                DatabaseContract.Projects.USER_ID + "," +
                DatabaseContract.Projects.FIREBASE_ID + ") WHERE " +
                DatabaseContract.Projects.FIREBASE_ID + " IS NOT NULL");

        database.execSQL("CREATE INDEX IF NOT EXISTS idx_tasks_user_visible_updated ON " +
                DatabaseContract.Tasks.TABLE + "(" +
                DatabaseContract.Tasks.USER_ID + "," +
                DatabaseContract.Tasks.DELETED_AT + "," +
                DatabaseContract.Tasks.UPDATED_AT + ")");
        database.execSQL("CREATE INDEX IF NOT EXISTS idx_tasks_project_visible ON " +
                DatabaseContract.Tasks.TABLE + "(" +
                DatabaseContract.Tasks.PROJECT_ID + "," +
                DatabaseContract.Tasks.DELETED_AT + ")");
        database.execSQL("CREATE INDEX IF NOT EXISTS idx_tasks_owner_project_stable ON " +
                DatabaseContract.Tasks.TABLE + "(" +
                DatabaseContract.Tasks.USER_ID + "," +
                DatabaseContract.Tasks.PROJECT_STABLE_ID + ")");
        database.execSQL("CREATE INDEX IF NOT EXISTS idx_tasks_user_dirty ON " +
                DatabaseContract.Tasks.TABLE + "(" +
                DatabaseContract.Tasks.USER_ID + "," +
                DatabaseContract.Tasks.SYNC_STATUS + "," +
                DatabaseContract.Tasks.UPDATED_AT + ")");
        database.execSQL("CREATE INDEX IF NOT EXISTS idx_tasks_notification ON " +
                DatabaseContract.Tasks.TABLE + "(" +
                DatabaseContract.Tasks.USER_ID + "," +
                DatabaseContract.Tasks.DELETED_AT + "," +
                DatabaseContract.Tasks.STATUS + "," +
                DatabaseContract.Tasks.DUE_DATE + ")");
        database.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS idx_tasks_owner_firebase ON " +
                DatabaseContract.Tasks.TABLE + "(" +
                DatabaseContract.Tasks.USER_ID + "," +
                DatabaseContract.Tasks.FIREBASE_ID + ") WHERE " +
                DatabaseContract.Tasks.FIREBASE_ID + " IS NOT NULL");

        database.execSQL("CREATE INDEX IF NOT EXISTS idx_deletions_user_updated ON " +
                DatabaseContract.SyncDeletions.TABLE + "(" +
                DatabaseContract.SyncDeletions.USER_ID + "," +
                DatabaseContract.SyncDeletions.UPDATED_AT + ")");
        database.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS idx_users_firebase_uid ON " +
                DatabaseContract.Users.TABLE + "(" +
                DatabaseContract.Users.FIREBASE_UID + ") WHERE " +
                DatabaseContract.Users.FIREBASE_UID + " IS NOT NULL");
        database.execSQL("CREATE INDEX IF NOT EXISTS idx_orphan_deletions_legacy_user ON " +
                DatabaseContract.LegacyOrphanDeletions.TABLE + "(" +
                DatabaseContract.LegacyOrphanDeletions.LEGACY_USER_ID + ")");
    }

    /**
     * Converts the v4 title relationship to numeric project IDs before the v7 rebuild.
     */
    private static void migrateLegacyTitleRelationshipToV5(SQLiteDatabase database) {
        long now = DataUtils.nowUtcMillis();
        ensureColumn(
                database,
                DatabaseContract.Users.TABLE,
                DatabaseContract.Users.FIREBASE_UID,
                "TEXT"
        );

        String projectsV5 = "projects_v5";
        String tasksV5 = "tasks_v5";
        database.execSQL(createLegacyProjectsV5Sql(projectsV5));
        database.execSQL(createLegacyTasksV5Sql(tasksV5, projectsV5));

        database.execSQL(
                "INSERT INTO " + projectsV5 + " (" +
                        DatabaseContract.Projects.ID + "," +
                        DatabaseContract.Projects.TITLE + "," +
                        DatabaseContract.Projects.MEMBERS + "," +
                        DatabaseContract.Projects.STATUS + "," +
                        DatabaseContract.Projects.PROGRESS + "," +
                        DatabaseContract.Projects.USER_ID + "," +
                        DatabaseContract.Projects.FIREBASE_ID + "," +
                        DatabaseContract.Projects.SYNC_STATUS + "," +
                        DatabaseContract.Projects.CREATED_AT + "," +
                        DatabaseContract.Projects.UPDATED_AT + ") " +
                        "SELECT " + DatabaseContract.Projects.ID + "," +
                        "COALESCE(" + DatabaseContract.Projects.TITLE + ",'Untitled')," +
                        "MAX(0,COALESCE(" + DatabaseContract.Projects.MEMBERS + ",0))," +
                        "COALESCE(" + DatabaseContract.Projects.STATUS + ",'active')," +
                        "MIN(100,MAX(0,COALESCE(" + DatabaseContract.Projects.PROGRESS + ",0)))," +
                        DatabaseContract.Projects.USER_ID + ",NULL,?,?,? FROM " +
                        DatabaseContract.Projects.TABLE,
                new Object[]{SyncStatus.PENDING, now, now}
        );

        database.execSQL(
                "INSERT INTO " + tasksV5 + " (" +
                        DatabaseContract.Tasks.ID + "," +
                        DatabaseContract.Tasks.TITLE + "," +
                        DatabaseContract.Tasks.PROJECT_ID + "," +
                        DatabaseContract.Tasks.SQUAD + "," +
                        DatabaseContract.Tasks.STATUS + "," +
                        DatabaseContract.Tasks.DUE_DATE + "," +
                        DatabaseContract.Tasks.PRIORITY + "," +
                        DatabaseContract.Tasks.ASSIGNEE + "," +
                        DatabaseContract.Tasks.USER_ID + "," +
                        DatabaseContract.Tasks.FIREBASE_ID + "," +
                        DatabaseContract.Tasks.SYNC_STATUS + "," +
                        DatabaseContract.Tasks.CREATED_AT + "," +
                        DatabaseContract.Tasks.UPDATED_AT + ") " +
                        "SELECT t." + DatabaseContract.Tasks.ID + "," +
                        "COALESCE(t." + DatabaseContract.Tasks.TITLE + ",'Untitled')," +
                        "(SELECT MIN(p." + DatabaseContract.Projects.ID + ") FROM " +
                        projectsV5 + " p WHERE p." + DatabaseContract.Projects.USER_ID +
                        "=t." + DatabaseContract.Tasks.USER_ID + " AND p." +
                        DatabaseContract.Projects.TITLE + "=t." +
                        DatabaseContract.Tasks.LEGACY_PROJECT_TITLE + ")," +
                        "COALESCE(t." + DatabaseContract.Tasks.SQUAD + ",'')," +
                        "COALESCE(t." + DatabaseContract.Tasks.STATUS + ",'pending')," +
                        "COALESCE(t." + DatabaseContract.Tasks.DUE_DATE + ",'')," +
                        "COALESCE(t." + DatabaseContract.Tasks.PRIORITY + ",'low')," +
                        "COALESCE(t." + DatabaseContract.Tasks.ASSIGNEE + ",'')," +
                        "t." + DatabaseContract.Tasks.USER_ID + ",NULL,?,?,? FROM " +
                        DatabaseContract.Tasks.TABLE + " t",
                new Object[]{SyncStatus.PENDING, now, now}
        );

        assertSameRowCount(
                database,
                DatabaseContract.Projects.TABLE,
                projectsV5,
                "projects v4-v5"
        );
        assertSameRowCount(database, DatabaseContract.Tasks.TABLE, tasksV5, "tasks v4-v5");

        database.execSQL("DROP TABLE " + DatabaseContract.Tasks.TABLE);
        database.execSQL("DROP TABLE " + DatabaseContract.Projects.TABLE);
        database.execSQL("ALTER TABLE " + projectsV5 + " RENAME TO " +
                DatabaseContract.Projects.TABLE);
        database.execSQL("ALTER TABLE " + tasksV5 + " RENAME TO " +
                DatabaseContract.Tasks.TABLE);
    }

    private static String createLegacyProjectsV5Sql(String table) {
        return "CREATE TABLE " + table + " (" +
                DatabaseContract.Projects.ID + " INTEGER PRIMARY KEY AUTOINCREMENT," +
                DatabaseContract.Projects.TITLE + " TEXT NOT NULL," +
                DatabaseContract.Projects.MEMBERS + " INTEGER NOT NULL DEFAULT 0," +
                DatabaseContract.Projects.STATUS + " TEXT NOT NULL DEFAULT 'active'," +
                DatabaseContract.Projects.PROGRESS + " INTEGER NOT NULL DEFAULT 0," +
                DatabaseContract.Projects.USER_ID + " INTEGER NOT NULL," +
                DatabaseContract.Projects.FIREBASE_ID + " TEXT UNIQUE," +
                DatabaseContract.Projects.SYNC_STATUS + " TEXT NOT NULL DEFAULT 'pending'," +
                DatabaseContract.Projects.CREATED_AT + " INTEGER NOT NULL," +
                DatabaseContract.Projects.UPDATED_AT + " INTEGER NOT NULL," +
                "FOREIGN KEY(" + DatabaseContract.Projects.USER_ID + ") REFERENCES " +
                DatabaseContract.Users.TABLE + "(" + DatabaseContract.Users.ID +
                ") ON DELETE CASCADE)";
    }

    private static String createLegacyTasksV5Sql(String table, String projectsTable) {
        return "CREATE TABLE " + table + " (" +
                DatabaseContract.Tasks.ID + " INTEGER PRIMARY KEY AUTOINCREMENT," +
                DatabaseContract.Tasks.TITLE + " TEXT NOT NULL," +
                DatabaseContract.Tasks.PROJECT_ID + " INTEGER," +
                DatabaseContract.Tasks.SQUAD + " TEXT," +
                DatabaseContract.Tasks.STATUS + " TEXT NOT NULL DEFAULT 'Pending'," +
                DatabaseContract.Tasks.DUE_DATE + " TEXT NOT NULL," +
                DatabaseContract.Tasks.PRIORITY + " TEXT NOT NULL," +
                DatabaseContract.Tasks.ASSIGNEE + " TEXT NOT NULL," +
                DatabaseContract.Tasks.USER_ID + " INTEGER NOT NULL," +
                DatabaseContract.Tasks.FIREBASE_ID + " TEXT UNIQUE," +
                DatabaseContract.Tasks.SYNC_STATUS + " TEXT NOT NULL DEFAULT 'pending'," +
                DatabaseContract.Tasks.CREATED_AT + " INTEGER NOT NULL," +
                DatabaseContract.Tasks.UPDATED_AT + " INTEGER NOT NULL," +
                "FOREIGN KEY(" + DatabaseContract.Tasks.PROJECT_ID + ") REFERENCES " +
                projectsTable + "(" + DatabaseContract.Projects.ID + ") ON DELETE CASCADE," +
                "FOREIGN KEY(" + DatabaseContract.Tasks.USER_ID + ") REFERENCES " +
                DatabaseContract.Users.TABLE + "(" + DatabaseContract.Users.ID +
                ") ON DELETE CASCADE)";
    }

    private static String createLegacySyncDeletionsTableSql() {
        return "CREATE TABLE IF NOT EXISTS " + DatabaseContract.SyncDeletions.TABLE + " (" +
                DatabaseContract.SyncDeletions.ID + " INTEGER PRIMARY KEY AUTOINCREMENT," +
                DatabaseContract.SyncDeletions.ENTITY_TYPE + " TEXT NOT NULL," +
                DatabaseContract.SyncDeletions.FIREBASE_ID + " TEXT NOT NULL," +
                DatabaseContract.SyncDeletions.USER_ID + " INTEGER NOT NULL," +
                DatabaseContract.SyncDeletions.CREATED_AT + " INTEGER NOT NULL)";
    }

    private static void migrateToV7(SQLiteDatabase database) {
        /*
         * This is a verified copy-and-swap migration, not a destructive drop/recreate upgrade.
         * SQLiteOpenHelper invokes onUpgrade inside its transaction: any insert, row-count, or
         * foreign-key failure rolls the entire operation back to the intact legacy schema.
         * Legacy tables are removed only after every row has copied successfully.
         */
        database.execSQL(createUsersTableSql(USERS_V7));
        database.execSQL(createProjectsTableSql(PROJECTS_V7, USERS_V7));
        database.execSQL(createTasksTableSql(TASKS_V7, PROJECTS_V7, USERS_V7));
        database.execSQL(createSyncDeletionsTableSql(DELETIONS_V7, USERS_V7));
        database.execSQL(createLegacyOrphanDeletionsTableSql());

        copyUsersToV7(database);
        copyProjectsToV7(database);
        copyTasksToV7(database);
        DeletionMigrationResult deletionResult = copyDeletionsToV7(database);

        assertSameRowCount(database, DatabaseContract.Users.TABLE, USERS_V7, "users v7");
        assertSameRowCount(
                database,
                DatabaseContract.Projects.TABLE,
                PROJECTS_V7,
                "projects v7"
        );
        assertSameRowCount(database, DatabaseContract.Tasks.TABLE, TASKS_V7, "tasks v7");
        assertDestinationRowCount(
                database,
                deletionResult.operationalCount,
                DELETIONS_V7,
                "deletions v7"
        );
        assertDestinationRowCount(
                database,
                deletionResult.quarantinedCount,
                DatabaseContract.LegacyOrphanDeletions.TABLE,
                "quarantined deletions v7"
        );

        database.execSQL("DROP TABLE " + DatabaseContract.Tasks.TABLE);
        database.execSQL("DROP TABLE " + DatabaseContract.Projects.TABLE);
        database.execSQL("DROP TABLE " + DatabaseContract.SyncDeletions.TABLE);
        database.execSQL("DROP TABLE " + DatabaseContract.Users.TABLE);

        database.execSQL("ALTER TABLE " + USERS_V7 + " RENAME TO " +
                DatabaseContract.Users.TABLE);
        database.execSQL("ALTER TABLE " + PROJECTS_V7 + " RENAME TO " +
                DatabaseContract.Projects.TABLE);
        database.execSQL("ALTER TABLE " + TASKS_V7 + " RENAME TO " +
                DatabaseContract.Tasks.TABLE);
        database.execSQL("ALTER TABLE " + DELETIONS_V7 + " RENAME TO " +
                DatabaseContract.SyncDeletions.TABLE);

        createIndexes(database);
        recalculateMigratedProjects(database);
        verifyForeignKeys(database);
    }

    private static void migrateToV8(SQLiteDatabase database) {
        database.execSQL(createLegacyOrphanDeletionsTableSql());
        // A legacy-only row without a complete verifier cannot authenticate locally. Keep the
        // row and its data, but force the safe Firebase reset/setup path instead of presenting it
        // as a usable credential.
        ContentValues requiresReset = new ContentValues();
        requiresReset.put(DatabaseContract.Users.PASSWORD_RESET_REQUIRED, 1);
        database.update(
                DatabaseContract.Users.TABLE,
                requiresReset,
                "(" + DatabaseContract.Users.FIREBASE_UID + " IS NULL OR TRIM(" +
                        DatabaseContract.Users.FIREBASE_UID + ")='') AND (" +
                        DatabaseContract.Users.LEGACY_PASSWORD_HASH + " IS NULL OR " +
                        DatabaseContract.Users.LEGACY_PASSWORD_SALT + " IS NULL OR " +
                        DatabaseContract.Users.LEGACY_PASSWORD_ITERATIONS +
                        " IS NULL OR " +
                        DatabaseContract.Users.LEGACY_PASSWORD_ITERATIONS + "<=0)",
                null
        );
        createIndexes(database);
        verifyForeignKeys(database);
    }

    private static void copyUsersToV7(SQLiteDatabase database) {
        Map<String, Integer> firebaseUidCounts = legacyFirebaseUidCounts(database);
        String[] columns = {
                DatabaseContract.Users.ID,
                DatabaseContract.Users.FULL_NAME,
                DatabaseContract.Users.EMAIL,
                DatabaseContract.Users.LEGACY_PLAINTEXT_PASSWORD,
                DatabaseContract.Users.PHONE,
                DatabaseContract.Users.USERNAME,
                DatabaseContract.Users.FIREBASE_UID
        };
        try (Cursor cursor = database.query(
                DatabaseContract.Users.TABLE,
                columns,
                null,
                null,
                null,
                null,
                DatabaseContract.Users.ID
        )) {
            while (cursor.moveToNext()) {
                int userId = cursor.getInt(0);
                // Preserve the exact legacy value. Trimming here can collapse two distinct v6
                // rows and either roll the upgrade back forever or make an email lookup select
                // the wrong owner. Runtime Firebase paths still require a validated email.
                String email = cursor.isNull(2) ? null : cursor.getString(2);
                String fullName = DataUtils.trimmed(cursor.getString(1));
                if (!DataUtils.hasText(fullName)) {
                    fullName = fallbackName(email);
                }

                ContentValues values = new ContentValues();
                values.put(DatabaseContract.Users.ID, userId);
                values.put(DatabaseContract.Users.FULL_NAME, fullName);
                if (email == null) {
                    values.putNull(DatabaseContract.Users.EMAIL);
                } else {
                    values.put(DatabaseContract.Users.EMAIL, email);
                }
                values.put(
                        DatabaseContract.Users.PHONE,
                        DataUtils.trimmed(cursor.getString(4))
                );
                putNullableText(
                        values,
                        DatabaseContract.Users.USERNAME,
                        cursor.getString(5)
                );
                String firebaseUid = DataUtils.trimmed(cursor.getString(6));
                boolean hasUniqueFirebaseIdentity = DataUtils.hasText(firebaseUid)
                        && firebaseUidCounts.getOrDefault(firebaseUid, 0) == 1;
                if (hasUniqueFirebaseIdentity) {
                    values.put(DatabaseContract.Users.FIREBASE_UID, firebaseUid);
                } else {
                    // A duplicated legacy UID cannot prove either row's ownership.
                    values.putNull(DatabaseContract.Users.FIREBASE_UID);
                }

                String plaintext = cursor.getString(3);
                boolean migratableCredential = !hasUniqueFirebaseIdentity
                        && plaintext != null
                        && !plaintext.isEmpty()
                        && plaintext.length() <= MAX_MIGRATABLE_LEGACY_CREDENTIAL_LENGTH;
                if (migratableCredential) {
                    char[] credential = plaintext.toCharArray();
                    try {
                        LegacyCredentialHasher.Verifier verifier =
                                LegacyCredentialHasher.create(credential);
                        values.put(
                                DatabaseContract.Users.LEGACY_PASSWORD_HASH,
                                verifier.hash
                        );
                        values.put(
                                DatabaseContract.Users.LEGACY_PASSWORD_SALT,
                                verifier.salt
                        );
                        values.put(
                                DatabaseContract.Users.LEGACY_PASSWORD_ITERATIONS,
                                verifier.iterations
                        );
                        values.put(DatabaseContract.Users.PASSWORD_RESET_REQUIRED, 0);
                    } catch (GeneralSecurityException | RuntimeException exception) {
                        values.putNull(DatabaseContract.Users.LEGACY_PASSWORD_HASH);
                        values.putNull(DatabaseContract.Users.LEGACY_PASSWORD_SALT);
                        values.putNull(DatabaseContract.Users.LEGACY_PASSWORD_ITERATIONS);
                        values.put(DatabaseContract.Users.PASSWORD_RESET_REQUIRED, 1);
                    } finally {
                        Arrays.fill(credential, '\0');
                        clearLegacyPlaintext(database, userId);
                    }
                } else {
                    values.putNull(DatabaseContract.Users.LEGACY_PASSWORD_HASH);
                    values.putNull(DatabaseContract.Users.LEGACY_PASSWORD_SALT);
                    values.putNull(DatabaseContract.Users.LEGACY_PASSWORD_ITERATIONS);
                    values.put(
                            DatabaseContract.Users.PASSWORD_RESET_REQUIRED,
                            hasUniqueFirebaseIdentity ? 0 : 1
                    );
                    if (plaintext != null) {
                        clearLegacyPlaintext(database, userId);
                    }
                }
                database.insertOrThrow(USERS_V7, null, values);
            }
        }
    }

    private static Map<String, Integer> legacyFirebaseUidCounts(SQLiteDatabase database) {
        Map<String, Integer> counts = new HashMap<>();
        try (Cursor cursor = database.query(
                DatabaseContract.Users.TABLE,
                new String[]{DatabaseContract.Users.FIREBASE_UID},
                DatabaseContract.Users.FIREBASE_UID + " IS NOT NULL",
                null,
                null,
                null,
                null
        )) {
            while (cursor.moveToNext()) {
                String uid = DataUtils.trimmed(cursor.getString(0));
                if (uid.isEmpty()) {
                    continue;
                }
                counts.put(uid, counts.getOrDefault(uid, 0) + 1);
            }
        }
        return counts;
    }

    private static void clearLegacyPlaintext(SQLiteDatabase database, int userId) {
        ContentValues clearPlaintext = new ContentValues();
        clearPlaintext.putNull(DatabaseContract.Users.LEGACY_PLAINTEXT_PASSWORD);
        database.update(
                DatabaseContract.Users.TABLE,
                clearPlaintext,
                DatabaseContract.Users.ID + "=?",
                new String[]{String.valueOf(userId)}
        );
    }

    private static void copyProjectsToV7(SQLiteDatabase database) {
        String[] columns = {
                DatabaseContract.Projects.ID,
                DatabaseContract.Projects.TITLE,
                DatabaseContract.Projects.MEMBERS,
                DatabaseContract.Projects.STATUS,
                DatabaseContract.Projects.PROGRESS,
                DatabaseContract.Projects.USER_ID,
                DatabaseContract.Projects.FIREBASE_ID,
                DatabaseContract.Projects.SYNC_STATUS,
                DatabaseContract.Projects.CREATED_AT,
                DatabaseContract.Projects.UPDATED_AT
        };
        try (Cursor cursor = database.query(
                DatabaseContract.Projects.TABLE,
                columns,
                null,
                null,
                null,
                null,
                DatabaseContract.Projects.ID
        )) {
            while (cursor.moveToNext()) {
                long now = DataUtils.nowUtcMillis();
                long createdAt = positiveOrFallback(cursor.getLong(8), now);
                long updatedAt = Math.max(
                        createdAt,
                        positiveOrFallback(cursor.getLong(9), createdAt)
                );
                ContentValues values = new ContentValues();
                String firebaseId = DataUtils.trimmed(cursor.getString(6));
                values.put(DatabaseContract.Projects.ID, cursor.getInt(0));
                values.put(
                        DatabaseContract.Projects.STABLE_ID,
                        migratedStableId(firebaseId)
                );
                values.put(
                        DatabaseContract.Projects.TITLE,
                        fallbackTitle(cursor.getString(1), "Untitled Project")
                );
                values.put(DatabaseContract.Projects.MEMBERS, Math.max(0, cursor.getInt(2)));
                values.put(
                        DatabaseContract.Projects.STATUS,
                        ProjectStatus.normalize(cursor.getString(3))
                );
                values.put(
                        DatabaseContract.Projects.PROGRESS,
                        DataUtils.clampProgress(cursor.getInt(4))
                );
                values.put(DatabaseContract.Projects.USER_ID, cursor.getInt(5));
                putNullableText(
                        values,
                        DatabaseContract.Projects.FIREBASE_ID,
                        firebaseId
                );
                // Stable IDs are new in v7, so every migrated row must be published once.
                values.put(
                        DatabaseContract.Projects.SYNC_STATUS,
                        SyncStatus.PENDING
                );
                values.put(DatabaseContract.Projects.CREATED_AT, createdAt);
                values.put(DatabaseContract.Projects.UPDATED_AT, updatedAt);
                values.put(DatabaseContract.Projects.DELETED_AT, 0L);
                database.insertOrThrow(PROJECTS_V7, null, values);
            }
        }
    }

    private static void copyTasksToV7(SQLiteDatabase database) {
        String[] columns = {
                DatabaseContract.Tasks.ID,
                DatabaseContract.Tasks.TITLE,
                DatabaseContract.Tasks.PROJECT_ID,
                DatabaseContract.Tasks.SQUAD,
                DatabaseContract.Tasks.STATUS,
                DatabaseContract.Tasks.DUE_DATE,
                DatabaseContract.Tasks.PRIORITY,
                DatabaseContract.Tasks.ASSIGNEE,
                DatabaseContract.Tasks.USER_ID,
                DatabaseContract.Tasks.FIREBASE_ID,
                DatabaseContract.Tasks.SYNC_STATUS,
                DatabaseContract.Tasks.CREATED_AT,
                DatabaseContract.Tasks.UPDATED_AT
        };
        try (Cursor cursor = database.query(
                DatabaseContract.Tasks.TABLE,
                columns,
                null,
                null,
                null,
                null,
                DatabaseContract.Tasks.ID
        )) {
            while (cursor.moveToNext()) {
                long now = DataUtils.nowUtcMillis();
                long createdAt = positiveOrFallback(cursor.getLong(11), now);
                long updatedAt = Math.max(
                        createdAt,
                        positiveOrFallback(cursor.getLong(12), createdAt)
                );
                ContentValues values = new ContentValues();
                String firebaseId = DataUtils.trimmed(cursor.getString(9));
                values.put(DatabaseContract.Tasks.ID, cursor.getInt(0));
                values.put(
                        DatabaseContract.Tasks.STABLE_ID,
                        migratedStableId(firebaseId)
                );
                values.put(
                        DatabaseContract.Tasks.TITLE,
                        fallbackTitle(cursor.getString(1), "Untitled Task")
                );
                if (cursor.isNull(2)) {
                    values.putNull(DatabaseContract.Tasks.PROJECT_ID);
                    values.putNull(DatabaseContract.Tasks.PROJECT_STABLE_ID);
                } else {
                    int projectId = cursor.getInt(2);
                    String projectStableId =
                            findProjectStableId(database, projectId, cursor.getInt(8));
                    if (DataUtils.hasText(projectStableId)) {
                        values.put(DatabaseContract.Tasks.PROJECT_ID, projectId);
                        values.put(
                                DatabaseContract.Tasks.PROJECT_STABLE_ID,
                                projectStableId
                        );
                    } else {
                        // Preserve a dangling legacy task as an orphan instead of failing or
                        // deleting it. Normal UI queries hide it; sync repair can inspect it.
                        values.putNull(DatabaseContract.Tasks.PROJECT_ID);
                        values.putNull(DatabaseContract.Tasks.PROJECT_STABLE_ID);
                    }
                }
                values.put(
                        DatabaseContract.Tasks.SQUAD,
                        DataUtils.trimmed(cursor.getString(3))
                );
                values.put(
                        DatabaseContract.Tasks.STATUS,
                        TaskStatus.normalize(cursor.getString(4))
                );
                values.put(
                        DatabaseContract.Tasks.DUE_DATE,
                        DataUtils.trimmed(cursor.getString(5))
                );
                values.put(
                        DatabaseContract.Tasks.PRIORITY,
                        TaskPriority.normalize(cursor.getString(6))
                );
                values.put(
                        DatabaseContract.Tasks.ASSIGNEE,
                        DataUtils.trimmed(cursor.getString(7))
                );
                values.put(DatabaseContract.Tasks.USER_ID, cursor.getInt(8));
                putNullableText(
                        values,
                        DatabaseContract.Tasks.FIREBASE_ID,
                        firebaseId
                );
                values.put(
                        DatabaseContract.Tasks.SYNC_STATUS,
                        SyncStatus.PENDING
                );
                values.put(DatabaseContract.Tasks.CREATED_AT, createdAt);
                values.put(DatabaseContract.Tasks.UPDATED_AT, updatedAt);
                values.put(DatabaseContract.Tasks.DELETED_AT, 0L);
                database.insertOrThrow(TASKS_V7, null, values);
            }
        }
    }

    private static DeletionMigrationResult copyDeletionsToV7(SQLiteDatabase database) {
        String[] columns = {
                DatabaseContract.SyncDeletions.ID,
                DatabaseContract.SyncDeletions.ENTITY_TYPE,
                DatabaseContract.SyncDeletions.FIREBASE_ID,
                DatabaseContract.SyncDeletions.USER_ID,
                DatabaseContract.SyncDeletions.CREATED_AT
        };
        Map<String, DeletionMigrationRecord> records = new LinkedHashMap<>();
        int quarantinedCount = 0;
        try (Cursor cursor = database.query(
                DatabaseContract.SyncDeletions.TABLE,
                columns,
                null,
                null,
                null,
                null,
                DatabaseContract.SyncDeletions.ID
        )) {
            while (cursor.moveToNext()) {
                long createdAt = positiveOrFallback(
                        cursor.getLong(4),
                        DataUtils.nowUtcMillis()
                );
                int deletionId = cursor.getInt(0);
                String legacyEntityType = cursor.getString(1);
                String entityType = normalizeLegacyDeletionType(legacyEntityType);
                String firebaseId = DataUtils.trimmed(cursor.getString(2));
                int userId = cursor.getInt(3);
                String quarantineReason = null;
                if (entityType == null) {
                    quarantineReason = "invalid_entity_type";
                } else if (!ValidationUtils.isValidStableId(firebaseId)) {
                    quarantineReason = "invalid_remote_id";
                } else if (!migrationUserExists(database, userId)) {
                    quarantineReason = "missing_owner";
                }
                if (quarantineReason != null) {
                    quarantineLegacyDeletion(
                            database,
                            deletionId,
                            legacyEntityType,
                            firebaseId,
                            userId,
                            createdAt,
                            quarantineReason
                    );
                    quarantinedCount++;
                    continue;
                }
                String key = userId + "\u001f" + entityType + "\u001f" + firebaseId;
                DeletionMigrationRecord existing = records.get(key);
                if (existing == null) {
                    records.put(
                            key,
                            new DeletionMigrationRecord(
                                    cursor.getInt(0),
                                    userId,
                                    entityType,
                                    migratedStableId(firebaseId),
                                    firebaseId,
                                    createdAt,
                                    createdAt
                            )
                    );
                } else {
                    existing.createdAt = Math.min(existing.createdAt, createdAt);
                    existing.updatedAt = Math.max(existing.updatedAt, createdAt);
                }
            }
        }
        for (DeletionMigrationRecord record : records.values()) {
            ContentValues values = new ContentValues();
            values.put(DatabaseContract.SyncDeletions.ID, record.id);
            values.put(DatabaseContract.SyncDeletions.ENTITY_TYPE, record.entityType);
            values.put(DatabaseContract.SyncDeletions.STABLE_ID, record.stableId);
            putNullableText(
                    values,
                    DatabaseContract.SyncDeletions.FIREBASE_ID,
                    record.firebaseId
            );
            values.put(DatabaseContract.SyncDeletions.USER_ID, record.userId);
            values.put(DatabaseContract.SyncDeletions.CREATED_AT, record.createdAt);
            values.put(DatabaseContract.SyncDeletions.UPDATED_AT, record.updatedAt);
            database.insertOrThrow(DELETIONS_V7, null, values);
        }
        return new DeletionMigrationResult(records.size(), quarantinedCount);
    }

    private static boolean migrationUserExists(SQLiteDatabase database, int userId) {
        try (Cursor cursor = database.query(
                USERS_V7,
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

    private static void quarantineLegacyDeletion(
            SQLiteDatabase database,
            int deletionId,
            String entityType,
            String firebaseId,
            int legacyUserId,
            long createdAt,
            String reason
    ) {
        ContentValues values = new ContentValues();
        values.put(DatabaseContract.LegacyOrphanDeletions.ID, deletionId);
        if (entityType == null) {
            values.putNull(DatabaseContract.LegacyOrphanDeletions.ENTITY_TYPE);
        } else {
            values.put(DatabaseContract.LegacyOrphanDeletions.ENTITY_TYPE, entityType);
        }
        if (firebaseId.isEmpty()) {
            values.putNull(DatabaseContract.LegacyOrphanDeletions.FIREBASE_ID);
        } else {
            values.put(DatabaseContract.LegacyOrphanDeletions.FIREBASE_ID, firebaseId);
        }
        values.put(DatabaseContract.LegacyOrphanDeletions.LEGACY_USER_ID, legacyUserId);
        values.put(DatabaseContract.LegacyOrphanDeletions.CREATED_AT, createdAt);
        values.put(DatabaseContract.LegacyOrphanDeletions.UPDATED_AT, createdAt);
        values.put(DatabaseContract.LegacyOrphanDeletions.REASON, reason);
        database.insertOrThrow(
                DatabaseContract.LegacyOrphanDeletions.TABLE,
                null,
                values
        );
    }

    private static void recalculateMigratedProjects(SQLiteDatabase database) {
        // Keep the legacy timestamp while normalizing migrated derived values. Advancing it here
        // could make a migrated local row overwrite a genuinely newer Firestore edit. The sync
        // repository first merges remote records and then recalculates derived project state with
        // a fresh timestamp when the effective state actually changes.
        try (Cursor projects = database.query(
                DatabaseContract.Projects.TABLE,
                new String[]{
                        DatabaseContract.Projects.ID,
                        DatabaseContract.Projects.STATUS,
                        DatabaseContract.Projects.PROGRESS
                },
                null,
                null,
                null,
                null,
                null
        )) {
            while (projects.moveToNext()) {
                int projectId = projects.getInt(0);
                String currentStatus =
                        ProjectStatus.normalize(projects.getString(1));
                int total = 0;
                int completed = 0;
                try (Cursor counts = database.rawQuery(
                        "SELECT COUNT(*),SUM(CASE WHEN " +
                                DatabaseContract.Tasks.STATUS + "=? THEN 1 ELSE 0 END) FROM " +
                                DatabaseContract.Tasks.TABLE + " WHERE " +
                                DatabaseContract.Tasks.PROJECT_ID + "=? AND " +
                                DatabaseContract.Tasks.DELETED_AT + "=0",
                        new String[]{
                                TaskStatus.COMPLETED,
                                String.valueOf(projectId)
                        }
                )) {
                    if (counts.moveToFirst()) {
                        total = counts.getInt(0);
                        completed = counts.isNull(1) ? 0 : counts.getInt(1);
                    }
                }
                int progress = total == 0 ? 0 : Math.round(completed * 100f / total);
                String status = computedProjectStatus(currentStatus, total, completed);
                if (progress != projects.getInt(2) || !status.equals(currentStatus)) {
                    ContentValues values = new ContentValues();
                    values.put(DatabaseContract.Projects.PROGRESS, progress);
                    values.put(DatabaseContract.Projects.STATUS, status);
                    values.put(
                            DatabaseContract.Projects.SYNC_STATUS,
                            SyncStatus.PENDING
                    );
                    database.update(
                            DatabaseContract.Projects.TABLE,
                            values,
                            DatabaseContract.Projects.ID + "=?",
                            new String[]{String.valueOf(projectId)}
                    );
                }
            }
        }
    }

    static String computedProjectStatus(String currentStatus, int total, int completed) {
        return ProjectProgressCalculator.calculate(total, completed, currentStatus).getStatus();
    }

    private static void ensureColumn(
            SQLiteDatabase database,
            String table,
            String column,
            String type
    ) {
        if (!hasColumn(database, table, column)) {
            database.execSQL("ALTER TABLE " + table + " ADD COLUMN " + column + " " + type);
        }
    }

    private static boolean hasColumn(SQLiteDatabase database, String table, String column) {
        try (Cursor cursor = database.rawQuery("PRAGMA table_info(" + table + ")", null)) {
            int nameIndex = cursor.getColumnIndexOrThrow("name");
            while (cursor.moveToNext()) {
                if (column.equals(cursor.getString(nameIndex))) {
                    return true;
                }
            }
            return false;
        }
    }

    private static void assertSameRowCount(
            SQLiteDatabase database,
            String source,
            String destination,
            String migration
    ) {
        long sourceCount = DatabaseUtils.queryNumEntries(database, source);
        long destinationCount = DatabaseUtils.queryNumEntries(database, destination);
        if (sourceCount != destinationCount) {
            throw new SQLiteException(
                    "Incomplete " + migration + " migration: " +
                            sourceCount + " source rows, " + destinationCount + " copied"
            );
        }
    }

    private static void assertDestinationRowCount(
            SQLiteDatabase database,
            long expectedCount,
            String destination,
            String migration
    ) {
        long destinationCount = DatabaseUtils.queryNumEntries(database, destination);
        if (expectedCount != destinationCount) {
            throw new SQLiteException(
                    "Incomplete " + migration + " migration: expected " +
                            expectedCount + " semantic records, " +
                            destinationCount + " copied"
            );
        }
    }

    private static void verifyForeignKeys(SQLiteDatabase database) {
        try (Cursor cursor = database.rawQuery("PRAGMA foreign_key_check", null)) {
            if (cursor.moveToFirst()) {
                throw new SQLiteException("Foreign key violation after database migration");
            }
        }
    }

    private static void putNullableText(ContentValues values, String key, String value) {
        if (DataUtils.hasText(value)) {
            values.put(key, value.trim());
        } else {
            values.putNull(key);
        }
    }

    private static String findProjectStableId(
            SQLiteDatabase database,
            int projectId,
            int userId
    ) {
        try (Cursor cursor = database.query(
                PROJECTS_V7,
                new String[]{DatabaseContract.Projects.STABLE_ID},
                DatabaseContract.Projects.ID + "=? AND " +
                        DatabaseContract.Projects.USER_ID + "=?",
                new String[]{String.valueOf(projectId), String.valueOf(userId)},
                null,
                null,
                null,
                "1"
        )) {
            return cursor.moveToFirst() ? cursor.getString(0) : null;
        }
    }

    private static String fallbackName(String email) {
        if (!DataUtils.hasText(email)) {
            return "User";
        }
        int separator = email.indexOf('@');
        return separator > 0 ? email.substring(0, separator) : email;
    }

    private static String fallbackTitle(String value, String fallback) {
        String title = DataUtils.trimmed(value);
        return title.isEmpty() ? fallback : title;
    }

    private static long positiveOrFallback(long value, long fallback) {
        return value > 0L ? value : fallback;
    }

    /**
     * Legacy synced rows used the Firestore document ID as their remote identity.
     * Keeping that ID as the new stable ID avoids publishing a duplicate document
     * and, critically, lets an already queued deletion target the original record.
     */
    private static String migratedStableId(String firebaseId) {
        String candidate = DataUtils.trimmed(firebaseId);
        return ValidationUtils.isValidStableId(candidate)
                ? candidate
                : DataUtils.newStableId();
    }

    private static String normalizeLegacyDeletionType(String value) {
        String normalized = DataUtils.trimmed(value).toLowerCase(Locale.US);
        if ("project".equals(normalized) || "projects".equals(normalized)) {
            return "project";
        }
        if ("task".equals(normalized) || "tasks".equals(normalized)) {
            return "task";
        }
        return null;
    }

    private static final class DeletionMigrationResult {
        final int operationalCount;
        final int quarantinedCount;

        DeletionMigrationResult(int operationalCount, int quarantinedCount) {
            this.operationalCount = operationalCount;
            this.quarantinedCount = quarantinedCount;
        }
    }

    private static final class DeletionMigrationRecord {
        final int id;
        final int userId;
        final String entityType;
        final String stableId;
        final String firebaseId;
        long createdAt;
        long updatedAt;

        DeletionMigrationRecord(
                int id,
                int userId,
                String entityType,
                String stableId,
                String firebaseId,
                long createdAt,
                long updatedAt
        ) {
            this.id = id;
            this.userId = userId;
            this.entityType = entityType;
            this.stableId = stableId;
            this.firebaseId = firebaseId;
            this.createdAt = createdAt;
            this.updatedAt = updatedAt;
        }
    }
}

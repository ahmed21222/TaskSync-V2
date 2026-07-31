package com.example.tasksyncprojectmanagementapp.data.local;

/**
 * SQLite names used by the local persistence layer.
 *
 * <p>The contract is deliberately independent from UI and Firebase classes so migrations and
 * DAOs share one source of truth.</p>
 */
public final class DatabaseContract {

    public static final String DATABASE_NAME = "TaskSync.db";
    public static final int DATABASE_VERSION = 8;

    private DatabaseContract() {
    }

    public static final class Users {
        public static final String TABLE = "users";
        public static final String ID = "user_id";
        public static final String FULL_NAME = "full_name";
        public static final String EMAIL = "email";
        public static final String PHONE = "phone";
        public static final String USERNAME = "username";
        public static final String FIREBASE_UID = "firebase_uid";
        public static final String LEGACY_PASSWORD_HASH = "legacy_password_hash";
        public static final String LEGACY_PASSWORD_SALT = "legacy_password_salt";
        public static final String LEGACY_PASSWORD_ITERATIONS = "legacy_password_iterations";
        public static final String PASSWORD_RESET_REQUIRED = "password_reset_required";

        // This name exists only for reading v4-v6 databases during the one-time v7 migration.
        static final String LEGACY_PLAINTEXT_PASSWORD = "password";

        private Users() {
        }
    }

    public static final class Projects {
        public static final String TABLE = "projects";
        public static final String ID = "id";
        public static final String STABLE_ID = "stable_id";
        public static final String TITLE = "title";
        public static final String MEMBERS = "members";
        public static final String STATUS = "status";
        public static final String PROGRESS = "progress";
        public static final String USER_ID = "user_id";
        public static final String FIREBASE_ID = "firebase_id";
        public static final String SYNC_STATUS = "sync_status";
        public static final String CREATED_AT = "created_at";
        public static final String UPDATED_AT = "updated_at";
        public static final String DELETED_AT = "deleted_at";

        private Projects() {
        }
    }

    public static final class Tasks {
        public static final String TABLE = "tasks";
        public static final String ID = "task_id";
        public static final String STABLE_ID = "stable_id";
        public static final String TITLE = "task_title";
        public static final String PROJECT_ID = "project_id";
        public static final String PROJECT_STABLE_ID = "project_stable_id";
        public static final String SQUAD = "squad";
        public static final String STATUS = "status";
        public static final String DUE_DATE = "due_date";
        public static final String PRIORITY = "priority";
        public static final String ASSIGNEE = "assignee";
        public static final String USER_ID = "user_id";
        public static final String FIREBASE_ID = "firebase_id";
        public static final String SYNC_STATUS = "sync_status";
        public static final String CREATED_AT = "created_at";
        public static final String UPDATED_AT = "updated_at";
        public static final String DELETED_AT = "deleted_at";

        // This name exists only while converting the v4 title-based relationship.
        static final String LEGACY_PROJECT_TITLE = "project_title";

        private Tasks() {
        }
    }

    public static final class SyncDeletions {
        public static final String TABLE = "sync_deletions";
        public static final String ID = "deletion_id";
        public static final String ENTITY_TYPE = "entity_type";
        public static final String STABLE_ID = "stable_id";
        public static final String FIREBASE_ID = "firebase_id";
        public static final String USER_ID = "user_id";
        public static final String CREATED_AT = "created_at";
        public static final String UPDATED_AT = "updated_at";

        private SyncDeletions() {
        }
    }

    /**
     * Lossless holding area for malformed v4-v6 deletion records whose owner or type cannot be
     * proven. Quarantined rows are never synchronized until a future, explicit recovery path can
     * assign them safely.
     */
    public static final class LegacyOrphanDeletions {
        public static final String TABLE = "legacy_orphan_deletions";
        public static final String ID = "legacy_deletion_id";
        public static final String ENTITY_TYPE = "entity_type";
        public static final String FIREBASE_ID = "firebase_id";
        public static final String LEGACY_USER_ID = "legacy_user_id";
        public static final String CREATED_AT = "created_at";
        public static final String UPDATED_AT = "updated_at";
        public static final String REASON = "quarantine_reason";

        private LegacyOrphanDeletions() {
        }
    }
}

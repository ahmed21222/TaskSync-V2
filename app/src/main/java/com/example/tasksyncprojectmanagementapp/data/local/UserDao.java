package com.example.tasksyncprojectmanagementapp.data.local;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteConstraintException;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;

import com.example.tasksyncprojectmanagementapp.User;
import com.example.tasksyncprojectmanagementapp.domain.DataUtils;

import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * User/profile persistence and narrowly scoped verification for pre-Firebase local accounts.
 */
public final class UserDao {

    private static final int MAX_NAME_LENGTH = 120;
    private static final int MAX_EMAIL_LENGTH = 320;
    private static final int MAX_PHONE_LENGTH = 32;
    private static final int MAX_USERNAME_LENGTH = 64;
    private static final int MAX_FIREBASE_UID_LENGTH = 128;
    private static final int MAX_LEGACY_CREDENTIAL_LENGTH = 4_096;

    private final AppDatabaseHelper databaseHelper;

    public UserDao(AppDatabaseHelper databaseHelper) {
        if (databaseHelper == null) {
            throw new IllegalArgumentException("databaseHelper is required");
        }
        this.databaseHelper = databaseHelper;
    }

    public int verifyLegacyCredentialAndGetUserId(String email, char[] credential) {
        String normalizedEmail = normalizeEmail(email);
        if (!isValidEmail(normalizedEmail) || !isValidCredential(credential)) {
            return -1;
        }
        try (Cursor cursor = databaseHelper.getReadableDatabase().query(
                DatabaseContract.Users.TABLE,
                new String[]{
                        DatabaseContract.Users.ID,
                        DatabaseContract.Users.LEGACY_PASSWORD_HASH,
                        DatabaseContract.Users.LEGACY_PASSWORD_SALT,
                        DatabaseContract.Users.LEGACY_PASSWORD_ITERATIONS,
                        DatabaseContract.Users.PASSWORD_RESET_REQUIRED
                },
                normalizedEmailSelection(),
                new String[]{normalizedEmail},
                null,
                null,
                DatabaseContract.Users.ID,
                null
        )) {
            int matchedUserId = -1;
            while (cursor.moveToNext()) {
                if (cursor.getInt(4) != 0) {
                    continue;
                }
                byte[] hash = cursor.getBlob(1);
                byte[] salt = cursor.getBlob(2);
                int iterations = cursor.isNull(3) ? 0 : cursor.getInt(3);
                final boolean matches;
                try {
                    matches = LegacyCredentialHasher.verify(
                            credential,
                            hash,
                            salt,
                            iterations
                    );
                } catch (GeneralSecurityException | RuntimeException invalidVerifier) {
                    continue;
                }
                if (!matches) {
                    continue;
                }
                if (matchedUserId != -1) {
                    // Two legacy rows with the same canonical email and credential cannot be
                    // assigned to one Firebase identity safely.
                    return -1;
                }
                matchedUserId = cursor.getInt(0);
            }
            return matchedUserId;
        } catch (RuntimeException exception) {
            return -1;
        }
    }

    public boolean clearLegacyCredential(int userId) {
        if (userId <= 0) {
            return false;
        }
        ContentValues values = new ContentValues();
        values.putNull(DatabaseContract.Users.LEGACY_PASSWORD_HASH);
        values.putNull(DatabaseContract.Users.LEGACY_PASSWORD_SALT);
        values.putNull(DatabaseContract.Users.LEGACY_PASSWORD_ITERATIONS);
        values.put(DatabaseContract.Users.PASSWORD_RESET_REQUIRED, 0);
        return databaseHelper.getWritableDatabase().update(
                DatabaseContract.Users.TABLE,
                values,
                DatabaseContract.Users.ID + "=?",
                new String[]{String.valueOf(userId)}
        ) == 1;
    }

    public int getUserIdByEmail(String email) {
        String normalizedEmail = normalizeEmail(email);
        if (!isValidEmail(normalizedEmail)) {
            return -1;
        }
        EmailMatches matches = findEmailMatches(
                databaseHelper.getReadableDatabase(),
                normalizedEmail
        );
        return matches.isUnique() ? matches.firstUserId() : -1;
    }

    public int getUserIdByFirebaseUid(String firebaseUid) {
        String safeUid = DataUtils.trimmed(firebaseUid);
        if (safeUid.isEmpty()) {
            return -1;
        }
        return querySingleInt(
                DatabaseContract.Users.FIREBASE_UID + "=?",
                new String[]{safeUid}
        );
    }

    public int ensureFirebaseUser(String name, String email, String firebaseUid) {
        String normalizedEmail = normalizeEmail(email);
        String safeUid = DataUtils.trimmed(firebaseUid);
        String safeName = DataUtils.trimmed(name);
        if (!isValidEmail(normalizedEmail)
                || safeUid.isEmpty()
                || safeUid.length() > MAX_FIREBASE_UID_LENGTH
                || safeName.length() > MAX_NAME_LENGTH) {
            return -1;
        }

        SQLiteDatabase database = databaseHelper.getWritableDatabase();
        database.beginTransaction();
        try {
            int byUid = getUserIdByFirebaseUid(database, safeUid);
            EmailMatches emailMatches = findEmailMatches(database, normalizedEmail);
            if (byUid > 0 && !emailMatches.isEmpty()
                    && !emailMatches.contains(byUid)) {
                return -1;
            }
            if (byUid <= 0 && emailMatches.isAmbiguous()) {
                // Never guess which legacy owner should receive a Firebase identity.
                return -1;
            }
            int byEmail = emailMatches.isUnique()
                    ? emailMatches.firstUserId()
                    : -1;
            if (byUid > 0 && byEmail > 0 && byUid != byEmail) {
                return -1;
            }
            int userId = byUid > 0 ? byUid : byEmail;
            ContentValues values = new ContentValues();
            values.put(DatabaseContract.Users.FIREBASE_UID, safeUid);
            if (!safeName.isEmpty()) {
                values.put(DatabaseContract.Users.FULL_NAME, safeName);
            }

            if (userId > 0) {
                String existingUid = getFirebaseUid(database, userId);
                if (DataUtils.hasText(existingUid)
                        && !safeUid.equals(existingUid.trim())) {
                    // Recreating a Firebase account with the same email must not transfer the
                    // old UID's projects and tasks to the new account.
                    return -1;
                }
                if (!emailMatches.isAmbiguous()) {
                    values.put(DatabaseContract.Users.EMAIL, normalizedEmail);
                }
                int changed = database.update(
                        DatabaseContract.Users.TABLE,
                        values,
                        DatabaseContract.Users.ID + "=?",
                        new String[]{String.valueOf(userId)}
                );
                if (changed != 1) {
                    return -1;
                }
            } else {
                values.put(DatabaseContract.Users.EMAIL, normalizedEmail);
                if (safeName.isEmpty()) {
                    values.put(
                            DatabaseContract.Users.FULL_NAME,
                            usernameFromEmail(normalizedEmail)
                    );
                }
                values.put(DatabaseContract.Users.PHONE, "");
                values.put(
                        DatabaseContract.Users.USERNAME,
                        usernameFromEmail(normalizedEmail)
                );
                long inserted = database.insertOrThrow(
                        DatabaseContract.Users.TABLE,
                        null,
                        values
                );
                userId = inserted > Integer.MAX_VALUE ? -1 : (int) inserted;
            }
            if (userId <= 0) {
                return -1;
            }
            database.setTransactionSuccessful();
            return userId;
        } catch (SQLiteException exception) {
            return -1;
        } finally {
            database.endTransaction();
        }
    }

    /**
     * Links a specific row only when the caller already proved that row (a verified legacy
     * credential or an established local session). This avoids guessing between canonical-email
     * duplicates while still letting the selected legacy account finish Firebase migration.
     */
    public int ensureFirebaseUserForKnownLocalUser(
            int expectedUserId,
            String name,
            String email,
            String firebaseUid
    ) {
        String normalizedEmail = normalizeEmail(email);
        String safeUid = DataUtils.trimmed(firebaseUid);
        String safeName = DataUtils.trimmed(name);
        if (expectedUserId <= 0
                || !isValidEmail(normalizedEmail)
                || safeUid.isEmpty()
                || safeUid.length() > MAX_FIREBASE_UID_LENGTH
                || safeName.length() > MAX_NAME_LENGTH) {
            return -1;
        }

        SQLiteDatabase database = databaseHelper.getWritableDatabase();
        database.beginTransaction();
        try {
            String existingUid = getFirebaseUid(database, expectedUserId);
            if (existingUid == null && !userExists(database, expectedUserId)) {
                return -1;
            }
            boolean uidAlreadyMatches = DataUtils.hasText(existingUid)
                    && safeUid.equals(existingUid.trim());
            if (DataUtils.hasText(existingUid) && !uidAlreadyMatches) {
                return -1;
            }
            int uidOwner = getUserIdByFirebaseUid(database, safeUid);
            if (uidOwner > 0 && uidOwner != expectedUserId) {
                return -1;
            }

            EmailMatches emailMatches = findEmailMatches(database, normalizedEmail);
            if (!uidAlreadyMatches && !emailMatches.contains(expectedUserId)) {
                return -1;
            }

            ContentValues values = new ContentValues();
            values.put(DatabaseContract.Users.FIREBASE_UID, safeUid);
            if (!safeName.isEmpty()) {
                values.put(DatabaseContract.Users.FULL_NAME, safeName);
            }
            if (emailMatches.isEmpty()
                    || (emailMatches.isUnique()
                    && emailMatches.firstUserId() == expectedUserId)) {
                values.put(DatabaseContract.Users.EMAIL, normalizedEmail);
            }
            if (database.update(
                    DatabaseContract.Users.TABLE,
                    values,
                    DatabaseContract.Users.ID + "=?",
                    new String[]{String.valueOf(expectedUserId)}
            ) != 1) {
                return -1;
            }
            database.setTransactionSuccessful();
            return expectedUserId;
        } catch (SQLiteException exception) {
            return -1;
        } finally {
            database.endTransaction();
        }
    }

    public boolean linkUserToFirebase(int userId, String firebaseUid) {
        String safeUid = DataUtils.trimmed(firebaseUid);
        if (userId <= 0
                || safeUid.isEmpty()
                || safeUid.length() > MAX_FIREBASE_UID_LENGTH
                || !userExists(userId)) {
            return false;
        }
        int existingOwner = getUserIdByFirebaseUid(safeUid);
        if (existingOwner > 0 && existingOwner != userId) {
            return false;
        }
        ContentValues values = new ContentValues();
        values.put(DatabaseContract.Users.FIREBASE_UID, safeUid);
        try {
            return databaseHelper.getWritableDatabase().update(
                    DatabaseContract.Users.TABLE,
                    values,
                    DatabaseContract.Users.ID + "=?",
                    new String[]{String.valueOf(userId)}
            ) == 1;
        } catch (SQLiteConstraintException exception) {
            return false;
        }
    }

    public String getFirebaseUid(int userId) {
        if (userId <= 0) {
            return null;
        }
        try (Cursor cursor = databaseHelper.getReadableDatabase().query(
                DatabaseContract.Users.TABLE,
                new String[]{DatabaseContract.Users.FIREBASE_UID},
                DatabaseContract.Users.ID + "=?",
                new String[]{String.valueOf(userId)},
                null,
                null,
                null,
                "1"
        )) {
            return cursor.moveToFirst() ? cursor.getString(0) : null;
        }
    }

    public boolean userMatchesFirebaseUid(int userId, String firebaseUid) {
        if (userId <= 0 || !DataUtils.hasText(firebaseUid)) {
            return false;
        }
        String storedUid = getFirebaseUid(userId);
        return storedUid != null && storedUid.equals(firebaseUid.trim());
    }

    public User getUser(int userId) {
        if (userId <= 0) {
            return null;
        }
        try (Cursor cursor = databaseHelper.getReadableDatabase().query(
                DatabaseContract.Users.TABLE,
                new String[]{
                        DatabaseContract.Users.ID,
                        DatabaseContract.Users.FULL_NAME,
                        DatabaseContract.Users.EMAIL,
                        DatabaseContract.Users.PHONE,
                        DatabaseContract.Users.USERNAME,
                        DatabaseContract.Users.FIREBASE_UID,
                        DatabaseContract.Users.PASSWORD_RESET_REQUIRED
                },
                DatabaseContract.Users.ID + "=?",
                new String[]{String.valueOf(userId)},
                null,
                null,
                null,
                "1"
        )) {
            if (!cursor.moveToFirst()) {
                return null;
            }
            return new User(
                    cursor.getInt(0),
                    cursor.getString(1),
                    cursor.getString(2),
                    cursor.getString(3),
                    cursor.getString(4),
                    cursor.getString(5),
                    cursor.getInt(6) != 0
            );
        }
    }

    public boolean updateProfile(
            int userId,
            String name,
            String email,
            String phone,
            String username
    ) {
        String safeName = DataUtils.trimmed(name);
        String normalizedEmail = normalizeEmail(email);
        String safePhone = DataUtils.trimmed(phone);
        String safeUsername = DataUtils.trimmed(username);
        if (userId <= 0 || safeName.isEmpty() || !isValidEmail(normalizedEmail)
                || safeName.length() > MAX_NAME_LENGTH
                || safePhone.length() > MAX_PHONE_LENGTH
                || safeUsername.length() > MAX_USERNAME_LENGTH
                || !userExists(userId)) {
            return false;
        }
        SQLiteDatabase database = databaseHelper.getWritableDatabase();
        EmailMatches emailMatches = findEmailMatches(database, normalizedEmail);
        if (!emailMatches.isEmpty() && !emailMatches.contains(userId)) {
            return false;
        }

        ContentValues values = new ContentValues();
        values.put(DatabaseContract.Users.FULL_NAME, safeName);
        if (!emailMatches.isAmbiguous()) {
            values.put(DatabaseContract.Users.EMAIL, normalizedEmail);
        }
        values.put(DatabaseContract.Users.PHONE, safePhone);
        values.put(DatabaseContract.Users.USERNAME, safeUsername);
        try {
            return database.update(
                    DatabaseContract.Users.TABLE,
                    values,
                    DatabaseContract.Users.ID + "=?",
                    new String[]{String.valueOf(userId)}
            ) == 1;
        } catch (SQLiteConstraintException exception) {
            return false;
        }
    }

    public boolean userExists(int userId) {
        if (userId <= 0) {
            return false;
        }
        try (Cursor cursor = databaseHelper.getReadableDatabase().query(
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

    public boolean markPasswordResetRequiredAndClearCredential(int userId) {
        if (userId <= 0 || !userExists(userId)) {
            return false;
        }
        ContentValues values = new ContentValues();
        values.putNull(DatabaseContract.Users.LEGACY_PASSWORD_HASH);
        values.putNull(DatabaseContract.Users.LEGACY_PASSWORD_SALT);
        values.putNull(DatabaseContract.Users.LEGACY_PASSWORD_ITERATIONS);
        values.put(DatabaseContract.Users.PASSWORD_RESET_REQUIRED, 1);
        return databaseHelper.getWritableDatabase().update(
                DatabaseContract.Users.TABLE,
                values,
                DatabaseContract.Users.ID + "=?",
                new String[]{String.valueOf(userId)}
        ) == 1;
    }

    private int querySingleInt(String selection, String[] arguments) {
        try (Cursor cursor = databaseHelper.getReadableDatabase().query(
                DatabaseContract.Users.TABLE,
                new String[]{DatabaseContract.Users.ID},
                selection,
                arguments,
                null,
                null,
                DatabaseContract.Users.ID,
                "1"
        )) {
            return cursor.moveToFirst() ? cursor.getInt(0) : -1;
        }
    }

    private static EmailMatches findEmailMatches(
            SQLiteDatabase database,
            String normalizedEmail
    ) {
        List<Integer> userIds = new ArrayList<>();
        try (Cursor cursor = database.query(
                DatabaseContract.Users.TABLE,
                new String[]{DatabaseContract.Users.ID},
                normalizedEmailSelection(),
                new String[]{normalizedEmail},
                null,
                null,
                DatabaseContract.Users.ID
        )) {
            while (cursor.moveToNext()) {
                userIds.add(cursor.getInt(0));
            }
        }
        return new EmailMatches(userIds);
    }

    private static int getUserIdByFirebaseUid(SQLiteDatabase database, String firebaseUid) {
        try (Cursor cursor = database.query(
                DatabaseContract.Users.TABLE,
                new String[]{DatabaseContract.Users.ID},
                DatabaseContract.Users.FIREBASE_UID + "=?",
                new String[]{firebaseUid},
                null,
                null,
                null,
                "1"
        )) {
            return cursor.moveToFirst() ? cursor.getInt(0) : -1;
        }
    }

    private static String getFirebaseUid(SQLiteDatabase database, int userId) {
        try (Cursor cursor = database.query(
                DatabaseContract.Users.TABLE,
                new String[]{DatabaseContract.Users.FIREBASE_UID},
                DatabaseContract.Users.ID + "=?",
                new String[]{String.valueOf(userId)},
                null,
                null,
                null,
                "1"
        )) {
            return cursor.moveToFirst() ? cursor.getString(0) : null;
        }
    }

    private static String normalizedEmailSelection() {
        return "LOWER(TRIM(" + DatabaseContract.Users.EMAIL + "))=?";
    }

    private static String normalizeEmail(String email) {
        return DataUtils.trimmed(email).toLowerCase(Locale.US);
    }

    private static boolean isValidEmail(String email) {
        int at = email.indexOf('@');
        return email.length() <= MAX_EMAIL_LENGTH
                && at > 0
                && at < email.length() - 1
                && email.indexOf(' ', 0) < 0;
    }

    private static boolean isValidCredential(char[] credential) {
        return credential != null
                && credential.length > 0
                && credential.length <= MAX_LEGACY_CREDENTIAL_LENGTH;
    }

    private static String usernameFromEmail(String email) {
        int separator = email.indexOf('@');
        return separator > 0 ? email.substring(0, separator) : email;
    }

    private static final class EmailMatches {
        private final List<Integer> userIds;

        EmailMatches(List<Integer> userIds) {
            this.userIds = userIds;
        }

        boolean isEmpty() {
            return userIds.isEmpty();
        }

        boolean isUnique() {
            return userIds.size() == 1;
        }

        boolean isAmbiguous() {
            return userIds.size() > 1;
        }

        int firstUserId() {
            return isEmpty() ? -1 : userIds.get(0);
        }

        boolean contains(int userId) {
            return userIds.contains(userId);
        }
    }
}

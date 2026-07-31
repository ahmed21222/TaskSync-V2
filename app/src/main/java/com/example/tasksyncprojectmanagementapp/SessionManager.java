package com.example.tasksyncprojectmanagementapp;

import android.content.Context;
import android.content.SharedPreferences;

import com.example.tasksyncprojectmanagementapp.sync.SyncScheduler;

public class SessionManager {

    private static final String PREFERENCES_NAME = "UserSession";

    private static final String KEY_IS_LOGGED_IN = "IS_LOGGED_IN";
    private static final String KEY_USER_ID = "USER_ID";
    private static final String KEY_FIREBASE_UID = "FIREBASE_UID";
    private static final String KEY_USER_EMAIL = "USER_EMAIL";
    private static final String KEY_DARK_MODE = "DARK_MODE";
    private static final String KEY_LANGUAGE = "LANGUAGE";
    private static final String KEY_EMAIL_NOTIFICATIONS = "EMAIL_NOTIFICATIONS";
    private static final String KEY_MOBILE_NOTIFICATIONS = "MOBILE_NOTIFICATIONS";
    private static final String KEY_FIRST_LAUNCH = "FIRST_LAUNCH";
    private static final String KEY_ACCOUNT_SETUP_PENDING = "ACCOUNT_SETUP_PENDING";
    private static final String KEY_PROFILE_SYNC_PENDING = "PROFILE_SYNC_PENDING";

    private final Context applicationContext;
    private final SharedPreferences preferences;

    public SessionManager(Context context) {
        this(context, PREFERENCES_NAME);
    }

    SessionManager(Context context, String preferencesName) {
        applicationContext = context.getApplicationContext();
        preferences = applicationContext
                .getSharedPreferences(preferencesName, Context.MODE_PRIVATE);
        migrateLegacySession();
    }

    private void migrateLegacySession() {
        SharedPreferences.Editor editor = null;
        if (!preferences.contains(KEY_IS_LOGGED_IN)
                && preferences.getInt(KEY_USER_ID, -1) != -1) {
            String firebaseUid = preferences.getString(KEY_FIREBASE_UID, "");
            boolean hasFirebaseIdentity =
                    firebaseUid != null && !firebaseUid.trim().isEmpty();
            editor = preferences.edit()
                    .putBoolean(KEY_IS_LOGGED_IN, hasFirebaseIdentity)
                    .putBoolean(KEY_ACCOUNT_SETUP_PENDING, !hasFirebaseIdentity);
        }
        if (preferences.contains(KEY_EMAIL_NOTIFICATIONS)) {
            if (editor == null) {
                editor = preferences.edit();
            }
            editor.remove(KEY_EMAIL_NOTIFICATIONS);
        }
        if (editor != null) {
            editor.apply();
        }
    }

    public void createFirebaseSession(int userId, String email, String firebaseUid) {
        cancelPreviousIdentityIfChanged(firebaseUid);
        preferences.edit()
                .putBoolean(KEY_IS_LOGGED_IN, true)
                .putInt(KEY_USER_ID, userId)
                .putString(KEY_USER_EMAIL, email)
                .putString(KEY_FIREBASE_UID, firebaseUid)
                .putBoolean(KEY_ACCOUNT_SETUP_PENDING, false)
                .putBoolean(KEY_PROFILE_SYNC_PENDING, false)
                .apply();
        SyncScheduler.scheduleForCurrentUser(applicationContext);
        TaskNotificationScheduler.reschedule(applicationContext);
    }

    /**
     * Persists only the non-sensitive identity needed to retry an interrupted profile setup.
     *
     * <p>A pending setup is intentionally not considered a logged-in application session.</p>
     */
    public void createPendingFirebaseSession(
            int userId,
            String email,
            String firebaseUid
    ) {
        cancelPreviousIdentityIfChanged(firebaseUid);
        preferences.edit()
                .putBoolean(KEY_IS_LOGGED_IN, false)
                .putInt(KEY_USER_ID, userId)
                .putString(KEY_USER_EMAIL, email)
                .putString(KEY_FIREBASE_UID, firebaseUid)
                .putBoolean(KEY_ACCOUNT_SETUP_PENDING, true)
                .apply();
    }

    public void markAccountSetupPending() {
        preferences.edit().putBoolean(KEY_ACCOUNT_SETUP_PENDING, true).apply();
    }

    public boolean isAccountSetupPending() {
        return preferences.getBoolean(KEY_ACCOUNT_SETUP_PENDING, false);
    }

    public void clearAccountSetupPending() {
        preferences.edit().putBoolean(KEY_ACCOUNT_SETUP_PENDING, false).apply();
    }

    public void markUserProfileSyncPending() {
        preferences.edit().putBoolean(KEY_PROFILE_SYNC_PENDING, true).apply();
    }

    public boolean isUserProfileSyncPending() {
        return preferences.getBoolean(KEY_PROFILE_SYNC_PENDING, false);
    }

    public void clearUserProfileSyncPending() {
        preferences.edit().putBoolean(KEY_PROFILE_SYNC_PENDING, false).apply();
    }

    public boolean isLoggedIn() {
        return preferences.getBoolean(KEY_IS_LOGGED_IN, false)
                && getUserId() != -1
                && !isAccountSetupPending();
    }

    public int getUserId() {
        return preferences.getInt(KEY_USER_ID, -1);
    }

    public String getUserEmail() {
        return preferences.getString(KEY_USER_EMAIL, "");
    }

    public String getFirebaseUid() {
        return preferences.getString(KEY_FIREBASE_UID, "");
    }

    public void setDarkModeEnabled(boolean enabled) {
        preferences.edit().putBoolean(KEY_DARK_MODE, enabled).apply();
    }

    public boolean isDarkModeEnabled() {
        return preferences.getBoolean(KEY_DARK_MODE, false);
    }

    public void setLanguage(String languageCode) {
        preferences.edit().putString(KEY_LANGUAGE, languageCode).apply();
    }

    public String getLanguage() {
        return preferences.getString(KEY_LANGUAGE, "en");
    }

    public void setMobileNotificationsEnabled(boolean enabled) {
        preferences.edit().putBoolean(KEY_MOBILE_NOTIFICATIONS, enabled).apply();
        if (!enabled) {
            TaskNotificationScheduler.cancel(applicationContext);
        }
    }

    public boolean areMobileNotificationsEnabled() {
        return preferences.getBoolean(KEY_MOBILE_NOTIFICATIONS, true);
    }

    public boolean isFirstLaunch() {
        return preferences.getBoolean(KEY_FIRST_LAUNCH, true);
    }

    public void markFirstLaunchComplete() {
        preferences.edit().putBoolean(KEY_FIRST_LAUNCH, false).apply();
    }

    public void logout() {
        int localUserId = getUserId();
        String firebaseUid = getFirebaseUid();
        SyncScheduler.cancelForUser(applicationContext, firebaseUid);
        TaskNotificationScheduler.cancelForUser(
                applicationContext,
                localUserId,
                firebaseUid
        );
        preferences.edit()
                .remove(KEY_IS_LOGGED_IN)
                .remove(KEY_USER_ID)
                .remove(KEY_FIREBASE_UID)
                .remove(KEY_USER_EMAIL)
                .remove(KEY_ACCOUNT_SETUP_PENDING)
                .remove(KEY_PROFILE_SYNC_PENDING)
                .apply();
    }

    private void cancelPreviousIdentityIfChanged(String newFirebaseUid) {
        int previousLocalUserId = getUserId();
        String previousFirebaseUid = getFirebaseUid();
        String safeNewUid = newFirebaseUid == null ? "" : newFirebaseUid.trim();
        if (previousFirebaseUid == null
                || previousFirebaseUid.trim().isEmpty()
                || previousFirebaseUid.equals(safeNewUid)) {
            return;
        }
        SyncScheduler.cancelForUser(applicationContext, previousFirebaseUid);
        TaskNotificationScheduler.cancelForUser(
                applicationContext,
                previousLocalUserId,
                previousFirebaseUid
        );
    }
}

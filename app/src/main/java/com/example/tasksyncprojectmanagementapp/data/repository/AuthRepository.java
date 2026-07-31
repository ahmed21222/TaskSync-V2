package com.example.tasksyncprojectmanagementapp.data.repository;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.example.tasksyncprojectmanagementapp.SessionManager;
import com.example.tasksyncprojectmanagementapp.User;
import com.example.tasksyncprojectmanagementapp.data.local.AppDatabaseHelper;
import com.example.tasksyncprojectmanagementapp.data.local.UserDao;
import com.example.tasksyncprojectmanagementapp.data.remote.FirebaseAuthService;
import com.example.tasksyncprojectmanagementapp.data.remote.FirebaseAuthService.UserIdentity;
import com.example.tasksyncprojectmanagementapp.data.remote.FirestoreService;
import com.example.tasksyncprojectmanagementapp.data.remote.FirestoreService.UserProfile;
import com.example.tasksyncprojectmanagementapp.util.AppExecutors;
import com.google.firebase.auth.FirebaseAuthUserCollisionException;
import com.google.firebase.auth.FirebaseAuthWeakPasswordException;

import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Authentication and UID-profile orchestration.
 *
 * <p>All SQLite and blocking Firebase work is serialized on a background executor. This keeps
 * registration/profile setup idempotent and prevents races between login, legacy migration, and
 * session restoration. Only non-sensitive result codes reach the main thread.</p>
 */
public final class AuthRepository {

    public interface Callback<T> {
        void onSuccess(T value);
        void onFailure(AuthError error);
    }

    public static final class ProfileSaveResult {
        private final boolean synced;
        private final AuthError pendingReason;

        private ProfileSaveResult(boolean synced, AuthError pendingReason) {
            this.synced = synced;
            this.pendingReason = pendingReason;
        }

        public static ProfileSaveResult synced() {
            return new ProfileSaveResult(true, null);
        }

        public static ProfileSaveResult savedLocally(AuthError pendingReason) {
            if (pendingReason == null) {
                throw new IllegalArgumentException("pending reason is required");
            }
            return new ProfileSaveResult(false, pendingReason);
        }

        public boolean isSynced() {
            return synced;
        }

        public AuthError getPendingReason() {
            return pendingReason;
        }
    }

    private static final String TAG = "TaskSyncAuth";
    private static final int MINIMUM_PASSWORD_LENGTH = 8;
    private static volatile AuthRepository instance;

    private final AppDatabaseHelper databaseHelper;
    private final UserDao userDao;
    private final FirebaseAuthService authService;
    private final FirestoreService firestoreService;
    private final SessionManager sessionManager;
    private final ExecutorService serialExecutor;
    private final Handler mainHandler;
    private final AtomicLong operationGeneration;

    public static AuthRepository getInstance(Context context) {
        AuthRepository current = instance;
        if (current == null) {
            synchronized (AuthRepository.class) {
                current = instance;
                if (current == null) {
                    current = new AuthRepository(context.getApplicationContext());
                    instance = current;
                }
            }
        }
        return current;
    }

    private AuthRepository(Context applicationContext) {
        databaseHelper = new AppDatabaseHelper(applicationContext);
        userDao = new UserDao(databaseHelper);
        authService = new FirebaseAuthService();
        firestoreService = new FirestoreService();
        sessionManager = new SessionManager(applicationContext);
        serialExecutor = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "tasksync-auth");
            thread.setDaemon(false);
            return thread;
        });
        mainHandler = new Handler(Looper.getMainLooper());
        operationGeneration = new AtomicLong();
    }

    public AppExecutors.Cancellation register(
            String fullName,
            String email,
            char[] credential,
            Callback<Integer> callback
    ) {
        CallbackRequest<Integer> request = new CallbackRequest<>(callback, mainHandler);
        char[] ownedCredential = takeOwnership(credential);
        final String safeName = trimmed(fullName);
        final String safeEmail = normalizeEmail(email);
        if (!validProfileName(safeName) || !validEmail(safeEmail)
                || ownedCredential == null
                || ownedCredential.length < MINIMUM_PASSWORD_LENGTH) {
            wipe(ownedCredential);
            dispatchFailure(request, AuthError.INVALID_INPUT);
            return request;
        }
        final long generation = operationGeneration.get();
        serialExecutor.execute(() -> {
            try {
                ensureOperationActive(generation);
                UserIdentity identity = authService.getCurrentUser();
                String pendingUid = sessionManager.getFirebaseUid();
                boolean canResume = identity != null
                        && safeEmail.equalsIgnoreCase(identity.getEmail())
                        && ((sessionManager.isAccountSetupPending()
                        && safeEmail.equalsIgnoreCase(sessionManager.getUserEmail())
                        && (pendingUid.isEmpty() || identity.getUid().equals(pendingUid)))
                        || (sessionManager.isLoggedIn()
                        && identity.getUid().equals(pendingUid)));
                if (!canResume) {
                    if (identity != null) {
                        authService.signOut();
                    }
                    sessionManager.createPendingFirebaseSession(-1, safeEmail, "");
                    try {
                        identity = authService.createAccount(safeEmail, ownedCredential);
                        ensureOperationActive(generation);
                    } catch (Exception createFailure) {
                        sessionManager.logout();
                        throw createFailure;
                    }
                    sessionManager.createPendingFirebaseSession(
                            -1,
                            identity.getEmail(),
                            identity.getUid()
                    );
                }

                int localUserId = userDao.ensureFirebaseUser(
                        safeName,
                        identity.getEmail(),
                        identity.getUid()
                );
                ensureOperationActive(generation);
                if (localUserId <= 0) {
                    fail(request, AuthError.LOCAL_DATA_FAILURE, "register_local", null);
                    return;
                }
                sessionManager.createPendingFirebaseSession(
                        localUserId,
                        identity.getEmail(),
                        identity.getUid()
                );
                UserProfile desired = desiredProfile(
                        identity,
                        safeName,
                        "",
                        usernameFromEmail(identity.getEmail())
                );
                UserProfile profile;
                try {
                    profile = firestoreService.ensureUserProfile(
                            identity,
                            desired,
                            UserProfile.SETUP_COMPLETE
                    );
                } catch (Exception profileFailure) {
                    fail(
                            request,
                            AuthError.PROFILE_SETUP_REQUIRED,
                            "register_profile",
                            profileFailure
                    );
                    return;
                }
                finishSession(identity, profile, localUserId, generation, request);
            } catch (Exception exception) {
                fail(
                        request,
                        AuthErrorMapper.map(exception),
                        "register_auth",
                        exception
                );
            } finally {
                wipe(ownedCredential);
            }
        });
        return request;
    }

    public AppExecutors.Cancellation login(
            String email,
            char[] credential,
            Callback<Integer> callback
    ) {
        CallbackRequest<Integer> request = new CallbackRequest<>(callback, mainHandler);
        char[] ownedCredential = takeOwnership(credential);
        final String safeEmail = normalizeEmail(email);
        if (!validEmail(safeEmail)
                || ownedCredential == null
                || ownedCredential.length == 0) {
            wipe(ownedCredential);
            dispatchFailure(request, AuthError.INVALID_INPUT);
            return request;
        }
        final long generation = operationGeneration.get();
        serialExecutor.execute(() -> {
            try {
                ensureOperationActive(generation);
                UserIdentity identity;
                try {
                    identity = authService.signIn(safeEmail, ownedCredential);
                    ensureOperationActive(generation);
                } catch (Exception signInFailure) {
                    AuthError signInError = AuthErrorMapper.map(signInFailure);
                    if (signInError != AuthError.INVALID_CREDENTIALS) {
                        fail(request, signInError, "login_auth", signInFailure);
                        return;
                    }
                    migrateLegacyAccount(
                            safeEmail,
                            ownedCredential,
                            signInFailure,
                            generation,
                            request
                    );
                    return;
                }
                int expectedLocalUserId = sessionManager.isAccountSetupPending()
                        && safeEmail.equalsIgnoreCase(sessionManager.getUserEmail())
                        ? sessionManager.getUserId()
                        : -1;
                completeExistingIdentity(
                        identity,
                        expectedLocalUserId,
                        false,
                        generation,
                        request
                );
            } catch (Exception exception) {
                fail(
                        request,
                        AuthErrorMapper.map(exception),
                        "login_local",
                        exception
                );
            } finally {
                wipe(ownedCredential);
            }
        });
        return request;
    }

    public AppExecutors.Cancellation restoreSession(Callback<Integer> callback) {
        CallbackRequest<Integer> request = new CallbackRequest<>(callback, mainHandler);
        final long generation = operationGeneration.get();
        serialExecutor.execute(() -> {
            try {
                ensureOperationActive(generation);
            } catch (FirebaseAuthService.UnauthenticatedException cancelled) {
                dispatchFailure(request, AuthError.AUTHENTICATION_REQUIRED);
                return;
            }
            UserIdentity identity = authService.getCurrentUser();
            if (identity == null) {
                dispatchFailure(request, AuthError.AUTHENTICATION_REQUIRED);
                return;
            }
            completeExistingIdentity(
                    identity,
                    sessionManager.getUserId(),
                    true,
                    generation,
                    request
            );
        });
        return request;
    }

    public AppExecutors.Cancellation sendPasswordReset(
            String email,
            Callback<Void> callback
    ) {
        CallbackRequest<Void> request = new CallbackRequest<>(callback, mainHandler);
        String safeEmail = normalizeEmail(email);
        if (!validEmail(safeEmail)) {
            dispatchFailure(request, AuthError.INVALID_INPUT);
            return request;
        }
        serialExecutor.execute(() -> {
            try {
                authService.sendPasswordReset(safeEmail);
                dispatchSuccess(request, null);
            } catch (Exception exception) {
                fail(request, AuthErrorMapper.map(exception), "password_reset", exception);
            }
        });
        return request;
    }

    public AppExecutors.Cancellation changePassword(
            int localUserId,
            char[] currentCredential,
            char[] newCredential,
            Callback<Void> callback
    ) {
        CallbackRequest<Void> request = new CallbackRequest<>(callback, mainHandler);
        char[] ownedCurrentCredential = takeOwnership(currentCredential);
        char[] ownedNewCredential = takeOwnership(newCredential);
        if (localUserId <= 0
                || ownedCurrentCredential == null
                || ownedCurrentCredential.length == 0
                || ownedNewCredential == null
                || ownedNewCredential.length < MINIMUM_PASSWORD_LENGTH) {
            wipe(ownedCurrentCredential);
            wipe(ownedNewCredential);
            dispatchFailure(request, AuthError.INVALID_INPUT);
            return request;
        }
        serialExecutor.execute(() -> {
            try {
                UserIdentity identity = requireCurrentIdentity(localUserId);
                authService.changePassword(
                        ownedCurrentCredential,
                        ownedNewCredential
                );
                if (!authService.currentUserMatches(identity.getUid())) {
                    throw new FirebaseAuthService.UnauthenticatedException();
                }
                if (!userDao.clearLegacyCredential(localUserId)) {
                    userDao.markPasswordResetRequiredAndClearCredential(localUserId);
                    authService.signOut();
                    sessionManager.logout();
                    fail(
                            request,
                            AuthError.LOCAL_DATA_FAILURE,
                            "password_cleanup",
                            null
                    );
                    return;
                }
                dispatchSuccess(request, null);
            } catch (Exception exception) {
                fail(
                        request,
                        AuthErrorMapper.map(exception),
                        "change_password",
                        exception
                );
            } finally {
                wipe(ownedCurrentCredential);
                wipe(ownedNewCredential);
            }
        });
        return request;
    }

    public AppExecutors.Cancellation loadLocalProfile(
            int localUserId,
            Callback<User> callback
    ) {
        CallbackRequest<User> request = new CallbackRequest<>(callback, mainHandler);
        serialExecutor.execute(() -> {
            User user = userDao.getUser(localUserId);
            if (user == null) {
                dispatchFailure(request, AuthError.LOCAL_DATA_FAILURE);
            } else {
                dispatchSuccess(request, user);
            }
        });
        return request;
    }

    public AppExecutors.Cancellation updateProfile(
            int localUserId,
            String fullName,
            String phone,
            String username,
            Callback<ProfileSaveResult> callback
    ) {
        CallbackRequest<ProfileSaveResult> request =
                new CallbackRequest<>(callback, mainHandler);
        String safeName = trimmed(fullName);
        String safePhone = trimmed(phone);
        String safeUsername = trimmed(username);
        if (localUserId <= 0 || !validProfileName(safeName)
                || safePhone.length() > 32 || safeUsername.isEmpty()
                || safeUsername.length() > 64) {
            dispatchFailure(request, AuthError.INVALID_INPUT);
            return request;
        }

        serialExecutor.execute(() -> {
            User original = userDao.getUser(localUserId);
            if (original == null) {
                dispatchFailure(request, AuthError.LOCAL_DATA_FAILURE);
                return;
            }
            UserIdentity identity;
            try {
                identity = requireCurrentIdentity(localUserId);
            } catch (Exception exception) {
                fail(
                        request,
                        AuthErrorMapper.map(exception),
                        "profile_auth",
                        exception
                );
                return;
            }

            boolean locallySaved = userDao.updateProfile(
                    localUserId,
                    safeName,
                    identity.getEmail(),
                    safePhone,
                    safeUsername
            );
            if (!locallySaved) {
                dispatchFailure(request, AuthError.LOCAL_DATA_FAILURE);
                return;
            }

            try {
                UserProfile profile = firestoreService.ensureUserProfile(
                        identity,
                        desiredProfile(identity, safeName, safePhone, safeUsername),
                        UserProfile.SETUP_COMPLETE
                );
                if (!applyProfileLocally(localUserId, profile)) {
                    dispatchFailure(request, AuthError.LOCAL_DATA_FAILURE);
                    return;
                }
                sessionManager.clearUserProfileSyncPending();
                dispatchSuccess(request, ProfileSaveResult.synced());
            } catch (Exception exception) {
                sessionManager.markUserProfileSyncPending();
                AuthError error = AuthErrorMapper.map(exception);
                logFailure("profile_upload", error, exception);
                dispatchSuccess(request, ProfileSaveResult.savedLocally(error));
            }
        });
        return request;
    }

    public boolean isSignedIn() {
        return authService.getCurrentUser() != null;
    }

    public void logout() {
        operationGeneration.incrementAndGet();
        authService.signOut();
        sessionManager.logout();
    }

    private void migrateLegacyAccount(
            String email,
            char[] credential,
            Exception originalSignInFailure,
            long generation,
            CallbackRequest<Integer> callback
    ) {
        int localUserId = userDao.verifyLegacyCredentialAndGetUserId(email, credential);
        if (localUserId <= 0) {
            int knownUserId = userDao.getUserIdByEmail(email);
            User knownUser = knownUserId <= 0
                    ? null
                    : userDao.getUser(knownUserId);
            if (knownUser != null && knownUser.isPasswordResetRequired()) {
                requestLegacyPasswordReset(knownUserId, email, callback);
                return;
            }
            fail(
                    callback,
                    AuthError.INVALID_CREDENTIALS,
                    "legacy_verify",
                    originalSignInFailure
            );
            return;
        }

        User legacyUser = userDao.getUser(localUserId);
        if (legacyUser == null) {
            fail(callback, AuthError.LOCAL_DATA_FAILURE, "legacy_profile", null);
            return;
        }

        try {
            UserIdentity identity = authService.createAccount(email, credential);
            ensureOperationActive(generation);
            completeExistingIdentity(
                    identity,
                    localUserId,
                    false,
                    generation,
                    callback
            );
        } catch (FirebaseAuthUserCollisionException collision) {
            if (!isOperationActive(generation)) {
                fail(
                        callback,
                        AuthError.AUTHENTICATION_REQUIRED,
                        "legacy_collision_cancelled",
                        null
                );
                return;
            }
            requestLegacyPasswordReset(localUserId, email, callback);
        } catch (FirebaseAuthWeakPasswordException weakPassword) {
            if (!isOperationActive(generation)) {
                fail(
                        callback,
                        AuthError.AUTHENTICATION_REQUIRED,
                        "legacy_recovery_cancelled",
                        null
                );
                return;
            }
            provisionRecoveryOnlyAccount(localUserId, legacyUser, callback);
        } catch (Exception migrationFailure) {
            fail(
                    callback,
                    AuthErrorMapper.map(migrationFailure),
                    "legacy_create",
                    migrationFailure
            );
        }
    }

    private void provisionRecoveryOnlyAccount(
            int localUserId,
            User legacyUser,
            CallbackRequest<Integer> callback
    ) {
        try {
            UserIdentity identity =
                    authService.createRecoveryOnlyAccount(legacyUser.getEmail());
            int linkedUserId = userDao.ensureFirebaseUserForKnownLocalUser(
                    localUserId,
                    legacyUser.getFullName(),
                    identity.getEmail(),
                    identity.getUid()
            );
            if (linkedUserId != localUserId
                    || !userDao.markPasswordResetRequiredAndClearCredential(localUserId)) {
                authService.signOut();
                fail(callback, AuthError.LOCAL_DATA_FAILURE, "legacy_recovery_local", null);
                return;
            }
            try {
                firestoreService.ensureUserProfile(
                        identity,
                        desiredProfile(
                                identity,
                                legacyUser.getFullName(),
                                legacyUser.getPhone(),
                                legacyUser.getUsername()
                        ),
                        UserProfile.SETUP_REQUIRES_ATTENTION
                );
            } catch (Exception profileFailure) {
                logFailure(
                        "legacy_recovery_profile",
                        AuthErrorMapper.map(profileFailure),
                        profileFailure
                );
            }
            try {
                authService.sendPasswordReset(identity.getEmail());
            } finally {
                authService.signOut();
                sessionManager.createPendingFirebaseSession(
                        localUserId,
                        identity.getEmail(),
                        identity.getUid()
                );
            }
            dispatchFailure(callback, AuthError.PASSWORD_RESET_REQUIRED);
        } catch (FirebaseAuthUserCollisionException collision) {
            requestLegacyPasswordReset(localUserId, legacyUser.getEmail(), callback);
        } catch (Exception exception) {
            fail(
                    callback,
                    AuthErrorMapper.map(exception),
                    "legacy_recovery_create",
                    exception
            );
        }
    }

    private void requestLegacyPasswordReset(
            int localUserId,
            String email,
            CallbackRequest<Integer> callback
    ) {
        boolean credentialRemoved =
                userDao.markPasswordResetRequiredAndClearCredential(localUserId);
        authService.signOut();
        if (!credentialRemoved) {
            sessionManager.logout();
            fail(callback, AuthError.LOCAL_DATA_FAILURE, "legacy_reset_cleanup", null);
            return;
        }
        sessionManager.createPendingFirebaseSession(localUserId, email, "");
        try {
            authService.sendPasswordReset(email);
        } catch (Exception resetFailure) {
            logFailure(
                    "legacy_reset_email",
                    AuthErrorMapper.map(resetFailure),
                    resetFailure
            );
        }
        dispatchFailure(callback, AuthError.PASSWORD_RESET_REQUIRED);
    }

    private void completeExistingIdentity(
            UserIdentity identity,
            int expectedLocalUserId,
            boolean allowEstablishedOfflineRestore,
            long generation,
            CallbackRequest<Integer> callback
    ) {
        try {
            ensureOperationActive(generation);
            int localUserId = expectedLocalUserId > 0
                    ? userDao.ensureFirebaseUserForKnownLocalUser(
                    expectedLocalUserId,
                    null,
                    identity.getEmail(),
                    identity.getUid()
            )
                    : userDao.ensureFirebaseUser(
                    null,
                    identity.getEmail(),
                    identity.getUid()
            );
            if (localUserId <= 0
                    || (expectedLocalUserId > 0 && expectedLocalUserId != localUserId)) {
                fail(callback, AuthError.LOCAL_DATA_FAILURE, "identity_link", null);
                return;
            }
            User local = userDao.getUser(localUserId);
            if (local == null) {
                fail(callback, AuthError.LOCAL_DATA_FAILURE, "identity_local", null);
                return;
            }
            boolean profileSyncPending = sessionManager.isUserProfileSyncPending();

            UserProfile remote;
            try {
                remote = firestoreService.fetchUserProfile(identity.getUid());
                ensureOperationActive(generation);
            } catch (Exception fetchFailure) {
                ensureOperationActive(generation);
                AuthError fetchError = AuthErrorMapper.map(fetchFailure);
                boolean validOfflineSession = allowEstablishedOfflineRestore
                        && fetchError == AuthError.NETWORK_UNAVAILABLE
                        && sessionManager.isLoggedIn()
                        && !sessionManager.isAccountSetupPending()
                        && localUserId == sessionManager.getUserId()
                        && userDao.userMatchesFirebaseUid(
                        localUserId,
                        identity.getUid()
                );
                if (validOfflineSession) {
                    ensureOperationActive(generation);
                    sessionManager.createFirebaseSession(
                            localUserId,
                            identity.getEmail(),
                            identity.getUid()
                    );
                    if (profileSyncPending) {
                        sessionManager.markUserProfileSyncPending();
                    }
                    dispatchSuccess(callback, localUserId);
                    return;
                }
                sessionManager.createPendingFirebaseSession(
                        localUserId,
                        identity.getEmail(),
                        identity.getUid()
                );
                fail(
                        callback,
                        fetchError,
                        "profile_fetch",
                        fetchFailure
                );
                return;
            }

            UserProfile desired;
            if (profileSyncPending) {
                desired = desiredProfile(
                        identity,
                        local.getFullName(),
                        local.getPhone(),
                        local.getUsername()
                );
            } else if (remote.exists()) {
                desired = desiredProfile(
                        identity,
                        firstNonBlank(remote.getFullName(), local.getFullName()),
                        remote.getPhone(),
                        firstNonBlank(remote.getUsername(), local.getUsername())
                );
            } else {
                desired = desiredProfile(
                        identity,
                        local.getFullName(),
                        local.getPhone(),
                        local.getUsername()
                );
            }
            UserProfile canonical;
            try {
                canonical = firestoreService.ensureUserProfile(
                        identity,
                        desired,
                        UserProfile.SETUP_COMPLETE
                );
                ensureOperationActive(generation);
            } catch (Exception profileFailure) {
                ensureOperationActive(generation);
                AuthError profileError = AuthErrorMapper.map(profileFailure);
                boolean validOfflineSession = allowEstablishedOfflineRestore
                        && profileError == AuthError.NETWORK_UNAVAILABLE
                        && sessionManager.isLoggedIn()
                        && !sessionManager.isAccountSetupPending()
                        && localUserId == sessionManager.getUserId()
                        && userDao.userMatchesFirebaseUid(
                        localUserId,
                        identity.getUid()
                );
                if (validOfflineSession) {
                    // Keep an established UID-bound session when connectivity disappears
                    // between the server read and the profile transaction.
                    sessionManager.createFirebaseSession(
                            localUserId,
                            identity.getEmail(),
                            identity.getUid()
                    );
                    if (profileSyncPending) {
                        sessionManager.markUserProfileSyncPending();
                    }
                    dispatchSuccess(callback, localUserId);
                    return;
                }
                sessionManager.createPendingFirebaseSession(
                        localUserId,
                        identity.getEmail(),
                        identity.getUid()
                );
                fail(
                        callback,
                        AuthError.PROFILE_SETUP_REQUIRED,
                        "profile_repair",
                        profileFailure
                );
                return;
            }
            finishSession(identity, canonical, localUserId, generation, callback);
        } catch (Exception exception) {
            fail(
                    callback,
                    AuthErrorMapper.map(exception),
                    "complete_identity",
                    exception
            );
        }
    }

    private void finishSession(
            UserIdentity identity,
            UserProfile profile,
            int localUserId,
            long generation,
            CallbackRequest<Integer> callback
    ) {
        try {
            ensureOperationActive(generation);
        } catch (FirebaseAuthService.UnauthenticatedException cancelled) {
            authService.signOut();
            sessionManager.logout();
            fail(
                    callback,
                    AuthError.AUTHENTICATION_REQUIRED,
                    "finish_cancelled",
                    cancelled
            );
            return;
        }
        if (!authService.currentUserMatches(identity.getUid())
                || !userDao.linkUserToFirebase(localUserId, identity.getUid())
                || !applyProfileLocally(localUserId, profile)) {
            fail(callback, AuthError.LOCAL_DATA_FAILURE, "finish_profile", null);
            return;
        }
        if (!userDao.clearLegacyCredential(localUserId)) {
            userDao.markPasswordResetRequiredAndClearCredential(localUserId);
            authService.signOut();
            sessionManager.logout();
            fail(callback, AuthError.LOCAL_DATA_FAILURE, "finish_credential", null);
            return;
        }
        if (!isOperationActive(generation)) {
            authService.signOut();
            sessionManager.logout();
            fail(
                    callback,
                    AuthError.AUTHENTICATION_REQUIRED,
                    "finish_cancelled_after_local",
                    null
            );
            return;
        }
        sessionManager.createFirebaseSession(
                localUserId,
                identity.getEmail(),
                identity.getUid()
        );
        dispatchSuccess(callback, localUserId);
    }

    private boolean applyProfileLocally(int localUserId, UserProfile profile) {
        return userDao.updateProfile(
                localUserId,
                profile.getFullName(),
                profile.getEmail(),
                profile.getPhone(),
                profile.getUsername()
        );
    }

    private UserIdentity requireCurrentIdentity(int localUserId)
            throws FirebaseAuthService.UnauthenticatedException {
        UserIdentity identity = authService.getCurrentUser();
        if (identity == null || localUserId != sessionManager.getUserId()
                || !identity.getUid().equals(sessionManager.getFirebaseUid())
                || !userDao.userMatchesFirebaseUid(localUserId, identity.getUid())) {
            throw new FirebaseAuthService.UnauthenticatedException();
        }
        return identity;
    }

    private void ensureOperationActive(long generation)
            throws FirebaseAuthService.UnauthenticatedException {
        if (!isOperationActive(generation)) {
            throw new FirebaseAuthService.UnauthenticatedException();
        }
    }

    private boolean isOperationActive(long generation) {
        return operationGeneration.get() == generation;
    }

    private static UserProfile desiredProfile(
            UserIdentity identity,
            String fullName,
            String phone,
            String username
    ) {
        return new UserProfile(
                true,
                identity.getUid(),
                firstNonBlank(fullName, usernameFromEmail(identity.getEmail())),
                identity.getEmail(),
                trimmed(phone),
                firstNonBlank(username, usernameFromEmail(identity.getEmail())),
                0L,
                0L,
                UserProfile.SETUP_COMPLETE
        );
    }

    private static void logFailure(
            String operation,
            AuthError error,
            Throwable throwable
    ) {
        String exceptionType = throwable == null
                ? "none"
                : throwable.getClass().getSimpleName();
        Log.w(TAG, operation + ':' + error.name() + ':' + exceptionType);
    }

    private <T> void dispatchSuccess(CallbackRequest<T> request, T value) {
        request.success(value);
    }

    private void dispatchFailure(CallbackRequest<?> request, AuthError error) {
        request.failure(error);
    }

    private void fail(
            CallbackRequest<?> request,
            AuthError error,
            String operation,
            Throwable throwable
    ) {
        logFailure(operation, error, throwable);
        dispatchFailure(request, error);
    }

    private static final class CallbackRequest<T> implements AppExecutors.Cancellation {
        private final Handler mainHandler;
        private final AtomicBoolean cancelled = new AtomicBoolean();
        private volatile Callback<T> callback;

        CallbackRequest(Callback<T> callback, Handler mainHandler) {
            if (callback == null) {
                throw new IllegalArgumentException("callback is required");
            }
            this.callback = callback;
            this.mainHandler = mainHandler;
        }

        void success(T value) {
            mainHandler.post(() -> {
                if (cancelled.compareAndSet(false, true)) {
                    Callback<T> current = callback;
                    callback = null;
                    if (current == null) {
                        return;
                    }
                    current.onSuccess(value);
                }
            });
        }

        void failure(AuthError error) {
            mainHandler.post(() -> {
                if (cancelled.compareAndSet(false, true)) {
                    Callback<T> current = callback;
                    callback = null;
                    if (current == null) {
                        return;
                    }
                    current.onFailure(error);
                }
            });
        }

        @Override
        public void cancel() {
            cancelled.set(true);
            callback = null;
        }

        @Override
        public boolean isCancelled() {
            return cancelled.get();
        }
    }

    private static String normalizeEmail(String email) {
        return trimmed(email).toLowerCase(Locale.US);
    }

    private static boolean validEmail(String email) {
        int separator = email.indexOf('@');
        return separator > 0 && separator < email.length() - 1
                && email.length() <= 320
                && email.indexOf(' ') < 0;
    }

    private static boolean validProfileName(String name) {
        return !name.isEmpty() && name.length() <= 120;
    }

    private static String usernameFromEmail(String email) {
        int separator = email.indexOf('@');
        return separator > 0 ? email.substring(0, separator) : email;
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.trim().isEmpty()) {
                return value.trim();
            }
        }
        return "";
    }

    private static String trimmed(String value) {
        return value == null ? "" : value.trim();
    }

    private static void wipe(char[] value) {
        if (value != null) {
            Arrays.fill(value, '\0');
        }
    }

    private static char[] takeOwnership(char[] credential) {
        if (credential == null) {
            return null;
        }
        char[] owned = Arrays.copyOf(credential, credential.length);
        wipe(credential);
        return owned;
    }
}

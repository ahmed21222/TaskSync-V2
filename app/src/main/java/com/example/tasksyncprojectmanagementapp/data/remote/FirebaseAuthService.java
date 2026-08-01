package com.example.tasksyncprojectmanagementapp.data.remote;

import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.auth.AuthCredential;
import com.google.firebase.auth.AuthResult;
import com.google.firebase.auth.EmailAuthProvider;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;

import java.security.SecureRandom;
import java.util.Arrays;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;








public final class FirebaseAuthService {

    


    public static final class UserIdentity {
        private final String uid;
        private final String email;

        public UserIdentity(String uid, String email) {
            this.uid = uid == null ? "" : uid.trim();
            this.email = email == null ? "" : email.trim();
        }

        public String getUid() {
            return uid;
        }

        public String getEmail() {
            return email;
        }
    }

    private static final long REQUEST_TIMEOUT_SECONDS = 30L;
    private static final char[] RECOVERY_ALPHABET = (
            "ABCDEFGHJKLMNPQRSTUVWXYZ"
                    + "abcdefghijkmnopqrstuvwxyz"
                    + "23456789"
                    + "!@#_-"
    ).toCharArray();

    private final FirebaseAuth firebaseAuth;
    private final SecureRandom secureRandom;

    public FirebaseAuthService() {
        this(FirebaseAuth.getInstance(), new SecureRandom());
    }

    FirebaseAuthService(FirebaseAuth firebaseAuth, SecureRandom secureRandom) {
        this.firebaseAuth = firebaseAuth;
        this.secureRandom = secureRandom;
    }

    public UserIdentity createAccount(String email, char[] password) throws Exception {
        requireCredential(password);
        String transientCredential = new String(password);
        Task<AuthResult> request =
                firebaseAuth.createUserWithEmailAndPassword(email, transientCredential);
        transientCredential = null;
        AuthResult result = await(request);
        return requireIdentity(result == null ? null : result.getUser());
    }

    





    public UserIdentity createRecoveryOnlyAccount(String email) throws Exception {
        char[] randomCredential = new char[40];
        try {
            for (int index = 0; index < randomCredential.length; index++) {
                randomCredential[index] =
                        RECOVERY_ALPHABET[secureRandom.nextInt(RECOVERY_ALPHABET.length)];
            }
            return createAccount(email, randomCredential);
        } finally {
            Arrays.fill(randomCredential, '\0');
        }
    }

    public UserIdentity signIn(String email, char[] password) throws Exception {
        requireCredential(password);
        String transientCredential = new String(password);
        Task<AuthResult> request =
                firebaseAuth.signInWithEmailAndPassword(email, transientCredential);
        transientCredential = null;
        AuthResult result = await(request);
        return requireIdentity(result == null ? null : result.getUser());
    }

    public void sendPasswordReset(String email) throws Exception {
        await(firebaseAuth.sendPasswordResetEmail(email));
    }

    public void changePassword(char[] currentPassword, char[] newPassword) throws Exception {
        requireCredential(currentPassword);
        requireCredential(newPassword);
        FirebaseUser user = firebaseAuth.getCurrentUser();
        if (user == null || user.getEmail() == null || user.getEmail().trim().isEmpty()) {
            throw new UnauthenticatedException();
        }

        String transientCurrentPassword = new String(currentPassword);
        AuthCredential credential = EmailAuthProvider.getCredential(
                user.getEmail(),
                transientCurrentPassword
        );
        transientCurrentPassword = null;
        await(user.reauthenticate(credential));
        String transientNewPassword = new String(newPassword);
        Task<Void> updateRequest = user.updatePassword(transientNewPassword);
        transientNewPassword = null;
        await(updateRequest);
    }

    public UserIdentity getCurrentUser() {
        FirebaseUser user = firebaseAuth.getCurrentUser();
        if (user == null || user.getEmail() == null) {
            return null;
        }
        return new UserIdentity(user.getUid(), user.getEmail());
    }

    public boolean currentUserMatches(String uid) {
        UserIdentity user = getCurrentUser();
        return user != null && user.getUid().equals(uid);
    }

    public void signOut() {
        firebaseAuth.signOut();
    }

    private static UserIdentity requireIdentity(FirebaseUser user)
            throws UnauthenticatedException {
        if (user == null || user.getUid() == null || user.getUid().trim().isEmpty()
                || user.getEmail() == null || user.getEmail().trim().isEmpty()) {
            throw new UnauthenticatedException();
        }
        return new UserIdentity(user.getUid(), user.getEmail());
    }

    private static void requireCredential(char[] credential) {
        if (credential == null || credential.length == 0) {
            throw new IllegalArgumentException("credential is required");
        }
    }

    private static <T> T await(Task<T> task) throws Exception {
        try {
            return Tasks.await(task, REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (ExecutionException exception) {
            Throwable cause = exception.getCause();
            if (cause instanceof Exception) {
                throw (Exception) cause;
            }
            throw new IllegalStateException("Firebase operation failed");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw exception;
        } catch (TimeoutException exception) {
            throw exception;
        }
    }

    public static final class UnauthenticatedException extends Exception {
        public UnauthenticatedException() {
            super("authentication_required");
        }
    }
}

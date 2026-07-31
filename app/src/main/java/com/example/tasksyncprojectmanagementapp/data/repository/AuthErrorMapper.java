package com.example.tasksyncprojectmanagementapp.data.repository;

import android.database.sqlite.SQLiteException;

import com.example.tasksyncprojectmanagementapp.data.remote.FirebaseAuthService;
import com.example.tasksyncprojectmanagementapp.data.remote.FirestoreService.ProfileIntegrityException;
import com.google.firebase.FirebaseNetworkException;
import com.google.firebase.FirebaseTooManyRequestsException;
import com.google.firebase.auth.FirebaseAuthException;
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException;
import com.google.firebase.auth.FirebaseAuthInvalidUserException;
import com.google.firebase.auth.FirebaseAuthRecentLoginRequiredException;
import com.google.firebase.auth.FirebaseAuthUserCollisionException;
import com.google.firebase.auth.FirebaseAuthWeakPasswordException;
import com.google.firebase.firestore.FirebaseFirestoreException;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;

/**
 * Converts SDK failures into stable codes without exposing raw exception messages to the UI.
 */
public final class AuthErrorMapper {

    private AuthErrorMapper() {
    }

    public static AuthError map(Throwable throwable) {
        Throwable cause = unwrap(throwable);
        if (cause instanceof IllegalArgumentException) {
            return AuthError.INVALID_INPUT;
        }
        if (cause instanceof FirebaseAuthService.UnauthenticatedException) {
            return AuthError.AUTHENTICATION_REQUIRED;
        }
        if (cause instanceof ProfileIntegrityException) {
            return AuthError.PROFILE_SETUP_REQUIRED;
        }
        if (cause instanceof FirebaseAuthWeakPasswordException) {
            return AuthError.WEAK_PASSWORD;
        }
        if (cause instanceof FirebaseAuthUserCollisionException) {
            return AuthError.EMAIL_ALREADY_IN_USE;
        }
        if (cause instanceof FirebaseAuthRecentLoginRequiredException) {
            return AuthError.RECENT_LOGIN_REQUIRED;
        }
        if (cause instanceof FirebaseAuthInvalidUserException) {
            String code = ((FirebaseAuthInvalidUserException) cause).getErrorCode();
            return "ERROR_USER_DISABLED".equals(code)
                    ? AuthError.USER_DISABLED
                    : AuthError.INVALID_CREDENTIALS;
        }
        if (cause instanceof FirebaseAuthInvalidCredentialsException) {
            return AuthError.INVALID_CREDENTIALS;
        }
        if (cause instanceof FirebaseNetworkException) {
            return AuthError.NETWORK_UNAVAILABLE;
        }
        if (cause instanceof FirebaseTooManyRequestsException) {
            return AuthError.TOO_MANY_REQUESTS;
        }
        if (cause instanceof TimeoutException) {
            return AuthError.TIMEOUT;
        }
        if (cause instanceof SQLiteException) {
            return AuthError.LOCAL_DATA_FAILURE;
        }
        if (cause instanceof FirebaseFirestoreException) {
            FirebaseFirestoreException.Code code =
                    ((FirebaseFirestoreException) cause).getCode();
            if (code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                return AuthError.PERMISSION_DENIED;
            }
            if (code == FirebaseFirestoreException.Code.UNAUTHENTICATED) {
                return AuthError.AUTHENTICATION_REQUIRED;
            }
            if (code == FirebaseFirestoreException.Code.UNAVAILABLE) {
                return AuthError.NETWORK_UNAVAILABLE;
            }
            if (code == FirebaseFirestoreException.Code.DEADLINE_EXCEEDED) {
                return AuthError.TIMEOUT;
            }
        }
        if (cause instanceof FirebaseAuthException) {
            String code = ((FirebaseAuthException) cause).getErrorCode();
            if ("ERROR_USER_DISABLED".equals(code)) {
                return AuthError.USER_DISABLED;
            }
            if ("ERROR_USER_NOT_FOUND".equals(code)
                    || "ERROR_WRONG_PASSWORD".equals(code)
                    || "ERROR_INVALID_CREDENTIAL".equals(code)
                    || "ERROR_INVALID_LOGIN_CREDENTIALS".equals(code)) {
                return AuthError.INVALID_CREDENTIALS;
            }
            if ("ERROR_TOO_MANY_REQUESTS".equals(code)) {
                return AuthError.TOO_MANY_REQUESTS;
            }
            if ("ERROR_NETWORK_REQUEST_FAILED".equals(code)) {
                return AuthError.NETWORK_UNAVAILABLE;
            }
        }
        return AuthError.OPERATION_FAILED;
    }

    private static Throwable unwrap(Throwable throwable) {
        Throwable current = throwable;
        int depth = 0;
        while (current != null && depth < 8
                && (current instanceof ExecutionException
                || current.getClass().getName().endsWith("RuntimeExecutionException"))
                && current.getCause() != null) {
            current = current.getCause();
            depth++;
        }
        return current == null ? new IllegalStateException() : current;
    }
}

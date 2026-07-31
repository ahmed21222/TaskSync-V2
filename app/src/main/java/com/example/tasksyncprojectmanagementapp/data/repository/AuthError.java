package com.example.tasksyncprojectmanagementapp.data.repository;

import com.example.tasksyncprojectmanagementapp.R;

/**
 * Stable, non-sensitive authentication error codes presented through localized UI messages.
 */
public enum AuthError {
    INVALID_INPUT,
    INVALID_CREDENTIALS,
    EMAIL_ALREADY_IN_USE,
    WEAK_PASSWORD,
    USER_DISABLED,
    TOO_MANY_REQUESTS,
    NETWORK_UNAVAILABLE,
    TIMEOUT,
    PERMISSION_DENIED,
    AUTHENTICATION_REQUIRED,
    RECENT_LOGIN_REQUIRED,
    PASSWORD_RESET_REQUIRED,
    PROFILE_SETUP_REQUIRED,
    LOCAL_DATA_FAILURE,
    OPERATION_FAILED;

    public int messageResource() {
        switch (this) {
            case INVALID_INPUT:
                return R.string.auth_error_invalid_input;
            case INVALID_CREDENTIALS:
                return R.string.auth_error_invalid_credentials;
            case EMAIL_ALREADY_IN_USE:
                return R.string.auth_error_email_in_use;
            case WEAK_PASSWORD:
                return R.string.auth_error_weak_password;
            case USER_DISABLED:
                return R.string.auth_error_user_disabled;
            case TOO_MANY_REQUESTS:
                return R.string.auth_error_too_many_requests;
            case NETWORK_UNAVAILABLE:
                return R.string.auth_error_network;
            case TIMEOUT:
                return R.string.auth_error_timeout;
            case PERMISSION_DENIED:
                return R.string.auth_error_permission_denied;
            case AUTHENTICATION_REQUIRED:
                return R.string.auth_error_authentication_required;
            case RECENT_LOGIN_REQUIRED:
                return R.string.auth_error_recent_login;
            case PASSWORD_RESET_REQUIRED:
                return R.string.auth_error_password_reset_required;
            case PROFILE_SETUP_REQUIRED:
                return R.string.auth_error_profile_setup_required;
            case LOCAL_DATA_FAILURE:
                return R.string.auth_error_local_data;
            case OPERATION_FAILED:
            default:
                return R.string.auth_error_operation_failed;
        }
    }
}

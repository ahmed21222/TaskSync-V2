package com.example.tasksyncprojectmanagementapp.data.remote;

public final class RemoteDataException extends Exception {

    public enum Reason {
        OFFLINE,
        UNAUTHENTICATED,
        PERMISSION_DENIED,
        TIMEOUT,
        FAILED
    }

    private final Reason reason;

    public RemoteDataException(Reason reason, Throwable cause) {
        super(reason.name(), cause);
        this.reason = reason;
    }

    public Reason getReason() {
        return reason;
    }
}

package com.example.tasksyncprojectmanagementapp.sync;

import java.util.Objects;

/**
 * User-safe synchronization outcome. Technical exceptions are logged by the
 * repository but are never included in this value or shown directly.
 */
public final class SyncResult {

    public enum Status {
        SUCCESS,
        PARTIAL_SUCCESS,
        OFFLINE,
        AUTHENTICATION_REQUIRED,
        FAILED
    }

    private final Status status;
    private final int uploadedRecords;
    private final int downloadedRecords;
    private final int failedRecords;
    private final String diagnosticCode;

    private SyncResult(
            Status status,
            int uploadedRecords,
            int downloadedRecords,
            int failedRecords,
            String diagnosticCode
    ) {
        this.status = Objects.requireNonNull(status, "status");
        this.uploadedRecords = Math.max(0, uploadedRecords);
        this.downloadedRecords = Math.max(0, downloadedRecords);
        this.failedRecords = Math.max(0, failedRecords);
        this.diagnosticCode = diagnosticCode == null ? "" : diagnosticCode;
    }

    public static SyncResult success(int uploadedRecords, int downloadedRecords) {
        return new SyncResult(
                Status.SUCCESS,
                uploadedRecords,
                downloadedRecords,
                0,
                ""
        );
    }

    public static SyncResult partial(
            int uploadedRecords,
            int downloadedRecords,
            int failedRecords,
            String diagnosticCode
    ) {
        return new SyncResult(
                Status.PARTIAL_SUCCESS,
                uploadedRecords,
                downloadedRecords,
                Math.max(1, failedRecords),
                diagnosticCode
        );
    }

    public static SyncResult offline() {
        return new SyncResult(Status.OFFLINE, 0, 0, 0, "offline");
    }

    public static SyncResult authenticationRequired() {
        return new SyncResult(
                Status.AUTHENTICATION_REQUIRED,
                0,
                0,
                0,
                "authentication_required"
        );
    }

    public static SyncResult failed(String diagnosticCode) {
        return new SyncResult(Status.FAILED, 0, 0, 1, diagnosticCode);
    }

    public Status getStatus() {
        return status;
    }

    public int getUploadedRecords() {
        return uploadedRecords;
    }

    public int getDownloadedRecords() {
        return downloadedRecords;
    }

    public int getFailedRecords() {
        return failedRecords;
    }

    public String getDiagnosticCode() {
        return diagnosticCode;
    }

    public boolean isSuccessful() {
        return status == Status.SUCCESS;
    }

    public boolean shouldRetry() {
        if (status == Status.OFFLINE) {
            return true;
        }
        if (status != Status.PARTIAL_SUCCESS && status != Status.FAILED) {
            return false;
        }
        return !"permission_denied".equals(diagnosticCode)
                && !"authentication_required".equals(diagnosticCode);
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof SyncResult)) {
            return false;
        }
        SyncResult that = (SyncResult) other;
        return uploadedRecords == that.uploadedRecords
                && downloadedRecords == that.downloadedRecords
                && failedRecords == that.failedRecords
                && status == that.status
                && diagnosticCode.equals(that.diagnosticCode);
    }

    @Override
    public int hashCode() {
        return Objects.hash(
                status,
                uploadedRecords,
                downloadedRecords,
                failedRecords,
                diagnosticCode
        );
    }
}

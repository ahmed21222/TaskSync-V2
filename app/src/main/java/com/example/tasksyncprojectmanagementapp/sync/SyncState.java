package com.example.tasksyncprojectmanagementapp.sync;

import java.util.Objects;

public final class SyncState {

    public enum Phase {
        IDLE,
        SYNCING,
        FINISHED
    }

    private final Phase phase;
    private final SyncResult result;

    private SyncState(Phase phase, SyncResult result) {
        this.phase = Objects.requireNonNull(phase, "phase");
        this.result = result;
    }

    public static SyncState idle() {
        return new SyncState(Phase.IDLE, null);
    }

    public static SyncState syncing() {
        return new SyncState(Phase.SYNCING, null);
    }

    public static SyncState finished(SyncResult result) {
        return new SyncState(Phase.FINISHED, Objects.requireNonNull(result, "result"));
    }

    public Phase getPhase() {
        return phase;
    }

    public SyncResult getResult() {
        return result;
    }
}

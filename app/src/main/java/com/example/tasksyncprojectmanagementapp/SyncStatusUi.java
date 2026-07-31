package com.example.tasksyncprojectmanagementapp;

import android.widget.TextView;

import androidx.core.content.ContextCompat;

import com.example.tasksyncprojectmanagementapp.sync.SyncResult;
import com.example.tasksyncprojectmanagementapp.sync.SyncState;

public final class SyncStatusUi {

    private SyncStatusUi() {
    }

    public static void showSyncing(TextView view) {
        if (view == null) {
            return;
        }
        view.setText(R.string.syncing);
        view.setTextColor(ContextCompat.getColor(view.getContext(), R.color.warning));
    }

    public static void showState(TextView view, SyncState state) {
        if (view == null || state == null) {
            return;
        }
        if (state.getPhase() == SyncState.Phase.SYNCING) {
            showSyncing(view);
            return;
        }
        if (state.getPhase() != SyncState.Phase.FINISHED
                || state.getResult() == null) {
            return;
        }
        showResult(view, state.getResult());
    }

    public static void showResult(TextView view, SyncResult result) {
        if (view == null || result == null) {
            return;
        }
        int text;
        int color;
        switch (result.getStatus()) {
            case SUCCESS:
                text = R.string.synced;
                color = R.color.success_dark;
                break;
            case PARTIAL_SUCCESS:
                text = R.string.sync_partial_success;
                color = R.color.warning;
                break;
            case OFFLINE:
                text = R.string.offline_saved_locally;
                color = R.color.warning;
                break;
            case AUTHENTICATION_REQUIRED:
                text = R.string.sync_authentication_required;
                color = R.color.error;
                break;
            case FAILED:
            default:
                text = R.string.sync_failed;
                color = R.color.error;
                break;
        }
        view.setText(text);
        view.setTextColor(ContextCompat.getColor(view.getContext(), color));
    }
}

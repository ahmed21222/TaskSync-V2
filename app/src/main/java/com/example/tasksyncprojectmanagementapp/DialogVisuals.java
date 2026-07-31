package com.example.tasksyncprojectmanagementapp;

import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

final class DialogVisuals {

    private DialogVisuals() {
    }

    static void showDestructive(MaterialAlertDialogBuilder builder) {
        AlertDialog dialog = builder.create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setTextColor(ContextCompat.getColor(
                        dialog.getContext(),
                        R.color.status_error
                )));
        dialog.show();
    }
}

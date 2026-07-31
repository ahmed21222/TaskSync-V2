package com.example.tasksyncprojectmanagementapp;

import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.example.tasksyncprojectmanagementapp.data.repository.ProjectRepository;
import com.example.tasksyncprojectmanagementapp.data.repository.RepositoryCallback;
import com.example.tasksyncprojectmanagementapp.domain.ProjectStatus;
import com.example.tasksyncprojectmanagementapp.sync.SyncScheduler;
import com.example.tasksyncprojectmanagementapp.util.AppExecutors;
import com.example.tasksyncprojectmanagementapp.util.SuccessAnimationOverlay;
import com.google.android.material.bottomsheet.BottomSheetDialogFragment;


public final class ProjectActionFragment extends BottomSheetDialogFragment {

    public static final String RESULT_KEY = "project_action_result";
    public static final String RESULT_CHANGED = "project_action_changed";

    private static final String ARG_PROJECT_ID = "project_id";
    private static final String STATE_NAME = "form_name";
    private static final String STATE_MEMBERS = "form_members";
    private static final String STATE_STATUS = "form_status";
    private static final String STATE_FORM_READY = "form_ready";

    private EditText etProjectName;
    private EditText etMembers;
    private TextView tvTitle;
    private Button btnAction;
    private ImageButton btnDelete;
    private LinearLayout layoutStatus;
    private Spinner spStatus;

    private ProjectRepository repository;
    private AppExecutors.Cancellation activeOperation;
    private Project loadedProject;
    private Bundle restoredForm;
    private int userId = -1;
    private boolean editMode;
    private boolean formReady;
    private boolean operationInProgress;

    public static ProjectActionFragment newCreateInstance() {
        return new ProjectActionFragment();
    }

    public static ProjectActionFragment newEditInstance(int projectId) {
        ProjectActionFragment fragment = new ProjectActionFragment();
        Bundle arguments = new Bundle();
        arguments.putInt(ARG_PROJECT_ID, projectId);
        fragment.setArguments(arguments);
        return fragment;
    }

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState
    ) {
        return inflater.inflate(R.layout.fragment_project_action, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        editMode = getArguments() != null && getArguments().containsKey(ARG_PROJECT_ID);
        restoredForm = savedInstanceState != null
                && savedInstanceState.getBoolean(STATE_FORM_READY, false)
                ? new Bundle(savedInstanceState)
                : null;
        userId = new SessionManager(requireContext()).getUserId();
        repository = new ProjectRepository(requireContext());

        bindViews(view);
        configureMode();
        restoreFormValues();

        btnAction.setOnClickListener(ignored -> submit());
        btnDelete.setOnClickListener(ignored -> showDeleteConfirmation());

        if (userId == -1) {
            showUnavailableAndDismiss(R.string.session_required);
            return;
        }
        if (editMode) {
            if (projectId() <= 0) {
                showUnavailableAndDismiss(R.string.project_no_longer_available);
                return;
            }
            loadProject();
        } else {
            formReady = true;
            setLoading(false);
        }
    }

    private void bindViews(View view) {
        tvTitle = view.findViewById(R.id.tvProjectFragmentTitle);
        etProjectName = view.findViewById(R.id.etProjectName);
        etMembers = view.findViewById(R.id.etMembers);
        btnAction = view.findViewById(R.id.btnProjectAction);
        btnDelete = view.findViewById(R.id.btnDeleteProject);
        layoutStatus = view.findViewById(R.id.layoutStatus);
        spStatus = view.findViewById(R.id.spStatus);
    }

    private void configureMode() {
        if (editMode) {
            tvTitle.setText(R.string.edit_project_details);
            tvTitle.setTextColor(ContextCompat.getColor(requireContext(), R.color.primary));
            btnAction.setText(R.string.save_changes);
            btnDelete.setVisibility(View.VISIBLE);
            layoutStatus.setVisibility(View.VISIBLE);
            setLoading(true);
        } else {
            tvTitle.setText(R.string.create_new_project);
            btnAction.setText(R.string.create_project);
        }
    }

    private void restoreFormValues() {
        if (restoredForm == null) {
            return;
        }
        etProjectName.setText(restoredForm.getString(STATE_NAME, ""));
        etMembers.setText(restoredForm.getString(STATE_MEMBERS, ""));
        selectStatus(restoredForm.getString(STATE_STATUS, ProjectStatus.ACTIVE));
    }

    private void loadProject() {
        cancelActiveOperation();
        activeOperation = repository.getProjectAsync(
                projectId(),
                userId,
                new RepositoryCallback<Project>() {
                    @Override
                    public void onSuccess(Project project) {
                        if (!hasUsableView()) {
                            return;
                        }
                        if (project == null || project.isDeleted()) {
                            showUnavailableAndDismiss(R.string.project_no_longer_available);
                            return;
                        }
                        loadedProject = project;
                        if (restoredForm == null) {
                            etProjectName.setText(project.getTitle());
                            etMembers.setText(String.valueOf(project.getMembers()));
                            selectStatus(project.getStatus());
                        }
                        formReady = true;
                        setLoading(false);
                    }

                    @Override
                    public void onError() {
                        if (!hasUsableView()) {
                            return;
                        }
                        setLoading(false);
                        btnAction.setEnabled(false);
                        Toast.makeText(
                                requireContext(),
                                R.string.unable_to_load_project,
                                Toast.LENGTH_LONG
                        ).show();
                    }
                }
        );
    }

    private void submit() {
        if (operationInProgress) {
            return;
        }
        if (editMode && loadedProject == null) {
            showUnavailableAndDismiss(R.string.project_no_longer_available);
            return;
        }
        String name = etProjectName.getText().toString().trim();
        String membersValue = etMembers.getText().toString().trim();
        if (name.isEmpty() || membersValue.isEmpty()) {
            Toast.makeText(
                    requireContext(),
                    R.string.validation_fill_required_fields,
                    Toast.LENGTH_SHORT
            )
                    .show();
            return;
        }

        int members;
        try {
            members = Integer.parseInt(membersValue);
        } catch (NumberFormatException exception) {
            Toast.makeText(requireContext(), R.string.validation_members_number, Toast.LENGTH_SHORT)
                    .show();
            return;
        }
        if (members < 0 || members > 10_000) {
            Toast.makeText(requireContext(), R.string.validation_members_range, Toast.LENGTH_SHORT)
                    .show();
            return;
        }

        setWriting();
        cancelActiveOperation();
        if (editMode) {
            loadedProject.setTitle(name);
            loadedProject.setMembers(members);
            loadedProject.setStatus(
                    StatusDisplay.projectValueAt(spStatus.getSelectedItemPosition())
            );
            activeOperation = repository.updateAsync(
                    loadedProject,
                    mutationCallback(R.string.project_updated)
            );
        } else {
            activeOperation = repository.createAsync(
                    name,
                    members,
                    ProjectStatus.ACTIVE,
                    0,
                    userId,
                    mutationCallback(R.string.project_created)
            );
        }
    }

    private void showDeleteConfirmation() {
        if (operationInProgress || loadedProject == null) {
            return;
        }
        DialogVisuals.showDestructive(
                new com.google.android.material.dialog.MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.delete_project)
                .setMessage(R.string.delete_project_confirmation)
                .setPositiveButton(R.string.delete, (dialog, which) -> deleteProject())
                .setNegativeButton(R.string.cancel, null)
        );
    }

    private void deleteProject() {
        setWriting();
        cancelActiveOperation();
        activeOperation = repository.deleteAsync(
                projectId(),
                userId,
                mutationCallback(R.string.project_deleted)
        );
    }

    private RepositoryCallback<Boolean> mutationCallback(int successMessage) {
        return new RepositoryCallback<Boolean>() {
            @Override
            public void onSuccess(Boolean changed) {
                if (!hasUsableView()) {
                    return;
                }
                if (!Boolean.TRUE.equals(changed)) {
                    showMutationFailure();
                    return;
                }
                onMutationSucceeded(successMessage);
            }

            @Override
            public void onError() {
                showMutationFailure();
            }
        };
    }

    private void onMutationSucceeded(int successMessage) {
        Context appContext = requireContext().getApplicationContext();
        SyncScheduler.requestImmediate(appContext);
        TaskNotificationScheduler.requestImmediateCheck(appContext);
        Bundle result = new Bundle();
        result.putBoolean(RESULT_CHANGED, true);
        getParentFragmentManager().setFragmentResult(RESULT_KEY, result);
        if (successMessage == R.string.project_created) {
            android.app.Activity hostActivity = requireActivity();
            dismissAllowingStateLoss();
            SuccessAnimationOverlay.show(hostActivity, successMessage, () -> {
            });
            return;
        }
        Toast.makeText(requireContext(), successMessage, Toast.LENGTH_SHORT).show();
        dismissAllowingStateLoss();
    }

    private void showMutationFailure() {
        if (!hasUsableView()) {
            return;
        }
        setLoading(false);
        Toast.makeText(requireContext(), R.string.unable_to_save_changes, Toast.LENGTH_LONG)
                .show();
    }

    private void setWriting() {
        operationInProgress = true;
        setFormEnabled(false);
        btnAction.setEnabled(false);
        btnDelete.setEnabled(false);
        btnAction.setText(R.string.saving);
    }

    private void setLoading(boolean loading) {
        operationInProgress = loading;
        setFormEnabled(!loading);
        btnAction.setEnabled(!loading);
        btnDelete.setEnabled(!loading);
        if (loading) {
            btnAction.setText(R.string.loading);
        } else {
            btnAction.setText(editMode ? R.string.save_changes : R.string.create_project);
        }
    }

    private void setFormEnabled(boolean enabled) {
        etProjectName.setEnabled(enabled);
        etMembers.setEnabled(enabled);
        spStatus.setEnabled(enabled);
    }

    private void selectStatus(String status) {
        spStatus.setSelection(StatusDisplay.projectPosition(status));
    }

    private int projectId() {
        Bundle arguments = getArguments();
        return arguments == null ? -1 : arguments.getInt(ARG_PROJECT_ID, -1);
    }

    private void showUnavailableAndDismiss(int message) {
        if (!isAdded()) {
            return;
        }
        Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show();
        dismissAllowingStateLoss();
    }

    private boolean hasUsableView() {
        return isAdded() && getView() != null;
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        if (etProjectName == null) {
            return;
        }
        outState.putBoolean(STATE_FORM_READY, formReady);
        outState.putString(STATE_NAME, etProjectName.getText().toString());
        outState.putString(STATE_MEMBERS, etMembers.getText().toString());
        int position = spStatus.getSelectedItemPosition();
        if (position >= 0) {
            outState.putString(
                    STATE_STATUS,
                    StatusDisplay.projectValueAt(position)
            );
        }
    }

    private void cancelActiveOperation() {
        if (activeOperation != null) {
            activeOperation.cancel();
            activeOperation = null;
        }
    }

    @Override
    public void onDestroyView() {
        cancelActiveOperation();
        if (repository != null) {
            repository.close();
            repository = null;
        }
        etProjectName = null;
        etMembers = null;
        tvTitle = null;
        btnAction = null;
        btnDelete = null;
        layoutStatus = null;
        spStatus = null;
        loadedProject = null;
        restoredForm = null;
        super.onDestroyView();
    }
}
